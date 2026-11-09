package com.andyvale.notetaking.core.document

import kotlinx.serialization.Serializable
import kotlin.math.hypot

@Serializable
enum class LineStyle { CONTINUOUS, DASHED, DOTTED }

/** Native Xournal++ lengths and phase in physical points, independent of width and viewport. */
@Serializable
data class StrokePattern(
    val style: LineStyle = LineStyle.CONTINUOUS,
    val markPoints: Float = if (style == LineStyle.DOTTED) 0.5f else 6f,
    val gapPoints: Float = 3f,
    val phasePoints: Float = 0f,
) {
    init {
        require(markPoints.isFinite() && markPoints > 0f && markPoints <= 100000f)
        require(gapPoints.isFinite() && gapPoints > 0f && gapPoints <= 100000f)
        require(phasePoints.isFinite() && phasePoints >= 0f && phasePoints < period)
    }
    val period: Float get() = markPoints + gapPoints
    fun advanced(distance: Double): StrokePattern {
        require(distance.isFinite() && distance >= 0.0)
        if(style == LineStyle.CONTINUOUS)return this
        return copy(phasePoints = ((phasePoints + distance) % period).toFloat().let { if(it >= period) 0f else it })
    }
    fun scaled(scale: Float): StrokePattern {
        require(scale.isFinite() && scale > 0f)
        if(style == LineStyle.CONTINUOUS)return this
        val mark=markPoints*scale;val gap=gapPoints*scale
        return copy(markPoints=mark,gapPoints=gap,phasePoints=minOf(phasePoints*scale,Math.nextDown(mark+gap)))
    }
}

/** Editable round-cap marks for rendering and phase-preserving XOPP projection. No sensor history is invented. */
fun DocumentElement.NativeStroke.visibleMarks(): List<DocumentElement.NativeStroke> {
    if(pathBreaks.isNotEmpty())return vectorPaths().flatMap { it.visibleMarks() }
    if(pattern.style == LineStyle.CONTINUOUS) return listOf(this)
    if(points.all { it==points.first() })return if(pattern.phasePoints<pattern.markPoints)listOf(copy(pattern=StrokePattern(),sourceInk=null,recognition=null)) else emptyList()
    val result=ArrayList<DocumentElement.NativeStroke>()
    var positions=ArrayList<NativePoint>();var widths=ArrayList<Float>()
    fun flush() {
        if(positions.size>=2) result += copy(points=positions.toList(),segmentWidths=if(segmentWidths.isEmpty())emptyList() else widths.toList(),pattern=StrokePattern(),sourceInk=null,recognition=null)
        positions=ArrayList();widths=ArrayList()
    }
    var steps=0
    var distance=pattern.phasePoints.toDouble()
    for(i in 0 until points.lastIndex) {
        if(i % 256 == 0 && Thread.currentThread().isInterrupted) throw java.util.concurrent.CancellationException()
        val a=points[i];val b=points[i+1]
        val length=hypot((b.x-a.x).toDouble(),(b.y-a.y).toDouble())
        if(length==0.0)continue
        var at=0.0
        while(at < length) {
            require(++steps<=1000000) { "Pattern geometry exceeds the supported mark budget." }
            if(steps % 256 == 0 && Thread.currentThread().isInterrupted)throw java.util.concurrent.CancellationException()
            val phase=distance % pattern.period
            val visible=phase < pattern.markPoints
            val remaining=if(visible)pattern.markPoints-phase else pattern.period-phase
            val end=minOf(length,at+remaining)
            if(end<=at)break
            fun point(t:Double)=NativePoint((a.x+(b.x-a.x)*t/length).toFloat(),(a.y+(b.y-a.y)*t/length).toFloat())
            if(visible) {
                if(positions.isEmpty())positions.add(point(at))
                positions.add(point(end));widths.add(segmentWidths.getOrNull(i) ?: baseWidth)
            } else flush()
            distance+=end-at;at=end
            if(distance % pattern.period >= pattern.markPoints)flush()
        }
    }
    flush()
    return result
}
