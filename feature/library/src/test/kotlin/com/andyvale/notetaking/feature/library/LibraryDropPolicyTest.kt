package com.andyvale.notetaking.feature.library

import com.andyvale.notetaking.core.contracts.LibrarySelection
import com.andyvale.notetaking.core.document.*
import org.junit.Assert.*
import org.junit.Test

class LibraryDropPolicyTest {
    private val state = LibraryUiState(isLoading = false, currentFolderId = "a", folders = listOf(
        LibraryFolder("a", "A", null, 0), LibraryFolder("b", "B", "a", 0),
        LibraryFolder("c", "C", "b", 0), LibraryFolder("other", "Other", null, 0)),
        documents = listOf(LibraryDocument(DocumentSummary("note", "Note", 0, 0), "a")))
    private val group = LibrarySelection("a", setOf("b"), setOf("note"))

    @Test fun groupRejectsAnySelectedFolderItsDescendantsMissingAndUnchangedDestinations() {
        for (destination in listOf("b", "c", "a", "missing")) assertFalse(state.canDrop(group, destination))
        assertTrue(state.canDrop(group, null))
        assertTrue(state.canDrop(group, "other"))
    }

    @Test fun allMembersMustStillBelongToTheCapturedSource() {
        assertFalse(state.canDrop(group.copy(documentIds = setOf("note", "missing")), null))
        assertFalse(state.canDrop(group.copy(folderIds = setOf("b", "c")), null))
        assertFalse(state.canDrop(group.copy(parentFolderId = "other"), null))
        assertFalse(state.copy(currentFolderId = "other").canDrop(group, null))
        assertFalse(state.copy(isWorking = true).canDrop(group, null))
        assertFalse(state.copy(isLoading = true).canDrop(group, null))
        assertFalse(state.canDrop(LibrarySelection("a", emptySet(), emptySet()), null))
    }

    @Test fun captureFreezesSelectedGroupButAnUnselectedAnchorDoesNotMoveOtherItems() {
        val folder = LibraryItemKey("b", true)
        val note = LibraryItemKey("note", false)
        val selecting = state.copy(isSelecting = true, selectedItems = setOf(folder, note))
        assertEquals(group, selecting.dragSelection(note))
        assertEquals(LibrarySelection("a", setOf("b"), emptySet()),
            state.copy(isSelecting = true, selectedItems = setOf(note)).dragSelection(folder))
        assertNull(selecting.dragSelection(LibraryItemKey("missing", false)))
        assertNull(selecting.copy(isWorking = true).dragSelection(folder))
        val captured = selecting.dragSelection(folder)!!
        assertEquals(group, captured)
        assertFalse(selecting.copy(documents = emptyList()).canDrop(captured, null))
    }

    @Test fun aFolderAndNoteWithTheSameRawIdRemainDistinct() {
        val note = state.documents.single().copy(summary = DocumentSummary("b", "Same id", 0, 0))
        val selected = state.copy(documents = listOf(note), isSelecting = true,
            selectedItems = setOf(LibraryItemKey("b", true), LibraryItemKey("b", false)))
        assertEquals(LibrarySelection("a", setOf("b"), setOf("b")), selected.dragSelection(LibraryItemKey("b", false)))
        assertTrue(selected.canDrop(selected.dragSelection(LibraryItemKey("b", false))!!, null))
    }
}
