package com.andyvale.notetaking.engine.recognition

import com.andyvale.notetaking.core.contracts.ShapeRecognizer
import com.andyvale.notetaking.core.document.*
import kotlin.math.*

/** Conservative, bounded single-stroke fitting. Scores are geometric tolerances, not probabilities. */
class GeometricShapeRecognizer : ShapeRecognizer {
    override fun recognize(source: DocumentElement.InkStroke): ShapeGeometry? {
        if(source.samples.size !in 5..100000)return null
        val raw=source.samples.map { NativePoint(it.xPoints,it.yPoints) }
        if(raw.any { !it.x.isFinite() || !it.y.isFinite() })return null
        val points=resample(raw,96) ?: return null
        val size=hypot((points.maxOf { it.x }-points.minOf { it.x }).toDouble(),(points.maxOf { it.y }-points.minOf { it.y }).toDouble())
        if(size<12 || size<source.brush.sizePoints*4)return null
        val length=raw.zipWithNext().sumOf { (a,b)->distance(a,b) }
        val chord=distance(points.first(),points.last())
        if(chord>size*.8 && length/chord<1.06 && points.maxOf { segmentDistance(it,points.first(),points.last()) }<size*.035)
            return ShapeGeometry(ShapeKind.LINE,listOf(points.first(),points.last()))
        arrow(points,size)?.let { return it }
        if(chord>size*.16)return null
        polygon(points,size)?.let { return it }
        return ellipse(points,size,length)
    }
    private fun ellipse(p:List<NativePoint>,size:Double,length:Double):ShapeGeometry? {
        val cx=p.map { it.x.toDouble() }.average();val cy=p.map { it.y.toDouble() }.average()
        val xx=p.sumOf { (it.x-cx).pow(2) };val yy=p.sumOf { (it.y-cy).pow(2) };val xy=p.sumOf { (it.x-cx)*(it.y-cy) }
        val angle=.5*atan2(2*xy,xx-yy);val ux=cos(angle);val uy=sin(angle)
        val local=p.map { (it.x-cx)*ux+(it.y-cy)*uy to -(it.x-cx)*uy+(it.y-cy)*ux }
        val x0=local.minOf { it.first };val x1=local.maxOf { it.first };val y0=local.minOf { it.second };val y1=local.maxOf { it.second }
        var a=(x1-x0)/2;var b=(y1-y0)/2
        if(min(a,b)<size*.09)return null
        val ox=(x0+x1)/2;val oy=(y0+y1)/2
        val radii=local.map { hypot((it.first-ox)/a,(it.second-oy)/b) }
        if(sqrt(radii.sumOf { (it-1).pow(2) }/radii.size)>.055 || radii.maxOf { abs(it-1) }>.13)return null
        val angles=local.map { atan2((it.second-oy)/b,(it.first-ox)/a) }
        val turns=angles.zipWithNext().map { (a,b)->atan2(sin(b-a),cos(b-a)) }
        if(abs(turns.sum()) !in 5.5..6.7 || turns.sumOf { abs(it) }>7.0)return null
        val circumference=PI*(3*(a+b)-sqrt((3*a+b)*(a+3*b)))
        if(length/circumference !in .9..1.12)return null
        val circle=max(a,b)/min(a,b)<1.10
        if(circle) { a=(a+b)/2;b=a }
        val center=NativePoint((cx+ox*ux-oy*uy).toFloat(),(cy+ox*uy+oy*ux).toFloat())
        return ShapeGeometry(if(circle)ShapeKind.CIRCLE else ShapeKind.ELLIPSE,listOf(center,
            NativePoint((center.x+a*ux).toFloat(),(center.y+a*uy).toFloat()),NativePoint((center.x-b*uy).toFloat(),(center.y+b*ux).toFloat())))
    }
    private fun polygon(p:List<NativePoint>,size:Double):ShapeGeometry? {
        // Split a closed contour at two distant vertices; RDP must not collapse the seam.
        val center=NativePoint(p.map { it.x }.average().toFloat(),p.map { it.y }.average().toFloat())
        val start=p.indices.maxBy { distance(p[it],center) }
        val ring=p.drop(start)+p.take(start)+p[start]
        val opposite=ring.indices.maxBy { distance(ring[it],ring.first()) }
        val vertices=(simplify(ring.take(opposite+1),size*.035).dropLast(1)+simplify(ring.drop(opposite),size*.035).dropLast(1)).toMutableList()
        // A near-closed hand contour can leave a tiny seam segment.
        while(vertices.size>3 && distance(vertices.first(),vertices.last())<size*.08)vertices.removeAt(vertices.lastIndex)
        if(vertices.size !in 3..4)return null
        val edges=vertices.indices.map { i -> vertices[(i+1)%vertices.size].let { NativePoint(it.x-vertices[i].x,it.y-vertices[i].y) } }
        if(edges.any { hypot(it.x.toDouble(),it.y.toDouble())<size*.18 })return null
        val crosses=edges.indices.map { i -> val a=edges[i];val b=edges[(i+1)%edges.size];a.x*b.y-a.y*b.x }
        if(!(crosses.all { it>0 } || crosses.all { it<0 }))return null
        if(vertices.size==3) {
            if(abs(crosses.first())<size*size*.12)return null
            return ShapeGeometry(ShapeKind.TRIANGLE,vertices)
        }
        fun dot(a:NativePoint,b:NativePoint)=(a.x*b.x+a.y*b.y)/hypot(a.x.toDouble(),a.y.toDouble())/hypot(b.x.toDouble(),b.y.toDouble())
        if(edges.indices.any { abs(dot(edges[it],edges[(it+1)%4]))>.16 })return null
        val angle=atan2(edges[0].y.toDouble(),edges[0].x.toDouble());val ux=cos(angle);val uy=sin(angle)
        val xs=vertices.map { it.x*ux+it.y*uy };val ys=vertices.map { -it.x*uy+it.y*ux }
        val x0=xs.min();val x1=xs.max();val y0=ys.min();val y1=ys.max()
        return ShapeGeometry(ShapeKind.RECTANGLE,listOf(x0 to y0,x1 to y0,x1 to y1,x0 to y1).map { (x,y)->NativePoint((x*ux-y*uy).toFloat(),(x*uy+y*ux).toFloat()) })
    }
    private fun arrow(p:List<NativePoint>,size:Double):ShapeGeometry? {
        val vertices=simplify(p,size*.035)
        if(vertices.size !in 5..7)return null
        val nodes=mutableListOf<NativePoint>();val route=vertices.map { v ->
            nodes.indexOfFirst { distance(it,v)<size*.09 }.takeIf { it>=0 } ?: nodes.size.also { nodes.add(v) }
        }
        if(nodes.size!=4)return null
        val edges=route.zipWithNext().filter { it.first!=it.second }.map { (a,b)->min(a,b) to max(a,b) }.toSet()
        if(edges.size!=3)return null
        val tip=nodes.indices.singleOrNull { i -> edges.count { it.first==i || it.second==i }==3 } ?: return null
        val others=nodes.indices.filter { it!=tip }.sortedByDescending { distance(nodes[it],nodes[tip]) }
        val tail=nodes[others[0]];val t=nodes[tip];val wings=others.drop(1).map { nodes[it] };val shaft=distance(tail,t)
        if(wings.any { distance(it,t)/shaft !in .12.. .48 })return null
        val dx=(t.x-tail.x)/shaft;val dy=(t.y-tail.y)/shaft
        val along=wings.map { (it.x-t.x)*dx+(it.y-t.y)*dy };val across=wings.map { (it.x-t.x)*(-dy)+(it.y-t.y)*dx }
        if(along.any { it>=-shaft*.06 } || across[0]*across[1]>=0 || across.any { abs(it)<shaft*.08 })return null
        if(distance(wings[0],t)/distance(wings[1],t) !in .65..1.54 || abs(along[0]-along[1])>shaft*.13)return null
        return ShapeGeometry(ShapeKind.ARROW,listOf(tail,t)+wings)
    }
    private fun simplify(p:List<NativePoint>,epsilon:Double):List<NativePoint> {
        if(p.size<3)return p
        val split=(1 until p.lastIndex).maxBy { segmentDistance(p[it],p.first(),p.last()) }
        if(segmentDistance(p[split],p.first(),p.last())<=epsilon)return listOf(p.first(),p.last())
        return simplify(p.take(split+1),epsilon).dropLast(1)+simplify(p.drop(split),epsilon)
    }
    private fun resample(p:List<NativePoint>,count:Int):List<NativePoint>? {
        val lengths=DoubleArray(p.size)
        for(i in 1..p.lastIndex)lengths[i]=lengths[i-1]+distance(p[i-1],p[i])
        if(lengths.last()<=0)return null
        var segment=1
        return List(count) { i ->
            val target=lengths.last()*i/(count-1)
            while(segment<p.lastIndex && lengths[segment]<target)segment++
            val a=p[segment-1];val b=p[segment];val d=lengths[segment]-lengths[segment-1]
            val t=if(d==0.0)0.0 else (target-lengths[segment-1])/d
            NativePoint((a.x+(b.x-a.x)*t).toFloat(),(a.y+(b.y-a.y)*t).toFloat())
        }
    }
    private fun distance(a:NativePoint,b:NativePoint)=hypot((a.x-b.x).toDouble(),(a.y-b.y).toDouble())
    private fun segmentDistance(p:NativePoint,a:NativePoint,b:NativePoint):Double {
        val dx=(b.x-a.x).toDouble();val dy=(b.y-a.y).toDouble();val n=dx*dx+dy*dy
        val t=if(n==0.0)0.0 else (((p.x-a.x)*dx+(p.y-a.y)*dy)/n).coerceIn(0.0,1.0)
        return hypot(p.x-a.x-t*dx,p.y-a.y-t*dy)
    }
}
