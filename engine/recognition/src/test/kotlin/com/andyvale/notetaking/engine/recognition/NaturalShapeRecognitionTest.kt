package com.andyvale.notetaking.engine.recognition

import com.andyvale.notetaking.core.document.*
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.*

/** Synthetic articulation regressions, not a claim of measured user recognition accuracy. */
class NaturalShapeRecognitionTest {
    private val recognizer=GeometricShapeRecognizer()
    private fun stroke(p:List<NativePoint>)=DocumentElement.InkStroke("test",InkBrush(InkBrushFamily.PRESSURE_PEN,0xff000000,1f,.01f),p.mapIndexed { i,v->StrokeSample(v.x,v.y,i*4L,.5f) },1)
    private fun path(vararg v:Pair<Int,Int>,steps:Int=8)=v.toList().zipWithNext().flatMap { (a,b)->List(steps) { i->mix(NativePoint(a.first.toFloat(),a.second.toFloat()),NativePoint(b.first.toFloat(),b.second.toFloat()),i.toDouble()/steps) } }+NativePoint(v.last().first.toFloat(),v.last().second.toFloat())
    private fun expect(kind:ShapeKind,p:List<NativePoint>,label:String=""):ShapeGeometry {
        val result=recognizer.recognize(stroke(p));assertEquals(label,kind,result?.kind);return checkNotNull(result)
    }
    @Test fun closedShapesAcceptEveryContourSeamWindingAndRotation() {
        val fixtures=listOf(ShapeKind.RECTANGLE to path(0 to 0,160 to 0,160 to 80,0 to 80,0 to 0),ShapeKind.TRIANGLE to path(0 to 100,80 to 0,170 to 100,0 to 100))
        fixtures.forEach { (kind,closed)->
            val ring=closed.dropLast(1)
            for(seam in ring.indices step 3)for(reverse in listOf(false,true))for(angle in listOf(0.0,.43,1.4)) {
                val ordered=ring.drop(seam)+ring.take(seam)
                val input=(if(reverse)ordered.reversed() else ordered).let { it+it.first() }.map { NativePoint((300+it.x*cos(angle)-it.y*sin(angle)).toFloat(),(300+it.x*sin(angle)+it.y*cos(angle)).toFloat()) }
                expect(kind,input,"$kind seam=$seam reverse=$reverse angle=$angle")
            }
        }
    }
    @Test fun polygonsAcceptImperfectAnglesNarrowSidesGapsAndRoundedCorners() {
        val rectangles=listOf(
            path(0 to 0,160 to 3,178 to 100,-3 to 96,0 to 0),
            path(0 to 0,240 to 0,240 to 30,0 to 30,0 to 0),
            path(70 to 0,152 to 2,160 to 10,159 to 88,150 to 96,8 to 94,0 to 86,1 to 10,9 to 0,64 to 0),
            path(0 to 0,160 to 0,160 to 90,0 to 90,0 to -8),
        )
        rectangles.forEachIndexed { i,p->expect(ShapeKind.RECTANGLE,p,"rectangle $i") }
        val triangles=listOf(path(0 to 0,240 to 0,100 to 25,0 to 0),path(0 to 95,70 to 3,78 to 0,86 to 6,155 to 98,148 to 103,7 to 101,0 to 95),path(40 to 100,0 to 100,80 to 0,170 to 100,45 to 100))
        triangles.forEachIndexed { i,p->expect(ShapeKind.TRIANGLE,p,"triangle $i") }
    }
    @Test fun fastSmallAsymmetricAndOneFlickHeadsBecomeFixedSymmetricHeads() {
        val arrows=listOf(
            path(0 to 0,200 to 0,186 to 9,200 to 0,183 to -6,steps=1),
            path(0 to 0,200 to 0,170 to 19,steps=1),
            path(0 to 0,200 to 0,165 to 8,steps=1), // Fast shallow flick; still visibly distinct from retracing.
            path(170 to -19,200 to 0,0 to 0,200 to 0,171 to 26,steps=2),
            path(0 to 0,200 to 0,166 to 28,200 to 0,180 to -15,steps=2),
        )
        arrows.forEachIndexed { i,p->
            val geometry=expect(ShapeKind.ARROW,p,"arrow $i");val tip=geometry.anchors[1];val a=geometry.anchors[2];val b=geometry.anchors[3]
            assertEquals(distance(tip,a),distance(tip,b),.001)
            val dot=((a.x-tip.x)*(b.x-tip.x)+(a.y-tip.y)*(b.y-tip.y))/(distance(tip,a)*distance(tip,b))
            assertEquals(.5,dot,.001)
        }
    }
    @Test fun quickHeadMayRoundTheTipAndRetraceEitherWing() {
        for(sign in listOf(-1,1)) {
            val cases=listOf(
                path(0 to 0,198 to 0,200 to 1,200 to 3,171 to 19,198 to 2,170 to -15,steps=1),
                path(0 to 0,200 to 0,168 to 18,199 to 2,170 to 15,197 to -1,169 to -19,steps=2),
                path(0 to 0,200 to 0,170 to 18,201 to 1,170 to -17,201 to 0,171 to -16,steps=1)
            )
            cases.forEachIndexed { index,points ->
                val input=points.map { NativePoint(it.x,it.y*sign) }
                for(trace in listOf(input,input.reversed())) {
                    val arrow=expect(ShapeKind.ARROW,trace,"quick head $index sign=$sign")
                    assertEquals(0f,arrow.anchors.first().x,.01f)
                    assertEquals(200f,arrow.anchors[1].x,2f)
                    assertTrue(arrow.arrowShaft.isEmpty())
                }
            }
        }
    }
    @Test fun overshootingTheShaftOnTheReturnStrokeStillCreatesOneCenteredTip() {
        for(sign in listOf(-1,1))for(extra in listOf(14,32)) {
            val p=path(0 to 0,95 to 7,200 to 0,165 to 19*sign,200+extra to -6*sign,190 to -22*sign)
            for(trace in listOf(p,p.reversed())) {
                val arrow=expect(ShapeKind.ARROW,trace)
                val (tail,tip,left,right)=arrow.anchors
                assertTrue(arrow.arrowShaft.isEmpty())
                assertEquals(0f,tail.x,.01f)
                assertEquals(0f,tip.y,.01f)
                assertEquals((200+extra).toFloat(),tip.x,.01f)
                assertEquals(left.x,right.x,.01f)
                assertEquals(-left.y,right.y,.01f)
                assertEquals(listOf(tail,tip,left,tip,right),arrow.outline())
                assertEquals(listOf(3),arrow.pathBreaks())
            }
        }
    }
    @Test fun headClosureFollowsBaseCoverageAcrossSpeedScaleDirectionAndWingOrder() {
        for(closed in listOf(false,true))for(sign in listOf(-1,1))for(steps in listOf(1,9)) {
            val tip=200 to 0
            val a=170 to 18*sign
            val b=170 to -18*sign
            val head=if(closed)listOf(a,b,tip) else listOf(a,tip,b)
            val path=path(0 to 0,tip,*head.toTypedArray(),steps=steps)
            for(angle in listOf(0.0,1.3,3.8))for(scale in listOf(.2,1.0,3.0)) {
                val rotated=path.map { p ->
                    NativePoint((200+scale*(p.x*cos(angle)-p.y*sin(angle))).toFloat(),
                        (200+scale*(p.x*sin(angle)+p.y*cos(angle))).toFloat())
                }
                for(trace in listOf(rotated,rotated.asReversed())) {
                    val fit=expect(ShapeKind.ARROW,trace)
                    assertEquals(closed,fit.closedArrowHead)
                    assertEquals(rotated.first(),fit.anchors[0])
                    assertEquals(closed,fit.pathBreaks().isEmpty())
                }
            }
        }
    }

    @Test fun angularShaftAndRetracingDoNotDecideWhetherTheHeadIsClosed() {
        val shaft=path(0 to 0,90 to 35,55 to 60,120 to 110,200 to 110)
        val tip=200 to 110
        val a=170 to 128
        val b=170 to 92
        for(closed in listOf(false,true)) {
            val head=if(closed)path(tip,a,tip,b,a,tip) else path(tip,a,tip,a,tip,b)
            val trace=shaft+head.drop(1)
            for(points in listOf(trace,trace.asReversed())) {
                val fit=expect(ShapeKind.ARROW,points)
                assertEquals(closed,fit.closedArrowHead)
                assertTrue(fit.arrowShaft.isNotEmpty())
                assertEquals(shaft.last(),fit.anchors[1])
            }
        }
    }

    @Test fun displacedZigzagsAndForwardForksStayFreehand() {
        val negatives=listOf(
            path(0 to 0,200 to 0,165 to 16,236 to 31,196 to -18),
            path(0 to 0,200 to 0,170 to 20,244 to 1,273 to -18),
            path(0 to 0,200 to 0,162 to 17,232 to 3,194 to 14),
            path(0 to 0,200 to 0,168 to 19,248 to 0,210 to -9,223 to -32,202 to -8)
        )
        negatives.forEachIndexed { index,p -> assertNull("negative $index",recognizer.recognize(stroke(p))) }
    }
    @Test fun slightBowsStraightenWhileDistinctArcsKeepTheirShaftAtDifferentScales() {
        for(scale in listOf(.5f,1f,3f))for(bow in listOf(8,28)) {
            val input=path(0 to 0,50 to bow*3/4,100 to bow,150 to bow*3/4,200 to 0,175 to 23)
                .map { NativePoint(it.y*scale,-it.x*scale) }
            val arrow=expect(ShapeKind.ARROW,input)
            assertEquals(bow==8,arrow.arrowShaft.isEmpty())
            if(bow==8) {
                val center=mix(arrow.anchors[2],arrow.anchors[3],.5)
                assertEquals(0f,center.x,.01f)
            }
        }
    }
    @Test fun denseZigzagsAndRetracingOnlyTheShaftDoNotBecomeArrows() {
        for(p in listOf(
            path(0 to 0,200 to 0,170 to 19,165 to -17,170 to 19,165 to -18,170 to 19),
            path(0 to 0,200 to 0,171 to 1,198 to -1,173 to -2,198 to 0,170 to 1)
        ))assertNull(recognizer.recognize(stroke(p)))
    }
    @Test fun curvedShaftIsPreservedAndHeadFollowsItsTerminalTangent() {
        val shaft=List(35) { i->val t=i/34.0;NativePoint((200*t).toFloat(),(65*sin(PI*t)).toFloat()) }
        val input=shaft+path(200 to 0,185 to 37,200 to 0,160 to 5).drop(1)
        val headFirst=listOf(NativePoint(185f,37f))+shaft.reversed()+shaft.drop(1)+NativePoint(160f,5f)
        for(p in listOf(input,input.reversed(),headFirst)) {
            val shape=expect(ShapeKind.ARROW,p)
            assertTrue(shape.arrowShaft.isNotEmpty())
            assertTrue(shape.outline().maxOf { it.y }>50)
            val curve=shape.arrowShaft.last();val tip=shape.anchors[1]
            val headMiddle=mix(shape.anchors[2],shape.anchors[3],.5)
            val axis=NativePoint(tip.x-curve.control2.x,tip.y-curve.control2.y)
            val back=NativePoint(tip.x-headMiddle.x,tip.y-headMiddle.y)
            assertEquals(0.0,(axis.x*back.y-axis.y*back.x).toDouble(),.02)
        }
    }
    @Test fun deeplyCurvedArrowsAndSidewaysHeadEntriesKeepTheShaft() {
        for(degrees in listOf(85,240,270)) {
            val sweep=degrees*PI/180
            val shaft=List(51) { i ->
                val angle=sweep*(i/50.0-1)
                NativePoint((18*sin(angle)).toFloat(),(18*(1-cos(angle))).toFloat())
            }
            val head=if(degrees==85)path(0 to 0,-1 to 5,3 to 0,-4 to -4)
                else path(0 to 0,-6 to 4,0 to 0,-6 to -4)
            val points=shaft+head.drop(1)
            for(trace in listOf(points,points.reversed())) {
                val fit=expect(ShapeKind.ARROW,trace,"sweep $degrees")
                assertTrue(fit.arrowShaft.isNotEmpty())
                assertEquals(shaft.first(),fit.anchors.first())
                assertEquals(fit.anchors[1],fit.arrowShaft.last().end)
                assertEquals(fit.anchors[1],fit.outline().dropLast(1).last())
            }
            assertNull("bare arc $degrees",recognizer.recognize(stroke(shaft)))
        }
    }

    @Test fun windingShaftNeedsTwoClearWingsAndCanFinishWithAShortRetrace() {
        val shaft=List(181) { i ->
            NativePoint(i.toFloat(),(19*(1-cos(i*PI/30))).toFloat())
        }+NativePoint(200f,0f)
        fun withHead(vararg offsets:Pair<Int,Int>)=shaft+path(200 to 0,*offsets).drop(1)
        val arrow=withHead(185 to 9,200 to 0,185 to -9,188 to -7)
        for(trace in listOf(arrow,arrow.reversed())) {
            val fit=expect(ShapeKind.ARROW,trace)
            assertEquals(shaft.last(),fit.anchors[1])
            assertTrue(fit.arrowShaft.isNotEmpty())
        }
        assertNull(recognizer.recognize(stroke(shaft)))
        assertNull(recognizer.recognize(stroke(withHead(185 to 9,200 to 0,185 to 4))))
        assertNull(recognizer.recognize(stroke(withHead(185 to 9))))
    }

    @Test fun sampledDeepBendKeepsItsShapeAtDifferentZoomLevels() {
        val points=List(51) { i ->
            val t=(i/50.0-1)*PI*4/3
            (140+90*sin(t)).roundToInt() to (90*(1-cos(t))).roundToInt()
        }+listOf(110 to 20,140 to 0,110 to -20)
        for(zoom in listOf(.25f,.75f,1f,2f)) {
            val p=points.map { (x,y) -> NativePoint(290f+x*zoom,300f+y*zoom) }
            val arrow=expect(ShapeKind.ARROW,p,"zoom $zoom")
            assertTrue(arrow.arrowShaft.isNotEmpty())
            assertTrue(arrow.arrowShaft.size<=32)
        }
    }

    @Test fun ordinaryCurvesHooksHandwritingAndCrossedPolygonsRemainFreehand() {
        val negatives=listOf(
            List(45) { i->val t=PI*1.5*i/44;NativePoint((70*cos(t)).toFloat(),(70*sin(t)).toFloat()) },
            List(45) { i->val t=PI*i/44;NativePoint((100*sin(t)).toFloat(),(80*(1-cos(t))).toFloat()) },
            path(0 to 0,80 to 0,120 to -30,80 to 0,120 to 30),
            path(0 to 0,100 to 100,0 to 100,100 to 0,0 to 0),
            path(0 to 100,40 to 0,80 to 100,0 to 35,80 to 35,0 to 100),
            path(0 to 0,25 to 50,55 to -20,85 to 40,130 to 0),
            path(0 to 0,200 to 0,190 to 1),
            path(0 to 0,200 to 0,180 to 2),
        )
        negatives.forEachIndexed { i,p->assertNull("negative $i",recognizer.recognize(stroke(p))) }
    }
    @Test fun circlesAndEllipsesTolerateWobbleAndSmallClosureGaps() {
        for(ratio in listOf(1.0,2.0)) {
            val p=List(80) { i->val angle=2*PI*i/83;val noise=1+.045*sin(i*1.7);NativePoint((60*ratio*cos(angle)*noise).toFloat(),(60*sin(angle)*noise).toFloat()) }
            expect(if(ratio==1.0)ShapeKind.CIRCLE else ShapeKind.ELLIPSE,p)
        }
    }
}
