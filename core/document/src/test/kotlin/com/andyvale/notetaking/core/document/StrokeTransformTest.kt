package com.andyvale.notetaking.core.document

import org.junit.Assert.*
import org.junit.Test
import kotlin.math.PI

class StrokeTransformTest {
    private val stroke=DocumentElement.InkStroke("ink",InkBrush(InkBrushFamily.PRESSURE_PEN,0xFF123456,4f,0.1f),
        listOf(StrokeSample(12f,20f,5,0.7f,0.3f,0.8f,true),StrokeSample(10f,22f,15)),7)

    @Test fun scaleAndRotationUseInkPivotAndPreserveEveryOtherSampleField() {
        val transformed=StrokeTransform(10f,20f,2f,(PI/2).toFloat()).apply(stroke)
        assertEquals(10f,transformed.samples[0].xPoints,0.0001f)
        assertEquals(24f,transformed.samples[0].yPoints,0.0001f)
        assertEquals(6f,transformed.samples[1].xPoints,0.0001f)
        assertEquals(20f,transformed.samples[1].yPoints,0.0001f)
        assertEquals(8f,transformed.brush.sizePoints)
        assertEquals(0.2f,transformed.brush.epsilonPoints)
        assertEquals(stroke.brush.colorArgb,transformed.brush.colorArgb)
        assertEquals(stroke.id,transformed.id);assertEquals(stroke.captureOrder,transformed.captureOrder)
        stroke.samples.zip(transformed.samples).forEach { (before,after) ->
            assertEquals(before,after.copy(xPoints=before.xPoints,yPoints=before.yPoints))
        }
    }
    @Test fun mirrorsAreIndependentAndReversibleIncludingOffPageCoordinates() {
        val h=StrokeTransform(10f,20f,mirrorX=true)
        val v=StrokeTransform(10f,20f,mirrorY=true)
        assertEquals(8f,h.apply(stroke).samples[0].xPoints)
        assertEquals(18f,v.apply(stroke).samples[1].yPoints)
        assertEquals(stroke,h.apply(h.apply(stroke)))
        assertEquals(stroke,v.apply(v.apply(stroke)))
        assertEquals(-988f,StrokeTransform(dx=-1000f).apply(stroke).samples[0].xPoints)
    }
    @Test fun completedTransformIsOneAtomicCommandAndStaleSourceIsRejected() {
        val initial=DocumentFactory.blankA4("doc","page","layer",0).let { it.copy(pages=listOf(it.pages.single().copy(layers=listOf(NoteLayer("layer",listOf(stroke)))))) }
        val changed=StrokeTransform(10f,20f,3f,mirrorY=true).apply(stroke)
        val command=DocumentCommand.EditStrokes("transform","page",mapOf(stroke.id to stroke),mapOf(stroke.id to changed))
        val after=(initial.applyCommand(command,1) as CommandResult.Applied).document
        assertEquals(1L,after.revision)
        assertEquals(changed,after.pages.single().layers.single().elements.single())
        assertTrue(after.applyCommand(command,2) is CommandResult.Rejected)
    }
    @Test fun sideStretchKeepsBrushAndMetadataWhileMirroringOneAxis() {
        val t=StrokeTransform(10f,20f,stretchX=-2f)
        val changed=t.apply(stroke)
        assertEquals(6f,changed.samples[0].xPoints,0.0001f)
        assertEquals(stroke.brush,changed.brush)
        assertEquals(stroke.samples[0],changed.samples[0].copy(xPoints=stroke.samples[0].xPoints))
        assertEquals(stroke.samples[1],changed.samples[1])
    }
    @Test fun degenerateOrNonFiniteTransformsAreRejected() {
        for(value in listOf(0f,-1f,Float.NaN,Float.POSITIVE_INFINITY)) {
            try { StrokeTransform(scale=value);fail("Invalid scale accepted") } catch(_:IllegalArgumentException) { }
        }
    }
}
