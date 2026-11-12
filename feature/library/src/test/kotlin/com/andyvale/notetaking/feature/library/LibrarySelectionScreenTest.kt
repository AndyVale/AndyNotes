package com.andyvale.notetaking.feature.library

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import com.andyvale.notetaking.core.contracts.LibraryDeletionSummary
import com.andyvale.notetaking.core.contracts.LibrarySelection
import com.andyvale.notetaking.core.document.DocumentSummary
import com.andyvale.notetaking.core.document.LibraryDocument
import com.andyvale.notetaking.core.document.LibraryFolder
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35], qualifiers = "w400dp-h800dp")
class LibrarySelectionScreenTest {
    @get:Rule val rule = createComposeRule()
    private val a = LibraryItemKey("a", true)
    private val b = LibraryItemKey("b", true)
    private val n1 = LibraryItemKey("n1", false)
    private val n2 = LibraryItemKey("n2", false)
    private val initial = LibraryUiState(false, folders = listOf(
        LibraryFolder("a", "A", null, 0), LibraryFolder("b", "B", null, 0)), documents = listOf(
        LibraryDocument(DocumentSummary("n1", "First note", 0, 0), null),
        LibraryDocument(DocumentSummary("n2", "Second note", 0, 0), null)))
    private val state = mutableStateOf(initial)
    private var opens = 0
    private var confirms = 0
    private val moves = mutableListOf<Pair<LibrarySelection, String?>>()

    @Test fun holdSelectsBeforeReleaseAndTapsToggleInsteadOfOpeningRenamingOrDeleting() {
        screen()
        rule.onNodeWithTag("folder_a").performTouchInput { down(center) }
        rule.mainClock.advanceTimeBy(700)
        rule.onNodeWithText("1 selected").assertIsDisplayed()
        rule.onNodeWithTag("folder_a").performTouchInput { up() }
        rule.onNodeWithText("1 selected").assertIsDisplayed()
        rule.onNodeWithTag("folder_a").assertIsSelected()
        rule.onNodeWithTag("select_note_n1").assertIsDisplayed()
        rule.onNodeWithTag("delete_folder_a").assertDoesNotExist()
        rule.onNodeWithTag("title_note_n1").performClick()
        rule.onNodeWithText("2 selected").assertIsDisplayed()
        rule.onNodeWithTag("note_n1").performTouchInput { click() }
        rule.onNodeWithText("1 selected").assertIsDisplayed()
        rule.onNodeWithTag("select_folder_a").performClick()
        rule.onNodeWithText("0 selected").assertIsDisplayed()
        rule.onNodeWithTag("delete_selected").assertIsNotEnabled()
        assertEquals(0, opens)
        rule.onNodeWithTag("cancel_selection").performClick()
        rule.onNodeWithTag("selection_toolbar").assertDoesNotExist()
        rule.onNodeWithTag("folder_a").performClick()
        assertEquals(1, opens)
    }

    @Test fun forwardReverseAndCanceledRangePreserveEarlierSelections() {
        state.value = initial.copy(isSelecting = true, selectedItems = setOf(a))
        screen()
        val grid = rule.onNodeWithTag("library_grid").fetchSemanticsNode().boundsInRoot
        fun point(tag: String): Offset = rule.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot.center - grid.topLeft
        val start = point("folder_b")
        val end = point("note_n2")
        rule.onNodeWithTag("library_grid").performTouchInput {
            down(start); moveTo(end, 100)
        }
        rule.runOnIdle { assertEquals(setOf(a, b, n1, n2), state.value.selectedItems) }
        rule.onNodeWithTag("library_grid").performTouchInput { moveTo(start, 100); up() }
        rule.runOnIdle { assertEquals(setOf(a, b), state.value.selectedItems) }
        rule.onNodeWithTag("library_grid").performTouchInput { down(start); moveTo(end, 100); cancel() }
        rule.runOnIdle { assertEquals(setOf(a, b), state.value.selectedItems) }
    }

    @Test fun selectedGroupHasAnAccessibleMovePickerWithWholeGroupValidation() {
        screen(narrow = true)
        rule.onNodeWithTag("folder_a").performTouchInput { down(center) }
        rule.mainClock.advanceTimeBy(700)
        rule.onNodeWithTag("folder_a").performTouchInput { up() }
        rule.onNodeWithTag("title_note_n1").performClick()
        rule.onNodeWithTag("move_selected").assertIsDisplayed().performClick()
        rule.onNode(hasText("A") and hasAnyAncestor(isDialog())).assertIsNotEnabled()
        rule.onNode(hasText("Notes (root)") and hasAnyAncestor(isDialog())).assertIsNotEnabled()
        rule.onNode(hasText("Cancel") and hasAnyAncestor(isDialog())).performClick()
        rule.onNodeWithText("2 selected").assertIsDisplayed()
        rule.onNodeWithTag("move_selected").performClick()
        rule.onNode(hasText("B") and hasAnyAncestor(isDialog())).assertIsEnabled().performClick()
        assertEquals(listOf(LibrarySelection(null, setOf("a"), setOf("n1")) to "b"), moves)
        rule.onNode(isDialog()).assertDoesNotExist()
    }

    @Test fun holdingSelectedIconBeforeMovingDoesNotTurnIntoRangeSelection() {
        state.value = initial.copy(isSelecting = true, selectedItems = setOf(a, n1))
        screen()
        val grid = rule.onNodeWithTag("library_grid").fetchSemanticsNode().boundsInRoot
        val start = rule.onNodeWithTag("folder_a").fetchSemanticsNode().boundsInRoot.center - grid.topLeft
        val end = rule.onNodeWithTag("note_n2").fetchSemanticsNode().boundsInRoot.center - grid.topLeft
        rule.onNodeWithTag("library_grid").performTouchInput { down(start) }
        rule.mainClock.advanceTimeBy(700)
        rule.onNodeWithTag("library_grid").performTouchInput { moveTo(end, 100); up() }
        rule.runOnIdle { assertEquals(setOf(a, n1), state.value.selectedItems) }
        rule.onNodeWithText("2 selected").assertIsDisplayed()
    }

    @Test fun cancelingBeforeHoldAndMovingBeforeTimeoutDoNotSelectOrOpen() {
        screen()
        rule.onNodeWithTag("folder_a").performTouchInput { down(center); advanceEventTime(100); cancel() }
        rule.onNodeWithTag("selection_toolbar").assertDoesNotExist()
        rule.onNodeWithTag("folder_a").performTouchInput {
            down(center); moveBy(Offset(40f, 0f), 50); up()
        }
        rule.onNodeWithTag("selection_toolbar").assertDoesNotExist()
        assertEquals(0, opens)
    }

    @Test fun selectAllIncludesEveryCurrentItemAndAllowsIndividualDeselection() {
        state.value = initial.copy(isSelecting = true, selectedItems = setOf(a))
        screen(narrow = true)
        rule.onNodeWithTag("select_all").assertIsDisplayed().performClick()
        rule.onNodeWithText("4 selected").assertIsDisplayed()
        rule.onNodeWithTag("note_n1").performClick()
        rule.onNodeWithText("3 selected").assertIsDisplayed()
        rule.onNodeWithTag("cancel_selection").assertIsDisplayed()
    }

    @Test fun bulkConfirmationShowsEntireContentsAndCancelKeepsSelection() {
        val summary = LibraryDeletionSummary(LibrarySelection(null, setOf("a"), setOf("n1")),
            setOf("a", "nested"), setOf("n1", "inside", "deep"))
        state.value = initial.copy(isSelecting = true, selectedItems = setOf(a, n1), pendingBulkDeletion = summary)
        screen()
        rule.onNodeWithText("Delete 2 selected items, including 3 notes and 2 folders? Folder contents are included. This cannot be undone.").assertIsDisplayed()
        rule.onNode(hasText("Cancel") and hasAnyAncestor(isDialog())).performClick()
        rule.onNodeWithText("2 selected").assertIsDisplayed()
        assertEquals(0, confirms)
        rule.runOnIdle { state.value = state.value.copy(pendingBulkDeletion = summary) }
        rule.onNodeWithTag("confirm_delete_selected").performClick()
        assertEquals(1, confirms)
    }

    @Test fun selectionScrollsAtEdgeToReachItemsBeyondInitialViewport() {
        val documents = (0..39).map { LibraryDocument(DocumentSummary("long-$it", "Note $it", 0, 0), null) }
        state.value = initial.copy(folders = emptyList(), documents = documents, isSelecting = true,
            selectedItems = setOf(LibraryItemKey("long-0", false)))
        screen(narrow = true)
        val grid = rule.onNodeWithTag("library_grid").fetchSemanticsNode().boundsInRoot
        val start = rule.onNodeWithTag("note_long-1").fetchSemanticsNode().boundsInRoot.center - grid.topLeft
        rule.mainClock.autoAdvance = false
        try {
            rule.onNodeWithTag("library_grid").performTouchInput {
                down(start); moveTo(Offset(start.x, grid.height - 4f), 100)
            }
            val countBefore = state.value.selectedItems.size
            rule.mainClock.advanceTimeBy(1_500)
            val countAfter = state.value.selectedItems.size
            rule.onNodeWithTag("library_grid").performTouchInput { up() }
            assertTrue("Edge scrolling must extend the range beyond visible items: $countBefore -> $countAfter", countAfter > countBefore)
        } finally { rule.mainClock.autoAdvance = true }
    }

    private fun screen(narrow: Boolean = false) {
        rule.setContent { MaterialTheme {
            LibraryScreen(state.value, modifier = if (narrow) Modifier.requiredSize(400.dp, 500.dp) else Modifier, onCreateNote = {}, onCreateFolder = {}, onOpenFolder = { opens++ },
                onNavigateUp = {}, onOpenDocument = { opens++ }, onRenameDocument = { _, _ -> },
                onMoveDocument = { _, _ -> }, onDeleteDocument = {}, onConfirmDocumentDeletion = {},
                onDismissDocumentDeletion = {}, onDeleteFolder = {}, onConfirmFolderDeletion = {},
                onDismissFolderDeletion = {}, onRetry = {}, onAbout = {},
                onMoveItems = { group, target -> moves += group to target },
                onSelectAll = { state.value = state.value.copy(selectedItems = state.value.visibleItemKeys().toSet()) },
                onSelectItem = { state.value = state.value.copy(isSelecting = true, selectedItems = state.value.selectedItems + it) },
                onToggleSelection = { key -> state.value = state.value.copy(selectedItems =
                    if (key in state.value.selectedItems) state.value.selectedItems - key else state.value.selectedItems + key) },
                onSelectRange = { anchor, end, baseline -> state.value = state.value.copy(selectedItems =
                    if (end == null) baseline else librarySelectionRange(state.value.visibleItemKeys(), anchor, end, baseline)) },
                onClearSelection = { state.value = initial }, onConfirmSelectedDeletion = { confirms++ },
                onDismissSelectedDeletion = { state.value = state.value.copy(pendingBulkDeletion = null) })
        } }
    }
}
