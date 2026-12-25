package com.andyvale.notetaking.engine.recognition

import com.andyvale.notetaking.core.contracts.ShapeRecognizer
import com.andyvale.notetaking.core.document.*
import kotlin.math.*

/** Bounded, single-contact geometric fitting. Fit scores are errors, never probabilities. */
class GeometricShapeRecognizer : ShapeRecognizer {
    override val version:Int get()=4
    override fun recognize(source:DocumentElement.InkStroke):ShapeGeometry? {
        if(source.samples.size !in 3..100000)return null
        val raw=source.samples.map { NativePoint(it.xPoints,it.yPoints) }
        if(raw.any { !it.x.isFinite() || !it.y.isFinite() || abs(it.x)>100000 || abs(it.y)>100000 })return null
        val size=hypot((raw.maxOf { it.x }-raw.minOf { it.x }).toDouble(),(raw.maxOf { it.y }-raw.minOf { it.y }).toDouble())
        if(size<12 || size<source.brush.sizePoints*4)return null
        val points=resample(raw,129);if(points.isEmpty())return null
        // Local turn observations survive even when a very short head falls between uniform samples.
        val detail=if(raw.size<=2048)raw else {
            val indices=sortedSetOf(0,raw.lastIndex)
            for(i in 0..1023)indices.add(i*raw.lastIndex/1023)
            val turns=(1 until raw.lastIndex).map { i ->
                val a=raw[i-1];val b=raw[i];val c=raw[i+1]
                val denominator=distance(a,b)*distance(b,c)
                i to if(denominator<.01)0.0 else 1-((b.x-a.x)*(c.x-b.x)+(b.y-a.y)*(c.y-b.y))/denominator
            }.sortedByDescending { it.second }.take(1024)
            turns.forEach { indices.add(it.first) };indices.map { raw[it] }
        }
        ArrowFitter.fit(detail,size)?.let { return it }
        val chord=distance(points.first(),points.last());val length=pathLength(raw)
        // Preserve the established line gates after checking for a small but explicit head cue.
        if(chord>size*.8 && length/chord<1.06 && points.maxOf { segmentDistance(it,points.first(),points.last()) }<size*.035)
            return ShapeGeometry(ShapeKind.LINE,listOf(points.first(),points.last()))
        if(chord>size*.20)return null
        val fits=PolygonFitter.fits(points,size).toMutableList()
        EllipseFitter.fit(points,size)?.let(fits::add)
        val ranked=fits.sortedBy { it.error }
        val best=ranked.firstOrNull() ?: return null
        if(ranked.size>1 && ranked[1].error-best.error<.003 && best.error>.012)return null
        return best.geometry
    }
}
