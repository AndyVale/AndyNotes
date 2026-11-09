package com.andyvale.notetaking.core.document

import kotlinx.serialization.Serializable
import kotlin.math.*

@Serializable enum class PenMode { REGULAR, MAGIC }
@Serializable enum class ShapeKind { LINE, CIRCLE, ELLIPSE, RECTANGLE, TRIANGLE, ARROW, FRAGMENT }

/** Document-space anchors: ellipse center + axis endpoints; arrow tail, tip, two wings. */
@Serializable data class ShapeGeometry(val kind: ShapeKind, val anchors: List<NativePoint>) {
    fun requireValid() = apply {
        require(anchors.size in 2..1000000)
        require(anchors.size == when(kind) {
            ShapeKind.LINE -> 2
            ShapeKind.CIRCLE, ShapeKind.ELLIPSE, ShapeKind.TRIANGLE -> 3
            ShapeKind.RECTANGLE, ShapeKind.ARROW -> 4
            ShapeKind.FRAGMENT -> anchors.size
        })
        require(anchors.all { it.x.isFinite() && it.y.isFinite() && abs(it.x)<=100000 && abs(it.y)<=100000 })
    }
    fun outline(): List<NativePoint> {
        requireValid()
        return when(kind) {
            ShapeKind.CIRCLE, ShapeKind.ELLIPSE -> {
                val center=anchors[0];val u=anchors[1];val v=anchors[2]
                val radius=max(hypot((u.x-center.x).toDouble(),(u.y-center.y).toDouble()),hypot((v.x-center.x).toDouble(),(v.y-center.y).toDouble()))
                val segments=ceil(PI*sqrt(radius/.1)).toInt().coerceIn(64,4096)
                List(segments+1) { i -> val angle=2*PI*i/segments
                    NativePoint((center.x+(u.x-center.x)*cos(angle)+(v.x-center.x)*sin(angle)).toFloat(),
                        (center.y+(u.y-center.y)*cos(angle)+(v.y-center.y)*sin(angle)).toFloat()) }
                    .let { it.dropLast(1)+it.first() }
            }
            ShapeKind.TRIANGLE, ShapeKind.RECTANGLE -> anchors+anchors.first()
            ShapeKind.ARROW -> listOf(anchors[0],anchors[1],anchors[2],anchors[1],anchors[3])
            else -> anchors
        }
    }
    fun transformed(transform: StrokeTransform) = copy(anchors=anchors.map {
        NativePoint(transform.a*it.x+transform.b*it.y+transform.tx,transform.c*it.x+transform.d*it.y+transform.ty)
    },kind=if(kind==ShapeKind.CIRCLE && (transform.stretchX!=1f || transform.stretchY!=1f))ShapeKind.ELLIPSE else kind)
}

/** Original observed history never changes with later geometry edits or fragment creation. */
@Serializable data class RecognizedInk(
    val geometry: ShapeGeometry,
    val original: DocumentElement.InkStroke,
    val originalPattern: StrokePattern,
    val recognitionVersion: Int = 1,
) {
    fun requireValid() = apply { require(recognitionVersion>=1);original.requireValid();geometry.requireValid() }
}

fun DocumentElement.InkStroke.recognized(geometry: ShapeGeometry, pattern: StrokePattern, recognitionVersion:Int=1): DocumentElement.NativeStroke {
    val pressure=samples.mapNotNull { it.pressure }.let { if(it.isEmpty())null else it.average().toFloat() }
    return DocumentElement.NativeStroke(id,geometry.outline(),pressurePenWidth(brush.sizePoints,pressure),emptyList(),
        brush.colorArgb and 0xffffffffL,false,pattern,this,RecognizedInk(geometry,this,pattern,recognitionVersion),
        if(geometry.kind==ShapeKind.ARROW)listOf(3) else emptyList()).requireValid()
}
