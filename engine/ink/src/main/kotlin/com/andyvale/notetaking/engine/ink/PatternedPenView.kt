package com.andyvale.notetaking.engine.ink

import android.content.Context
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.view.MotionEvent
import android.view.View
import androidx.core.graphics.withSave
import com.andyvale.notetaking.core.document.*
import kotlin.math.hypot

/** Incremental wet geometry: only new samples are processed; completed outlines are worker-owned. */
internal class PatternedPenView(context:Context):View(context) {
    private data class Segment(val path:Path,val width:Float)
    private class Capture(val brush:InkBrush,val pattern:StrokePattern,val pageId:String,val inputTransform:Matrix,val started:Long,val penMode:PenMode,val tip:StrokeTip) {
        // Combine the round caps into one filled outline before applying translucent paint.
        val pressureHighlight = if (tip == StrokeTip.PRESSURE_HIGHLIGHTER) Path() else null
        val continuousPath = if (!tip.pressure && pattern.style == LineStyle.CONTINUOUS) Path() else null
        val samples=ArrayList<StrokeSample>()
        val segments=ArrayList<Segment>()
        var distance=0.0
    }
    private var active:Capture?=null
    private val pending=ArrayList<Capture>()
    private val transform=Matrix()
    private val position=FloatArray(2)
    private val center = Path()
    private val outline = Path()
    private val paint=Paint(Paint.ANTI_ALIAS_FLAG).apply { style=Paint.Style.STROKE;strokeCap=Paint.Cap.ROUND;strokeJoin=Paint.Join.ROUND }
    val isCapturing get()=active!=null
    init { importantForAccessibility=IMPORTANT_FOR_ACCESSIBILITY_NO }
    fun setTransform(value:Matrix) { transform.set(value);invalidate() }
    fun start(event:MotionEvent,index:Int,brush:InkBrush,pattern:StrokePattern,pageId:String,input:Matrix,penMode:PenMode=PenMode.REGULAR,tip:StrokeTip=StrokeTip.PRESSURE) {
        active=Capture(brush,pattern,pageId,Matrix(input),event.eventTime,penMode,tip)
        append(event,index)
    }
    fun append(event:MotionEvent,index:Int) {
        val capture=active ?: return
        for(h in 0..event.historySize) {
            val historical=h<event.historySize
            position[0]=if(historical)event.getHistoricalX(index,h) else event.getX(index)
            position[1]=if(historical)event.getHistoricalY(index,h) else event.getY(index)
            capture.inputTransform.mapPoints(position)
            val time=if(historical)event.getHistoricalEventTime(h) else event.eventTime
            if(time<capture.started || time<(capture.samples.lastOrNull()?.elapsedTimeMillis ?: 0)+capture.started)continue
            val sample=StrokeSample(position[0],position[1],time-capture.started,
                if(historical)event.getHistoricalPressure(index,h) else event.getPressure(index),
                if(historical)event.getHistoricalAxisValue(MotionEvent.AXIS_TILT,index,h) else event.getAxisValue(MotionEvent.AXIS_TILT,index),
                androidToInkOrientation(if(historical)event.getHistoricalOrientation(index,h) else event.getOrientation(index)))
            val previous=capture.samples.lastOrNull()
            if(previous==sample)continue
            capture.samples.add(sample)
            val path = capture.continuousPath
            if (path != null) {
                if (previous == null) path.moveTo(sample.xPoints, sample.yPoints)
                path.lineTo(sample.xPoints, sample.yPoints)
                continue
            }
            val a=previous ?: sample
            val highlight = capture.pressureHighlight
            if (highlight != null) {
                center.rewind()
                center.moveTo(a.xPoints, a.yPoints)
                center.lineTo(sample.xPoints, sample.yPoints)
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = pressurePenWidth(capture.brush.sizePoints, a.pressure)
                paint.getFillPath(center, outline)
                highlight.addPath(outline)
                continue
            }
            val vector=DocumentElement.NativeStroke("wet",listOf(NativePoint(a.xPoints,a.yPoints),NativePoint(sample.xPoints,sample.yPoints)),
                capture.brush.sizePoints,if (capture.tip == StrokeTip.FIXED) emptyList() else listOf(pressurePenWidth(capture.brush.sizePoints,a.pressure)),capture.brush.colorArgb and 0xffffffffL,false,capture.pattern.advanced(capture.distance))
            vector.visibleMarks().forEach { mark ->
                val path=Path().apply { moveTo(mark.points.first().x,mark.points.first().y);mark.points.drop(1).forEach { lineTo(it.x,it.y) } }
                capture.segments.add(Segment(path,mark.segmentWidths.firstOrNull() ?: mark.baseWidth))
            }
            capture.distance+=hypot((sample.xPoints-a.xPoints).toDouble(),(sample.yPoints-a.yPoints).toDouble())
        }
        postInvalidateOnAnimation()
    }
    fun finish(event:MotionEvent,index:Int):CapturedStroke? {
        append(event,index)
        val capture=active ?: return null
        active=null;pending.add(capture)
        return CapturedStroke(capture.brush,capture.samples,capture.pageId,capture.pattern,capture.penMode,capture.tip)
    }
    fun reject(samples:List<StrokeSample>) { pending.removeAll { it.samples===samples };invalidate() }
    fun cancel() { active=null;invalidate() }
    fun published(page:NotePage) {
        pending.removeAll { it.pageId!=page.id || page.layers.any { layer -> layer.elements.any { element ->
            (element is DocumentElement.NativeStroke && element.sourceInk?.samples===it.samples) || (element is DocumentElement.InkStroke && element.samples===it.samples)
        } } }
        invalidate()
    }
    fun clear() { active=null;pending.clear();invalidate() }
    override fun onDraw(canvas:Canvas) {
        canvas.withSave {
            concat(transform)
            fun draw(capture:Capture) {
                paint.color=capture.brush.colorArgb.toInt()
                val highlight = capture.tip.highlights
                paint.alpha = if (highlight) 127 else 255
                paint.blendMode = if (highlight) android.graphics.BlendMode.MULTIPLY else android.graphics.BlendMode.SRC_OVER
                paint.style = if (capture.pressureHighlight == null) Paint.Style.STROKE else Paint.Style.FILL
                capture.pressureHighlight?.let { drawPath(it, paint) }
                // One path keeps self-overlap translucent, just like the committed vector.
                capture.continuousPath?.let {
                    paint.strokeWidth = capture.brush.sizePoints
                    drawPath(it, paint)
                }
                capture.segments.forEach { segment -> paint.strokeWidth=segment.width;drawPath(segment.path,paint) }
            }
            pending.forEach(::draw);active?.let(::draw)
        }
    }
}
