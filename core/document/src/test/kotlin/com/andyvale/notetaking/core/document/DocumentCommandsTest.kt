package com.andyvale.notetaking.core.document

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DocumentCommandsTest {
    @Test
    fun renameDocument_normalizesTitleAndAdvancesRevision() {
        val renamed = blankDocument().applyCommand(
            DocumentCommand.RenameDocument("rename", "  Physics lecture  "),
            updatedAtEpochMillis = 20,
        ) as CommandResult.Applied

        assertEquals("Physics lecture", renamed.document.title)
        assertEquals(1L, renamed.document.revision)
        assertEquals(20L, renamed.document.updatedAtEpochMillis)
    }

    @Test
    fun renameDocument_rejectsBlankTitle() {
        val result = blankDocument().applyCommand(
            DocumentCommand.RenameDocument("rename", "   "),
            updatedAtEpochMillis = 20,
        )

        assertTrue(result is CommandResult.Rejected)
    }

    @Test
    fun addThenEraseStroke_preservesIdentityOrderingAndAdvancesRevisions() {
        val initial = blankDocument()
        val stroke = testStroke("stroke", captureOrder = 0)

        val added = initial.applyCommand(
            DocumentCommand.AddStroke("add", "page", "layer", stroke),
            updatedAtEpochMillis = 20,
        ) as CommandResult.Applied

        assertEquals(1, added.document.revision)
        assertEquals(stroke, added.document.pages.single().layers.single().elements.single())

        val erased = added.document.applyCommand(
            DocumentCommand.EraseStrokes("erase", "page", "layer", setOf(stroke.id)),
            updatedAtEpochMillis = 30,
        ) as CommandResult.Applied

        assertEquals(2, erased.document.revision)
        assertTrue(erased.document.pages.single().layers.single().elements.isEmpty())
    }

    @Test
    fun duplicateStrokeIdentity_isRejectedWithoutAdvancingRevision() {
        val stroke = testStroke("stroke", captureOrder = 0)
        val once = (blankDocument().applyCommand(
            DocumentCommand.AddStroke("first", "page", "layer", stroke),
            20,
        ) as CommandResult.Applied).document

        val duplicate = once.applyCommand(
            DocumentCommand.AddStroke("second", "page", "layer", stroke),
            30,
        )

        assertTrue(duplicate is CommandResult.Rejected)
        assertEquals(1, once.revision)
    }

    @Test
    fun pageCommands_insertAfterCurrent_changeBackground_andKeepOnePage() {
        val initial = blankDocument()
        val secondPage = NotePage(
            id = "page-2",
            widthPoints = initial.pages.single().widthPoints,
            heightPoints = initial.pages.single().heightPoints,
            background = PageBackground.Blank,
            layers = listOf(NoteLayer("layer-2", emptyList())),
        )
        val added = initial.applyCommand(
            DocumentCommand.AddPage("add-page", "page", secondPage),
            updatedAtEpochMillis = 20,
        ) as CommandResult.Applied

        assertEquals(listOf("page", "page-2"), added.document.pages.map { it.id })

        val changed = added.document.applyCommand(
            DocumentCommand.ChangePageBackground(
                "change-paper",
                "page-2",
                PageBackground.SquareGrid(),
            ),
            updatedAtEpochMillis = 30,
        ) as CommandResult.Applied
        assertTrue(changed.document.pages[1].background is PageBackground.SquareGrid)

        val deleted = changed.document.applyCommand(
            DocumentCommand.DeletePage("delete-page", "page"),
            updatedAtEpochMillis = 40,
        ) as CommandResult.Applied
        assertEquals(listOf("page-2"), deleted.document.pages.map { it.id })
        assertTrue(
            deleted.document.applyCommand(
                DocumentCommand.DeletePage("delete-last", "page-2"),
                updatedAtEpochMillis = 50,
            ) is CommandResult.Rejected,
        )
    }

    @Test
    fun addPage_rejectsInvalidPaperSpacing() {
        val initial = blankDocument()
        val invalidPage = initial.pages.single().copy(
            id = "page-2",
            background = PageBackground.Ruled(spacingPoints = 0f),
            layers = listOf(NoteLayer("layer-2", emptyList())),
        )

        val result = initial.applyCommand(
            DocumentCommand.AddPage("add-page", "page", invalidPage),
            updatedAtEpochMillis = 20,
        )

        assertTrue(result is CommandResult.Rejected)
    }

    private fun blankDocument(): NoteDocument = DocumentFactory.blankA4(
        documentId = "document",
        pageId = "page",
        layerId = "layer",
        createdAtEpochMillis = 10,
    )
}

internal fun testStroke(
    id: String,
    captureOrder: Long,
    samples: List<StrokeSample> = listOf(
        StrokeSample(10f, 10f, 0, pressure = 0.5f),
        StrokeSample(20f, 20f, 10, pressure = 0.7f),
    ),
): DocumentElement.InkStroke = DocumentElement.InkStroke(
    id = id,
    brush = InkBrush(
        family = InkBrushFamily.PRESSURE_PEN,
        colorArgb = 0xFF000000,
        sizePoints = 2.4f,
        epsilonPoints = 0.1f,
    ),
    samples = samples,
    captureOrder = captureOrder,
)
