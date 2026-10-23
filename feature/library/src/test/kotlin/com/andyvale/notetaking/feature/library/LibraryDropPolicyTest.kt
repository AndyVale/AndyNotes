package com.andyvale.notetaking.feature.library

import com.andyvale.notetaking.core.document.*
import org.junit.Assert.*
import org.junit.Test

class LibraryDropPolicyTest {
    private val state = LibraryUiState(isLoading = false, folders = listOf(
        LibraryFolder("a", "A", null, 0), LibraryFolder("b", "B", "a", 0),
        LibraryFolder("c", "C", "b", 0), LibraryFolder("other", "Other", null, 0)),
        documents = listOf(LibraryDocument(DocumentSummary("note", "Note", 0, 0), "b")))

    @Test fun foldersRejectSelfDescendantsMissingAndUnchangedDestinations() {
        val folder = LibraryDragItem("b", true)
        assertFalse(state.canDrop(folder, "b"))
        assertFalse(state.canDrop(folder, "c"))
        assertFalse(state.canDrop(folder, "a"))
        assertFalse(state.canDrop(folder, "missing"))
        assertTrue(state.canDrop(folder, null))
        assertTrue(state.canDrop(folder, "other"))
    }

    @Test fun notesMoveUpOrIntoFolder_butMissingSourcesAndBusyStateReject() {
        val note = LibraryDragItem("note", false)
        assertTrue(state.canDrop(note, "a"))
        assertTrue(state.canDrop(note, null))
        assertFalse(state.canDrop(note, "b"))
        assertFalse(state.canDrop(LibraryDragItem("missing", false), null))
        assertFalse(state.copy(isWorking = true).canDrop(note, "a"))
    }
}
