package com.andyvale.notetaking.core.document

import kotlinx.serialization.Serializable
import kotlin.math.ulp

/** One physical vector position. Observed sensor history belongs to separate source ink. */
@Serializable
data class NativePoint(val x: Float, val y: Float)

fun DocumentElement.NativeStroke.requireValid(): DocumentElement.NativeStroke = apply {
    require(id.isNotBlank())
    sourceInk?.requireValid()
    recognition?.let { require(sourceInk!=null);it.requireValid() }
    if(!geometryValidated) {
    require(points.size in 2..1000000)
    val boundaries=listOf(0)+pathBreaks+points.size
    require(pathBreaks==pathBreaks.distinct().sorted() && boundaries.zipWithNext().all { (a,b)->b-a>=2 })
    require(baseWidth.isFinite() && baseWidth > 0 && baseWidth <= 100000)
    require(segmentWidths.isEmpty() || segmentWidths.size == points.size - 1)
    require(segmentWidths.all { it.isFinite() && it > 0 && it <= 100000 })
    require(points.all { it.x.isFinite() && it.y.isFinite() && kotlin.math.abs(it.x) <= 100000 && kotlin.math.abs(it.y) <= 100000 })
    recognition?.let { metadata ->
        val outline=metadata.geometry.outline()
        require(outline.size==points.size)
        require(outline.indices.all { index ->
            val a=outline[index];val b=points[index]
            kotlin.math.abs(a.x-b.x)<=maxOf(.001f,a.x.ulp*2) &&
                kotlin.math.abs(a.y-b.y)<=maxOf(.001f,a.y.ulp*2)
        }) { "Shape projection differs from its explicit geometry." }
        require(pathBreaks==metadata.geometry.pathBreaks())
    }
    geometryValidated=true
    }
    require(colorArgb in 0..0xFFFFFFFFL)
    require(colorArgb ushr 24 == if (highlighter) 127L else 255L)
}

/** Imported widths allow translation/uniform scale; app-captured ink also supports existing ink transforms. */
fun StrokeTransform.apply(stroke: DocumentElement.NativeStroke): DocumentElement.NativeStroke {
    require(stroke.sourceInk != null || (radians == 0f && !mirrorX && !mirrorY && stretchX == 1f && stretchY == 1f))
    val recognition=stroke.recognition?.let { it.copy(geometry=it.geometry.transformed(this)) }
    return stroke.copy(
        points = recognition?.geometry?.outline() ?: stroke.points.map { NativePoint(a * it.x + b * it.y + tx, c * it.x + d * it.y + ty) },
        pattern = stroke.pattern.scaled(scale),
        sourceInk = stroke.sourceInk?.let(::apply),
        recognition = recognition,
        pathBreaks = recognition?.geometry?.pathBreaks() ?: stroke.pathBreaks,
        baseWidth = stroke.baseWidth * scale,
        segmentWidths = stroke.segmentWidths.map { it * scale },
    ).requireValid()
}

/** Derived paint/export paths. Phase advances by painted centerline distance, never across a break. */
fun DocumentElement.NativeStroke.vectorPaths():List<DocumentElement.NativeStroke> {
    if(pathBreaks.isEmpty())return listOf(this)
    val boundaries=listOf(0)+pathBreaks+points.size
    var distance=0.0
    return boundaries.zipWithNext().map { (start,end) ->
        val part=copy(points=points.subList(start,end),segmentWidths=if(segmentWidths.isEmpty())emptyList() else segmentWidths.subList(start,end-1),
            pathBreaks=emptyList(),pattern=pattern.advanced(distance),sourceInk=null,recognition=null)
        distance+=part.points.zipWithNext().sumOf { (a,b)->kotlin.math.hypot((b.x-a.x).toDouble(),(b.y-a.y).toDouble()) }
        part
    }
}
