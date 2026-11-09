package com.andyvale.notetaking.data.transfer

import android.content.Context
import android.os.ParcelFileDescriptor
import com.andyvale.notetaking.core.document.*
import com.andyvale.notetaking.engine.pdf.PdfBackend
import com.andyvale.notetaking.engine.pdf.PdfOperation
import java.io.DataOutputStream
import java.io.File
import java.io.OutputStream
import java.util.Base64
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** Segment the ordered drawing around native PDF caches; the isolated worker composes vector forms. */
internal suspend fun writeNativeFormulaOverlay(context:Context,document:NoteDocument,output:OutputStream) {
    data class Part(val kind:Int,val index:Int,val x:Float,val y:Float,val width:Float,val height:Float)
    val descriptions=ArrayList<List<Part>>()
    val segments=ArrayList<NotePage>()
    val caches=LinkedHashMap<String,Int>()
    document.pages.forEach { source ->
        currentCoroutineContext().ensureActive()
        val parts=ArrayList<Part>()
        var pending=ArrayList<DocumentElement>()
        var first=true
        fun flush() {
            val index=segments.size
            val background=if(first)source.background else PageBackground.Blank
            segments+=source.copy(id="segment-$index",background=background,layers=listOf(NoteLayer("segment-layer-$index",pending.toList())))
            parts+=Part(0,index,0f,0f,source.widthPoints,source.heightPoints)
            pending=ArrayList();first=false
        }
        source.layers.flatMap { it.elements }.forEach { element ->
            if(element is DocumentElement.NativeGraphic && element.kind==NativeGraphicKind.PDF_FORMULA) {
                flush()
                val index=caches.getOrPut(element.encodedAsset) { caches.size }
                parts+=Part(1,index,element.xPoints,element.yPoints,element.widthPoints,element.heightPoints)
            } else pending.add(element)
        }
        flush();descriptions+=parts
    }
    check(segments.size<=10000 && caches.size<=500 && descriptions.sumOf { it.size }<=10000) { "The vector formula export exceeds the supported composition limit." }
    val segmentFile=File.createTempFile("pdf-",".segments.pdf",context.cacheDir)
    val requestFile=File.createTempFile("pdf-",".composition",context.cacheDir)
    val resultFile=File.createTempFile("pdf-",".composed.pdf",context.cacheDir)
    try {
        segmentFile.outputStream().use { writeAppOverlay(context,document.copy(pages=segments),it) }
        check(segmentFile.length()<=64L*1024*1024)
        DataOutputStream(requestFile.outputStream()).use { request ->
            request.writeInt(0x4e544f31);request.writeInt(document.pages.size)
            document.pages.forEachIndexed { index,page ->
                request.writeFloat(page.widthPoints);request.writeFloat(page.heightPoints);request.writeInt(descriptions[index].size)
                descriptions[index].forEach { part ->
                    request.writeInt(part.kind);request.writeInt(part.index);request.writeFloat(part.x);request.writeFloat(part.y);request.writeFloat(part.width);request.writeFloat(part.height)
                }
            }
            request.writeInt(caches.size)
            var total=0L
            caches.keys.forEach { encoded ->
                currentCoroutineContext().ensureActive()
                val bytes=Base64.getDecoder().decode(encoded);total+=bytes.size
                check(bytes.size in 1..12*1024*1024 && total<=48L*1024*1024)
                request.writeInt(bytes.size);request.write(bytes)
            }
        }
        check(requestFile.length()<=64L*1024*1024)
        PdfBackend(context).use { backend ->
            ParcelFileDescriptor.open(segmentFile,ParcelFileDescriptor.MODE_READ_ONLY).use { source ->
                ParcelFileDescriptor.open(requestFile,ParcelFileDescriptor.MODE_READ_ONLY).use { request ->
                    ParcelFileDescriptor.open(resultFile,ParcelFileDescriptor.MODE_READ_WRITE or ParcelFileDescriptor.MODE_TRUNCATE).use { target ->
                        check(backend.run(PdfOperation.COMPOSE,source,target,request).status=="OK") { "The native formula vector composition failed." }
                    }
                }
            }
        }
        currentCoroutineContext().ensureActive()
        resultFile.inputStream().use { it.copyTo(output) }
    } finally { segmentFile.delete();requestFile.delete();resultFile.delete() }
}
