package com.andyvale.notetaking.engine.ink

import android.graphics.Canvas
import android.graphics.Matrix
import kotlin.math.hypot
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.BlendMode
import com.andyvale.notetaking.core.document.DocumentElement
import com.andyvale.notetaking.core.document.requireValid
import com.andyvale.notetaking.core.document.vectorPaths
import com.andyvale.notetaking.core.document.visibleMarks
import com.andyvale.notetaking.core.document.LineStyle

/** Worker-built physical-width geometry. No SDK input samples or invented pressure/timing. */
class NativeStrokeGeometry private constructor(
    internal val source: DocumentElement.NativeStroke,
    internal val path: Path,
    internal val bounds: RectF,
    val estimatedBytes: Long,
) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = source.colorArgb.toInt()
        blendMode = if (source.highlighter) BlendMode.MULTIPLY else BlendMode.SRC_OVER
    }
    fun draw(canvas: Canvas) {
        canvas.drawPath(path, paint)
    }
    /** Committing a cut assigns a fresh ID without changing the worker's immutable geometry. */
    internal fun matchesFragment(value: DocumentElement.NativeStroke): Boolean =
        value.points === source.points && value.segmentWidths === source.segmentWidths &&
            value.baseWidth == source.baseWidth && value.pattern == source.pattern &&
            value.pathBreaks === source.pathBreaks && value.colorArgb == source.colorArgb &&
            value.highlighter == source.highlighter

    internal fun bindFragment(value: DocumentElement.NativeStroke): NativeStrokeGeometry {
        require(matchesFragment(value))
        return NativeStrokeGeometry(value, path, RectF(bounds), estimatedBytes)
    }

    /** Color-only edits may share the immutable outline, never different geometry. */
    internal fun withColorSource(value:DocumentElement.NativeStroke):NativeStrokeGeometry {
        check(android.os.Looper.myLooper()!=android.os.Looper.getMainLooper())
        require(value.points===source.points && value.segmentWidths===source.segmentWidths && value.baseWidth==source.baseWidth && value.pattern==source.pattern && value.pathBreaks==source.pathBreaks)
        value.requireValid()
        return NativeStrokeGeometry(value,path,RectF(bounds),estimatedBytes)
    }
    companion object {
        fun prepare(source: DocumentElement.NativeStroke): NativeStrokeGeometry {
            check(android.os.Looper.myLooper() != android.os.Looper.getMainLooper())
            source.requireValid()
            val patterned=source.pattern.style!=LineStyle.CONTINUOUS
            val wide=if(source.segmentWidths.isEmpty()) source.baseWidth>=source.pattern.gapPoints
                else source.segmentWidths.any { it>=source.pattern.gapPoints }
            // Adjacent thick marks can enclose subpixel gaps. Keep the resolved
            // union there to preserve edge coverage on Android rasterizers.
            if(patterned && !wide || !patterned && source.segmentWidths.isNotEmpty()) {
                return capsules(source,if(patterned) source.visibleMarks() else source.vectorPaths())
            }
            if(patterned || source.pathBreaks.isNotEmpty()) {
                val parts=(if(source.pattern.style!=LineStyle.CONTINUOUS)source.visibleMarks() else source.vectorPaths()).map(::resolved)
                // Prepared marks may contain opposite winding directions and even-odd outlines
                // from Path.op. Appending their contours can cancel thick overlaps. Union the
                // painted regions instead; also paints a highlighter's self-overlap only once.
                val outline=union(parts.map { it.path })
                val bounds=RectF();outline.computeBounds(bounds,true)
                return NativeStrokeGeometry(source,outline,bounds,2048L+parts.sumOf { it.estimatedBytes })
            }
            return resolved(source)
        }

        private fun capsules(source:DocumentElement.NativeStroke,parts:List<DocumentElement.NativeStroke>):NativeStrokeGeometry {
            // Rotate, never reflect, clockwise contours. A single winding fill
            // paints all overlapping segments of a translucent stroke once.
            val outline=Path()
            val capsule=Path()
            val transform=Matrix()
            var segments=0L
            for(part in parts) {
                for(i in 0 until part.points.lastIndex) {
                    if(segments++ % 256 == 0L && Thread.currentThread().isInterrupted)
                        throw java.util.concurrent.CancellationException()
                    val a=part.points[i]
                    val b=part.points[i+1]
                    val radius=(part.segmentWidths.getOrNull(i) ?: part.baseWidth)*.5f
                    val dx=b.x-a.x
                    val dy=b.y-a.y
                    val length=hypot(dx,dy)
                    if(length==0f) {
                        outline.addCircle(a.x,a.y,radius,Path.Direction.CW)
                        continue
                    }
                    capsule.rewind()
                    capsule.addRoundRect(-radius,-radius,length+radius,radius,radius,radius,Path.Direction.CW)
                    transform.setSinCos(dy/length,dx/length)
                    transform.postTranslate(a.x,a.y)
                    outline.addPath(capsule,transform)
                }
            }
            val bounds=RectF()
            outline.computeBounds(bounds,true)
            return NativeStrokeGeometry(source,outline,bounds,2048L+segments*512L)
        }

        private fun resolved(source:DocumentElement.NativeStroke):NativeStrokeGeometry {
            val outline=Path()
            val paint=Paint(Paint.ANTI_ALIAS_FLAG).apply { style=Paint.Style.STROKE;strokeCap=Paint.Cap.ROUND;strokeJoin=Paint.Join.ROUND }
            if(source.segmentWidths.isEmpty()) {
                val center=Path().apply {
                    moveTo(source.points.first().x,source.points.first().y)
                    source.points.drop(1).forEach { lineTo(it.x,it.y) }
                }
                paint.strokeWidth=source.baseWidth;paint.getFillPath(center,outline)
                val bounds=RectF();outline.computeBounds(bounds,true)
                return NativeStrokeGeometry(source,outline,bounds,2048L+source.points.size*512L)
            }
            val pieces=ArrayList<Path>()
            for (i in 0 until source.points.lastIndex) {
                if (i % 256 == 0 && Thread.currentThread().isInterrupted) throw java.util.concurrent.CancellationException()
                val a=source.points[i];val b=source.points[i+1]
                paint.strokeWidth=source.segmentWidths.getOrNull(i) ?: source.baseWidth
                val segment=Path().apply { moveTo(a.x,a.y);lineTo(b.x,b.y) }
                val filled=Path();paint.getFillPath(segment,filled)
                pieces.add(filled)
            }
            outline.set(union(pieces))
            val bounds=RectF();outline.computeBounds(bounds,true)
            return NativeStrokeGeometry(source,outline,bounds,2048L+source.points.size*512L)
        }
        /** Worker-owned paths only. Balanced unions avoid repeated work against the full stroke. */
        private fun union(paths:List<Path>):Path {
            var pieces=paths
            while(pieces.size>1) {
                val next=ArrayList<Path>((pieces.size+1)/2)
                var i=0
                while(i<pieces.size) {
                    if(Thread.currentThread().isInterrupted)throw java.util.concurrent.CancellationException()
                    val path=pieces[i]
                    if(i+1<pieces.size)check(path.op(pieces[i+1],Path.Op.UNION)) { "Native stroke geometry could not be prepared." }
                    next.add(path);i+=2
                }
                pieces=next
            }
            return pieces.singleOrNull() ?: Path()
        }
    }
}
