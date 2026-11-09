package com.andyvale.notetaking.core.document

import org.junit.Assert.*
import org.junit.Test

class StrokePatternTest {
    private fun stroke(style:LineStyle=LineStyle.DASHED,phase:Float=0f)=DocumentElement.NativeStroke(
        "pen",listOf(NativePoint(0f,0f),NativePoint(30f,0f)),0.1f,emptyList(),0xff000000L,false,StrokePattern(style,phasePoints=phase))
    @Test fun nativePhysicalSpacingDoesNotDependOnWidthOrSamplingDensity() {
        val expected=listOf(0f to 6f,9f to 15f,18f to 24f,27f to 30f)
        fun ranges(s:DocumentElement.NativeStroke)=s.visibleMarks().map { it.points.first().x to it.points.last().x }
        assertEquals(expected,ranges(stroke()))
        assertEquals(expected,ranges(stroke().copy(baseWidth=2f)))
        assertEquals(expected,ranges(stroke().copy(points=(0..30).map { NativePoint(it.toFloat(),0f) })))
        val bent=stroke().copy(points=listOf(NativePoint(0f,0f),NativePoint(3f,4f),NativePoint(3f,14f))).visibleMarks()
        assertEquals(listOf(NativePoint(0f,0f),NativePoint(3f,4f),NativePoint(3f,5f)),bent[0].points)
        assertEquals(NativePoint(3f,8f),bent[1].points.first())
        assertEquals(listOf(0f to 0.5f,3.5f to 4f),ranges(stroke(LineStyle.DOTTED).copy(points=listOf(NativePoint(0f,0f),NativePoint(4f,0f)))))
    }
    @Test fun markCutsRetainEachSegmentsPressureWidth() {
        val s=stroke().copy(points=listOf(NativePoint(0f,0f),NativePoint(3f,0f),NativePoint(12f,0f)),segmentWidths=listOf(0.5f,2f))
        val marks=s.visibleMarks()
        assertEquals(listOf(0.5f,2f),marks[0].segmentWidths)
        assertEquals(listOf(2f),marks[1].segmentWidths)
        assertEquals(listOf(NativePoint(0f,0f),NativePoint(3f,0f),NativePoint(6f,0f)),marks[0].points)
    }
    @Test fun phaseProjectionUsesEditableMarksAndDoesNotChangeTheSource() {
        val s=stroke(phase=2f)
        val marks=s.xoppStrokeProjection()
        assertEquals(4f,marks[0].points.last().x,0f)
        assertEquals(7f,marks[1].points.first().x,0f)
        assertTrue(marks.all { it.pattern.style==LineStyle.CONTINUOUS && it.sourceInk==null })
        assertEquals(2f,s.pattern.phasePoints,0f)
        val zero=stroke();assertSame(zero,zero.xoppStrokeProjection().single())
    }
    @Test fun scaledPatternsUseMarksWhenNativeIntervalRoundingWouldDrift() {
        val scaled=StrokeTransform(scale=1.231f).apply(stroke())
        val marks=scaled.xoppStrokeProjection()
        assertTrue(marks.size>1)
        assertTrue(marks.all { it.pattern.style==LineStyle.CONTINUOUS })
        assertEquals(scaled.pattern.markPoints,marks.first().points.last().x,0.00001f)
        val exact=StrokeTransform(scale=2f).apply(stroke())
        assertSame(exact,exact.xoppStrokeProjection().single())
    }
    @Test fun eraserTouchingOnlyAGapLeavesTheElementUnchanged() {
        val s=stroke()
        assertSame(s,s.eraseNativePart(7.5f,0f,7.5f,0f,0.1f).single())
    }
    @Test fun partialErasingPreservesTheRemainingPatternPhase() {
        val s=stroke()
        val pieces=s.eraseNativePart(2f,0f,2f,0f,0.2f)
        assertEquals(2,pieces.size)
        assertEquals(2.25f,pieces[1].pattern.phasePoints,0.0001f)
        assertEquals(6f,pieces[1].visibleMarks()[0].points.last().x,0.0001f)
    }
    @Test fun erasingAllMarksDoesNotLeaveInvisibleGapElements() {
        val source=stroke()
        var pieces=listOf(source)
        for(mark in source.visibleMarks()) {
            pieces=pieces.flatMap { it.eraseNativePart(mark.points.first().x,0f,mark.points.last().x,0f,0.1f) }
        }
        assertTrue(pieces.isEmpty())
    }
    @Test fun capturedSourceSurvivesTransformsRecolorAndCopy() {
        val source=DocumentElement.InkStroke("pen",InkBrush(InkBrushFamily.PRESSURE_PEN,0xff123456,1f,0.01f),
            listOf(StrokeSample(0f,0f,0,0.05f),StrokeSample(10f,0f,20,1f),StrokeSample(20f,0f,40,0.4f)),7)
        val s=source.patterned(StrokePattern(LineStyle.DASHED))
        assertSame(source,s.sourceInk)
        assertEquals(0.45f,s.segmentWidths[0],0.000001f)
        assertEquals(1.6f,s.segmentWidths[1],0.000001f)
        assertTrue(s.supportsInkTransforms)
        val moved=StrokeTransform(scale=2f,dx=3f,radians=0.5f).apply(s)
        assertEquals(12f,moved.pattern.markPoints,0f)
        assertEquals(source.samples.map { it.pressure },moved.sourceInk!!.samples.map { it.pressure })
        assertEquals(s.pattern,(s.recolored(0xffabcdef) as DocumentElement.NativeStroke).pattern)
        assertEquals(s.pattern,(s.withIdentity("copy",8) as DocumentElement.NativeStroke).pattern)
        val stretched=StrokeTransform(stretchX=2f).apply(s)
        assertEquals(s.pattern,stretched.pattern)
    }
    @Test fun eraserCommandCannotDropPatternOrObservedSource() {
        val source=DocumentElement.InkStroke("pen",InkBrush(InkBrushFamily.PRESSURE_PEN,0xff123456,1f,0.01f),
            listOf(StrokeSample(0f,0f,0,0.5f),StrokeSample(30f,0f,40,0.8f)),7)
        val original=source.patterned(StrokePattern(LineStyle.DASHED))
        val blank=DocumentFactory.blankA4("doc","page","layer",0)
        val doc=blank.copy(pages=listOf(blank.pages.single().copy(layers=listOf(NoteLayer("layer",listOf(original))))))
        fun command(piece:DocumentElement.NativeStroke)=DocumentCommand.EraseElementParts("erase","page",mapOf(original.id to original),mapOf(original.id to listOf(piece)))
        val piece=original.copy(id="piece",points=listOf(NativePoint(2f,0f),NativePoint(30f,0f)),pattern=original.pattern.advanced(2.0))
        assertTrue(doc.applyCommand(command(piece),1) is CommandResult.Applied)
        assertTrue(doc.applyCommand(command(piece.copy(pattern=StrokePattern())),1) is CommandResult.Rejected)
        assertTrue(doc.applyCommand(command(piece.copy(sourceInk=null)),1) is CommandResult.Rejected)
        assertTrue(doc.applyCommand(command(piece.copy(sourceInk=source.copy(captureOrder=0))),1) is CommandResult.Rejected)
    }
    @Test fun invalidParametersAreRejected() {
        for(value in listOf(0f,-1f,Float.NaN,Float.POSITIVE_INFINITY)) {
            try { StrokePattern(LineStyle.DASHED,markPoints=value);fail() } catch(_:IllegalArgumentException) {}
        }
        try { StrokePattern(LineStyle.DOTTED,phasePoints=3.5f);fail() } catch(_:IllegalArgumentException) {}
    }
}
