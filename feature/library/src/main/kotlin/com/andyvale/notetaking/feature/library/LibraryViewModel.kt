package com.andyvale.notetaking.feature.library

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.andyvale.notetaking.core.contracts.CreateDocumentOutcome
import com.andyvale.notetaking.core.contracts.DeleteDocumentOutcome
import com.andyvale.notetaking.core.contracts.DeleteFolderOutcome
import com.andyvale.notetaking.core.contracts.DocumentRepository
import com.andyvale.notetaking.core.contracts.FolderDeletionSummary
import com.andyvale.notetaking.core.contracts.LibraryMutationOutcome
import com.andyvale.notetaking.core.document.DocumentFactory
import com.andyvale.notetaking.core.document.LibraryDocument
import com.andyvale.notetaking.core.document.LibraryFolder
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class LibraryUiState(
    val isLoading: Boolean = true,
    val isWorking: Boolean = false,
    val currentFolderId: String? = null,
    val folders: List<LibraryFolder> = emptyList(),
    val documents: List<LibraryDocument> = emptyList(),
    val pendingDeletion: FolderDeletionSummary? = null,
    val pendingNoteDeletion: NoteDeletionSummary? = null,
    val errorMessage: String? = null,
)

data class NoteDeletionSummary(
    val documentId: String,
    val title: String,
)

sealed interface LibraryEvent {
    data class OpenDocument(val documentId: String) : LibraryEvent
}

@HiltViewModel
class LibraryViewModel @Inject constructor(
    private val repository: DocumentRepository,
) : ViewModel() {
    private val mutableUiState = MutableStateFlow(LibraryUiState())
    val uiState: StateFlow<LibraryUiState> = mutableUiState.asStateFlow()

    private val mutableEvents = MutableSharedFlow<LibraryEvent>(extraBufferCapacity = 1)
    val events: SharedFlow<LibraryEvent> = mutableEvents.asSharedFlow()

    init {
        viewModelScope.launch {
            repository.libraryState.collectLatest { library ->
                mutableUiState.update { current ->
                    val currentFolderId = current.currentFolderId
                        ?.takeIf { folderId -> library.folders.any { it.id == folderId } }
                    current.copy(
                        isLoading = library.isLoading,
                        currentFolderId = currentFolderId,
                        folders = library.folders,
                        documents = library.documents,
                        errorMessage = library.errorMessage ?: current.errorMessage,
                    )
                }
            }
        }
    }

    fun createNote() {
        if (!beginOperation()) return
        val folderId = mutableUiState.value.currentFolderId
        viewModelScope.launch {
            when (val outcome = repository.createBlankDocument(
                title = DocumentFactory.DEFAULT_TITLE,
                parentFolderId = folderId,
            )) {
                is CreateDocumentOutcome.Created -> {
                    finishOperation()
                    mutableEvents.emit(LibraryEvent.OpenDocument(outcome.documentId))
                }
                is CreateDocumentOutcome.Failed -> finishOperation(outcome.message)
            }
        }
    }

    fun createFolder(name: String) {
        runMutation {
            repository.createFolder(name, mutableUiState.value.currentFolderId)
        }
    }

    fun renameFolder(folderId: String, name: String) {
        runMutation { repository.renameFolder(folderId, name) }
    }

    fun moveFolder(folderId: String, targetFolderId: String?) {
        runMutation { repository.moveFolder(folderId, targetFolderId) }
    }

    fun renameDocument(documentId: String, title: String) {
        runMutation { repository.renameDocument(documentId, title) }
    }

    fun moveDocument(documentId: String, targetFolderId: String?) {
        runMutation { repository.moveDocument(documentId, targetFolderId) }
    }

    fun requestDocumentDeletion(documentId: String) {
        val document = mutableUiState.value.documents
            .firstOrNull { it.summary.id == documentId }
            ?: return
        mutableUiState.update {
            it.copy(
                pendingDeletion = null,
                pendingNoteDeletion = NoteDeletionSummary(documentId, document.summary.title),
                errorMessage = null,
            )
        }
    }

    fun confirmDocumentDeletion() {
        val deletion = mutableUiState.value.pendingNoteDeletion ?: return
        if (!beginOperation(preserveConfirmation = true)) return
        viewModelScope.launch {
            when (val outcome = repository.deleteDocument(deletion.documentId)) {
                is DeleteDocumentOutcome.Deleted -> finishOperation(outcome.cleanupWarning)
                is DeleteDocumentOutcome.Failed -> finishOperation(outcome.message)
            }
        }
    }

    fun dismissDocumentDeletion() {
        mutableUiState.update { it.copy(pendingNoteDeletion = null) }
    }

    fun requestFolderDeletion(folderId: String) {
        if (!beginOperation()) return
        viewModelScope.launch {
            when (val outcome = repository.deleteFolder(folderId, confirmNonEmpty = false)) {
                is DeleteFolderOutcome.ConfirmationRequired -> mutableUiState.update {
                    it.copy(isWorking = false, pendingDeletion = outcome.summary)
                }
                is DeleteFolderOutcome.Deleted -> finishOperation(outcome.cleanupWarning)
                is DeleteFolderOutcome.Failed -> finishOperation(outcome.message)
            }
        }
    }

    fun confirmFolderDeletion() {
        val deletion = mutableUiState.value.pendingDeletion ?: return
        if (!beginOperation(preserveConfirmation = true)) return
        viewModelScope.launch {
            when (val outcome = repository.deleteFolder(
                deletion.folderId,
                confirmNonEmpty = true,
            )) {
                is DeleteFolderOutcome.Deleted -> finishOperation(outcome.cleanupWarning)
                is DeleteFolderOutcome.Failed -> finishOperation(outcome.message)
                is DeleteFolderOutcome.ConfirmationRequired -> mutableUiState.update {
                    it.copy(isWorking = false, pendingDeletion = outcome.summary)
                }
            }
        }
    }

    fun dismissFolderDeletion() {
        mutableUiState.update { it.copy(pendingDeletion = null) }
    }

    fun openFolder(folderId: String) {
        if (mutableUiState.value.folders.any { it.id == folderId }) {
            mutableUiState.update { it.copy(currentFolderId = folderId, errorMessage = null) }
        }
    }

    fun navigateUp() {
        val state = mutableUiState.value
        val parentId = state.folders.firstOrNull { it.id == state.currentFolderId }?.parentId
        mutableUiState.update { it.copy(currentFolderId = parentId, errorMessage = null) }
    }

    fun openDocument(documentId: String) {
        mutableEvents.tryEmit(LibraryEvent.OpenDocument(documentId))
    }

    fun retryLoad() {
        mutableUiState.update { it.copy(errorMessage = null) }
        viewModelScope.launch { repository.refresh() }
    }

    private fun runMutation(operation: suspend () -> LibraryMutationOutcome) {
        if (!beginOperation()) return
        viewModelScope.launch {
            when (val outcome = operation()) {
                LibraryMutationOutcome.Completed -> finishOperation()
                is LibraryMutationOutcome.Failed -> finishOperation(outcome.message)
            }
        }
    }

    private fun beginOperation(preserveConfirmation: Boolean = false): Boolean {
        if (mutableUiState.value.isWorking) return false
        mutableUiState.update {
            it.copy(
                isWorking = true,
                pendingDeletion = if (preserveConfirmation) it.pendingDeletion else null,
                pendingNoteDeletion = if (preserveConfirmation) it.pendingNoteDeletion else null,
                errorMessage = null,
            )
        }
        return true
    }

    private fun finishOperation(message: String? = null) {
        mutableUiState.update {
            it.copy(
                isWorking = false,
                pendingDeletion = null,
                pendingNoteDeletion = null,
                errorMessage = message,
            )
        }
    }
}
