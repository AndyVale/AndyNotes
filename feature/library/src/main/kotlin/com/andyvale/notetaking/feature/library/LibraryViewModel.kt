package com.andyvale.notetaking.feature.library

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.andyvale.notetaking.core.contracts.CreateDocumentOutcome
import com.andyvale.notetaking.core.contracts.DocumentRepository
import com.andyvale.notetaking.core.document.DocumentFactory
import com.andyvale.notetaking.core.document.DocumentSummary
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

data class LibraryUiState(
    val isLoading: Boolean = true,
    val isCreating: Boolean = false,
    val documents: List<DocumentSummary> = emptyList(),
    val errorMessage: String? = null,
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
                mutableUiState.value = mutableUiState.value.copy(
                    isLoading = library.isLoading,
                    documents = library.documents,
                    errorMessage = library.errorMessage,
                )
            }
        }
    }

    fun createNote() {
        if (mutableUiState.value.isCreating) return
        mutableUiState.value = mutableUiState.value.copy(
            isCreating = true,
            errorMessage = null,
        )
        viewModelScope.launch {
            when (val outcome = repository.createBlankDocument(DocumentFactory.DEFAULT_TITLE)) {
                is CreateDocumentOutcome.Created -> {
                    mutableUiState.value = mutableUiState.value.copy(isCreating = false)
                    mutableEvents.emit(LibraryEvent.OpenDocument(outcome.documentId))
                }
                is CreateDocumentOutcome.Failed -> {
                    mutableUiState.value = mutableUiState.value.copy(
                        isCreating = false,
                        errorMessage = outcome.message,
                    )
                }
            }
        }
    }

    fun openDocument(documentId: String) {
        mutableEvents.tryEmit(LibraryEvent.OpenDocument(documentId))
    }

    fun retryLoad() {
        viewModelScope.launch { repository.refresh() }
    }
}
