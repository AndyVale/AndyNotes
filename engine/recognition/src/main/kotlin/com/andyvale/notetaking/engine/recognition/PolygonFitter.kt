package com.andyvale.notetaking.engine.recognition

import com.andyvale.notetaking.core.document.*
import kotlin.math.*

/** Circular straw minima propose corners; constrained fits are judged against the entire contour.
 * Inspired by IStraw (Xiong/LaViola 2009), not a port or a claim of its published accuracy.
 */
internal object PolygonFitter {
    fun fits(input:List<NativePoint>,size:Double):List<ShapeFit> {
        val p=resample(input+input.first(),129).dropLast(1)
        val area=abs(p.indices.sumOf { i -> val a=p[i];val b=p[(i+1)%p.size];a.x.toDouble()*b.y-b.x.toDouble()*a.y })/2
        if(area<size*size*.012)return emptyList()
        val candidates=corners(p)
        val result=ArrayList<ShapeFit>()
        rectangle(p,size)?.let(result::add)
        var triangle:ShapeFit?=null
        for(a in candidates.indices)for(b in a+1 until candidates.size)for(c in b+1 until candidates.size) {
            val vertices=listOf(p[candidates[a]],p[candidates[b]],p[candidates[c]])
            val fitted=refitTriangle(p,vertices) ?: continue
            val error=contourError(p,fitted,size) ?: continue
            if(triangle==null || error<triangle.error)triangle=ShapeFit(ShapeGeometry(ShapeKind.TRIANGLE,fitted),error)
        }
        triangle?.let(result::add)
        return result
    }
    private fun corners(p:List<NativePoint>):List<Int> {
        val n=p.size;val window=5
        val deficit=p.indices.map { i ->
            val a=p[(i-window+n)%n];val b=p[(i+window)%n]
            1-distance(a,b)/(distance(a,p[i])+distance(p[i],b)).coerceAtLeast(.0001)
        }
        val chosen=ArrayList<Int>()
        for(i in p.indices.sortedByDescending { deficit[it] }) {
            if(chosen.all { j->min(abs(i-j),n-abs(i-j))>=7 })chosen+=i
            if(chosen.size==12)break
        }
        return chosen.sorted()
    }
    private fun rectangle(p:List<NativePoint>,size:Double):ShapeFit? {
        fun fit(angle:Double):ShapeFit? {
            val ux=cos(angle);val uy=sin(angle)
            val xs=p.map { it.x*ux+it.y*uy }.sorted();val ys=p.map { -it.x*uy+it.y*ux }.sorted()
            // Percentiles prevent a small finishing overshoot from setting the entire bounding box.
            val x0=xs[1];val x1=xs[xs.lastIndex-1];val y0=ys[1];val y1=ys[ys.lastIndex-1]
            val vertices=listOf(x0 to y0,x1 to y0,x1 to y1,x0 to y1).map { (x,y)->NativePoint((x*ux-y*uy).toFloat(),(x*uy+y*ux).toFloat()) }
            val error=contourError(p,vertices,size) ?: return null
            return ShapeFit(ShapeGeometry(ShapeKind.RECTANGLE,vertices),error)
        }
        var best:ShapeFit?=null;var angle=0.0
        for(degrees in 0 until 90) {
            val candidate=fit(degrees*PI/180) ?: continue
            if(best==null || candidate.error<best.error) { best=candidate;angle=degrees*PI/180 }
        }
        if(best!=null)for(step in -5..5) {
            val candidate=fit(angle+step*PI/1800) ?: continue
            if(candidate.error<(best?.error ?: Double.POSITIVE_INFINITY))best=candidate
        }
        return best
    }
    private data class Line(val center:NativePoint,val dx:Double,val dy:Double)
    private fun refitTriangle(p:List<NativePoint>,vertices:List<NativePoint>):List<NativePoint>? {
        val groups=List(3) { ArrayList<NativePoint>() }
        p.forEach { point -> groups[vertices.indices.minBy { segmentDistance(point,vertices[it],vertices[(it+1)%3]) }].add(point) }
        val lines=groups.map { group ->
            if(group.size<4)return null
            val x=group.map { it.x.toDouble() }.average();val y=group.map { it.y.toDouble() }.average()
            val xx=group.sumOf { (it.x-x).pow(2) };val yy=group.sumOf { (it.y-y).pow(2) };val xy=group.sumOf { (it.x-x)*(it.y-y) }
            val angle=.5*atan2(2*xy,xx-yy)
            Line(NativePoint(x.toFloat(),y.toFloat()),cos(angle),sin(angle))
        }
        return lines.indices.map { i ->
            val a=lines[(i+2)%3];val b=lines[i];val det=a.dx*b.dy-a.dy*b.dx
            if(abs(det)<.08)return null
            val t=((b.center.x-a.center.x)*b.dy-(b.center.y-a.center.y)*b.dx)/det
            val point=NativePoint((a.center.x+t*a.dx).toFloat(),(a.center.y+t*a.dy).toFloat())
            if(!point.x.isFinite() || !point.y.isFinite())return null
            point
        }
    }
}
