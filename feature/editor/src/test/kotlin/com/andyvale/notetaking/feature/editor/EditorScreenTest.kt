package com.andyvale.notetaking.feature.editor

import com.andyvale.notetaking.core.contracts.DrawingColorTarget
import android.app.Application
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.click
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsEnabled
import com.andyvale.notetaking.core.contracts.PenColorPreferences
import com.andyvale.notetaking.core.contracts.PenColorState
import com.andyvale.notetaking.core.contracts.SaveStatus
import com.andyvale.notetaking.core.document.DocumentFactory
import com.andyvale.notetaking.engine.ink.EraserSize
import com.andyvale.notetaking.engine.ink.InkTool
import com.andyvale.notetaking.engine.ink.PenSize
import org.junit.Assert.assertNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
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

    @Test fun textDraftKeepsToolbarBoundsAndShowsStableEditingStatus() {
        val document=DocumentFactory.blankA4("doc","page","layer",0)
        val state=mutableStateOf(EditorUiState(isLoading=false,document=document))
        var done=0;var canceled=0
        composeRule.setContent { MaterialTheme {
            EditorScreen(state.value,onBack={},onSelectTool={},onSelectPenSize={},onSelectEraserSize={},
                onStrokeCompleted={false},onStrokesErased={false},onPreviousPage={},onNextPage={},onAddPage={},
                onDeletePage={},onConfirmPageDeletion={},onDismissPageDeletion={},onChangeBackground={},onUndo={},
                onRetrySave={},showInkSurface=false,onCommitText={done++},onCancelText={canceled++})
        } }
        val before=composeRule.onNodeWithTag("pen_tool").fetchSemanticsNode().boundsInRoot
        state.value=state.value.copy(selectedTool=InkTool.WRITING,
            textDraft=com.andyvale.notetaking.core.document.TextDraft("doc","page","text","Draft",
                com.andyvale.notetaking.core.document.TextStyle(),20f,30f))
        for(tag in listOf("editor_title","pen_tool","eraser_tool","lasso_tool","writing_tool"))
            composeRule.onNodeWithTag(tag).assertIsDisplayed()
        composeRule.onNodeWithTag("text_tool").assertDoesNotExist()
        composeRule.onNodeWithTag("text_draft_status",useUnmergedTree=true).assertIsDisplayed()
        assertEquals(before,composeRule.onNodeWithTag("pen_tool").fetchSemanticsNode().boundsInRoot)
        composeRule.onNodeWithTag("text_done").assertDoesNotExist();composeRule.onNodeWithTag("text_cancel").assertDoesNotExist()
        assertEquals(0,done);assertEquals(0,canceled)
    }

    @Test fun writingSizeAcceptsFractionalEntryAndUsesOnePointButtonsWithoutColorChoices() {
        val style=mutableStateOf(com.andyvale.notetaking.core.document.TextStyle())
        composeRule.setContent { MaterialTheme { WritingMenu(style.value,{style.value=it}) } }
        composeRule.onNodeWithTag("writing_size_input").performClick().performTextReplacement("18.5")
        assertEquals(18.5f,style.value.sizePoints,0f)
        composeRule.onNodeWithTag("writing_size_plus").performClick()
        assertEquals(19.5f,style.value.sizePoints,0f)
        composeRule.onNodeWithTag("writing_size_minus").performClick()
        assertEquals(18.5f,style.value.sizePoints,0f)
        composeRule.onNodeWithTag("writing_size_input").performTextReplacement("invalid")
        assertEquals(18.5f,style.value.sizePoints,0f)
        composeRule.onNodeWithTag("writing_color_000000").assertDoesNotExist()
    }

    @Test fun sizeStepsRemainAvailableForMixedSelectionsWhenTheFirstSizeIsAtALimit() {
        var increases=0;var decreases=0
        composeRule.setContent { MaterialTheme {
            WritingMenu(com.andyvale.notetaking.core.document.TextStyle(sizePoints=512f),{},onSize={_,up -> if(up)increases++ else decreases++ })
        } }
        composeRule.onNodeWithTag("writing_size_plus").assertIsEnabled().performClick()
        composeRule.onNodeWithTag("writing_size_minus").assertIsEnabled().performClick()
        assertEquals(1,increases);assertEquals(1,decreases)
    }

    @Test fun transparencyUsesAnAccessibleSelectedCheckerboardAction() {
        var clicks=0
        composeRule.setContent { MaterialTheme { TransparentBackgroundButton(true) { clicks++ } } }
        composeRule.onNodeWithContentDescription("Transparent").assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("text_background_transparent").assertIsSelected()
        assertEquals(1,clicks)
    }

    @Test fun writingSettingsAnchorUnderTheToolbarAndKeepNumericEntry() {
        val state=mutableStateOf(EditorUiState(isLoading=false,document=DocumentFactory.blankA4("doc","page","layer",0)))
        composeRule.setContent { MaterialTheme {
            EditorScreen(state.value,onBack={},onSelectTool={},onSelectPenSize={},onSelectEraserSize={},
                onStrokeCompleted={false},onStrokesErased={false},onPreviousPage={},onNextPage={},onAddPage={},
                onDeletePage={},onConfirmPageDeletion={},onDismissPageDeletion={},onChangeBackground={},onUndo={},
                onRetrySave={},showInkSurface=false,onWritingStyle={state.value=state.value.copy(writingStyle=it)})
        } }
        composeRule.onNodeWithTag("writing_tool").performTouchInput { longClick() }
        val toolbar=composeRule.onNodeWithTag("editor_toolbar").fetchSemanticsNode().boundsInRoot
        val menu=composeRule.onNodeWithTag("tool_menu").fetchSemanticsNode().boundsInRoot
        assertTrue("Writing menu must stay immediately below the toolbar",kotlin.math.abs(menu.top-toolbar.bottom)<2f)
        composeRule.onNodeWithTag("writing_size_input").performClick().performTextReplacement("18.5")
        assertEquals(18.5f,state.value.writingStyle.sizePoints,0f)
    }

    @Test fun pinnedStripScrollsToEveryColorUses48DpTargetsAndTracksRecolorContext() {
        val colors=(1..12).map { 0xFF000000.toInt() or it }
        val state=mutableStateOf(PenColorState(PenColorPreferences(favorites=colors,recent=emptyList())))
        val selection=mutableStateOf(false)
        val slots=mutableStateOf(3)
        var chosen:Int?=null
        composeRule.setContent { MaterialTheme {
            PinnedColorStrip(state.value,slots.value,colors[0],selection.value) { chosen=it }
        } }
        val strip=composeRule.onNodeWithTag("pinned_color_strip").fetchSemanticsNode().boundsInRoot
        val first=composeRule.onNodeWithTag("pinned_color_000001").fetchSemanticsNode().boundsInRoot
        assertEquals(first.width*3,strip.width);assertEquals(first.width,first.height)
        composeRule.onNodeWithTag("pinned_color_strip").performTouchInput { swipeLeft() }
        assertNull(chosen)
        composeRule.onNodeWithTag("pinned_color_000001").performScrollTo().assertIsSelected().performClick()
        assertEquals(colors[0],chosen)
        composeRule.onNodeWithTag("pinned_color_00000C").performScrollTo().performClick()
        assertEquals(colors[11],chosen)
        slots.value=4
        assertEquals(first.width*4,composeRule.onNodeWithTag("pinned_color_strip").fetchSemanticsNode().boundsInRoot.width)
        selection.value=true
        composeRule.onNodeWithContentDescription("Recolor selected strokes #00000C").assertIsDisplayed()
        state.value=state.value.copy(isLoading=true)
        composeRule.onNodeWithTag("pinned_color_00000C").assertIsNotEnabled()
    }

    @Test fun penWidthAndHighlighterChoicesAreIndependent() {
        val state = mutableStateOf(EditorUiState(isLoading=false, document=DocumentFactory.blankA4("doc","page","layer",0)))
        composeRule.setContent { MaterialTheme {
            EditorScreen(state.value,onBack={},onSelectTool={state.value=state.value.copy(selectedTool=it)},
                onSelectPenSize={},onSelectEraserSize={},onStrokeCompleted={false},onStrokesErased={false},
                onPreviousPage={},onNextPage={},onAddPage={},onDeletePage={},onConfirmPageDeletion={},
                onDismissPageDeletion={},onChangeBackground={},onUndo={},onRetrySave={},showInkSurface=false,
                onSelectPenColor={ state.value=state.value.copy(penColors=state.value.penColors.selectColor(DrawingColorTarget.HIGHLIGHTER,it)) },
                onWritingOptions={ state.value=state.value.copy(penColors=state.value.penColors.copy(writing=it)) })
        } }
        composeRule.onNodeWithTag("pen_tool").performTouchInput { longClick() }
        composeRule.onNodeWithText("Fixed width").assertDoesNotExist()
        composeRule.onNodeWithTag("stroke_settings").performScrollTo().performClick()
        composeRule.onNodeWithText("Fixed width").performScrollTo().performClick()
        composeRule.onNodeWithTag("pen_tool").performClick()
        composeRule.onNodeWithTag("highlighter_tool").performTouchInput { longClick() }
        composeRule.onNodeWithTag("stroke_settings").performScrollTo().performClick()
        composeRule.onNodeWithText("Line style").assertDoesNotExist()
        composeRule.onNodeWithText("Magic").performScrollTo().performClick()
        composeRule.onNodeWithTag("magic_indicator").assertExists()
        composeRule.onNodeWithText("Pressure").performScrollTo().performClick()
        assertTrue(!state.value.penColors.writing.highlighterFixed)
        composeRule.onNodeWithTag("highlight_55CFFF").performScrollTo().performClick()
        assertEquals(InkTool.HIGHLIGHTER,state.value.selectedTool)
        assertTrue(state.value.penColors.writing.fixedWidth)
        assertEquals(0x7F55CFFF,state.value.penColors.writing.highlighterArgb)
        composeRule.onNodeWithTag("custom_color").performScrollTo().performClick()
        composeRule.onNodeWithTag("color_hex").performScrollTo().performTextReplacement("123456")
        composeRule.onNodeWithTag("apply_custom_color").performClick()
        composeRule.onNodeWithTag("color_123456").performScrollTo().assertIsSelected()
        assertEquals(0x7F123456,state.value.penColors.writing.highlighterArgb)
        assertEquals(0xFF000000.toInt(),state.value.penColors.colors.selectedArgb)
    }

    @Test fun toolbarPinsSitBetweenPenAndEraserAndDisappearWhenUnpinned() {
        val state=mutableStateOf(EditorUiState(isLoading=false,document=DocumentFactory.blankA4("doc","page","layer",0),
            penColors=PenColorState(PenColorPreferences(favorites=PenColorPreferences.INITIAL_FAVORITES,recent=emptyList()))))
        var chosen:Int?=null
        composeRule.setContent { MaterialTheme {
            EditorScreen(state.value,onBack={},onSelectTool={},onSelectPenSize={},onSelectEraserSize={},
                onStrokeCompleted={false},onStrokesErased={false},onPreviousPage={},onNextPage={},onAddPage={},
                onDeletePage={},onConfirmPageDeletion={},onDismissPageDeletion={},onChangeBackground={},onUndo={},
                onRetrySave={},showInkSurface=false,onSelectPenColor={chosen=it})
        } }
        val pen=composeRule.onNodeWithTag("pen_tool").fetchSemanticsNode().boundsInRoot
        val strip=composeRule.onNodeWithTag("pinned_color_strip").fetchSemanticsNode().boundsInRoot
        val eraser=composeRule.onNodeWithTag("eraser_tool").fetchSemanticsNode().boundsInRoot
        assertEquals(pen.top,strip.top);assertEquals(pen.top,eraser.top)
        assertTrue(pen.right<=strip.left && strip.right<=eraser.left)
        composeRule.onNodeWithTag("pinned_color_C62828").performClick()
        assertEquals(0xFFC62828.toInt(),chosen)
        state.value=state.value.copy(penColors=PenColorState(PenColorPreferences(favorites=emptyList())))
        composeRule.onNodeWithTag("pinned_color_strip").assertDoesNotExist()
    }

    @Test fun redoStaysBesideUndoAndHistoryReviewUsesTheExplicitAction() {
        val history=com.andyvale.notetaking.core.document.HistorySummary(1,
            com.andyvale.notetaking.core.document.HistoryScope(requiresConfirmation=true))
        val state=mutableStateOf(EditorUiState(isLoading=false,document=DocumentFactory.blankA4("doc","page","layer",0),
            canUndo=true,canRedo=true,pendingHistory=HistoryNotice(com.andyvale.notetaking.core.document.HistoryDirection.UNDO,history)))
        var redo=0;var confirm=0;var go=0
        composeRule.setContent { MaterialTheme {
            EditorScreen(state.value,onBack={},onSelectTool={},onSelectPenSize={},onSelectEraserSize={},
                onStrokeCompleted={false},onStrokesErased={false},onPreviousPage={},onNextPage={},onAddPage={},
                onDeletePage={},onConfirmPageDeletion={},onDismissPageDeletion={},onChangeBackground={},onUndo={},
                onRetrySave={},showInkSurface=false,onRedo={redo++},onConfirmHistory={confirm++},onGoToHistoryPage={go++})
        } }
        val undo=composeRule.onNodeWithTag("undo").fetchSemanticsNode().boundsInRoot
        val redoBounds=composeRule.onNodeWithTag("redo").fetchSemanticsNode().boundsInRoot
        assertEquals(undo.top,redoBounds.top);assertEquals(undo.right,redoBounds.left)
        composeRule.onNodeWithTag("redo").performClick();assertEquals(1,redo)
        composeRule.onNodeWithTag("history_action").performClick();assertEquals(1,confirm)
        state.value=state.value.copy(pendingHistory=HistoryNotice(com.andyvale.notetaking.core.document.HistoryDirection.UNDO,
            history.copy(scope=com.andyvale.notetaking.core.document.HistoryScope(setOf("page"))),"page"))
        composeRule.onNodeWithText("Go to page").performClick();assertEquals(1,go);assertEquals(1,confirm)
    }

    @Test
    fun contextualColorMenuShowsMixedStateAndDoesNotOfferPenFavoriteMutation() {
        var chosen:Int?=null
        val color=mutableStateOf<Int?>(null)
        composeRule.setContent { MaterialTheme {
            androidx.compose.foundation.layout.Column {
                PenColorMenu(PenColorState(colors=PenColorPreferences()),{ chosen=it;color.value=it },{}, {},
                    selectionActive=true,selectionColor=color.value)
            }
        } }
        composeRule.onNodeWithText("Selected strokes · Mixed colors").assertIsDisplayed()
        composeRule.onNodeWithTag("toggle_favorite_color").assertDoesNotExist()
        composeRule.onNodeWithTag("color_000000").performClick()
        assertEquals(0xFF000000.toInt(),chosen)
        composeRule.onNodeWithText("Selected strokes · Color").assertIsDisplayed()
    }

    @Test
    fun lassoTapSelectsAndLongPressOpensIndependentSessionSettings() {
        val state=mutableStateOf(EditorUiState(isLoading=false,
            document=DocumentFactory.blankA4("doc","page","layer",0),selectedStrokeIds=setOf("kept")))
        composeRule.setContent { MaterialTheme {
            EditorScreen(state.value,onBack={},onSelectTool={ state.value=state.value.copy(selectedTool=it) },
                onSelectPenSize={},onSelectEraserSize={},onStrokeCompleted={false},onStrokesErased={false},
                onPreviousPage={},onNextPage={},onAddPage={},onDeletePage={},onConfirmPageDeletion={},
                onDismissPageDeletion={},onChangeBackground={},onUndo={},onRetrySave={},showInkSurface=false,
                onLassoSettings={ state.value=state.value.copy(lassoSettings=it) })
        } }
        val pen=composeRule.onNodeWithTag("pen_tool").fetchSemanticsNode().boundsInRoot
        val eraser=composeRule.onNodeWithTag("eraser_tool").fetchSemanticsNode().boundsInRoot
        val lasso=composeRule.onNodeWithTag("lasso_tool").fetchSemanticsNode().boundsInRoot
        val undo=composeRule.onNodeWithTag("undo").fetchSemanticsNode().boundsInRoot
        assertEquals(pen.width,lasso.width)
        assertTrue(lasso.left>eraser.left && (undo.top>lasso.top || undo.left>lasso.left))
        composeRule.onNodeWithTag("lasso_tool").performClick().assertIsSelected()
        composeRule.onNodeWithTag("tool_menu").assertDoesNotExist()
        composeRule.onNodeWithTag("lasso_tool").performTouchInput { longClick() }
        composeRule.onNodeWithTag("lasso_rectangle").assertIsSelected()
        composeRule.onNodeWithTag("lasso_inclusive").assertIsSelected()
        composeRule.onNodeWithTag("lasso_freehand").performClick().assertIsSelected()
        composeRule.onNodeWithTag("lasso_exclusive").performClick().assertIsSelected()
        composeRule.onNodeWithTag("lasso_tool").performTouchInput { longClick() }
        composeRule.onNodeWithTag("tool_menu").assertIsDisplayed()
        assertEquals(setOf("kept"),state.value.selectedStrokeIds)
    }

    @Test
    fun fullFavoriteQueueDisablesAddingButAllowsUnpinning() {
        val pinned = (1..12).map { it or 0xFF000000.toInt() }
        val state = mutableStateOf(PenColorState(colors = PenColorPreferences(
            selectedArgb = 0xFFABCDEF.toInt(), favorites = pinned)))
        composeRule.setContent {
            MaterialTheme {
                androidx.compose.foundation.layout.Column { PenColorMenu(state.value,
                    onSelect = { state.value = state.value.copy(colors = state.value.colors.select(it)) },
                    onToggleFavorite = { state.value = state.value.copy(colors = state.value.colors.toggleFavorite(it)) },
                    onRetry = {}) }
            }
        }
        composeRule.onNodeWithTag("toggle_favorite_color").assertIsNotEnabled()
        composeRule.onNodeWithTag("color_000001").performClick()
        composeRule.onNodeWithTag("toggle_favorite_color").assertIsEnabled().performClick()
        assertEquals(pinned.drop(1), state.value.colors.favorites)
        composeRule.onNodeWithTag("toggle_favorite_color").assertIsEnabled().performClick()
        assertEquals(pinned.drop(1) + pinned.first(), state.value.colors.favorites)
    }

    @Test
    fun narrowToolbarWithLargeTextWrapsAndKeepsPageActionsReachable() {
        composeRule.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale = 1.5f)) {
                MaterialTheme {
                    Box(Modifier.width(360.dp).testTag("toolbar_test_frame")) {
                        CompactEditorToolbar(EditorUiState(isLoading = false,
                            document = DocumentFactory.blankA4("doc", "page", "layer", 0)),
                            pageIndex = 0, openTool = null, onOpenTool = {}, onBack = {}, onRename = {},
                            onSelectTool = {}, onSelectPenSize = {}, onSelectEraserSize = {},
                            onSelectPenColor = {}, onToggleFavoriteColor = {}, onRetryColors = {},
                            onPreviousPage = {}, onNextPage = {}, onAddPage = {}, onDeletePage = {},
                            onPaper = {}, onUndo = {}, onLassoSettings = {})
                    }
                }
            }
        }
        val frame = composeRule.onNodeWithTag("toolbar_test_frame").fetchSemanticsNode().boundsInRoot
        for (tag in listOf("pen_tool", "eraser_tool", "lasso_tool", "undo", "previous_page", "next_page", "add_page", "paper_settings", "delete_page")) {
            composeRule.onNodeWithTag(tag).assertIsDisplayed()
            val bounds = composeRule.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot
            assertTrue("$tag extends outside the narrow toolbar", bounds.left >= frame.left && bounds.right <= frame.right)
        }
        assertTrue(composeRule.onNodeWithTag("paper_settings").fetchSemanticsNode().boundsInRoot.top >
            composeRule.onNodeWithTag("pen_tool").fetchSemanticsNode().boundsInRoot.top)
    }

    @Test
    fun colorMenuPinsFavoritesValidatesCustomAndDismissesOnCanvasContact() {
        val state = mutableStateOf(EditorUiState(isLoading = false,
            document = DocumentFactory.blankA4("doc", "page", "layer", 0)))
        composeRule.setContent {
            MaterialTheme {
                EditorScreen(state.value, onBack = {}, onSelectTool = {}, onSelectPenSize = {},
                    onSelectEraserSize = {}, onStrokeCompleted = { false }, onStrokesErased = { false },
                    onPreviousPage = {}, onNextPage = {}, onAddPage = {}, onDeletePage = {},
                    onConfirmPageDeletion = {}, onDismissPageDeletion = {}, onChangeBackground = {},
                    onUndo = {}, onRetrySave = {}, showInkSurface = false,
                    onSelectPenColor = { color -> state.value = state.value.copy(penColors =
                        state.value.penColors.copy(colors = state.value.penColors.colors.select(color))) },
                    onToggleFavoriteColor = { color -> state.value = state.value.copy(penColors =
                        state.value.penColors.copy(colors = state.value.penColors.colors.toggleFavorite(color))) })
            }
        }
        composeRule.onNodeWithTag("pen_size_slider").assertDoesNotExist()
        composeRule.onNodeWithTag("pen_tool").performTouchInput { longClick() }
        composeRule.onNodeWithTag("color_1565C0").performScrollTo().performClick()
        composeRule.onNodeWithTag("toggle_favorite_color").performScrollTo().performClick()
        assertEquals(listOf(0xFF1565C0.toInt()), state.value.penColors.colors.favorites)
        composeRule.onNodeWithTag("custom_color").performScrollTo().performClick()
        composeRule.onNodeWithTag("color_hex").performScrollTo().performTextReplacement("GGGGGG")
        composeRule.onNodeWithTag("apply_custom_color").assertIsNotEnabled()
        composeRule.onNodeWithTag("color_hex").performScrollTo().performTextReplacement("123456")
        composeRule.onNodeWithTag("apply_custom_color").performClick()
        assertEquals(0xFF123456.toInt(), state.value.penColors.colors.selectedArgb)
        assertEquals(listOf(0xFF1565C0.toInt()), state.value.penColors.colors.favorites)
        composeRule.onNodeWithTag("editor_canvas").performTouchInput { click(bottomCenter) }
        composeRule.onNodeWithTag("tool_menu").assertDoesNotExist()
        composeRule.onNodeWithTag("pen_tool").performTouchInput { longClick() }
        composeRule.onNodeWithTag("pen_tool").performTouchInput { longClick() }
        composeRule.onNodeWithTag("tool_menu").assertIsDisplayed()
        composeRule.onNodeWithTag("pen_tool").performClick()
        composeRule.onNodeWithTag("tool_menu").assertDoesNotExist()
    }

    @Test
    fun eraserModeChoicesKeepToolbarFixedAndRestoreEachSliderValue() {
        val state = mutableStateOf(EditorUiState(isLoading = false,
            document = DocumentFactory.blankA4("doc", "page", "layer", 0),
            eraserSize = EraserSize(20), regularEraserSize = EraserSize(42)))
        composeRule.setContent {
            MaterialTheme {
                EditorScreen(state = state.value, onBack = {},
                    onSelectTool = { state.value = state.value.copy(selectedTool = it, eraserTool = it) },
                    onSelectPenSize = {}, onSelectEraserSize = {},
                    onStrokeCompleted = { false }, onStrokesErased = { false },
                    onPreviousPage = {}, onNextPage = {}, onAddPage = {}, onDeletePage = {},
                    onConfirmPageDeletion = {}, onDismissPageDeletion = {},
                    onChangeBackground = {}, onUndo = {}, onRetrySave = {}, showInkSurface = false)
            }
        }
        composeRule.onNodeWithContentDescription("Stroke eraser").assertIsDisplayed()
        composeRule.onNodeWithTag("eraser_size_slider").assertDoesNotExist()
        composeRule.onNodeWithTag("eraser_tool").performTouchInput { longClick() }
        composeRule.onNodeWithText("Eraser size: 20").assertIsDisplayed()
        val toolbarTags = listOf("pen_tool", "eraser_tool", "lasso_tool", "undo", "previous_page", "next_page", "add_page", "paper_settings", "delete_page")
        val positions = toolbarTags.associateWith { composeRule.onNodeWithTag(it).fetchSemanticsNode().boundsInRoot }
        composeRule.onNodeWithTag("regular_eraser_mode").performClick()
        composeRule.onNodeWithTag("eraser_tool").assertIsSelected()
        composeRule.onNodeWithText("Eraser size: 42").assertIsDisplayed()
        assertEquals(positions, toolbarTags.associateWith { composeRule.onNodeWithTag(it).fetchSemanticsNode().boundsInRoot })
        composeRule.onNodeWithContentDescription("Regular eraser").assertIsDisplayed()
        composeRule.onNodeWithTag("regular_eraser_mode").assertIsSelected()
        composeRule.onNodeWithTag("stroke_eraser_mode").performClick()
        composeRule.onNodeWithTag("eraser_tool").assertIsSelected()
        composeRule.onNodeWithText("Eraser size: 20").assertIsDisplayed()
        assertEquals(positions, toolbarTags.associateWith { composeRule.onNodeWithTag(it).fetchSemanticsNode().boundsInRoot })
    }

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
        composeRule.onNodeWithTag("pen_size_slider").assertDoesNotExist()
        composeRule.onNodeWithTag("pen_tool").performTouchInput { longClick() }
        composeRule.onNodeWithText("Pen size: 10").assertIsDisplayed()
        composeRule.onNodeWithTag("pen_size_slider").performSemanticsAction(
            SemanticsActions.SetProgress,
        ) { setProgress -> setProgress(75f) }
        composeRule.onNodeWithTag("eraser_tool").performTouchInput { longClick() }
        composeRule.onNodeWithTag("eraser_size_slider").performSemanticsAction(
            SemanticsActions.SetProgress,
        ) { setProgress -> setProgress(27f) }
        composeRule.onNodeWithText("1/1").assertIsDisplayed()
        composeRule.onNodeWithTag("paper_settings").performClick()
        composeRule.onNodeWithText("Blank").assertIsSelected()
        composeRule.onNodeWithText("Cancel").performClick()
        composeRule.onNodeWithTag("add_page").performClick()
        composeRule.onNodeWithTag("undo").performClick()

        assertEquals(InkTool.STROKE_ERASER, selectedTool)
        assertEquals(PenSize(75), selectedPenSize)
        assertEquals(EraserSize(27), selectedEraserSize)
        assertEquals(1, addPageCount)
        assertEquals(1, undoCount)
    }
}
