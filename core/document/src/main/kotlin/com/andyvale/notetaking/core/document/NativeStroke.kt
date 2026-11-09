package com.andyvale.notetaking.core.document

import kotlinx.serialization.Serializable

/** One imported position in physical points. It carries no inferred sensor history. */
@Serializable
data class NativePoint(val x: Float, val y: Float)

fun DocumentElement.NativeStroke.requireValid(): DocumentElement.NativeStroke = apply {
    require(id.isNotBlank())
    if(!geometryValidated) {
    require(points.size in 2..1000000)
    require(baseWidth.isFinite() && baseWidth > 0 && baseWidth <= 100000)
    require(segmentWidths.isEmpty() || segmentWidths.size == points.size - 1)
    require(segmentWidths.all { it.isFinite() && it > 0 && it <= 100000 })
    require(points.all { it.x.isFinite() && it.y.isFinite() && kotlin.math.abs(it.x) <= 100000 && kotlin.math.abs(it.y) <= 100000 })
    geometryValidated=true
    }
    require(colorArgb in 0..0xFFFFFFFFL)
    require(colorArgb ushr 24 == if (highlighter) 127L else 255L)
}

/** Native widths support translation and uniform scale without inventing pressure samples. */
fun StrokeTransform.apply(stroke: DocumentElement.NativeStroke): DocumentElement.NativeStroke {
    require(radians == 0f && !mirrorX && !mirrorY && stretchX == 1f && stretchY == 1f)
    return stroke.copy(
        points = stroke.points.map { NativePoint(a * it.x + tx, d * it.y + ty) },
        baseWidth = stroke.baseWidth * scale,
        segmentWidths = stroke.segmentWidths.map { it * scale },
    ).requireValid()
}
