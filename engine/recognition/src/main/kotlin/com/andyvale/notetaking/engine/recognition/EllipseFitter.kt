package com.andyvale.notetaking.engine.recognition

import com.andyvale.notetaking.core.document.*
import kotlin.math.*

/** Bounded geometric refinement of an oriented ellipse, with separate coverage/fallback checks. */
internal object EllipseFitter {
    fun fit(p:List<NativePoint>,size:Double):ShapeFit? {
        val ox=p.map { it.x.toDouble() }.average();val oy=p.map { it.y.toDouble() }.average()
        val q=p.map { (it.x-ox)/size to (it.y-oy)/size }
        val xx=q.sumOf { it.first*it.first };val yy=q.sumOf { it.second*it.second };val xy=q.sumOf { it.first*it.second }
        val angle=.5*atan2(2*xy,xx-yy)
        val local=q.map { (x,y)->x*cos(angle)+y*sin(angle) to -x*sin(angle)+y*cos(angle) }
        val a=(local.maxOf { it.first }-local.minOf { it.first })/2
        val b=(local.maxOf { it.second }-local.minOf { it.second })/2
        if(min(a,b)<.035)return null
        var fit=doubleArrayOf(0.0,0.0,ln(a),ln(b),angle)
        fun residual(v:DoubleArray,point:Pair<Double,Double>):Double {
            val x=point.first-v[0];val y=point.second-v[1];val c=cos(v[4]);val s=sin(v[4])
            return hypot((x*c+y*s)/exp(v[2]),(-x*s+y*c)/exp(v[3]))-1
        }
        repeat(12) {
            val matrix=Array(5) { DoubleArray(6) }
            q.forEach { point ->
                val r=residual(fit,point)
                val jac=DoubleArray(5) { j -> val shifted=fit.copyOf();shifted[j]+=.0001;(residual(shifted,point)-r)/.0001 }
                val weight=if(abs(r)<.12)1.0 else .12/abs(r)
                for(i in 0..4) { for(j in 0..4)matrix[i][j]+=jac[i]*jac[j]*weight;matrix[i][5]-=jac[i]*r*weight }
            }
            for(i in 0..4)matrix[i][i]+=.000001
            for(i in 0..4) {
                val pivot=(i..4).maxBy { abs(matrix[it][i]) };val row=matrix[i];matrix[i]=matrix[pivot];matrix[pivot]=row
                val divisor=matrix[i][i];if(abs(divisor)<1e-12)return null
                for(j in i..5)matrix[i][j]/=divisor
                for(k in 0..4)if(k!=i) { val factor=matrix[k][i];for(j in i..5)matrix[k][j]-=factor*matrix[i][j] }
            }
            val next=DoubleArray(5) { fit[it]+matrix[it][5].coerceIn(-.15,.15) }
            if(q.sumOf { residual(next,it).pow(2) }<=q.sumOf { residual(fit,it).pow(2) })fit=next
        }
        var rx=exp(fit[2])*size;var ry=exp(fit[3])*size
        if(min(rx,ry)<size*.04 || max(rx,ry)>size*.8)return null
        val errors=q.map { abs(residual(fit,it)) }
        if(sqrt(errors.sumOf { it*it }/errors.size)>.095 || errors.sorted()[(errors.lastIndex*.95).toInt()]>.19 || errors.max()>.30)return null
        val c=cos(fit[4]);val s=sin(fit[4])
        val angles=q.map { (x,y)->atan2((-(x-fit[0])*s+(y-fit[1])*c)/exp(fit[3]),((x-fit[0])*c+(y-fit[1])*s)/exp(fit[2])) }
        val turns=angles.zipWithNext().map { (a,b)->atan2(sin(b-a),cos(b-a)) }
        if(abs(turns.sum()) !in 5.0..7.0 || turns.sumOf { abs(it) }>8.0)return null
        val circumference=PI*(3*(rx+ry)-sqrt((3*rx+ry)*(rx+3*ry)))
        if(pathLength(p)/circumference !in .78..1.30)return null
        val circle=max(rx,ry)/min(rx,ry)<1.12
        if(circle) { rx=(rx+ry)/2;ry=rx }
        val center=NativePoint((ox+fit[0]*size).toFloat(),(oy+fit[1]*size).toFloat())
        return ShapeFit(ShapeGeometry(if(circle)ShapeKind.CIRCLE else ShapeKind.ELLIPSE,listOf(center,
            NativePoint((center.x+rx*c).toFloat(),(center.y+rx*s).toFloat()),NativePoint((center.x-ry*s).toFloat(),(center.y+ry*c).toFloat()))),
            sqrt(errors.sumOf { it*it }/errors.size)*min(rx,ry)/size)
    }
}
