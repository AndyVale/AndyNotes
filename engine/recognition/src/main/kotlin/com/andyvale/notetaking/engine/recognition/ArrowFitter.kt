package com.andyvale.notetaking.engine.recognition

import com.andyvale.notetaking.core.document.*
import kotlin.math.*

internal object ArrowFitter {
    fun fit(raw:List<NativePoint>,size:Double):ShapeGeometry? {
        // Preserve local head detail: epsilon is capped in physical points, not shaft-relative.
        val p=simplify(raw,max(.15,min(.6,size*.003)))
        if(p.size>100)return null
        val candidates=listOfNotNull(terminalHead(p,size),terminalHead(p.reversed(),size))
        return candidates.maxByOrNull { distance(it.anchors[0],it.anchors[1]) } ?: retracedShaft(p,size) ?: junction(p,size)
    }
    private fun retracedShaft(p:List<NativePoint>,size:Double):ShapeGeometry? {
        // Head-first drawing can visit a curved shaft twice. Require spatial agreement of both
        // traversals before extracting a shaft; separate contacts are never combined.
        for(i in 1..min(3,p.lastIndex-3))for(j in max(i+2,p.lastIndex-3) until p.lastIndex) {
            if(distance(p[i],p[j])>max(1.0,size*.025))continue
            val tail=(i+1 until j).maxByOrNull { distance(p[it],p[i]) } ?: continue
            if(distance(p[tail],p[i])<size*.6 || tail==j-1 || tail==i+1)continue
            val first=p.subList(i,tail+1);val second=p.subList(tail,j+1)
            fun agrees(a:List<NativePoint>,b:List<NativePoint>)=a.all { point->b.zipWithNext().minOf { (x,y)->segmentDistance(point,x,y) }<size*.025 }
            if(!agrees(first,second) || !agrees(second,first))continue
            val ordered=second+p.take(i).reversed()+p[i]+p.drop(j+1)
            terminalHead(ordered,size)?.let { return it }
        }
        return null
    }
    private fun terminalHead(p:List<NativePoint>,size:Double):ShapeGeometry? {
        var best:ShapeGeometry?=null;var bestLength=0.0
        for(tipIndex in 1 until p.lastIndex) {
            val shaft=p.take(tipIndex+1);val head=p.drop(tipIndex)
            val shaftLength=pathLength(shaft);val span=distance(shaft.first(),shaft.last())
            if(span<size*.45 || shaftLength/span>2.1 || shaftLength<pathLength(p)*.40)continue
            // A sharp terminal reversal is evidence of an intentional head, unlike a smooth hook.
            val incoming=unit(p[tipIndex-1],p[tipIndex]);val outgoing=unit(p[tipIndex],p[tipIndex+1])
            if(dot(incoming,outgoing)>-.30)continue
            val shaftTurns=shaft.zipWithNext().map { (a,b)->unit(a,b) }.zipWithNext().map { (a,b)->acos(dot(a,b).coerceIn(-1.0,1.0)) }
            if(shaftTurns.any { it>PI*.40 } || shaftTurns.sum()>PI*1.25)continue
            val tip=shaft.last()
            val tangentStart=resample(shaft,17).takeLast(3).first()
            val tangent=unit(tangentStart,tip)
            val headPoints=head.drop(1)
            val radius=headPoints.maxOf { distance(it,tip) }
            if(radius<max(2.0,span*.025) || radius>span*.55 || pathLength(head)>radius*4.0)continue
            val along=headPoints.map { (it.x-tip.x)*tangent.first+(it.y-tip.y)*tangent.second }
            val across=headPoints.map { -(it.x-tip.x)*tangent.second+(it.y-tip.y)*tangent.first }
            if(along.max()>radius*.20 || along.min()>-radius*.35)continue
            val significant=headPoints.indices.filter { distance(headPoints[it],tip)>radius*.5 }
            if(significant.isEmpty() || significant.any { along[it]>-radius*.20 })continue
            val positive=across.max();val negative=across.min()
            val twoWings=positive>radius*.18 && negative< -radius*.18
            if(!twoWings) {
                // One backward flick is accepted, but a retraced line or a curling tail is not.
                if(head.size>4 || pathLength(head)>radius*1.35 || max(abs(positive),abs(negative))<radius*.20)continue
                if(dot(incoming,outgoing)<-.985)continue
            }
            val result=create(shaft,radius,size) ?: continue
            if(shaftLength>bestLength) { bestLength=shaftLength;best=result }
        }
        return best
    }
    /** Retain equivalent traversals where neither endpoint is the tail, e.g. wing→tip→tail→tip→wing. */
    private fun junction(p:List<NativePoint>,size:Double):ShapeGeometry? {
        if(p.size !in 5..9)return null
        val nodes=ArrayList<NativePoint>()
        val route=p.map { point -> nodes.indexOfFirst { distance(it,point)<max(1.0,size*.025) }.takeIf { it>=0 }
            ?: nodes.size.also { nodes.add(point) } }
        if(nodes.size!=4)return null
        val edges=route.zipWithNext().filter { it.first!=it.second }.map { (a,b)->min(a,b) to max(a,b) }.toSet()
        if(edges.size!=3)return null
        val tipIndex=nodes.indices.singleOrNull { i->edges.count { it.first==i || it.second==i }==3 } ?: return null
        val tip=nodes[tipIndex];val others=nodes.filterIndexed { i,_->i!=tipIndex }.sortedByDescending { distance(it,tip) }
        val tail=others[0];val span=distance(tail,tip);val axis=unit(tail,tip);val wings=others.drop(1)
        val across=wings.map { -(it.x-tip.x)*axis.second+(it.y-tip.y)*axis.first }
        if(across[0]*across[1]>=0 || wings.any { dot(unit(tip,it),axis)>-.25 || distance(it,tip)/span !in .025.. .55 })return null
        return create(listOf(tail,tip),wings.map { distance(it,tip) }.average(),size)
    }
    private fun create(shaft:List<NativePoint>,headLength:Double,size:Double):ShapeGeometry? {
        val tail=shaft.first();val tip=shaft.last()
        val straight=shaft.maxOf { segmentDistance(it,tail,tip) }<max(.5,size*.012)
        val cubics=if(straight)emptyList() else CubicFitter.fit(shaft,max(.35,size*.003)) ?: return null
        val tangent=if(cubics.isEmpty())unit(tail,tip) else unit(cubics.last().control2,tip)
        val length=headLength.coerceAtLeast(2.0)
        fun wing(sign:Int)=NativePoint((tip.x-length*cos(PI/6)*tangent.first+sign*length*sin(PI/6)*(-tangent.second)).toFloat(),
            (tip.y-length*cos(PI/6)*tangent.second+sign*length*sin(PI/6)*tangent.first).toFloat())
        return ShapeGeometry(ShapeKind.ARROW,listOf(tail,tip,wing(1),wing(-1)),cubics)
    }
    private fun unit(a:NativePoint,b:NativePoint):Pair<Double,Double> {
        val d=distance(a,b).coerceAtLeast(.00001);return (b.x-a.x)/d to (b.y-a.y)/d
    }
    private fun dot(a:Pair<Double,Double>,b:Pair<Double,Double>)=a.first*b.first+a.second*b.second
}
