package com.andyvale.notetaking.core.document

import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.*

class CurvedArrowGeometryTest {
    private val source=DocumentElement.InkStroke("arrow",InkBrush(InkBrushFamily.PRESSURE_PEN,0xff123456,2f,.01f),
        listOf(StrokeSample(0f,50f,0,.2f),StrokeSample(140f,50f,20,.8f)),3)
    private val geometry=ShapeGeometry(ShapeKind.ARROW,listOf(NativePoint(0f,50f),NativePoint(140f,50f),NativePoint(110f,40f),NativePoint(135f,20f)),
        listOf(CubicBezier(NativePoint(0f,50f),NativePoint(35f,-20f),NativePoint(100f,-20f),NativePoint(140f,50f))))
    @Test fun projectionTransformsCopiesAndEraseUseOnePhysicalGeometry() {
        for(style in LineStyle.entries) {
            val original=source.recognized(geometry,StrokePattern(style,phasePoints=1.25f),2)
            assertEquals(2,original.vectorPaths().size)
            assertEquals(original.points.size-2,original.pathBreaks.single())
            val transform=StrokeTransform(dx=30f,dy=50f,scale=2f,radians=.4f,stretchX=1.2f,mirrorX=true)
            val moved=transform.apply(original)
            assertEquals(geometry.transformed(transform),moved.recognition!!.geometry)
            assertEquals(source,moved.recognition!!.original)
            assertEquals(moved.recognition!!.geometry.outline(),moved.points)
            assertEquals(moved.recognition!!.geometry.pathBreaks(),moved.pathBreaks)
            val copy=moved.withIdentity("copy",8) as DocumentElement.NativeStroke
            assertEquals(source,copy.recognition!!.original)
            assertEquals(8L,copy.captureOrderOrNull)
            assertEquals(original.pattern.scaled(2f),copy.pattern)
            val mark=original.visibleMarks().first();val middle=mark.points[mark.points.size/2]
            val fragments=original.eraseNativePart(middle.x,middle.y,middle.x,middle.y,2f)
            assertTrue(fragments.isNotEmpty());assertNotEquals(listOf(original),fragments)
            fragments.forEach { assertEquals(source,it.recognition!!.original);assertEquals(ShapeKind.FRAGMENT,it.recognition!!.geometry.kind);it.requireValid() }
            assertTrue(fragments.any { it.pattern.phasePoints!=original.pattern.phasePoints } || style==LineStyle.CONTINUOUS)
            assertTrue(original.xoppStrokeProjection().all { it.pathBreaks.isEmpty() && it.recognition==null })
            assertEquals(original.visibleMarks(),original.vectorPaths().flatMap { it.visibleMarks() })
        }
    }
    @Test fun anchorOnlyArrowJsonDefaultsToItsExactOriginalProjection() {
        val anchorsOnly="""{"kind":"ARROW","anchors":[{"x":0,"y":50},{"x":140,"y":50},{"x":100,"y":20},{"x":110,"y":90}]}"""
        val shape=Json.decodeFromString<ShapeGeometry>(anchorsOnly)
        assertTrue(shape.arrowShaft.isEmpty())
        assertEquals(listOf(shape.anchors[0],shape.anchors[1],shape.anchors[2],shape.anchors[1],shape.anchors[3]),shape.outline())
        assertEquals(listOf(3),shape.pathBreaks())
    }
    @Test fun invalidOrDisconnectedShaftCannotEnterTheDocument() {
        val bad=listOf(geometry.copy(kind=ShapeKind.RECTANGLE),geometry.copy(arrowShaft=listOf(geometry.arrowShaft[0].copy(start=NativePoint(1f,2f)))),
            geometry.copy(arrowShaft=listOf(geometry.arrowShaft[0].copy(control1=NativePoint(Float.NaN,2f)))))
        bad.forEach { try { it.requireValid();fail("Invalid shaft accepted") } catch(_:IllegalArgumentException) {} }
    }
    @Test fun adaptiveProjectionTracksTheCubicWithinDocumentTolerance() {
        val c=geometry.arrowShaft.single();val line=geometry.outline().dropLast(3)
        for(i in 0..200) {
            val t=i/200.0;val u=1-t
            val x=c.start.x*u*u*u+c.control1.x*3*u*u*t+c.control2.x*3*u*t*t+c.end.x*t*t*t
            val y=c.start.y*u*u*u+c.control1.y*3*u*u*t+c.control2.y*3*u*t*t+c.end.y*t*t*t
            val error=line.zipWithNext().minOf { (a,b)->
                val dx=(b.x-a.x).toDouble();val dy=(b.y-a.y).toDouble()
                val projection=(((x-a.x)*dx+(y-a.y)*dy)/(dx*dx+dy*dy)).coerceIn(0.0,1.0)
                hypot(x-a.x-projection*dx,y-a.y-projection*dy)
            }
            assertTrue("Cubic projection error $error",error<=.11)
        }
    }
}
