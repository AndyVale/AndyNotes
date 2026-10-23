package com.andyvale.notetaking.core.document

import org.junit.Assert.*
import org.junit.Test

class PartialEraserTest {
    private fun stroke() = DocumentElement.InkStroke("stroke",
        InkBrush(InkBrushFamily.PRESSURE_PEN, 0xFF000000, 2f, 0.1f),
        listOf(StrokeSample(0f, 0f, 0, pressure = 0.2f),
            StrokeSample(100f, 0f, 100, pressure = 0.8f)), 3)

    @Test fun sparseStroke_cutBetweenSamplesRetainsBothSidesAndSourceData() {
        val original = stroke()
        val pieces = original.erasePart(50f, -10f, 50f, 10f, 4f)
        assertEquals(2, pieces.size)
        assertEquals(original.samples.first(), pieces[0].first())
        assertEquals(original.samples.last(), pieces[1].last())
        assertEquals(45f, pieces[0].last().xPoints, 0.0001f)
        assertEquals(55f, pieces[1].first().xPoints, 0.0001f)
        assertEquals(45L, pieces[0].last().elapsedTimeMillis)
        assertTrue(pieces[0].last().isInterpolated)
        assertEquals(0.47f, pieces[0].last().pressure!!, 0.0001f)
    }

    @Test fun tapMissCompleteRemovalAndRepeatedCuts() {
        val original = stroke()
        assertSame(original.samples, original.erasePart(50f, 50f, 50f, 50f, 4f).single())
        assertTrue(original.erasePart(0f, 0f, 100f, 0f, 4f).isEmpty())
        val pieces = original.erasePart(50f, 0f, 50f, 0f, 4f)
        assertEquals(2, pieces.size)
        val cutAgain = original.copy(samples = pieces[1]).erasePart(75f, -20f, 75f, 20f, 4f)
        assertEquals(2, cutAgain.size)
        assertEquals(70f, cutAgain[0].last().xPoints, 0.0001f)
        val dot = original.copy(samples = listOf(StrokeSample(50f, 0f, 0)))
        assertTrue(dot.erasePart(50f, 0f, 50f, 0f, 4f).isEmpty())
    }

    @Test fun replacementPreservesStackingAndRejectsDuplicateIdsOrStaleSources() {
        val original = stroke()
        val pieces = original.erasePart(50f, 0f, 50f, 0f, 4f)
            .mapIndexed { i, samples -> original.copy(id = "piece-$i", samples = samples) }
        val blank = DocumentFactory.blankA4("doc", "page", "layer", 0)
        val document = (blank.applyCommand(DocumentCommand.AddStroke("add", "page", "layer", original), 1)
            as CommandResult.Applied).document
        val command = DocumentCommand.EraseStrokeParts("cut", "page", mapOf(original.id to pieces))
        val cut = (document.applyCommand(command, 2) as CommandResult.Applied).document
        assertEquals(pieces, cut.pages.single().layers.single().elements)
        assertEquals(document.revision + 1, cut.revision)
        assertTrue(cut.applyCommand(command, 3) is CommandResult.Rejected)
        assertTrue(document.applyCommand(command.copy(replacements = mapOf(original.id to listOf(pieces[0], pieces[0]))), 2) is CommandResult.Rejected)
    }
    @Test fun optimizedReplacementValidationStillRejectsMalformedSamples() {
        val original=stroke()
        val blank=DocumentFactory.blankA4("doc","page","layer",0)
        val document=(blank.applyCommand(DocumentCommand.AddStroke("add","page","layer",original),1) as CommandResult.Applied).document
        val malformed=original.copy(id="new",samples=listOf(StrokeSample(Float.NaN,0f,0)))
        assertTrue(document.applyCommand(DocumentCommand.EraseStrokeParts("cut","page",mapOf(original.id to listOf(malformed))),2) is CommandResult.Rejected)
        val empty=original.copy(id="new",samples=emptyList())
        assertTrue(document.applyCommand(DocumentCommand.EraseStrokeParts("cut","page",mapOf(original.id to listOf(empty))),2) is CommandResult.Rejected)
    }

}
