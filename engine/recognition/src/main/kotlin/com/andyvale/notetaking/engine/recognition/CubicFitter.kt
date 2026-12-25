package com.andyvale.notetaking.engine.recognition

import com.andyvale.notetaking.core.document.*
import kotlin.math.*

/** Chord-parameterized least squares cubics with error-driven splitting (Schneider-style).
 * Fresh implementation; bounded to 32 pieces. End tangents follow the sampled shaft.
 */
internal object CubicFitter {
    fun fit(input:List<NativePoint>,error:Double):List<CubicBezier>? {
        val p=resample(input,65);if(p.size<2)return null
        val result=ArrayList<CubicBezier>()
        fun tangent(a:NativePoint,b:NativePoint):Pair<Double,Double> {
            val d=distance(a,b).coerceAtLeast(.00001);return (b.x-a.x)/d to (b.y-a.y)/d
        }
        fun fitPart(start:Int,end:Int,left:Pair<Double,Double>,right:Pair<Double,Double>,depth:Int):Boolean {
            val first=p[start];val last=p[end];val lengths=DoubleArray(end-start+1)
            for(i in 1 until lengths.size)lengths[i]=lengths[i-1]+distance(p[start+i-1],p[start+i])
            val length=lengths.last().coerceAtLeast(.00001)
            var aa=0.0;var ab=0.0;var bb=0.0;var ar=0.0;var br=0.0
            for(i in lengths.indices) {
                val t=lengths[i]/length;val u=1-t;val b0=u*u*u;val b1=3*u*u*t;val b2=3*u*t*t;val b3=t*t*t
                val ax=left.first*b1;val ay=left.second*b1;val bx=right.first*b2;val by=right.second*b2
                val x=p[start+i].x-first.x*(b0+b1)-last.x*(b2+b3);val y=p[start+i].y-first.y*(b0+b1)-last.y*(b2+b3)
                aa+=ax*ax+ay*ay;ab+=ax*bx+ay*by;bb+=bx*bx+by*by;ar+=ax*x+ay*y;br+=bx*x+by*y
            }
            val det=aa*bb-ab*ab
            var alpha=if(abs(det)<1e-10)length/3 else (ar*bb-br*ab)/det
            var beta=if(abs(det)<1e-10)length/3 else (aa*br-ab*ar)/det
            if(alpha<length*.01 || beta<length*.01 || alpha>length*2 || beta>length*2) { alpha=length/3;beta=alpha }
            val c=CubicBezier(first,NativePoint((first.x+left.first*alpha).toFloat(),(first.y+left.second*alpha).toFloat()),
                NativePoint((last.x+right.first*beta).toFloat(),(last.y+right.second*beta).toFloat()),last)
            var worst=0.0;var split=(start+end)/2
            for(i in 1 until lengths.lastIndex) {
                val t=lengths[i]/length;val u=1-t
                val x=first.x*u*u*u+c.control1.x*3*u*u*t+c.control2.x*3*u*t*t+last.x*t*t*t
                val y=first.y*u*u*u+c.control1.y*3*u*u*t+c.control2.y*3*u*t*t+last.y*t*t*t
                val d=hypot(p[start+i].x-x,p[start+i].y-y)
                if(d>worst) { worst=d;split=start+i }
            }
            if(worst<=error || end-start<=2) { if(result.size>=32)return false;result.add(c);return true }
            // The worst residual can sit near an endpoint. Five uneven splits
            // can exhaust a branch with only a few of the 32 pieces used.
            if(depth>=10)return false
            val middle=tangent(p[split-1],p[split+1])
            return fitPart(start,split,left,-middle.first to -middle.second,depth+1) && fitPart(split,end,middle,right,depth+1)
        }
        return if(fitPart(0,p.lastIndex,tangent(p[0],p[2]),tangent(p.last(),p[p.lastIndex-2]),0))result else null
    }
}
