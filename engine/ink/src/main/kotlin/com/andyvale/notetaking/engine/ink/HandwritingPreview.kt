package com.andyvale.notetaking.engine.ink

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import com.andyvale.notetaking.core.document.DocumentElement
import com.andyvale.notetaking.core.document.NotePage
import com.andyvale.notetaking.core.document.PageBackground
import com.andyvale.notetaking.core.document.pressurePenWidth
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/** Temporary read-only raster. Never omit non-ink elements or use this for hit testing. */
suspend fun handwritingPreview(page:NotePage, background:Bitmap?):Bitmap? = withContext(Dispatchers.Default) {
    if(page.background is PageBackground.XoppPaper || page.pendingContent ||
        (page.background is PageBackground.Pdf && background==null))return@withContext null
    var samples=0L
    var nativePoints=0L
    var handwriting=0
    for(layer in page.layers)for(element in layer.elements) {
        when(element) {
            is DocumentElement.InkStroke -> {
                if(element.brush.colorArgb.toInt() ushr 24 != 255)return@withContext null
                samples+=element.samples.size
                handwriting++
            }
            is DocumentElement.NativeStroke -> {
                if(element.pattern.style!=com.andyvale.notetaking.core.document.LineStyle.CONTINUOUS)
                    return@withContext null
                nativePoints+=element.points.size
            }
            else -> return@withContext null
        }
        if(samples>500_000 || nativePoints>10_000)return@withContext null
    }
    if(handwriting<500)return@withContext null
    val scale=1024f/maxOf(page.widthPoints,page.heightPoints)
    if(!scale.isFinite())return@withContext null
    val width=(page.widthPoints*scale).roundToInt().coerceIn(1,1024)
    val height=(page.heightPoints*scale).roundToInt().coerceIn(1,1024)
    val bitmap=Bitmap.createBitmap(width,height,Bitmap.Config.ARGB_8888)
    val canvas=Canvas(bitmap)
    val paint=Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    if(background!=null)canvas.drawBitmap(background,null,RectF(0f,0f,width.toFloat(),height.toFloat()),paint)
    canvas.scale(width/page.widthPoints,height/page.heightPoints)
    paint.strokeCap=Paint.Cap.ROUND
    paint.strokeJoin=Paint.Join.ROUND
    paint.style=Paint.Style.STROKE
    val path=Path()
    for(layer in page.layers)for(element in layer.elements) {
        ensureActive()
        if(element is DocumentElement.NativeStroke) {
            NativeStrokeGeometry.prepare(element).draw(canvas)
            continue
        }
        val stroke=element as DocumentElement.InkStroke
        paint.color=stroke.brush.colorArgb.toInt()
        path.rewind()
        var thickness=0f
        for((index,sample) in stroke.samples.withIndex()) {
            if(index%1024==0)ensureActive()
            thickness+=pressurePenWidth(stroke.brush.sizePoints,sample.pressure)
            if(index==0)path.moveTo(sample.xPoints,sample.yPoints)
            else path.lineTo(sample.xPoints,sample.yPoints)
        }
        // Approximate pressure only during the read-only interval.
        paint.strokeWidth=thickness/stroke.samples.size
        if(stroke.samples.size==1) {
            val dot=stroke.samples.first()
            canvas.drawPoint(dot.xPoints,dot.yPoints,paint)
        } else canvas.drawPath(path,paint)
    }
    bitmap
}
