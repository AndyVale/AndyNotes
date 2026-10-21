package com.andyvale.notetaking.feature.editor

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.andyvale.notetaking.core.contracts.SaveStatus
import com.andyvale.notetaking.core.document.DocumentFactory
import com.andyvale.notetaking.engine.ink.InkTool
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
                    ),
                    onBack = {},
                    onSelectTool = { selectedTool = it },
                    onStrokeCompleted = { false },
                    onStrokesErased = { false },
                    onRetrySave = {},
                    showInkSurface = false,
                )
            }
        }

        composeRule.onNodeWithText("Saved · revision 4").assertIsDisplayed()
        composeRule.onNodeWithText("Pen").assertIsSelected()
        composeRule.onNodeWithText("Stroke eraser").performClick()

        assertEquals(InkTool.STROKE_ERASER, selectedTool)
    }
}
