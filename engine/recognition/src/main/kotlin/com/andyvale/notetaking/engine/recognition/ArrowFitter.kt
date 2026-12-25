package com.andyvale.notetaking.engine.recognition

import com.andyvale.notetaking.core.document.*
import kotlin.math.*

internal object ArrowFitter {
    fun fit(raw:List<NativePoint>,size:Double):ShapeGeometry? {
        val detail=simplify(raw,max(.15,min(.6,size*.003)))
        if(detail.size>100)return null
        // Search both drawing directions. Simplification proposes junctions;
        // the fit is judged against the travelled path, not the corner count.
        val contour=simplify(detail,min(2.5,size*.012))
        return terminal(contour,raw,size) ?: retracedShaft(detail,size)
            ?: flick(detail,size)
    }

    private data class Head(val error:Double,val radius:Double,val advance:Double,val closed:Boolean)
    private data class Candidate(val shaft:List<NativePoint>,val head:Head)

    private fun terminal(contour:List<NativePoint>,raw:List<NativePoint>,size:Double):ShapeGeometry? {
        val candidates=ArrayList<Candidate>()
        fun search(p:List<NativePoint>,samples:List<NativePoint>) {
            for(i in 1..p.lastIndex-3) {
                val tip=p[i]
                val axis=unit(p[i-1],tip)
                if(dot(axis,unit(tip,p[i+1]))>.5)continue
                val shaft=p.subList(0,i+1)
                val length=pathLength(shaft)
                if(length !in size*.55..size*3.5)continue
                // RDP retains the actual sample references, including repeated visits to the tip.
                val end=samples.indexOfFirst { it===tip }
                if(end<=0)continue
                val arc=samples.subList(0,end+1)
                val straight=isStraight(arc)
                val direction=if(straight)unit(arc.first(),tip) else axis
                val head=fitHead(p.subList(i,p.size),direction,length,size) ?: continue
                // A short reversal immediately before the proposed tip is
                // usually part of the head, not a new shaft direction.
                if(i>1 && distance(p[i-1],tip)<head.radius && dot(unit(p[i-2],p[i-1]),axis)<-.5)continue
                val projected=if(straight && head.advance>length*.01) {
                    val point=NativePoint((tip.x+direction.first*head.advance).toFloat(),
                        (tip.y+direction.second*head.advance).toFloat())
                    listOf(arc.first(),point)
                } else arc
                candidates.add(Candidate(projected,head))
            }
        }
        search(contour,raw)
        search(contour.asReversed(),raw.asReversed())
        for((shaft,head) in candidates.sortedBy { it.head.error }) {
            create(shaft,head.radius,size)?.let { return it.copy(closedArrowHead=head.closed) }
        }
        return null
    }

    /** Fit the same two rays to every shaft. Measure point-to-edge error in both
     * directions: a scribble must follow the model and both wings must be present.
     * Sample by distance so speed, pauses, stroke order and repeated visits to a
     * wing do not change the weight of an individual pen sample.
     */
    private fun fitHead(path:List<NativePoint>,axis:Pair<Double,Double>,length:Double,size:Double):Head? {
        val tip=path.first()
        fun along(q:NativePoint)=(q.x-tip.x)*axis.first+(q.y-tip.y)*axis.second
        fun across(q:NativePoint)=(q.y-tip.y)*axis.first-(q.x-tip.x)*axis.second
        val radius=path.maxOf { distance(tip,it) }
        if(radius !in max(2.0,size*.025)..min(size*.48,length*.55))return null
        if(pathLength(path)/radius !in 1.65..12.0)return null
        val apex=path.maxBy(::along)
        val advance=along(apex)
        if(advance>radius*.85 || abs(across(apex))>radius*.38)return null
        val a=path.maxBy(::across)
        val b=path.minBy(::across)
        if(across(a)<radius*.16 || across(b)>-radius*.16)return null
        if(max(along(a),along(b))>advance-radius*.14)return null
        val span=(distance(apex,a)+distance(apex,b))/2
        if(min(distance(apex,a),distance(apex,b))<span*.5)return null
        val opening=dot(unit(apex,a),unit(apex,b))
        if(opening !in -.65.. .94)return null

        val segments=path.zipWithNext()
        fun gap(p:NativePoint)=segments.minOf { (x,y)->segmentDistance(p,x,y) }/span
        fun coverage(x:NativePoint,y:NativePoint)=(1..5).map { gap(mix(x,y,it/6.0)) }
        val wings=coverage(apex,a)+coverage(apex,b)
        if(wings.max()>.32)return null
        val base=coverage(a,b)
        val closed=base.max()<.16 && base.average()<.10
        val residuals=resample(path,33).map { q ->
            val flank=min(segmentDistance(q,apex,a),segmentDistance(q,apex,b))
            (if(closed)min(flank,segmentDistance(q,a,b)) else flank)/span
        }
        val support=if(closed)wings+base else wings
        val error=sqrt((residuals.map { it*it }.average()+support.map { it*it }.average())/2)
        if(error>.16 || residuals.max()>.4)return null
        return Head(error,span,advance,closed)
    }

    /** A single backward flick has less evidence and needs a smooth shaft. */
    private fun flick(detail:List<NativePoint>,size:Double):ShapeGeometry? {
        for(p in listOf(detail,detail.asReversed()))for(i in max(1,p.lastIndex-3) until p.lastIndex) {
            val tip=p[i]
            val shaft=p.subList(0,i+1)
            val span=distance(p.first(),tip)
            if(span<size*.45 || pathLength(shaft)>span*2.1)continue
            val turn=dot(unit(p[i-1],tip),unit(tip,p[i+1]))
            if(turn !in -.985..-.30)continue
            val turns=shaft.zipWithNext(::unit).zipWithNext { a,b->acos(dot(a,b).coerceIn(-1.0,1.0)) }
            if(turns.any { it>PI*.4 } || turns.sum()>PI*1.25)continue
            val head=p.subList(i,p.size)
            val radius=distance(tip,p.last())
            if(radius !in max(2.0,span*.025)..span*.55 || pathLength(head)>radius*1.35)continue
            val axis=unit(resample(shaft,17)[14],tip)
            if(dot(axis,unit(tip,p.last())) !in -.979..-.35)continue
            create(shaft,radius,size)?.let { return it }
        }
        return null
    }

    private fun isStraight(shaft:List<NativePoint>):Boolean {
        val start=shaft.first();val end=shaft.last()
        return shaft.maxOf { segmentDistance(it,start,end) }<=max(.5,distance(start,end)*.06)
    }
    private fun retracedShaft(p:List<NativePoint>,size:Double):ShapeGeometry? {
        // Head-first drawing can visit a curved shaft twice. Require spatial agreement of both
        // traversals before extracting a shaft; separate contacts are never combined.
        for(i in 1..min(3,p.lastIndex-3))for(j in max(i+2,p.lastIndex-3) until p.lastIndex) {
            if(distance(p[i],p[j])>max(1.0,size*.025))continue
            val tail=(i+1 until j).maxByOrNull { distance(p[it],p[i]) } ?: continue
            if(distance(p[tail],p[i])<size*.6)continue
            val first=p.subList(i,tail+1);val second=p.subList(tail,j+1)
            fun agrees(a:List<NativePoint>,b:List<NativePoint>)=a.all { point->b.zipWithNext().minOf { (x,y)->segmentDistance(point,x,y) }<size*.025 }
            if(!agrees(first,second) || !agrees(second,first))continue
            val ordered=second+p.take(i).reversed()+p[i]+p.drop(j+1)
            terminal(ordered,ordered,size)?.let { return it }
        }
        return null
    }
    private fun create(shaft:List<NativePoint>,headLength:Double,size:Double):ShapeGeometry? {
        val tail=shaft.first();val tip=shaft.last()
        // Judge the bow against the shaft itself, independent of head size.
        val straight=isStraight(shaft)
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
