package com.andyvale.notetaking.engine.recognition

import com.andyvale.notetaking.core.document.*
import kotlin.math.*

internal fun distance(a:NativePoint,b:NativePoint)=hypot((a.x-b.x).toDouble(),(a.y-b.y).toDouble())
internal fun mix(a:NativePoint,b:NativePoint,t:Double)=when {
    t<=0.0->a
    t>=1.0->b
    else->NativePoint((a.x+(b.x-a.x)*t).toFloat(),(a.y+(b.y-a.y)*t).toFloat())
}
internal fun segmentDistance(p:NativePoint,a:NativePoint,b:NativePoint):Double {
    val dx=(b.x-a.x).toDouble();val dy=(b.y-a.y).toDouble();val length=dx*dx+dy*dy
    val t=if(length==0.0)0.0 else (((p.x-a.x)*dx+(p.y-a.y)*dy)/length).coerceIn(0.0,1.0)
    return hypot(p.x-a.x-t*dx,p.y-a.y-t*dy)
}
internal fun pathLength(p:List<NativePoint>)=p.zipWithNext().sumOf { (a,b)->distance(a,b) }
internal fun resample(p:List<NativePoint>,count:Int):List<NativePoint> {
    val lengths=DoubleArray(p.size)
    for(i in 1..p.lastIndex)lengths[i]=lengths[i-1]+distance(p[i-1],p[i])
    if(lengths.last()==0.0)return emptyList()
    var segment=1
    return List(count) { i ->
        val target=lengths.last()*i/(count-1)
        while(segment<p.lastIndex && lengths[segment]<target)segment++
        val d=lengths[segment]-lengths[segment-1]
        mix(p[segment-1],p[segment],if(d==0.0)0.0 else (target-lengths[segment-1])/d)
    }
}
/** Iterative RDP is a proposal helper only; it never decides a polygon's corner count. */
internal fun simplify(p:List<NativePoint>,epsilon:Double):List<NativePoint> {
    if(p.size<3)return p
    val keep=BooleanArray(p.size);keep[0]=true;keep[p.lastIndex]=true
    val stack=ArrayDeque<Pair<Int,Int>>();stack.add(0 to p.lastIndex)
    while(stack.isNotEmpty()) {
        val (a,b)=stack.removeLast();var far=-1;var error=epsilon
        for(i in a+1 until b) { val d=segmentDistance(p[i],p[a],p[b]);if(d>error) { error=d;far=i } }
        if(far>=0) { keep[far]=true;stack.add(a to far);stack.add(far to b) }
    }
    return p.filterIndexed { i,_->keep[i] }
}
internal data class ShapeFit(val geometry:ShapeGeometry,val error:Double)
internal fun contourError(p:List<NativePoint>,vertices:List<NativePoint>,size:Double):Double? {
    val edges=vertices.indices.map { vertices[it] to vertices[(it+1)%vertices.size] }
    val errors=p.map { point->edges.minOf { (a,b)->segmentDistance(point,a,b) } }.sorted()
    val rms=sqrt(errors.sumOf { it*it }/errors.size)/size
    if(rms>.035 || errors[(errors.lastIndex*.95).toInt()]>size*.075 || errors.last()>size*.15)return null
    // Each fitted edge needs actual support across its length, not just nearby corners.
    if(edges.any { (a,b)->
        val length=distance(a,b)
        length<size*.045 || (1..5).count { step -> p.minOf { distance(it,mix(a,b,step/6.0)) }<max(size*.04,length*.13) }<4
    })return null
    val perimeter=edges.sumOf { (a,b)->distance(a,b) }
    if(pathLength(p)/perimeter !in .76..1.24)return null
    return rms
}
