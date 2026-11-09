package com.andyvale.notetaking.core.document

import org.junit.Assert.*
import org.junit.Test

class NativeStrokeTest {
    @Test fun onePointStrokesAreNotAValidNativeRepresentation() {
        val dot=DocumentElement.NativeStroke("dot",listOf(NativePoint(3f,4f)),5f,emptyList(),0xff123456L,false)
        try { dot.requireValid();fail("Desktop-invalid stroke accepted") } catch (_:IllegalArgumentException) { }
    }
    private val stroke = DocumentElement.NativeStroke("native",listOf(NativePoint(1f,2f),NativePoint(4f,6f),NativePoint(8f,9f)),2.75f,listOf(1.25f,7.75f),0xff123456L,false)
    @Test fun physicalWidthsAndPointOrderSurviveTranslationAndScale() {
        val moved=StrokeTransform(scale=2f,dx=10f,dy=-3f).applyElement(stroke) as DocumentElement.NativeStroke
        assertEquals(listOf(NativePoint(12f,1f),NativePoint(18f,9f),NativePoint(26f,15f)),moved.points)
        assertEquals(listOf(2.5f,15.5f),moved.segmentWidths)
        assertEquals(5.5f,moved.baseWidth)
        assertEquals("native",moved.id)
        assertEquals(stroke,StrokeTransform().applyElement(stroke))
    }
    @Test fun nativeHighlighterOpacityCannotBeChangedBySharedRecoloring() {
        val highlighter=stroke.copy(highlighter=true,colorArgb=0x7f123456L)
        assertEquals(0x7fabcdefL,(highlighter.recolored(0xffabcdefL) as DocumentElement.NativeStroke).colorArgb)
        assertEquals(0xffabcdefL,(stroke.recolored(0x20abcdefL) as DocumentElement.NativeStroke).colorArgb)
    }
    @Test fun identityReplacementDoesNotInventCaptureOrderOrSamples() {
        val copy=stroke.withIdentity("copy",99) as DocumentElement.NativeStroke
        assertEquals(stroke.copy(id="copy"),copy)
        assertSame(stroke.points,copy.points)
    }
    @Test fun invalidNativeWidthsGeometryAndAlphaAreRejected() {
        val invalid=listOf(stroke.copy(segmentWidths=listOf(1f)),stroke.copy(baseWidth=0f),stroke.copy(baseWidth=Float.NaN),
            stroke.copy(points=listOf(NativePoint(Float.POSITIVE_INFINITY,0f),NativePoint(1f,1f))),stroke.copy(colorArgb=0x40123456L))
        invalid.forEach { try { it.requireValid();fail("Invalid imported stroke accepted") } catch (_:IllegalArgumentException) { } }
    }
}
