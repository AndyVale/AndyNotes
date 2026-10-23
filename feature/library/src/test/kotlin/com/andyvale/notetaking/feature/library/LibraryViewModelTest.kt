package com.andyvale.notetaking.feature.library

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
}

private class FakeRepository(initialState: LibraryState) : DocumentRepository {
    override val libraryState = MutableStateFlow(initialState)
    var createdInFolderId: String? = null
    val deleteOutcomes = ArrayDeque<DeleteFolderOutcome>()
    val deleteConfirmations = mutableListOf<Boolean>()
    var deletedDocumentId: String? = null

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
