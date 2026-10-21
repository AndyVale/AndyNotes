package com.andyvale.notetaking.feature.editor

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.andyvale.notetaking.core.contracts.CommandSubmission
import com.andyvale.notetaking.core.contracts.DocumentRepository
import com.andyvale.notetaking.core.contracts.DocumentSession
import com.andyvale.notetaking.core.contracts.IdentityGenerator
import com.andyvale.notetaking.core.contracts.OpenDocumentOutcome
import com.andyvale.notetaking.core.contracts.SaveStatus
import com.andyvale.notetaking.core.document.DocumentCommand
import com.andyvale.notetaking.core.document.DocumentElement
import com.andyvale.notetaking.core.document.NoteDocument
import com.andyvale.notetaking.engine.ink.CapturedStroke
import com.andyvale.notetaking.engine.ink.InkTool
import dagger.assisted.Assisted
import dagger.assisted.AssistedFactory
import dagger.assisted.AssistedInject
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class EditorUiState(
    val isLoading: Boolean = true,
    val document: NoteDocument? = null,
    val durableRevision: Long = 0,
    val saveStatus: SaveStatus = SaveStatus.SAVED,
    val selectedTool: InkTool = InkTool.PEN,
    val message: String? = null,
)

@HiltViewModel(assistedFactory = EditorViewModel.Factory::class)
class EditorViewModel @AssistedInject constructor(
    @Assisted private val documentId: String,
    private val repository: DocumentRepository,
    private val identityGenerator: IdentityGenerator,
) : ViewModel() {
    private val mutableUiState = MutableStateFlow(EditorUiState())
    val uiState: StateFlow<EditorUiState> = mutableUiState.asStateFlow()
    private var session: DocumentSession? = null

    init {
        viewModelScope.launch {
            when (val outcome = repository.openDocument(documentId)) {
                is OpenDocumentOutcome.Failed -> mutableUiState.update {
                    it.copy(isLoading = false, message = outcome.message)
                }
                is OpenDocumentOutcome.Opened -> {
                    session = outcome.session
                    outcome.session.state.collectLatest { state ->
                        mutableUiState.update { current ->
                            current.copy(
                                isLoading = false,
                                document = state.document,
                                durableRevision = state.durableRevision,
                                saveStatus = state.saveStatus,
                                message = state.saveErrorMessage,
                            )
                        }
                    }
                }
            }
        }
    }

    fun selectTool(tool: InkTool) {
        mutableUiState.update { it.copy(selectedTool = tool, message = null) }
    }

    fun addStroke(capturedStroke: CapturedStroke): Boolean {
        val currentSession = session ?: return reject("The note is not ready yet.")
        val document = mutableUiState.value.document ?: return reject("The note is not ready yet.")
        val page = document.pages.firstOrNull() ?: return reject("The note has no page.")
        val layer = page.layers.firstOrNull() ?: return reject("The page has no editable layer.")
        val nextCaptureOrder = page.layers
            .asSequence()
            .flatMap { it.elements.asSequence() }
            .filterIsInstance<DocumentElement.InkStroke>()
            .maxOfOrNull { it.captureOrder }
            ?.plus(1)
            ?: 0
        val stroke = DocumentElement.InkStroke(
            id = identityGenerator.nextIdentity(),
            brush = capturedStroke.brush,
            samples = capturedStroke.samples,
            captureOrder = nextCaptureOrder,
        )
        return submit(
            currentSession,
            DocumentCommand.AddStroke(
                commandId = identityGenerator.nextIdentity(),
                pageId = page.id,
                layerId = layer.id,
                stroke = stroke,
            ),
        )
    }

    fun eraseStrokes(strokeIds: Set<String>): Boolean {
        val currentSession = session ?: return reject("The note is not ready yet.")
        val document = mutableUiState.value.document ?: return reject("The note is not ready yet.")
        val page = document.pages.firstOrNull() ?: return reject("The note has no page.")
        val layer = page.layers.firstOrNull() ?: return reject("The page has no editable layer.")
        return submit(
            currentSession,
            DocumentCommand.EraseStrokes(
                commandId = identityGenerator.nextIdentity(),
                pageId = page.id,
                layerId = layer.id,
                strokeIds = strokeIds,
            ),
        )
    }

    fun retrySave() {
        mutableUiState.update { it.copy(message = null) }
        session?.retrySave()
    }

    private fun submit(session: DocumentSession, command: DocumentCommand): Boolean =
        when (val outcome = session.submit(command)) {
            is CommandSubmission.Accepted -> {
                mutableUiState.update { it.copy(message = null) }
                true
            }
            is CommandSubmission.Rejected -> reject(outcome.message)
        }

    private fun reject(message: String): Boolean {
        mutableUiState.update { it.copy(message = message) }
        return false
    }

    @AssistedFactory
    interface Factory {
        fun create(documentId: String): EditorViewModel
    }
}
