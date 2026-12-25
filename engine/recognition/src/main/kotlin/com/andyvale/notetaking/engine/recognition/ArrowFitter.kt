package com.andyvale.notetaking.engine.recognition

import com.andyvale.notetaking.core.document.*
import kotlin.math.*

internal object ArrowFitter {
    fun fit(raw:List<NativePoint>,size:Double):ShapeGeometry? {
        // Preserve local head detail: epsilon is capped in physical points, not shaft-relative.
        val p=simplify(raw,max(.15,min(.6,size*.003)))
        if(p.size>100)return null
        fun terminal(points:List<NativePoint>,requireBoth:Boolean):ShapeGeometry? =
            listOfNotNull(terminalHead(points,size,requireBoth),terminalHead(points.reversed(),size,requireBoth))
                .maxByOrNull { distance(it.anchors[0],it.anchors[1]) }
        terminal(p,false)?.let { return it }
        // A fast turn can leave several tiny segments at the tip. Only retry
        // with a coarser contour when two distinct wings support the reversal.
        val coarse=simplify(p,min(2.5,size*.012))
        if(coarse.size<p.size)terminal(coarse,true)?.let { return it }
        return retracedShaft(p,size) ?: junction(p,size)
            ?: overshotHead(coarse,size) ?: overshotHead(coarse.reversed(),size)
            ?: curvedHead(coarse,raw,size) ?: curvedHead(coarse.reversed(),raw.asReversed(),size)
    }

    /** A deep bend shortens the endpoint chord. Judge the head against the
     * travelled shaft and its local tangent. Require two wings and a return,
     * so that a smooth hook or a single trailing kink cannot trigger this fit.
     */
    private fun curvedHead(p:List<NativePoint>,raw:List<NativePoint>,size:Double):ShapeGeometry? {
        for(i in p.lastIndex-3 downTo 3) {
            val tip=p[i]
            val axis=unit(p[i-1],tip)
            if(dot(axis,unit(tip,p[i+1]))>.5)continue
            val shaft=p.take(i+1)
            val length=pathLength(shaft)
            if(length<size*.65 || length>size*2.6)continue
            val turns=shaft.zipWithNext(::unit).zipWithNext { a,b -> acos(dot(a,b).coerceIn(-1.0,1.0)) }
            val turning=turns.sum()
            if(turns.any { it>PI/2 } || turning !in .6..5*PI)continue
            val head=p.drop(i)
            val radius=head.maxOf { distance(tip,it) }
            if(radius !in max(2.0,size*.035)..min(size*.45,length*.42))continue
            if(pathLength(head)/radius !in 1.8..4.5)continue
            val first=(1..head.lastIndex-2).maxBy { distance(tip,head[it]) }
            val a=head[first]
            // On a retraced second wing its end may be farther from the
            // first wing than the tip is. Look for the return near the tip.
            val back=(first+1 until head.lastIndex)
                .filter { distance(head[it],tip)<=radius*.85 }
                .maxByOrNull { distance(a,head[it]) } ?: continue
            val apex=head[back]
            if(distance(a,tip)<radius*.5)continue
            val last=(back+1..head.lastIndex).maxBy { distance(apex,head[it]) }
            val b=head[last]
            if(pathLength(head.subList(last,head.size))>radius*.3)continue
            val left=unit(apex,a)
            val right=unit(apex,b)
            if(dot(left,right) !in -.6.. .94 || dot(axis,left)>-.12 || dot(axis,right)>-.12)continue
            fun side(v:Pair<Double,Double>)=axis.first*v.second-axis.second*v.first
            if(side(left)*side(right)>=0 || dot(unit(tip,a),left)<.5)continue
            // On a winding shaft, insist on a distinct, compact V and a
            // close retrace to avoid interpreting a final wiggle as a head.
            if(turning>5.5 && (radius>size*.25 || dot(unit(tip,a),left)<.9 ||
                    dot(left,right)>.75 || distance(shaft.first(),tip)<size*.5))continue
            // Allow one rounded corner or a short retrace on pen lift.
            val legs=listOf(0 to first,first to back,back to last)
            if(legs.any { (start,end)->distance(head[start],head[end])<radius*.42 })continue
            val ratios=legs.map { (start,end)->
                pathLength(head.subList(start,end+1))/distance(head[start],head[end])
            }
            if(ratios.any { it>1.5 } || ratios.count { it>1.22 }>1)continue
            // Simplification retains sample objects. Use the original arc for
            // fitting, before coarse corners can introduce artificial kinks.
            val end=raw.indexOfFirst { it===tip }
            if(end<=0)continue
            val arc=raw.subList(0,end+1)
            // Coarse sampling can turn a smooth wave into sharp corners.
            // Check suspicious bends again at a finer scale.
            if(turns.any { it>PI*.4 }) {
                val fine=simplify(arc,max(.15,min(.6,size*.003)))
                if(fine.zipWithNext(::unit).zipWithNext().any { (a,b)->dot(a,b)<cos(PI*.4) })continue
            }
            create(arc,(distance(apex,a)+distance(apex,b))/2,size)?.let { return it }
        }
        return null
    }

    /** A fast return from the first wing can pass the shaft end before starting
     * the second wing. Accept only a straight shaft followed by three clear legs.
     * Project that return onto the shaft so both wings share its exact endpoint.
     */
    private fun overshotHead(p:List<NativePoint>,size:Double):ShapeGeometry? {
        val tail=p.first()
        for(i in 1..p.lastIndex-3) {
            val end=p[i]
            val span=distance(tail,end)
            if(span<size*.72)continue
            val shaft=p.subList(0,i+1)
            if(pathLength(shaft)>span*1.08 || shaft.any { segmentDistance(it,tail,end)>span*.06 })continue
            val axis=unit(tail,end)
            fun along(q:NativePoint)=(q.x-end.x)*axis.first+(q.y-end.y)*axis.second
            fun across(q:NativePoint)=(q.y-end.y)*axis.first-(q.x-end.x)*axis.second
            val turn=(i+2 until p.lastIndex).maxBy { along(p[it]) }
            val extra=along(p[turn])
            if(extra !in span*.01..span*.22)continue
            val first=(i+1 until turn).minBy { along(p[it]) }
            val a=p[first]
            val b=p.last()
            if(along(a)>=0 || across(a)*across(b)>=0)continue
            val tip=NativePoint((end.x+extra*axis.first).toFloat(),(end.y+extra*axis.second).toFloat())
            val wings=listOf(a,b)
            val radius=wings.map { distance(it,tip) }.average()
            if(radius<max(2.0,span*.04) || radius>span*.45 || abs(across(p[turn]))>radius*.30)continue
            if(extra>radius*.75 || -along(a)<radius*.25)continue
            if(wings.any { abs(across(it))<radius*.18 || extra-along(it)<radius*.28 })continue
            fun direct(from:Int,to:Int):Boolean {
                val leg=p.subList(from,to+1)
                return pathLength(leg)<=distance(p[from],p[to])*1.15 &&
                    leg.all { segmentDistance(it,p[from],p[to])<=radius*.18 }
            }
            if(direct(i,first) && direct(first,turn) && direct(turn,p.lastIndex))
                return create(listOf(tail,tip),radius,size)
        }
        return null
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
    private fun terminalHead(p:List<NativePoint>,size:Double,requireBoth:Boolean=false):ShapeGeometry? {
        var best:ShapeGeometry?=null;var bestLength=0.0
        for(tipIndex in 1 until p.lastIndex) {
            val shaft=p.take(tipIndex+1);val head=p.drop(tipIndex)
            val shaftLength=pathLength(shaft);val span=distance(shaft.first(),shaft.last())
            if(span<size*.45 || shaftLength/span>2.1)continue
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
            val travel=pathLength(head)
            if(radius<max(2.0,span*.025) || radius>span*.55 || travel>radius*6.0)continue
            val along=headPoints.map { (it.x-tip.x)*tangent.first+(it.y-tip.y)*tangent.second }
            val across=headPoints.map { -(it.x-tip.x)*tangent.second+(it.y-tip.y)*tangent.first }
            if(along.max()>radius*.20 || along.min()>-radius*.35)continue
            val significant=headPoints.indices.filter { distance(headPoints[it],tip)>radius*.5 }
            if(significant.isEmpty() || significant.any { along[it]>-radius*.20 })continue
            val positive=across.max();val negative=across.min()
            val twoWings=positive>radius*.18 && negative< -radius*.18
            if(twoWings) {
                val a=across.indexOf(positive)
                val b=across.indexOf(negative)
                if((min(a,b)+1 until max(a,b)).none { distance(headPoints[it],tip)<radius*.6 })continue
            }
            val longHead=travel>radius*4 || travel>shaftLength*1.5
            if(requireBoth || longHead) {
                if(!twoWings)continue
                // Extra travel is allowed only along the wings. A zigzag or a
                // closed triangle cuts across them instead of returning to the tip.
                val left=headPoints[across.indexOf(positive)]
                val right=headPoints[across.indexOf(negative)]
                fun nearWing(point:NativePoint)=min(segmentDistance(point,tip,left),segmentDistance(point,tip,right))<=radius*.22
                if(headPoints.any { !nearWing(it) } || head.zipWithNext().any { (a,b)-> !nearWing(mix(a,b,.5)) })continue
            }
            if(!twoWings) {
                // One backward flick is accepted, but a retraced line or a curling tail is not.
                if(head.size>4 || travel>radius*1.35 || max(abs(positive),abs(negative))<radius*.20)continue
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
        // Judge the bow against the shaft itself, independent of head size.
        val straight=shaft.maxOf { segmentDistance(it,tail,tip) }<=max(.5,distance(tail,tip)*.06)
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
