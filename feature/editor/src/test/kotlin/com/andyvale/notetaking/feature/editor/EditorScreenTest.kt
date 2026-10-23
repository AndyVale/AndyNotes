package com.andyvale.notetaking.feature.editor

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import com.andyvale.notetaking.core.contracts.SaveStatus
import com.andyvale.notetaking.core.document.DocumentFactory
import com.andyvale.notetaking.engine.ink.EraserSize
import com.andyvale.notetaking.engine.ink.InkTool
import com.andyvale.notetaking.engine.ink.PenSize
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35])
class EditorScreenTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun toolbar_reportsDurabilityAndChangesSelectedTool() {
        var selectedTool = InkTool.PEN
        var selectedPenSize = PenSize.DEFAULT
        var selectedEraserSize = EraserSize.DEFAULT
        var addPageCount = 0
        var undoCount = 0
        composeRule.setContent {
            MaterialTheme {
                EditorScreen(
                    state = EditorUiState(
                        isLoading = false,
                        document = DocumentFactory.blankA4(
                            documentId = "document",
                            pageId = "page",
                            layerId = "layer",
                            createdAtEpochMillis = 0,
                        ),
                        durableRevision = 4,
                        saveStatus = SaveStatus.SAVED,
                        selectedTool = selectedTool,
                        canUndo = true,
                    ),
                    onBack = {},
                    onSelectTool = { selectedTool = it },
                    onSelectPenSize = { selectedPenSize = it },
                    onSelectEraserSize = { selectedEraserSize = it },
                    onStrokeCompleted = { false },
                    onStrokesErased = { false },
                    onPreviousPage = {},
                    onNextPage = {},
                    onAddPage = { addPageCount += 1 },
                    onDeletePage = {},
                    onConfirmPageDeletion = {},
                    onDismissPageDeletion = {},
                    onChangeBackground = {},
                    onUndo = { undoCount += 1 },
                    onRetrySave = {},
                    showInkSurface = false,
                )
            }
        }

        composeRule.onNodeWithText("Saved · revision 4").assertIsDisplayed()
        composeRule.onNodeWithTag("pen_tool").assertIsSelected()
        composeRule.onNodeWithText("Pen size: 21").assertIsDisplayed()
        composeRule.onNodeWithTag("pen_size_slider").performSemanticsAction(
            SemanticsActions.SetProgress,
        ) { setProgress -> setProgress(75f) }
        composeRule.onNodeWithTag("eraser_tool").performClick()
        composeRule.onNodeWithTag("eraser_size_slider").performSemanticsAction(
            SemanticsActions.SetProgress,
        ) { setProgress -> setProgress(10f) }
        composeRule.onNodeWithText("Page 1 of 1").assertIsDisplayed()
        composeRule.onNodeWithText("Blank").assertIsSelected()
        composeRule.onNodeWithTag("add_page").performClick()
        composeRule.onNodeWithTag("undo").performClick()

        assertEquals(InkTool.STROKE_ERASER, selectedTool)
        assertEquals(PenSize(75), selectedPenSize)
        assertEquals(EraserSize(10), selectedEraserSize)
        assertEquals(1, addPageCount)
        assertEquals(1, undoCount)
    }
}
