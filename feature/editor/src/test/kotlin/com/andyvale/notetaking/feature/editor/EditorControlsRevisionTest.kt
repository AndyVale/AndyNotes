package com.andyvale.notetaking.feature.editor

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import com.andyvale.notetaking.core.contracts.PdfExportMode
import com.andyvale.notetaking.core.document.DocumentFactory
import com.andyvale.notetaking.core.document.PageBackground
import com.andyvale.notetaking.core.document.PaperSettings
import com.andyvale.notetaking.engine.ink.InkTool
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application=Application::class,sdk=[35])
class EditorControlsRevisionTest {
    @get:Rule val rule=createComposeRule()
    private val initialDocument=DocumentFactory.blankA4("doc","page","layer",0)
    private val initial=EditorUiState(isLoading=false,currentPageId="page",document=initialDocument)

    @Test fun tapSelectsOnlyAndHoldOpensSelectedToolWithAccessibleAction() {
        val state=mutableStateOf(initial)
        rule.setContent { MaterialTheme { Screen(state.value,{ state.value=state.value.copy(selectedTool=it) }) } }
        rule.onNodeWithTag("eraser_tool").performClick().assertIsSelected()
        rule.onNodeWithTag("tool_menu").assertDoesNotExist()
        rule.onNodeWithTag("pen_tool").performClick().assertIsSelected()
        rule.onNodeWithTag("tool_menu").assertDoesNotExist()
        rule.onNodeWithTag("eraser_tool").performTouchInput { longClick() }
        rule.onNodeWithTag("eraser_tool").assertIsSelected()
        rule.onNodeWithTag("tool_menu").assertIsDisplayed()
        rule.onNodeWithTag("eraser_tool").assert(SemanticsMatcher("has accessible settings action") {
            it.config[androidx.compose.ui.semantics.SemanticsActions.OnLongClick].label=="Open settings"
        })
        rule.onNodeWithTag("pen_tool").performClick()
        rule.onNodeWithTag("tool_menu").assertDoesNotExist()
    }

    @Test fun nextPaperPreviewTracksPresetAndInheritanceWithoutChangingToolbarBounds() {
        val state=mutableStateOf(initial)
        rule.setContent { MaterialTheme { Screen(state.value,{}) } }
        val tags=listOf("pen_tool","eraser_tool","add_page","paper_settings","delete_page","editor_toolbar")
        val bounds=tags.associateWith { rule.onNodeWithTag(it).fetchSemanticsNode().boundsInRoot }
        rule.onNodeWithContentDescription("Paper settings. Next page: Blank, 210 × 297 mm").assertIsDisplayed()
        rule.runOnIdle { state.value=state.value.copy(document=initialDocument.copy(newPagePreset=
            PaperSettings(210f*72/25.4f,148f*72/25.4f,PageBackground.SquareGrid()))) }
        rule.onNodeWithContentDescription("Paper settings. Next page: Squares, 210 × 148 mm").assertIsDisplayed()
        assertEquals(bounds,tags.associateWith { rule.onNodeWithTag(it).fetchSemanticsNode().boundsInRoot })
        rule.runOnIdle {
            val page=initialDocument.pages.single().copy(id="other",widthPoints=72f,heightPoints=144f,background=PageBackground.Ruled())
            state.value=initial.copy(currentPageId="other",document=initialDocument.copy(pages=initialDocument.pages+page))
        }
        rule.onNodeWithContentDescription("Paper settings. Next page: Ruled, 25.4 × 50.8 mm").assertIsDisplayed()
    }

    @Test fun overflowOffersDistinctViewingAndAnnotationExportActions() {
        val modes=mutableListOf<PdfExportMode>()
        rule.setContent { MaterialTheme { Screen(initial,{},modes::add) } }
        rule.onNodeWithTag("editor_overflow").performClick()
        rule.onNodeWithTag("export_pdf").assertIsDisplayed().performClick()
        rule.onNodeWithTag("export_pdf_annotations").assertDoesNotExist()
        rule.onNodeWithTag("editor_overflow").performClick()
        rule.onNodeWithTag("export_pdf_annotations").assertIsDisplayed().performClick()
        assertEquals(listOf(PdfExportMode.VIEWING_PRINTING,PdfExportMode.WITH_ANNOTATIONS),modes)
    }

    @androidx.compose.runtime.Composable
    private fun Screen(state: EditorUiState,select: (InkTool)->Unit,export: (PdfExportMode)->Unit = {}) {
        EditorScreen(state,onBack={},onSelectTool=select,onSelectPenSize={},onSelectEraserSize={},
            onStrokeCompleted={false},onStrokesErased={false},onPreviousPage={},onNextPage={},onAddPage={},onDeletePage={},
            onConfirmPageDeletion={},onDismissPageDeletion={},onChangeBackground={},onUndo={},onRetrySave={},showInkSurface=false,onExportPdf=export)
    }
}
