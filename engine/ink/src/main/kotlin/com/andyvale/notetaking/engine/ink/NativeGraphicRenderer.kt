package com.andyvale.notetaking.engine.ink

import android.content.Context
import com.andyvale.notetaking.engine.image.StillImage
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.os.ParcelFileDescriptor
import com.andyvale.notetaking.core.document.DocumentElement
import com.andyvale.notetaking.core.document.NativeGraphicKind
import com.andyvale.notetaking.core.document.requireValid
import com.andyvale.notetaking.engine.pdf.PdfBackend
import com.andyvale.notetaking.engine.pdf.PdfOperation
import java.io.DataInputStream
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Derived appearance; only its owning editor's preload budget retains this handle. */
class PreparedNativeGraphic internal constructor(
    internal val source: DocumentElement.NativeGraphic,
    private val bitmap: Bitmap?,
    internal val previewPixels: Int = 2048,
    private val originalWidth: Int = bitmap?.width ?: 0,
    private val originalHeight: Int = bitmap?.height ?: 0,
) {
    private val bounds=RectF(source.xPoints,source.yPoints,source.xPoints+source.widthPoints,source.yPoints+source.heightPoints)
    private val picture = if (source.kind == NativeGraphicKind.STILL_IMAGE && bitmap != null)
        StillImage.fit(bounds, originalWidth, originalHeight) else bounds
    private val paint=Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    val estimatedBytes:Long get()=(bitmap?.allocationByteCount?.toLong() ?: 0L)+256L
    companion object {
        /** A bitmap shared by placements contributes only once to the page's preload cost. */
        internal fun pageBytes(entries: Collection<PreparedNativeGraphic>): Long {
            val counted = hashSetOf<Bitmap>()
            return entries.sumOf { entry ->
                val pixels = entry.bitmap
                if (pixels != null && counted.add(pixels)) entry.estimatedBytes else 256L
            }
        }
    }

    internal fun withSource(value:DocumentElement.NativeGraphic)=PreparedNativeGraphic(value, bitmap, previewPixels, originalWidth, originalHeight)
    /** Refit the original pixels as an edge moves, without stretching the bitmap. */
    internal fun drawResized(canvas: Canvas, transform: android.graphics.Matrix) {
        val frame = RectF(bounds)
        transform.mapRect(frame)
        canvas.drawBitmap(requireNotNull(bitmap), null, StillImage.fit(frame, originalWidth, originalHeight), paint)
    }

    fun draw(canvas:Canvas) {
        source.rectangle?.let { rectangle ->
            paint.style=Paint.Style.FILL;paint.color=((rectangle.colorArgb and 0xffffff) or (rectangle.fillOpacity.toLong() shl 24)).toInt();canvas.drawRect(bounds,paint)
            if(rectangle.strokeWidthPoints>0) { paint.style=Paint.Style.STROKE;paint.color=rectangle.colorArgb.toInt();paint.strokeWidth=rectangle.strokeWidthPoints;canvas.drawRect(bounds,paint) }
            return
        }
        canvas.drawBitmap(requireNotNull(bitmap),null,picture,paint)
    }
}

/** No native PDF parsing in the host/input process. Imported TeX is never executed. */
class NativeGraphicRenderer(context:Context) {
    private val context=context.applicationContext
    private val mutex=Mutex()
    private val backend by lazy { PdfBackend(this.context) }
    /** Restrict reuse to this preparation and its previous page. Never pin evicted bitmaps. */
    internal suspend fun preparePlacements(
        sources: List<DocumentElement.NativeGraphic>,
        previous: Collection<PreparedNativeGraphic>,
        pageExtent: Float = Float.MAX_VALUE,
        checkActive: () -> Unit = {},
    ): Map<String, PreparedNativeGraphic> {
        val existing = previous.associateBy { it.source.id }
        val images = previous.filter { it.source.kind.isImage }
            .associateByTo(mutableMapOf()) { it.source.kind to it.source.asset.sha256 }
        return sources.associate { source ->
            currentCoroutineContext().ensureActive()
            checkActive()
            val key = source.kind to source.asset.sha256
            val old = images[key] ?: existing[source.id]
            val prepared = prepare(source, old, pageExtent)
            if (source.kind.isImage) images[key] = prepared
            source.id to prepared
        }
    }

    suspend fun prepare(source:DocumentElement.NativeGraphic,reuse:PreparedNativeGraphic?=null,pageExtent:Float=Float.MAX_VALUE):PreparedNativeGraphic = mutex.withLock {
        if(source.kind==NativeGraphicKind.FILLED_RECTANGLE) { source.requireValid();return@withLock PreparedNativeGraphic(source,null) }
        val resolution=minOf(2048f,maxOf(source.widthPoints,source.heightPoints)*8,pageExtent*8).toInt().coerceAtLeast(1)
        if (reuse != null && reuse.source.kind == source.kind && reuse.source.asset == source.asset) {
            val sameSize = reuse.source.widthPoints == source.widthPoints && reuse.source.heightPoints == source.heightPoints
            if (source.kind == NativeGraphicKind.PNG_IMAGE || reuse.previewPixels == resolution ||
                (source.kind == NativeGraphicKind.STILL_IMAGE && reuse.previewPixels >= resolution) ||
                (pageExtent == Float.MAX_VALUE && sameSize)) return@withLock reuse.withSource(source)
        }
        withContext(Dispatchers.IO) {
            source.requireValid();currentCoroutineContext().ensureActive()
            val bytes=source.asset.copyBytes()
            check(bytes.size in 1..12*1024*1024) { "The imported image exceeds the supported size." }
            val bitmap=when(source.kind) {
                NativeGraphicKind.PNG_IMAGE -> decodePng(bytes)
                NativeGraphicKind.STILL_IMAGE -> {
                    val preview = try {
                        StillImage.preview(bytes, resolution)
                    } catch (e: java.io.IOException) {
                        throw IllegalArgumentException("The saved image cannot be decoded.", e)
                    }
                    return@withContext PreparedNativeGraphic(source, preview.bitmap, resolution,
                        preview.originalWidth, preview.originalHeight)
                }
                NativeGraphicKind.PDF_FORMULA -> renderPdf(bytes,resolution)
                NativeGraphicKind.FILLED_RECTANGLE -> error("Rectangle has no image bytes")
            }
            PreparedNativeGraphic(source,bitmap,resolution)
        }
    }
    private suspend fun renderPdf(bytes:ByteArray,resolution:Int):Bitmap {
        check(bytes.take(5).toByteArray().contentEquals("%PDF-".toByteArray()))
        val input=File.createTempFile("xopp-cache-",".pdf",context.cacheDir)
        val metadata=File.createTempFile("xopp-cache-",".metadata",context.cacheDir)
        val image=File.createTempFile("xopp-cache-",".png",context.cacheDir)
        try {
            input.writeBytes(bytes)
            suspend fun run(operation:PdfOperation,output:File,width:Int=1000,height:Int=1000) {
                ParcelFileDescriptor.open(input,ParcelFileDescriptor.MODE_READ_ONLY).use { original ->
                    ParcelFileDescriptor.open(output,ParcelFileDescriptor.MODE_READ_WRITE or ParcelFileDescriptor.MODE_TRUNCATE).use { target ->
                        check(backend.run(operation,original,target,width=width,height=height).status=="OK") { "The imported formula cache is unsafe or invalid." }
                    }
                }
            }
            run(PdfOperation.INSPECT_FORMULA,metadata)
            val dimensions=DataInputStream(metadata.inputStream()).use { stream ->
                check(stream.readInt()==14) { "A formula cache must contain exactly one PDF page." }
                DoubleArray(14) { stream.readDouble() }
            }
            val width=dimensions[10];val height=dimensions[11]
            check(width.isFinite() && height.isFinite() && width>0 && height>0)
            val factor=resolution.toDouble()/maxOf(width,height)
            run(PdfOperation.RENDER_TRANSPARENT,image,(width*factor).toInt().coerceAtLeast(1),(height*factor).toInt().coerceAtLeast(1))
            return decodePng(image.readBytes())
        } finally { input.delete();metadata.delete();image.delete() }
    }
    companion object {
        /** Bounds are checked before pixel allocation. No JPEG/SVG or incidental decoder fallback. */
        fun decodePng(bytes:ByteArray):Bitmap {
            PngImagePolicy.inspect(bytes)
            val signature=byteArrayOf(137.toByte(),80,78,71,13,10,26,10)
            require(bytes.size>=signature.size && signature.indices.all { bytes[it]==signature[it] })
            val bounds=BitmapFactory.Options().apply { inJustDecodeBounds=true }
            BitmapFactory.decodeByteArray(bytes,0,bytes.size,bounds)
            require(bounds.outMimeType=="image/png" && bounds.outWidth in 1..8192 && bounds.outHeight in 1..8192 && bounds.outWidth.toLong()*bounds.outHeight<=4*1024*1024) { "Image dimensions exceed the supported limit." }
            val options=BitmapFactory.Options().apply { inPreferredConfig=Bitmap.Config.ARGB_8888;inScaled=false }
            return requireNotNull(BitmapFactory.decodeByteArray(bytes,0,bytes.size,options)) { "The imported PNG is invalid." }
        }
    }
}
