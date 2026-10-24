package com.andyvale.notetaking.core.document

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class PaperSettingsTest {
    private val initial = DocumentFactory.blankA4("doc", "page", "layer", 1)
    private val small = PaperSettings(300f, 400f, PageBackground.Ruled())

    @Test fun futurePresetDoesNotChangeExistingPagesAndAllIncludesFuturePages() {
        val preset = (initial.applyCommand(DocumentCommand.ChangePaperSettings("future", "page", small,
            PaperSettingsTarget.FUTURE_PAGES), 2) as CommandResult.Applied).document
        assertEquals(initial.pages, preset.pages)
        assertEquals(small, preset.newPagePreset)
        assertEquals(1L, preset.revision)
        val all = (preset.applyCommand(DocumentCommand.ChangePaperSettings("all", "page",
            small.copy(widthPoints = 500f), PaperSettingsTarget.ALL_PAGES), 3) as CommandResult.Applied).document
        assertEquals(small.copy(widthPoints = 500f), all.newPagePreset)
        assertEquals(500f, all.pages.single().widthPoints, 0f)
        assertEquals(2L, all.revision)
    }

    @Test fun allUpdatesPresetEvenWhenEveryExistingPageAlreadyMatches() {
        val settings = initial.pages.single().paperSettings()
        val document = initial.copy(newPagePreset = small)
        val result = (document.applyCommand(DocumentCommand.ChangePaperSettings("all", "page", settings,
            PaperSettingsTarget.ALL_PAGES), 2) as CommandResult.Applied).document
        assertEquals(settings, result.newPagePreset)
        assertEquals(document.pages, result.pages)
        assertEquals(1L, result.revision)
        assertTrue(result.applyCommand(DocumentCommand.ChangePaperSettings("again", "page", settings,
            PaperSettingsTarget.ALL_PAGES), 3) is CommandResult.Rejected)
    }

    @Test fun currentAndAllTargetsPreserveEveryLayerAndStrokeAndAdvanceOneRevision() {
        val stroke = DocumentElement.InkStroke("ink", InkBrush(InkBrushFamily.PRESSURE_PEN, 0xFF000000, 2f, 0.1f),
            listOf(StrokeSample(500f, 700f, 0, pressure = 0.5f)), 0)
        val page = initial.pages.single().copy(layers = listOf(NoteLayer("layer", listOf(stroke))))
        val document = initial.copy(pages = listOf(page,
            initial.pages.single().copy(id = "second", layers = listOf(NoteLayer("second-layer", emptyList())))))
        assertTrue(page.resizeWouldHideInk(small))
        assertFalse(page.resizeWouldHideInk(PaperSettings(1000f, 1200f, PageBackground.Blank)))
        val current = (document.applyCommand(DocumentCommand.ChangePaperSettings("current", "page", small,
            PaperSettingsTarget.CURRENT_PAGE), 2) as CommandResult.Applied).document
        assertEquals(document.pages[1], current.pages[1])
        assertSame(page.layers, current.pages[0].layers)
        val all = (document.applyCommand(DocumentCommand.ChangePaperSettings("all", "page", small,
            PaperSettingsTarget.ALL_PAGES), 2) as CommandResult.Applied).document
        assertTrue(all.pages.all { it.paperSettings() == small })
        assertEquals(1L, all.revision)
        assertEquals(stroke, all.pages[0].layers[0].elements[0])
    }

    @Test fun invalidDimensionsOrMissingPageCannotChangeDocument() {
        for (width in listOf(0f, -1f, Float.NaN, Float.POSITIVE_INFINITY)) {
            assertTrue(initial.applyCommand(DocumentCommand.ChangePaperSettings("bad", "page",
                small.copy(widthPoints = width), PaperSettingsTarget.ALL_PAGES), 2) is CommandResult.Rejected)
        }
        assertTrue(initial.applyCommand(DocumentCommand.ChangePaperSettings("missing", "missing", small,
            PaperSettingsTarget.CURRENT_PAGE), 2) is CommandResult.Rejected)
        assertEquals(0L, initial.revision)
    }
}
