package com.andyvale.notetaking.feature.library

import com.andyvale.notetaking.core.contracts.LibrarySelection
import com.andyvale.notetaking.core.contracts.LibraryDeletionSummary
import com.andyvale.notetaking.core.contracts.DeleteLibraryItemsOutcome
import com.andyvale.notetaking.core.contracts.CreateDocumentOutcome
import com.andyvale.notetaking.core.contracts.DeleteDocumentOutcome
import com.andyvale.notetaking.core.contracts.DeleteFolderOutcome
import com.andyvale.notetaking.core.contracts.DocumentRepository
import com.andyvale.notetaking.core.contracts.FolderDeletionSummary
import com.andyvale.notetaking.core.contracts.LibraryMutationOutcome
import com.andyvale.notetaking.core.contracts.LibraryState
import com.andyvale.notetaking.core.contracts.OpenDocumentOutcome
import com.andyvale.notetaking.core.document.LibraryFolder
import com.andyvale.notetaking.core.document.DocumentSummary
import com.andyvale.notetaking.core.document.LibraryDocument
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class LibraryViewModelTest {
    private val dispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test fun moveFreezesWholeSelectionAndClearsItOnlyAfterSuccess() = runTest(dispatcher.scheduler) {
        val folder = LibraryItemKey("source", true)
        val note = LibraryItemKey("note", false)
        val repo = FakeRepository(LibraryState(false, folders = listOf(
            LibraryFolder("source", "Source", null, 0), LibraryFolder("target", "Target", null, 0)),
            documents = listOf(LibraryDocument(DocumentSummary("note", "Note", 0, 0), null))))
        val vm = LibraryViewModel(repo); runCurrent()
        vm.selectItem(folder); vm.selectItem(note)
        val captured = LibrarySelection(null, setOf("source"), setOf("note"))
        repo.moveOutcome = LibraryMutationOutcome.Failed("Write failed")
        vm.moveItems(captured, "target")
        assertTrue(vm.uiState.value.isWorking)
        vm.moveItems(captured, "target") // Repeated drop cannot submit another transaction.
        runCurrent()
        assertEquals(listOf(captured to "target"), repo.moveCalls)
        assertEquals(setOf(folder, note), vm.uiState.value.selectedItems)
        assertEquals("Write failed", vm.uiState.value.errorMessage)
        repo.moveOutcome = LibraryMutationOutcome.Completed
        vm.moveItems(captured, "target"); runCurrent()
        assertEquals(2, repo.moveCalls.size)
        assertFalse(vm.uiState.value.isSelecting)
        assertTrue(vm.uiState.value.selectedItems.isEmpty())
        assertNull(vm.uiState.value.errorMessage)
    }

    @Test fun invalidOrStaleGroupNeverStartsAMove() = runTest(dispatcher.scheduler) {
        val repo = FakeRepository(LibraryState(false, folders = listOf(
            LibraryFolder("a", "A", null, 0), LibraryFolder("nested", "Nested", "a", 0))))
        val vm = LibraryViewModel(repo); runCurrent(); vm.selectItem(LibraryItemKey("a", true))
        val captured = LibrarySelection(null, setOf("a"), emptySet())
        vm.moveItems(captured, "nested"); vm.moveItems(captured, "a")
        vm.moveItems(captured.copy(documentIds = setOf("missing")), "nested")
        runCurrent()
        assertTrue(repo.moveCalls.isEmpty())
        assertEquals(setOf(LibraryItemKey("a", true)), vm.uiState.value.selectedItems)
    }

    @Test
    fun createNote_usesCurrentlyOpenFolder() = runTest(dispatcher.scheduler) {
        val folder = LibraryFolder("physics", "Physics", null, 0)
        val repository = FakeRepository(
            LibraryState(isLoading = false, folders = listOf(folder)),
        )
        val viewModel = LibraryViewModel(repository)
        runCurrent()

        viewModel.openFolder(folder.id)
        viewModel.createNote()
        runCurrent()

        assertEquals(folder.id, repository.createdInFolderId)
    }

    @Test
    fun nonEmptyDeletion_requiresConfirmationBeforeSecondRepositoryCall() =
        runTest(dispatcher.scheduler) {
            val deletion = FolderDeletionSummary("folder", "Folder", 2, 1)
            val repository = FakeRepository(LibraryState(isLoading = false)).apply {
                deleteOutcomes += DeleteFolderOutcome.ConfirmationRequired(deletion)
                deleteOutcomes += DeleteFolderOutcome.Deleted()
            }
            val viewModel = LibraryViewModel(repository)
            runCurrent()

            viewModel.requestFolderDeletion("folder")
            runCurrent()

            assertEquals(deletion, viewModel.uiState.value.pendingDeletion)
            assertEquals(listOf(false), repository.deleteConfirmations)

            viewModel.confirmFolderDeletion()
            runCurrent()

            assertNull(viewModel.uiState.value.pendingDeletion)
            assertEquals(listOf(false, true), repository.deleteConfirmations)
        }

    @Test
    fun noteDeletion_requiresConfirmationBeforeRepositoryCall() =
        runTest(dispatcher.scheduler) {
            val document = LibraryDocument(
                summary = DocumentSummary("document", "Physics", 1, 10),
                folderId = null,
            )
            val repository = FakeRepository(
                LibraryState(isLoading = false, documents = listOf(document)),
            )
            val viewModel = LibraryViewModel(repository)
            runCurrent()

            viewModel.requestDocumentDeletion(document.summary.id)

            assertEquals(
                NoteDeletionSummary("document", "Physics"),
                viewModel.uiState.value.pendingNoteDeletion,
            )
            assertNull(repository.deletedDocumentId)

            viewModel.confirmDocumentDeletion()
            runCurrent()

            assertEquals("document", repository.deletedDocumentId)
            assertNull(viewModel.uiState.value.pendingNoteDeletion)
        }
    @Test fun selectionTogglesRangesAndClearsOnNavigationAndPrunesMissingItems() = runTest(dispatcher.scheduler) {
        val a = LibraryItemKey("a", true)
        val b = LibraryItemKey("b", true)
        val n = LibraryItemKey("n", false)
        val library = LibraryState(false, folders = listOf(LibraryFolder("a", "A", null, 0), LibraryFolder("b", "B", null, 0)),
            documents = listOf(LibraryDocument(DocumentSummary("n", "Note", 0, 0), null)))
        val repo = FakeRepository(library)
        val vm = LibraryViewModel(repo)
        runCurrent()
        vm.selectItem(a)
        vm.selectItem(LibraryItemKey("missing", true))
        assertEquals(setOf(a), vm.uiState.value.selectedItems)
        vm.selectRange(b, n, setOf(a))
        assertEquals(setOf(a, b, n), vm.uiState.value.selectedItems)
        vm.selectRange(b, b, setOf(a))
        assertEquals(setOf(a, b), vm.uiState.value.selectedItems)
        vm.selectRange(b, null, setOf(a)) // A canceled swipe restores its baseline.
        assertEquals(setOf(a), vm.uiState.value.selectedItems)
        vm.toggleSelection(a)
        assertTrue(vm.uiState.value.isSelecting)
        assertTrue(vm.uiState.value.selectedItems.isEmpty())
        vm.openFolder("a")
        assertFalse(vm.uiState.value.isSelecting)
        vm.selectItem(n) // Not a direct child of A.
        assertTrue(vm.uiState.value.selectedItems.isEmpty())
        vm.navigateUp()
        vm.selectItem(n)
        repo.libraryState.value = library.copy(documents = emptyList())
        runCurrent()
        assertTrue(vm.uiState.value.selectedItems.isEmpty())
        vm.selectItem(a)
        vm.clearSelection()
        assertFalse(vm.uiState.value.isSelecting)
    }

    @Test fun selectAllUsesCurrentDirectoryIncludingOffscreenItemsAndExcludesDescendants() = runTest(dispatcher.scheduler) {
        val docs = (0..49).map { LibraryDocument(DocumentSummary("note-$it", "Note $it", 0, 0), "a") }
        val repo = FakeRepository(LibraryState(false, folders = listOf(
            LibraryFolder("a", "A", null, 0), LibraryFolder("child", "Child", "a", 0),
            LibraryFolder("nested", "Nested", "child", 0)), documents = docs +
            LibraryDocument(DocumentSummary("deep", "Deep", 0, 0), "child")))
        val vm = LibraryViewModel(repo)
        runCurrent()
        vm.openFolder("a")
        vm.selectItem(LibraryItemKey("child", true))
        vm.selectAll()
        assertEquals(51, vm.uiState.value.selectedItems.size)
        assertTrue(LibraryItemKey("nested", true) !in vm.uiState.value.selectedItems)
        assertTrue(LibraryItemKey("deep", false) !in vm.uiState.value.selectedItems)
        vm.toggleSelection(LibraryItemKey("note-0", false))
        assertEquals(50, vm.uiState.value.selectedItems.size)
        vm.clearSelection()
        vm.selectAll()
        assertTrue(vm.uiState.value.selectedItems.isEmpty())
    }

    @Test fun bulkDeletionConfirmsKeepsSelectionOnCancelOrFailureAndClearsAfterSuccess() = runTest(dispatcher.scheduler) {
        val folder = LibraryFolder("a", "A", null, 0)
        val key = LibraryItemKey("a", true)
        val repo = FakeRepository(LibraryState(false, folders = listOf(folder)))
        val vm = LibraryViewModel(repo)
        runCurrent()
        vm.selectItem(key)
        val summary = LibraryDeletionSummary(LibrarySelection(null, setOf("a")), setOf("a", "child"), setOf("nested"))
        repo.bulkOutcomes += DeleteLibraryItemsOutcome.ConfirmationRequired(summary)
        vm.requestSelectedDeletion()
        vm.requestSelectedDeletion() // Busy state prevents duplicate requests.
        runCurrent()
        assertEquals(1, repo.bulkCalls.size)
        assertEquals(summary, vm.uiState.value.pendingBulkDeletion)
        vm.dismissSelectedDeletion()
        assertEquals(setOf(key), vm.uiState.value.selectedItems)
        repo.bulkOutcomes += DeleteLibraryItemsOutcome.ConfirmationRequired(summary)
        vm.requestSelectedDeletion(); runCurrent()
        repo.bulkOutcomes += DeleteLibraryItemsOutcome.Failed("Nothing deleted")
        vm.confirmSelectedDeletion(); runCurrent()
        assertEquals("Nothing deleted", vm.uiState.value.errorMessage)
        assertEquals(setOf(key), vm.uiState.value.selectedItems)
        repo.bulkOutcomes += DeleteLibraryItemsOutcome.ConfirmationRequired(summary)
        vm.requestSelectedDeletion(); runCurrent()
        repo.bulkOutcomes += DeleteLibraryItemsOutcome.Deleted()
        vm.confirmSelectedDeletion(); runCurrent()
        assertEquals(summary, repo.bulkCalls.last().second)
        assertFalse(vm.uiState.value.isSelecting)
        assertTrue(vm.uiState.value.selectedItems.isEmpty())
    }

}

private class FakeRepository(initialState: LibraryState) : DocumentRepository {
    override val libraryState = MutableStateFlow(initialState)
    var moveOutcome: LibraryMutationOutcome = LibraryMutationOutcome.Completed
    val moveCalls = mutableListOf<Pair<LibrarySelection, String?>>()
    override suspend fun moveLibraryItems(selection: LibrarySelection, targetFolderId: String?): LibraryMutationOutcome {
        moveCalls += selection to targetFolderId
        return moveOutcome
    }
    var createdInFolderId: String? = null
    val deleteOutcomes = ArrayDeque<DeleteFolderOutcome>()
    val deleteConfirmations = mutableListOf<Boolean>()
    var deletedDocumentId: String? = null
    val bulkOutcomes = ArrayDeque<DeleteLibraryItemsOutcome>()
    val bulkCalls = mutableListOf<Pair<LibrarySelection, LibraryDeletionSummary?>>()

    override suspend fun refresh() = Unit

    override suspend fun createBlankDocument(
        title: String,
        parentFolderId: String?,
    ): CreateDocumentOutcome {
        createdInFolderId = parentFolderId
        return CreateDocumentOutcome.Created("document")
    }

    override suspend fun openDocument(documentId: String): OpenDocumentOutcome =
        OpenDocumentOutcome.Failed("not needed")

    override suspend fun createFolder(
        name: String,
        parentFolderId: String?,
    ): LibraryMutationOutcome = LibraryMutationOutcome.Completed

    override suspend fun renameFolder(folderId: String, name: String) = LibraryMutationOutcome.Completed
    override suspend fun moveFolder(folderId: String, targetFolderId: String?) = LibraryMutationOutcome.Completed

    override suspend fun renameDocument(
        documentId: String,
        title: String,
    ): LibraryMutationOutcome = LibraryMutationOutcome.Completed

    override suspend fun moveDocument(
        documentId: String,
        targetFolderId: String?,
    ): LibraryMutationOutcome = LibraryMutationOutcome.Completed

    override suspend fun deleteItems(selection: LibrarySelection, confirmedSummary: LibraryDeletionSummary?): DeleteLibraryItemsOutcome {
        bulkCalls += selection to confirmedSummary
        return bulkOutcomes.removeFirst()
    }

    override suspend fun deleteDocument(documentId: String): DeleteDocumentOutcome {
        deletedDocumentId = documentId
        return DeleteDocumentOutcome.Deleted()
    }

    override suspend fun deleteFolder(
        folderId: String,
        confirmNonEmpty: Boolean,
    ): DeleteFolderOutcome {
        deleteConfirmations += confirmNonEmpty
        return deleteOutcomes.removeFirst()
    }
}
