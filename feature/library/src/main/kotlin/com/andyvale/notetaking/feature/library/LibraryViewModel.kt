package com.andyvale.notetaking.feature.library

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.andyvale.notetaking.core.contracts.LibrarySelection
import com.andyvale.notetaking.core.contracts.LibraryDeletionSummary
import com.andyvale.notetaking.core.contracts.DeleteLibraryItemsOutcome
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
    val isSelecting: Boolean = false,
    val selectedItems: Set<LibraryItemKey> = emptySet(),
    val pendingBulkDeletion: LibraryDeletionSummary? = null,
    val pdfProgress: com.andyvale.notetaking.core.contracts.PdfProgress? = null,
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
    private val pdfTransfer:com.andyvale.notetaking.core.contracts.PdfTransfer?=null,
    private val fileImport:com.andyvale.notetaking.core.contracts.FileImport?=null,
) : ViewModel() {
    private val mutableUiState = MutableStateFlow(LibraryUiState())
    val uiState: StateFlow<LibraryUiState> = mutableUiState.asStateFlow()

    private val mutableEvents = MutableSharedFlow<LibraryEvent>(extraBufferCapacity = 1)
    val events: SharedFlow<LibraryEvent> = mutableEvents.asSharedFlow()

    private var importJob:kotlinx.coroutines.Job?=null
    fun importFiles(tokens:List<String>) {
        if(!beginOperation())return
        mutableUiState.update { it.copy(pdfProgress=com.andyvale.notetaking.core.contracts.PdfProgress("Opening selected documents…")) }
        val folder=mutableUiState.value.currentFolderId
        importJob=viewModelScope.launch {
            try {
                when(val outcome=checkNotNull(fileImport).importFiles(tokens,folder) { progress -> mutableUiState.update { it.copy(pdfProgress=progress) } }) {
                    is com.andyvale.notetaking.core.contracts.PdfImportOutcome.Imported -> mutableEvents.emit(LibraryEvent.OpenDocument(outcome.documentId))
                    is com.andyvale.notetaking.core.contracts.PdfImportOutcome.Failed -> mutableUiState.update { it.copy(errorMessage=outcome.message) }
                }
            } catch(cancellation:kotlinx.coroutines.CancellationException) {
                mutableUiState.update { it.copy(errorMessage="File import canceled.") };throw cancellation
            } catch(_:Exception) {
                mutableUiState.update { it.copy(errorMessage="File import failed. Check available storage and try again.") }
            } finally { mutableUiState.update { it.copy(isWorking=false,pdfProgress=null) } }
        }
    }
    fun importPdf(token:String) {
        if(!beginOperation())return
        val folder=mutableUiState.value.currentFolderId
        importJob=viewModelScope.launch {
            try {
                when(val outcome=checkNotNull(pdfTransfer).importPdf(token,folder) { progress ->
                    mutableUiState.update { it.copy(pdfProgress=progress) }
                }) {
                    is com.andyvale.notetaking.core.contracts.PdfImportOutcome.Imported -> mutableEvents.emit(LibraryEvent.OpenDocument(outcome.documentId))
                    is com.andyvale.notetaking.core.contracts.PdfImportOutcome.Failed -> mutableUiState.update { it.copy(errorMessage=outcome.message) }
                }
            } catch(cancellation:kotlinx.coroutines.CancellationException) {
                mutableUiState.update { it.copy(errorMessage="PDF import canceled.") };throw cancellation
            } catch(_:Exception) {
                mutableUiState.update { it.copy(errorMessage="PDF import failed. Check available storage and try again.") }
            } finally { mutableUiState.update { it.copy(isWorking=false,pdfProgress=null) } }
        }
    }
    fun cancelPdf() { if(mutableUiState.value.pdfProgress?.canCancel==true) importJob?.cancel() }

    init {
        viewModelScope.launch {
            repository.libraryState.collectLatest { library ->
                mutableUiState.update { current ->
                    val currentFolderId = current.currentFolderId
                        ?.takeIf { folderId -> library.folders.any { it.id == folderId } }
                    val visible = library.folders.filter { it.parentId == currentFolderId }.map { LibraryItemKey(it.id, true) }.toSet() +
                        library.documents.filter { it.folderId == currentFolderId }.map { LibraryItemKey(it.summary.id, false) }
                    val selected = if (currentFolderId != current.currentFolderId) emptySet() else current.selectedItems.intersect(visible)
                    current.copy(
                        selectedItems = selected,
                        isSelecting = current.isSelecting && currentFolderId == current.currentFolderId,
                        pendingBulkDeletion = current.pendingBulkDeletion.takeIf { selected == current.selectedItems },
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

    fun selectItem(item: LibraryItemKey) {
        val state = mutableUiState.value
        if (state.isWorking || item !in state.visibleItemKeys()) return
        mutableUiState.update { it.copy(isSelecting = true, selectedItems = it.selectedItems + item,
            pendingBulkDeletion = null, pendingDeletion = null, pendingNoteDeletion = null) }
    }

    fun selectAll() {
        val state = mutableUiState.value
        if (!state.isSelecting || state.isWorking) return
        mutableUiState.update { it.copy(selectedItems = it.visibleItemKeys().toSet(), pendingBulkDeletion = null) }
    }

    fun toggleSelection(item: LibraryItemKey) {
        val state = mutableUiState.value
        if (state.isWorking || item !in state.visibleItemKeys()) return
        mutableUiState.update { it.copy(isSelecting = true,
            selectedItems = if (item in it.selectedItems) it.selectedItems - item else it.selectedItems + item,
            pendingBulkDeletion = null) }
    }

    fun selectRange(anchor: LibraryItemKey, end: LibraryItemKey?, baseline: Set<LibraryItemKey>) {
        val state = mutableUiState.value
        if (!state.isSelecting || state.isWorking) return
        mutableUiState.update { it.copy(selectedItems = if (end == null) baseline.intersect(state.visibleItemKeys().toSet()) else
            librarySelectionRange(state.visibleItemKeys(), anchor, end, baseline),
            pendingBulkDeletion = null) }
    }

    fun clearSelection() {
        if (mutableUiState.value.isWorking) return
        mutableUiState.update { it.copy(isSelecting = false, selectedItems = emptySet(), pendingBulkDeletion = null) }
    }

    fun requestSelectedDeletion() {
        val state = mutableUiState.value
        if (!state.isSelecting || state.selectedItems.isEmpty() || !beginOperation()) return
        val selection = LibrarySelection(state.currentFolderId,
            state.selectedItems.filter { it.isFolder }.mapTo(mutableSetOf()) { it.id },
            state.selectedItems.filterNot { it.isFolder }.mapTo(mutableSetOf()) { it.id })
        deleteSelection(selection, null)
    }

    fun confirmSelectedDeletion() {
        val pending = mutableUiState.value.pendingBulkDeletion ?: return
        if (!beginOperation(preserveConfirmation = true)) return
        deleteSelection(pending.selection, pending)
    }

    fun dismissSelectedDeletion() {
        if (!mutableUiState.value.isWorking) mutableUiState.update { it.copy(pendingBulkDeletion = null) }
    }

    private fun deleteSelection(selection: LibrarySelection, confirmed: LibraryDeletionSummary?) {
        viewModelScope.launch {
            when (val outcome = repository.deleteItems(selection, confirmed)) {
                is DeleteLibraryItemsOutcome.ConfirmationRequired -> mutableUiState.update {
                    it.copy(isWorking = false, pendingBulkDeletion = outcome.summary)
                }
                is DeleteLibraryItemsOutcome.Deleted -> {
                    finishOperation(outcome.cleanupWarning)
                    clearSelection()
                }
                is DeleteLibraryItemsOutcome.Failed -> finishOperation(outcome.message)
            }
        }
    }

    fun createNote() {
        if (mutableUiState.value.isSelecting) return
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

    fun moveItems(selection: LibrarySelection, destination: String?) {
        if (!mutableUiState.value.canDrop(selection, destination) || !beginOperation()) return
        viewModelScope.launch {
            when (val outcome = repository.moveLibraryItems(selection, destination)) {
                LibraryMutationOutcome.Completed -> { finishOperation(); clearSelection() }
                is LibraryMutationOutcome.Failed -> finishOperation(outcome.message)
            }
        }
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
        if (mutableUiState.value.isWorking) return
        if (mutableUiState.value.folders.any { it.id == folderId }) {
            mutableUiState.update { it.copy(currentFolderId = folderId, errorMessage = null, isSelecting = false,
                selectedItems = emptySet(), pendingBulkDeletion = null) }
        }
    }

    fun navigateUp() {
        if (mutableUiState.value.isWorking) return
        val state = mutableUiState.value
        val parentId = state.folders.firstOrNull { it.id == state.currentFolderId }?.parentId
        mutableUiState.update { it.copy(currentFolderId = parentId, errorMessage = null, isSelecting = false,
            selectedItems = emptySet(), pendingBulkDeletion = null) }
    }

    fun openDocument(documentId: String) {
        if (mutableUiState.value.isWorking) return
        if (mutableUiState.value.isSelecting) { toggleSelection(LibraryItemKey(documentId, false)); return }
        clearSelection()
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
                pendingBulkDeletion = if (preserveConfirmation) it.pendingBulkDeletion else null,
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
                pendingBulkDeletion = null,
                pendingDeletion = null,
                pendingNoteDeletion = null,
                errorMessage = message,
            )
        }
    }
}
