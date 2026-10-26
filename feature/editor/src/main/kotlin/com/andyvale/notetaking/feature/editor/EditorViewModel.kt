package com.andyvale.notetaking.feature.editor

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.andyvale.notetaking.core.document.HistoryDirection
import com.andyvale.notetaking.core.document.HistorySummary
import com.andyvale.notetaking.core.contracts.HistorySubmission
import com.andyvale.notetaking.core.contracts.CommandSubmission
import com.andyvale.notetaking.core.contracts.DocumentRepository
import com.andyvale.notetaking.core.contracts.EditorPreferencesRepository
import com.andyvale.notetaking.core.contracts.PenColorState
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
import com.andyvale.notetaking.core.document.PaperSettings
import com.andyvale.notetaking.core.document.PaperSettingsTarget
import com.andyvale.notetaking.core.document.paperSettings
import com.andyvale.notetaking.core.document.resizeWouldHideInk
import com.andyvale.notetaking.core.document.hasEditableContent
import com.andyvale.notetaking.engine.ink.CapturedStroke
import com.andyvale.notetaking.engine.ink.EraserSize
import com.andyvale.notetaking.engine.ink.InkTool
import com.andyvale.notetaking.core.document.TextDraft
import com.andyvale.notetaking.core.document.TextStyle
import com.andyvale.notetaking.core.document.TextLimits
import com.andyvale.notetaking.core.document.requireValid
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
    val textDraft: com.andyvale.notetaking.core.document.TextDraft? = null,
    val recoverableTextDraft: com.andyvale.notetaking.core.document.TextDraft? = null,
    val writingStyle: com.andyvale.notetaking.core.document.TextStyle = com.andyvale.notetaking.core.document.TextStyle(),
    val draftWrite: com.andyvale.notetaking.core.contracts.DraftWriteState = com.andyvale.notetaking.core.contracts.DraftWriteState(),
    val textCommitting: Boolean = false,
    val pendingDraftExit: Boolean = false,
    val textError: String? = null,
    val isLoading: Boolean = true,
    val document: NoteDocument? = null,
    val durableRevision: Long = 0,
    val saveStatus: SaveStatus = SaveStatus.SAVED,
    val selectedTool: InkTool = InkTool.PEN,
    val buttonTool: InkTool? = null,
    val penButtonLatch: com.andyvale.notetaking.core.contracts.PenButtonLatch? = null,
    val manualToolToken: Long = 0,
    val connectedPenDevices: Set<String>? = null,
    val penShortcutProfiles: List<com.andyvale.notetaking.core.contracts.PenDeviceProfile> = emptyList(),
    val penSize: PenSize = PenSize.DEFAULT,
    val eraserSize: EraserSize = EraserSize.DEFAULT,
    val regularEraserSize: EraserSize = EraserSize.DEFAULT,
    val eraserTool: InkTool = InkTool.STROKE_ERASER,
    val lassoSettings: com.andyvale.notetaking.core.document.LassoSettings = com.andyvale.notetaking.core.document.LassoSettings(),
    val selectedStrokeIds: Set<String> = emptySet(),
    val selectionColorRequest: SelectionColorRequest? = null,
    val currentPageId: String? = null,
    val canUndo: Boolean = false,
    val canRedo: Boolean = false,
    val pendingHistory: HistoryNotice? = null,
    val undoSequenceToken: Long = 0,
    val inputResetToken: Long = 0,
    val pendingPageDeletion: PageDeletionConfirmation? = null,
    val message: String? = null,
    val penColors: PenColorState = PenColorState(),
    val pendingPaperChange: PaperChangeConfirmation? = null,
    val pdfProgress: com.andyvale.notetaking.core.contracts.PdfProgress? = null,
)

data class HistoryNotice(val direction: HistoryDirection, val summary: HistorySummary, val hiddenPageId: String? = null)

data class SelectionColorRequest(val id:String,val pageId:String,val strokeIds:Set<String>,val argb:Int)

data class PaperChangeConfirmation(val pageId: String, val settings: PaperSettings,
    val target: PaperSettingsTarget, val revision: Long)

data class PageDeletionConfirmation(
    val pageId: String,
    val pageNumber: Int,
)

@HiltViewModel(assistedFactory = EditorViewModel.Factory::class)
class EditorViewModel @AssistedInject constructor(
    @Assisted private val documentId: String,
    private val repository: DocumentRepository,
    private val identityGenerator: IdentityGenerator,
    private val preferences: EditorPreferencesRepository,
    private val pdfTransfer: com.andyvale.notetaking.core.contracts.PdfTransfer? = null,
    private val penShortcuts: com.andyvale.notetaking.core.contracts.PenShortcutPreferencesRepository? = null,
    private val penDevices: com.andyvale.notetaking.core.contracts.PenDeviceCatalog? = null,
    private val textDrafts: com.andyvale.notetaking.core.contracts.TextDraftRepository? = null,
    private val textMeasurer: com.andyvale.notetaking.core.contracts.TextMeasurer? = null,
) : ViewModel() {
    private val mutableUiState = MutableStateFlow(EditorUiState())
    val uiState: StateFlow<EditorUiState> = mutableUiState.asStateFlow()
    private var session: DocumentSession? = null
    private var visiblePageIds: Set<String> = emptySet()
    fun setVisiblePages(pageIds: Set<String>) { visiblePageIds = pageIds.toSet() }

    private var exportJob:kotlinx.coroutines.Job?=null
    fun exportPdf(destination:String,mode:com.andyvale.notetaking.core.contracts.PdfExportMode = com.andyvale.notetaking.core.contracts.PdfExportMode.VIEWING_PRINTING) {
        if(exportJob?.isActive==true)return
        exportJob=viewModelScope.launch {
            try {
                when(val outcome=checkNotNull(pdfTransfer).exportPdf(documentId,destination,mode) { progress ->
                    mutableUiState.update { it.copy(pdfProgress=progress) }
                }) {
                    com.andyvale.notetaking.core.contracts.PdfExportOutcome.Exported -> pdfFeedback("PDF exported successfully.")
                    is com.andyvale.notetaking.core.contracts.PdfExportOutcome.Failed -> pdfFeedback(outcome.message)
                }
            } catch(cancellation:kotlinx.coroutines.CancellationException) { pdfFeedback("PDF export canceled. A document provider may leave an incomplete file; remove it if present.");throw cancellation }
            catch(_:Exception) { pdfFeedback("PDF export failed. Check available storage and try again.") }
            finally { mutableUiState.update { it.copy(pdfProgress=null) } }
        }
    }
    fun cancelPdf() { if(mutableUiState.value.pdfProgress?.canCancel==true) exportJob?.cancel() }
    fun pdfFeedback(message:String) { mutableUiState.update { it.copy(message=message) } }

    init {
        viewModelScope.launch { textDrafts?.writes?.collect { values -> mutableUiState.update { it.copy(draftWrite=values[documentId] ?: com.andyvale.notetaking.core.contracts.DraftWriteState()) } } }
        penDevices?.start()
        viewModelScope.launch { penDevices?.devices?.collect { devices ->
            mutableUiState.update { it.copy(connectedPenDevices=devices.mapTo(HashSet()) { device -> device.descriptor },
                penButtonLatch=it.penButtonLatch?.takeIf { latch -> devices.any { device -> device.descriptor==latch.descriptor } }) }
        } }
        viewModelScope.launch { penShortcuts?.state?.collect { preferences ->
            mutableUiState.update { it.copy(penShortcutProfiles=preferences.profiles,penButtonLatch=null) }
        } }
        viewModelScope.launch {
            preferences.penColors.collect { colors -> mutableUiState.update { it.copy(penColors = colors) } }
        }
        viewModelScope.launch {
            when (val outcome = repository.openDocument(documentId)) {
                is OpenDocumentOutcome.Failed -> mutableUiState.update {
                    it.copy(isLoading = false, message = outcome.message)
                }
                is OpenDocumentOutcome.Opened -> {
                    session = outcome.session
                    readTextDraft(outcome.session.state.value.document)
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
                                selectedStrokeIds = current.selectedStrokeIds.intersect(
                                    state.document.pages.firstOrNull { it.id == current.currentPageId }
                                        ?.layers?.flatMap { it.elements }?.mapTo(HashSet()) { it.id } ?: emptySet()),
                                canUndo = state.canUndo,
                                canRedo = state.canRedo,
                                pendingHistory = current.pendingHistory?.takeIf { notice ->
                                    notice.summary == (if (notice.direction == HistoryDirection.UNDO) state.nextUndo else state.nextRedo)
                                },
                                message = state.saveErrorMessage,
                            )
                        }
                    }
                }
            }
        }
    }

    private var leaveTextAction:(()->Unit)?=null
    private suspend fun readTextDraft(document:NoteDocument) {
        when(val result=textDrafts?.read(documentId)) {
            is com.andyvale.notetaking.core.contracts.DraftReadResult.Ready -> {
                val value=result.draft ?: return
                val existing=document.pages.flatMap { it.layers }.flatMap { it.elements }.filterIsInstance<DocumentElement.TextElement>().firstOrNull { it.id==value.elementId }
                if(existing!=null && existing.text==value.text && existing.style==value.style && existing.xPoints==value.xPoints && existing.yPoints==value.yPoints)textDrafts.clear(documentId)
                else mutableUiState.update { it.copy(recoverableTextDraft=value) }
            }
            com.andyvale.notetaking.core.contracts.DraftReadResult.Failed -> mutableUiState.update { it.copy(textError="The text draft could not be recovered. Existing saved notes are intact.") }
            null -> Unit
        }
    }
    fun requestLeaveText(action:()->Unit) {
        if(mutableUiState.value.textDraft==null)action()
        else { leaveTextAction=action;mutableUiState.update { it.copy(pendingDraftExit=true) } }
    }
    fun stayInText() { leaveTextAction=null;mutableUiState.update { it.copy(pendingDraftExit=false) } }
    fun beginText(x:Float,y:Float) {
        if(session==null)return
        val page=currentPage() ?: return
        val draft=TextDraft(documentId,page.id,identityGenerator.nextIdentity(),"",mutableUiState.value.writingStyle,x,y)
        startTextDraft(draft)
    }
    fun editText(element:DocumentElement.TextElement) {
        val page=currentPage() ?: return
        if(page.layers.none { layer -> layer.elements.any { it==element } })return
        startTextDraft(TextDraft(documentId,page.id,element.id,element.text,element.style,element.xPoints,element.yPoints,element))
    }
    private fun startTextDraft(draft:TextDraft) {
        if(mutableUiState.value.textDraft!=null) { requestLeaveText { startTextDraft(draft) };return }
        draft.requireValid()
        mutableUiState.update { it.copy(textDraft=draft,selectedTool=InkTool.WRITING,buttonTool=null,penButtonLatch=null,
            selectedStrokeIds=emptySet(),textError=null,manualToolToken=it.manualToolToken+1) }
        textDrafts?.save(draft)
    }
    fun updateTextDraft(draft:TextDraft) {
        if(mutableUiState.value.textCommitting || mutableUiState.value.textDraft?.elementId!=draft.elementId)return
        mutableUiState.update { it.copy(textDraft=draft,textError=if(draft.text.length>TextLimits.MAX_CHARACTERS) "A text box supports up to 100,000 characters. Reduce it before applying; the last recoverable draft is retained." else null) }
        if(draft.text.length<=TextLimits.MAX_CHARACTERS)textDrafts?.save(draft)
    }
    fun setWritingStyle(style:TextStyle) {
        if(mutableUiState.value.textCommitting)return
        try { style.requireValid() } catch(_:IllegalArgumentException) { return }
        mutableUiState.update { it.copy(writingStyle=style,textDraft=it.textDraft?.copy(style=style)) }
        mutableUiState.value.textDraft?.let { textDrafts?.save(it) }
    }
    fun restoreTextDraft() {
        val value=mutableUiState.value.recoverableTextDraft ?: return
        val document=mutableUiState.value.document ?: return
        val page=document.pages.firstOrNull { it.id==value.pageId } ?: currentPage() ?: return
        val source=page.layers.flatMap { it.elements }.firstOrNull { it.id==value.elementId }
        val conflict=source!=value.original || (source!=null && value.original==null)
        val draft=if(conflict)value.copy(pageId=page.id,elementId=identityGenerator.nextIdentity(),original=null) else value.copy(pageId=page.id)
        mutableUiState.update { it.copy(recoverableTextDraft=null,currentPageId=page.id) };startTextDraft(draft)
    }
    fun discardRecoveredText() { mutableUiState.update { it.copy(recoverableTextDraft=null) };textDrafts?.clear(documentId) }
    fun retryTextDraft() { textDrafts?.retry(documentId) }
    fun cancelTextDraft() {
        if(mutableUiState.value.textCommitting)return
        mutableUiState.update { it.copy(textDraft=null,pendingDraftExit=false,textError=null) };textDrafts?.clear(documentId)
        val action=leaveTextAction;leaveTextAction=null;action?.invoke()
    }
    fun commitTextDraft() {
        val draft=mutableUiState.value.textDraft ?: return
        if(mutableUiState.value.textCommitting)return
        val current=session ?: return
        mutableUiState.update { it.copy(textCommitting=true,textError=null) }
        viewModelScope.launch {
            try {
                TextLimits.requireValid(draft.text)
                val measurement=checkNotNull(textMeasurer).measure(draft.text,draft.style)
                val element=DocumentElement.TextElement(draft.elementId,draft.text,draft.style,draft.xPoints,draft.yPoints,measurement.widthPoints,measurement.heightPoints)
                val layer=mutableUiState.value.document?.pages?.firstOrNull { it.id==draft.pageId }?.layers?.lastOrNull()
                    ?: error("The page no longer exists.")
                if(draft.original!=element) {
                    val command=DocumentCommand.EditElements(identityGenerator.nextIdentity(),draft.pageId,
                        draft.original?.let { mapOf(it.id to it) }.orEmpty(),
                        if(draft.original==null)emptyMap() else mapOf(element.id to element),
                        if(draft.original==null)mapOf(layer.id to listOf(element)) else emptyMap())
                    if(!submit(current,command))error("The text could not be applied. The draft is retained.")
                }
                // Retain recovery until the accepted command is durable, including screen destruction.
                val acceptedRevision=current.state.value.document.revision
                mutableUiState.update { it.copy(textDraft=null,textCommitting=false,pendingDraftExit=false,selectedStrokeIds=setOf(element.id),writingStyle=draft.style) }
                val action=leaveTextAction;leaveTextAction=null;action?.invoke()
                while(current.state.value.durableRevision<acceptedRevision) {
                    if(current.state.value.saveStatus==SaveStatus.FAILED)return@launch
                    kotlinx.coroutines.delay(50)
                }
                if(mutableUiState.value.textDraft==null)textDrafts?.clear(documentId)
            } catch(cancelled:kotlinx.coroutines.CancellationException) { throw cancelled }
            catch(error:Exception) { mutableUiState.update { it.copy(textCommitting=false,textError=error.message ?: "The text could not be applied.") } }
        }
    }

    override fun onCleared() { penDevices?.stop() }
    fun observePenButtons(report:com.andyvale.notetaking.core.contracts.PenButtonReport) { penDevices?.observe(report) }
    fun penLatchChanged(latch:com.andyvale.notetaking.core.contracts.PenButtonLatch?) {
        mutableUiState.update { if(it.penButtonLatch==latch)it else it.copy(penButtonLatch=latch) }
    }
    fun effectiveButtonTool(tool:InkTool?) { mutableUiState.update { if(it.buttonTool==tool)it else it.copy(buttonTool=tool,
        selectedStrokeIds=if(tool==InkTool.TEXT)emptySet() else it.selectedStrokeIds) } }

    fun renameDocument(title: String) {
        val currentSession = session ?: return rejectUnit("The note is not ready yet.")
        submit(currentSession, DocumentCommand.RenameDocument(identityGenerator.nextIdentity(), title))
    }

    fun selectTool(tool: InkTool) {
        mutableUiState.update { it.copy(selectedTool = tool, manualToolToken=it.manualToolToken+1, buttonTool=null, penButtonLatch=null,
                selectedStrokeIds = if(tool==InkTool.TEXT) emptySet() else it.selectedStrokeIds, eraserTool = if (tool == InkTool.STROKE_ERASER || tool == InkTool.REGULAR_ERASER) tool else it.eraserTool, message = null) }
    }

    fun setLassoSettings(settings: com.andyvale.notetaking.core.document.LassoSettings) {
        mutableUiState.update { it.copy(lassoSettings = settings) }
    }

    fun setStrokeSelection(ids: Set<String>) {
        mutableUiState.update { it.copy(selectedStrokeIds = ids.toSet(),selectionColorRequest=it.selectionColorRequest?.takeIf { request -> request.strokeIds==ids }) }
    }

    fun selectionError() { rejectUnit("Selection could not be prepared. Please try again.") }

    fun editSelectedStrokes(pageId: String, expected: Map<String, DocumentElement.InkStroke>,
        replacements: Map<String, DocumentElement.InkStroke?>,
        insertions: Map<String,List<DocumentElement.InkStroke>> = emptyMap()): Boolean {
        val currentSession = session ?: return reject("The note is not ready yet.")
        if (pageId != mutableUiState.value.currentPageId) return reject("The selected page has changed.")
        return submit(currentSession, DocumentCommand.EditStrokes(identityGenerator.nextIdentity(),pageId,expected,replacements,insertions))
    }

    fun editSelectedElements(pageId:String,expected:Map<String,DocumentElement>,replacements:Map<String,DocumentElement?>,
        insertions:Map<String,List<DocumentElement>>):Boolean {
        val current=session ?: return reject("The note is not ready yet.")
        if(pageId!=mutableUiState.value.currentPageId || mutableUiState.value.textDraft!=null)return reject("Finish editing text first.")
        return submit(current,DocumentCommand.EditElements(identityGenerator.nextIdentity(),pageId,expected,replacements,insertions))
    }

    fun newStrokeIdentity():String=identityGenerator.nextIdentity()

    fun selectionColorHandled(id:String) {
        mutableUiState.update { if(it.selectionColorRequest?.id==id) it.copy(selectionColorRequest=null) else it }
    }

    fun selectPenColor(argb: Int) {
        val state=mutableUiState.value
        if(state.selectedStrokeIds.isNotEmpty()) {
            val pageId=state.currentPageId ?: return
            mutableUiState.update { it.copy(selectionColorRequest=SelectionColorRequest(identityGenerator.nextIdentity(),
                pageId,state.selectedStrokeIds,argb or 0xFF000000.toInt())) }
            return
        }
        preferences.selectPenColor(argb)
        selectTool(InkTool.PEN)
    }

    fun toggleFavoriteColor(argb: Int) = preferences.toggleFavoriteColor(argb)
    fun retryColorPreferences() = preferences.retrySave()

    fun selectPenSize(size: PenSize) {
        mutableUiState.update {
            if (it.penSize == size && it.selectedTool == InkTool.PEN) return@update it
            it.copy(selectedTool = InkTool.PEN, manualToolToken=it.manualToolToken+1, buttonTool=null, penButtonLatch=null, penSize = size, message = null)
        }
    }

    fun selectEraserSize(size: EraserSize) {
        mutableUiState.update {
            if (it.eraserTool == InkTool.REGULAR_ERASER) {
                it.copy(selectedTool = it.eraserTool, manualToolToken=it.manualToolToken+1, buttonTool=null, penButtonLatch=null, regularEraserSize = size, message = null)
            } else {
                it.copy(selectedTool = it.eraserTool, manualToolToken=it.manualToolToken+1, buttonTool=null, penButtonLatch=null, eraserSize = size, message = null)
            }
        }
    }

    fun eraseStrokeParts(replacements: Map<String, List<DocumentElement.InkStroke>>): Boolean {
        val currentSession = session ?: return reject("The note is not ready yet.")
        val page = currentPage() ?: return reject("The note has no page.")
        return submit(currentSession, DocumentCommand.EraseStrokeParts(
            commandId = identityGenerator.nextIdentity(),
            pageId = page.id,
            replacements = replacements.mapValues { (_, pieces) ->
                pieces.map { it.copy(id = identityGenerator.nextIdentity()) }
            },
        ))
    }

    fun addStroke(capturedStroke: CapturedStroke): Boolean {
        val currentSession = session ?: return reject("The note is not ready yet.")
        val page = capturedStroke.pageId?.let { id -> currentSession.state.value.document.pages.firstOrNull { it.id == id } }
            ?: if (capturedStroke.pageId == null) currentPage() else null
        if (page == null) return reject("The stroke’s original page is no longer available.")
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
        val paper = currentSession.state.value.document.newPagePreset ?: page.paperSettings()
        val newPage = NotePage(
            id = identityGenerator.nextIdentity(),
            widthPoints = paper.widthPoints,
            heightPoints = paper.heightPoints,
            background = paper.background,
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
            mutableUiState.update { it.copy(currentPageId = newPage.id, selectedStrokeIds = emptySet(),selectionColorRequest=null) }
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

    fun requestPaperSettings(settings: PaperSettings, target: PaperSettingsTarget) {
        val page = currentPage() ?: return rejectUnit("The page no longer exists.")
        stagePaperChange(page.id, settings, target)
    }

    private fun stagePaperChange(pageId: String, settings: PaperSettings, target: PaperSettingsTarget) {
        try { settings.requireValid() } catch (_: IllegalArgumentException) {
            return rejectUnit("Enter valid page dimensions.")
        }
        val document = session?.state?.value?.document ?: return rejectUnit("The note is not ready yet.")
        val affected = when (target) {
            PaperSettingsTarget.CURRENT_PAGE -> document.pages.filter { it.id == pageId }
            PaperSettingsTarget.FUTURE_PAGES -> emptyList()
            PaperSettingsTarget.ALL_PAGES -> document.pages.filter { it.background !is PageBackground.Pdf }
        }
        if (affected.any { it.resizeWouldHideInk(settings) }) {
            mutableUiState.update { it.copy(pendingPaperChange = PaperChangeConfirmation(pageId, settings, target, document.revision)) }
        } else applyPaperSettings(pageId, settings, target)
    }

    fun confirmPaperResize() {
        val pending = mutableUiState.value.pendingPaperChange ?: return
        mutableUiState.update { it.copy(pendingPaperChange = null) }
        if (session?.state?.value?.document?.revision != pending.revision) {
            stagePaperChange(pending.pageId, pending.settings, pending.target)
        } else applyPaperSettings(pending.pageId, pending.settings, pending.target)
    }

    fun dismissPaperResize() { mutableUiState.update { it.copy(pendingPaperChange = null) } }

    private fun applyPaperSettings(pageId: String, settings: PaperSettings, target: PaperSettingsTarget) {
        val currentSession = session ?: return
        val document = currentSession.state.value.document
        if (target == PaperSettingsTarget.FUTURE_PAGES && document.newPagePreset == settings) return
        if (target == PaperSettingsTarget.CURRENT_PAGE && document.pages.any { it.id == pageId && it.paperSettings() == settings }) return
        if (target == PaperSettingsTarget.ALL_PAGES && document.newPagePreset == settings && document.pages.filter { it.background !is PageBackground.Pdf }.all { it.paperSettings() == settings }) return
        submit(currentSession, DocumentCommand.ChangePaperSettings(identityGenerator.nextIdentity(), pageId, settings, target))
    }

    fun undo() { requestHistory(HistoryDirection.UNDO) }
    fun redo() { requestHistory(HistoryDirection.REDO) }
    fun undoFromGesture(): Boolean = if(mutableUiState.value.textDraft!=null)false else requestHistory(HistoryDirection.UNDO, fromGesture = true)

    fun dismissHistory() { mutableUiState.update { it.copy(pendingHistory = null) } }
    fun confirmHistory() {
        val pending = mutableUiState.value.pendingHistory ?: return
        if (pending.hiddenPageId == null) requestHistory(pending.direction, pending.summary.token)
    }
    fun goToHistoryPage() {
        val pending = mutableUiState.value.pendingHistory ?: return
        val pageId = pending.hiddenPageId ?: return
        val current = session?.state?.value ?: return
        val summary = if (pending.direction == HistoryDirection.UNDO) current.nextUndo else current.nextRedo
        if (summary != pending.summary || current.document.pages.none { it.id == pageId }) {
            dismissHistory(); return
        }
        mutableUiState.update { it.copy(currentPageId = pageId, selectedStrokeIds = emptySet(),
            selectionColorRequest = null, pendingHistory = null, undoSequenceToken = it.undoSequenceToken + 1) }
    }
    private fun requestHistory(direction: HistoryDirection, confirmedToken: Long? = null, fromGesture: Boolean = false): Boolean {
        val currentSession = session ?: return reject("The note is not ready yet.")
        val visiblePages = visiblePageIds
        if (fromGesture && !currentSession.state.value.canUndo) return false
        if (!fromGesture) mutableUiState.update { it.copy(undoSequenceToken = it.undoSequenceToken + 1) }
        return when (val outcome = currentSession.requestHistory(direction, visiblePages, confirmedToken)) {
            is HistorySubmission.Applied -> {
                val after = currentSession.state.value.document
                mutableUiState.update {
                    it.copy(currentPageId = outcome.focusPageId ?: it.currentPageId?.takeIf { id -> after.pages.any { page -> page.id == id } } ?: after.pages.first().id,
                        inputResetToken = it.inputResetToken + 1, pendingPageDeletion = null,
                        pendingPaperChange = null, pendingHistory = null, selectionColorRequest = null, message = null)
                }
                true
            }
            is HistorySubmission.HiddenPage -> {
                mutableUiState.update { it.copy(pendingHistory = HistoryNotice(direction, outcome.summary, outcome.pageId), undoSequenceToken = it.undoSequenceToken + 1) }
                false
            }
            is HistorySubmission.ConfirmationRequired -> {
                mutableUiState.update { it.copy(pendingHistory = HistoryNotice(direction, outcome.summary), undoSequenceToken = it.undoSequenceToken + 1) }
                false
            }
            is HistorySubmission.Rejected -> {
                mutableUiState.update { it.copy(pendingHistory = null, undoSequenceToken = it.undoSequenceToken + 1) }
                reject(outcome.message)
            }
        }
    }

    fun retrySave() {
        mutableUiState.update { it.copy(message = null) }
        session?.retrySave()
    }

    private fun submit(session: DocumentSession, command: DocumentCommand): Boolean =
        when (val outcome = session.submit(command)) {
            is CommandSubmission.Accepted -> {
                mutableUiState.update { it.copy(message = null, pendingHistory = null) }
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
            it.copy(currentPageId = document.pages[target].id, selectedStrokeIds = emptySet(), selectionColorRequest=null, pendingHistory=null, undoSequenceToken=it.undoSequenceToken+1, message = null)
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
                    selectedStrokeIds = emptySet(),
                    selectionColorRequest=null,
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
