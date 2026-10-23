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
import com.andyvale.notetaking.core.document.NoteLayer
import com.andyvale.notetaking.core.document.NotePage
import com.andyvale.notetaking.core.document.PageBackground
import com.andyvale.notetaking.core.document.hasEditableContent
import com.andyvale.notetaking.engine.ink.CapturedStroke
import com.andyvale.notetaking.engine.ink.EraserSize
import com.andyvale.notetaking.engine.ink.InkTool
import com.andyvale.notetaking.engine.ink.PenSize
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
    val penSize: PenSize = PenSize.DEFAULT,
    val eraserSize: EraserSize = EraserSize.DEFAULT,
    val currentPageId: String? = null,
    val canUndo: Boolean = false,
    val pendingPageDeletion: PageDeletionConfirmation? = null,
    val message: String? = null,
)

data class PageDeletionConfirmation(
    val pageId: String,
    val pageNumber: Int,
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
                                currentPageId = current.currentPageId
                                    ?.takeIf { selectedId ->
                                        state.document.pages.any { it.id == selectedId }
                                    }
                                    ?: state.document.pages.first().id,
                                canUndo = state.canUndo,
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

    fun selectPenSize(size: PenSize) {
        mutableUiState.update {
            if (it.penSize == size && it.selectedTool == InkTool.PEN) return@update it
            it.copy(selectedTool = InkTool.PEN, penSize = size, message = null)
        }
    }

    fun selectEraserSize(size: EraserSize) {
        mutableUiState.update {
            if (it.eraserSize == size && it.selectedTool == InkTool.STROKE_ERASER) return@update it
            it.copy(selectedTool = InkTool.STROKE_ERASER, eraserSize = size, message = null)
        }
    }

    fun addStroke(capturedStroke: CapturedStroke): Boolean {
        val currentSession = session ?: return reject("The note is not ready yet.")
        val page = currentPage() ?: return reject("The note has no page.")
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
        val page = currentPage() ?: return reject("The note has no page.")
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

    fun showPreviousPage() {
        movePageSelection(-1)
    }

    fun showNextPage() {
        movePageSelection(1)
    }

    fun addPage() {
        val currentSession = session ?: return rejectUnit("The note is not ready yet.")
        val page = currentPage() ?: return rejectUnit("The note has no page.")
        val newPage = NotePage(
            id = identityGenerator.nextIdentity(),
            widthPoints = page.widthPoints,
            heightPoints = page.heightPoints,
            background = page.background,
            layers = listOf(
                NoteLayer(
                    id = identityGenerator.nextIdentity(),
                    elements = emptyList(),
                ),
            ),
        )
        if (submit(
                currentSession,
                DocumentCommand.AddPage(
                    commandId = identityGenerator.nextIdentity(),
                    afterPageId = page.id,
                    page = newPage,
                ),
            )
        ) {
            mutableUiState.update { it.copy(currentPageId = newPage.id) }
        }
    }

    fun requestPageDeletion() {
        val document = mutableUiState.value.document
            ?: return rejectUnit("The note is not ready yet.")
        if (document.pages.size == 1) {
            return rejectUnit("A note must keep at least one page.")
        }
        val page = currentPage() ?: return rejectUnit("The page no longer exists.")
        if (page.hasEditableContent()) {
            mutableUiState.update {
                it.copy(
                    pendingPageDeletion = PageDeletionConfirmation(
                        pageId = page.id,
                        pageNumber = document.pages.indexOfFirst { candidate ->
                            candidate.id == page.id
                        } + 1,
                    ),
                    message = null,
                )
            }
        } else {
            deletePage(page.id)
        }
    }

    fun confirmPageDeletion() {
        val deletion = mutableUiState.value.pendingPageDeletion ?: return
        deletePage(deletion.pageId)
    }

    fun dismissPageDeletion() {
        mutableUiState.update { it.copy(pendingPageDeletion = null) }
    }

    fun changePageBackground(background: PageBackground) {
        val currentSession = session ?: return rejectUnit("The note is not ready yet.")
        val page = currentPage() ?: return rejectUnit("The page no longer exists.")
        if (page.background == background) return
        submit(
            currentSession,
            DocumentCommand.ChangePageBackground(
                commandId = identityGenerator.nextIdentity(),
                pageId = page.id,
                background = background,
            ),
        )
    }

    fun undo() {
        val currentSession = session ?: return rejectUnit("The note is not ready yet.")
        val before = currentSession.state.value.document
        when (val outcome = currentSession.undo()) {
            is CommandSubmission.Accepted -> {
                val after = currentSession.state.value.document
                val restoredPageId = after.pages
                    .firstOrNull { restored -> before.pages.none { it.id == restored.id } }
                    ?.id
                mutableUiState.update {
                    it.copy(
                        currentPageId = restoredPageId ?: it.currentPageId,
                        pendingPageDeletion = null,
                        message = null,
                    )
                }
            }
            is CommandSubmission.Rejected -> reject(outcome.message)
        }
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

    private fun currentPage(): NotePage? {
        val state = mutableUiState.value
        val document = state.document ?: return null
        return document.pages.firstOrNull { it.id == state.currentPageId }
            ?: document.pages.firstOrNull()
    }

    private fun movePageSelection(offset: Int) {
        val document = mutableUiState.value.document ?: return
        val currentIndex = document.pages.indexOfFirst { it.id == currentPage()?.id }
        if (currentIndex < 0) return
        val target = (currentIndex + offset).coerceIn(document.pages.indices)
        mutableUiState.update {
            it.copy(currentPageId = document.pages[target].id, message = null)
        }
    }

    private fun deletePage(pageId: String) {
        val currentSession = session ?: return rejectUnit("The note is not ready yet.")
        val document = mutableUiState.value.document
            ?: return rejectUnit("The note is not ready yet.")
        if (document.pages.size == 1) {
            mutableUiState.update { it.copy(pendingPageDeletion = null) }
            return rejectUnit("A note must keep at least one page.")
        }
        val pageIndex = document.pages.indexOfFirst { it.id == pageId }
        if (pageIndex < 0) return rejectUnit("The page no longer exists.")
        val nextPageId = document.pages[if (pageIndex > 0) pageIndex - 1 else 1].id
        if (submit(
                currentSession,
                DocumentCommand.DeletePage(
                    commandId = identityGenerator.nextIdentity(),
                    pageId = pageId,
                ),
            )
        ) {
            mutableUiState.update {
                it.copy(
                    currentPageId = nextPageId,
                    pendingPageDeletion = null,
                )
            }
        }
    }

    private fun reject(message: String): Boolean {
        mutableUiState.update { it.copy(message = message) }
        return false
    }

    private fun rejectUnit(message: String) {
        reject(message)
    }

    @AssistedFactory
    interface Factory {
        fun create(documentId: String): EditorViewModel
    }
}
