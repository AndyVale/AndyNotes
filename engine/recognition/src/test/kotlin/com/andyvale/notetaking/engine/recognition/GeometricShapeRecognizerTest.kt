package com.andyvale.notetaking.engine.recognition

import com.andyvale.notetaking.core.document.*
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.*

class GeometricShapeRecognizerTest {
    private val recognizer=GeometricShapeRecognizer()
    private fun source(points:List<NativePoint>)=DocumentElement.InkStroke("source",InkBrush(InkBrushFamily.PRESSURE_PEN,0xff123456,2f,.01f),
        points.mapIndexed { i,p -> StrokeSample(p.x,p.y,i*10L,.2f+(i%7)/10f) },7)
    private fun path(vararg anchors:Pair<Float,Float>):List<NativePoint> = anchors.toList().zipWithNext().flatMap { (a,b)->
        List(20) { i -> val t=i/20f;NativePoint(a.first+(b.first-a.first)*t+.12f*sin(i.toFloat()),a.second+(b.second-a.second)*t) }
    }+NativePoint(anchors.last().first,anchors.last().second)
    private fun rotated(points:List<NativePoint>,angle:Double)=points.map { NativePoint((200+it.x*cos(angle)-it.y*sin(angle)).toFloat(),(200+it.x*sin(angle)+it.y*cos(angle)).toFloat()) }
    @Test fun representativeShapesRetainOrientationInBothCaptureDirections() {
        val fixtures=mapOf(
            ShapeKind.LINE to path(0f to 0f,180f to 0f),
            ShapeKind.RECTANGLE to path(0f to 0f,150f to 0f,150f to 80f,0f to 80f,0f to 0f),
            ShapeKind.TRIANGLE to path(0f to 100f,70f to 0f,150f to 100f,0f to 100f),
            ShapeKind.CIRCLE to List(121) { i -> val t=2*PI*i/120;NativePoint((60*cos(t)).toFloat(),(60*sin(t)).toFloat()) },
            ShapeKind.ELLIPSE to List(121) { i -> val t=2*PI*i/120;NativePoint((100*cos(t)).toFloat(),(45*sin(t)).toFloat()) },
            ShapeKind.ARROW to path(0f to 0f,160f to 0f,120f to -30f,160f to 0f,120f to 30f),
        )
        fixtures.forEach { (kind,p) ->
            for(angle in listOf(0.0,.47,1.57,2.44))for(reverse in listOf(false,true)) {
                val input=rotated(if(reverse)p.reversed() else p,angle)
                val result=recognizer.recognize(source(input))
                assertEquals("$kind angle=$angle reverse=$reverse",kind,result?.kind)
                assertTrue(checkNotNull(result).outline().all { it.x.isFinite() && it.y.isFinite() })
            }
        }
    }
    @Test fun uncertainOpenAndSelfCrossingInputStaysFreehand() {
        val fixtures=listOf(
            path(0f to 0f,30f to 50f,60f to -20f,90f to 40f,130f to 0f),
            path(0f to 0f,100f to 100f,0f to 100f,100f to 0f,0f to 0f),
            path(0f to 100f,40f to 0f,80f to 100f,0f to 35f,80f to 35f,0f to 100f),
            List(101) { i -> val t=PI*1.4*i/100;NativePoint((60*cos(t)).toFloat(),(60*sin(t)).toFloat()) },
            path(0f to 0f,1f to 0f),
            path(0f to 0f,80f to 0f,120f to -30f,80f to 0f,120f to 30f), // Y, not an arrow
        )
        fixtures.forEachIndexed { i,p -> assertNull("Negative fixture $i",recognizer.recognize(source(p))) }
    }
    @Test fun pressureAndInputHistoryDoNotAffectTheGeometricFit() {
        val input=source(path(0f to 0f,100f to 0f))
        val geometry=checkNotNull(recognizer.recognize(input))
        val result=input.recognized(geometry,StrokePattern(LineStyle.DASHED))
        assertEquals(input,result.recognition?.original)
        assertEquals(7L,result.captureOrderOrNull)
        assertEquals(pressurePenWidth(2f,input.samples.mapNotNull { it.pressure }.average().toFloat()),result.baseWidth,0f)
        assertTrue(result.segmentWidths.isEmpty())
        assertEquals(LineStyle.DASHED,result.pattern.style)
    }
}
