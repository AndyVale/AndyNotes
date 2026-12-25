package com.andyvale.notetaking.core.document

import kotlinx.serialization.Serializable
import kotlin.math.*

@Serializable enum class PenMode { REGULAR, MAGIC }
@Serializable enum class ShapeKind { LINE, CIRCLE, ELLIPSE, RECTANGLE, TRIANGLE, ARROW, FRAGMENT }

/** Document-space cubic. Endpoints are explicit so projection remains deterministic after transforms. */
@Serializable data class CubicBezier(val start:NativePoint,val control1:NativePoint,val control2:NativePoint,val end:NativePoint) {
    fun points()=listOf(start,control1,control2,end)
}

/** Ellipse center + axis endpoints; arrow tail, tip, two wings, with an optional curved shaft.
 * Empty shafts retain the exact version-1 arrow projection; old saved heads are never regenerated.
 */
@Serializable data class ShapeGeometry(
    val kind:ShapeKind,
    val anchors:List<NativePoint>,
    val arrowShaft:List<CubicBezier> = emptyList(),
    val closedArrowHead:Boolean = false,
) {
    fun requireValid() = apply {
        require(anchors.size in 2..1000000)
        require(anchors.size == when(kind) {
            ShapeKind.LINE -> 2
            ShapeKind.CIRCLE, ShapeKind.ELLIPSE, ShapeKind.TRIANGLE -> 3
            ShapeKind.RECTANGLE, ShapeKind.ARROW -> 4
            ShapeKind.FRAGMENT -> anchors.size
        })
        require(anchors.all { it.x.isFinite() && it.y.isFinite() && abs(it.x)<=100000 && abs(it.y)<=100000 })
        require(!closedArrowHead || kind==ShapeKind.ARROW)
        require(arrowShaft.size<=32 && (arrowShaft.isEmpty() || kind==ShapeKind.ARROW))
        if(arrowShaft.isNotEmpty()) {
            require(arrowShaft.first().start==anchors[0] && arrowShaft.last().end==anchors[1])
            require(arrowShaft.zipWithNext().all { (a,b)->a.end==b.start })
            require(arrowShaft.flatMap { it.points() }.all { it.x.isFinite() && it.y.isFinite() && abs(it.x)<=100000 && abs(it.y)<=100000 })
        }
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
            ShapeKind.ARROW -> if(closedArrowHead)closedArrowOutline()
                else shaftOutline()+listOf(anchors[2],anchors[1],anchors[3])
            else -> anchors
        }
    }
    /** Break before the second wing: never paint the first wing twice or bridge the head. */
    fun pathBreaks():List<Int> = if(kind==ShapeKind.ARROW && !closedArrowHead)listOf(shaftOutline().size+1) else emptyList()

    /** Stop the shaft at the base. Traverse the triangle once without an interior line. */
    private fun closedArrowOutline():List<NativePoint> {
        val (_,tip,a,b)=anchors
        val base=NativePoint((a.x+b.x)/2,(a.y+b.y)/2)
        fun side(p:NativePoint)=(b.x-a.x)*(p.y-a.y)-(b.y-a.y)*(p.x-a.x)
        val shaft=shaftOutline()
        // A tight hook can stay on the tip side of the base for its
        // entire length. Only trim the local portion inside the head.
        fun radius(p:NativePoint)=hypot(p.x-tip.x,p.y-tip.y)
        val reach=max(radius(a),radius(b))
        val end=shaft.indexOfLast { radius(it)>reach || side(it)*side(tip)<0 }.coerceAtLeast(0)
        return shaft.take(end+1)+listOf(base,a,tip,b,base)
    }

    private fun shaftOutline():List<NativePoint> {
        if(arrowShaft.isEmpty())return anchors.take(2)
        val result=ArrayList<NativePoint>();result.add(arrowShaft.first().start)
        fun middle(a:NativePoint,b:NativePoint)=NativePoint((a.x+b.x)/2,(a.y+b.y)/2)
        fun flatten(c:CubicBezier,depth:Int) {
            // Distance to the segment, rather than its infinite line, also catches collinear loops.
            fun distance(p:NativePoint):Double {
                val dx=(c.end.x-c.start.x).toDouble();val dy=(c.end.y-c.start.y).toDouble()
                val t=if(dx*dx+dy*dy==0.0)0.0 else (((p.x-c.start.x)*dx+(p.y-c.start.y)*dy)/(dx*dx+dy*dy)).coerceIn(0.0,1.0)
                return hypot(p.x-c.start.x-dx*t,p.y-c.start.y-dy*t)
            }
            if(depth==12 || max(distance(c.control1),distance(c.control2))<=.1) { result.add(c.end);return }
            val a=middle(c.start,c.control1);val b=middle(c.control1,c.control2);val d=middle(c.control2,c.end)
            val e=middle(a,b);val f=middle(b,d);val m=middle(e,f)
            flatten(CubicBezier(c.start,a,e,m),depth+1);flatten(CubicBezier(m,f,d,c.end),depth+1)
        }
        arrowShaft.forEach { flatten(it,0) }
        return result
    }
    fun transformed(transform: StrokeTransform):ShapeGeometry {
        fun point(p:NativePoint)=NativePoint(transform.a*p.x+transform.b*p.y+transform.tx,transform.c*p.x+transform.d*p.y+transform.ty)
        return copy(anchors=anchors.map(::point),arrowShaft=arrowShaft.map { CubicBezier(point(it.start),point(it.control1),point(it.control2),point(it.end)) },
            kind=if(kind==ShapeKind.CIRCLE && (transform.stretchX!=1f || transform.stretchY!=1f))ShapeKind.ELLIPSE else kind)
    }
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
        geometry.pathBreaks()).requireValid()
}
