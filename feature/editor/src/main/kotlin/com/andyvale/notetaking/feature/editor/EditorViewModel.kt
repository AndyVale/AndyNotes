package com.andyvale.notetaking.feature.editor

import com.andyvale.notetaking.core.contracts.ImageImport
import com.andyvale.notetaking.core.contracts.ImageImportResult
import com.andyvale.notetaking.core.contracts.DrawingColorTarget
import com.andyvale.notetaking.core.document.StrokeTip
import com.andyvale.notetaking.core.contracts.WritingOptions
import com.andyvale.notetaking.core.document.withIdentity
import com.andyvale.notetaking.core.document.FormulaConversion
import com.andyvale.notetaking.core.document.conversionFingerprint
import com.andyvale.notetaking.core.document.NativeGraphicKind

import com.andyvale.notetaking.core.document.matchesOriginal
import com.andyvale.notetaking.core.document.overflows
import com.andyvale.notetaking.core.document.rebaseTextSelection
import com.andyvale.notetaking.core.document.TextContentType
import com.andyvale.notetaking.core.document.stepFont
import com.andyvale.notetaking.core.document.changeFontSize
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
import com.andyvale.notetaking.core.document.captureOrderOrNull
import com.andyvale.notetaking.core.document.vectorStroke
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
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Temporary document-space placement. An activity result never chooses its own destination. */
data class ImageFrame(
    val operationId: String, val pageId: String, val layerId: String,
    val left: Float, val top: Float, val width: Float, val height: Float,
    val loading: Boolean = false, val failure: ImageImportResult.Failure? = null,
)

data class EditorUiState(
    val imageFrame: ImageFrame? = null,
    val textDraft: com.andyvale.notetaking.core.document.TextDraft? = null,
    val recoverableTextDraft: com.andyvale.notetaking.core.document.TextDraft? = null,
    val textFormattingSelection:Pair<Int,Int>? = null,
    val textPreferences:com.andyvale.notetaking.core.contracts.TextPreferencesState = com.andyvale.notetaking.core.contracts.TextPreferencesState(),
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
    val editingPageId: String? = null,
    val pageNavigationToken: Long = 0,
    val visualization: com.andyvale.notetaking.core.contracts.PageVisualizationState = com.andyvale.notetaking.core.contracts.PageVisualizationState(),
    val canUndo: Boolean = false,
    val canRedo: Boolean = false,
    val pendingHistory: HistoryNotice? = null,
    val undoSequenceToken: Long = 0,
    val inputResetToken: Long = 0,
    val pendingPageDeletion: PageDeletionConfirmation? = null,
    val message: String? = null,
    val recognizedGeometry: List<com.andyvale.notetaking.engine.ink.NativeStrokeGeometry> = emptyList(),
    val penColors: PenColorState = PenColorState(),
    val toolSizes: com.andyvale.notetaking.core.contracts.ToolSizeState = com.andyvale.notetaking.core.contracts.ToolSizeState(),
    val pendingPaperChange: PaperChangeConfirmation? = null,
    val pdfProgress: com.andyvale.notetaking.core.contracts.PdfProgress? = null,
    val xoppExportTitle:String? = null,
    val xoppSupportsStandalone:Boolean = false,
    val xoppWorking:Boolean = false,
    val importWarning:String? = null,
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
    private val textPreferences:com.andyvale.notetaking.core.contracts.TextPreferencesRepository? = null,
    private val visualizationPreferences: com.andyvale.notetaking.core.contracts.PageVisualizationPreferences? = null,
    private val shapeRecognizer: com.andyvale.notetaking.core.contracts.ShapeRecognizer? = null,
    private val textMeasurer: com.andyvale.notetaking.core.contracts.TextMeasurer? = null,
    private val xoppTransfer:com.andyvale.notetaking.core.contracts.XoppTransfer? = null,
    private val imageImport: ImageImport? = null,
) : ViewModel() {
    private val mutableUiState = MutableStateFlow(EditorUiState())
    val uiState: StateFlow<EditorUiState> = mutableUiState.asStateFlow()
    private var session: DocumentSession? = null
    private val recognition = shapeRecognizer?.let { recognizer ->
        MagicRecognitionWorker(viewModelScope,recognizer) { pageId,expected,replacement,geometry ->
            val owner=session ?: return@MagicRecognitionWorker
            // Carry worker-prepared outlines with the replacement, avoiding a page-loading flash.
            mutableUiState.update { it.copy(recognizedGeometry=(it.recognizedGeometry+geometry).takeLast(8)) }
            owner.submit(DocumentCommand.RecognizeStroke(identityGenerator.nextIdentity(),pageId,expected,replacement))
        }
    }
    private var pendingAcceptedTextRevision:Long?=null
    private var pendingTextStartJob:kotlinx.coroutines.Job?=null
    private var visiblePageIds: Set<String> = emptySet()
    fun setVisiblePages(pageIds: Set<String>) { visiblePageIds = pageIds.toSet() }

    private var exportJob:kotlinx.coroutines.Job?=null
    private var preparedXopp:com.andyvale.notetaking.core.contracts.PreparedXoppExport?=null
    fun dismissImportWarning() { mutableUiState.update { it.copy(importWarning=null) } }
    fun prepareXopp() {
        if(exportJob?.isActive==true)return
        discardXopp()
        exportJob=viewModelScope.launch {
            try {
                mutableUiState.update { it.copy(xoppWorking=true,pdfProgress=com.andyvale.notetaking.core.contracts.PdfProgress("Preparing XOPP export…")) }
                val prepared=checkNotNull(xoppTransfer).prepare(documentId) { p->mutableUiState.update { it.copy(pdfProgress=com.andyvale.notetaking.core.contracts.PdfProgress(p.message,p.fraction,p.canCancel)) } }
                preparedXopp=prepared
                mutableUiState.update { it.copy(xoppExportTitle=prepared.title,xoppSupportsStandalone=prepared.supportsStandalone) }
            } catch(cancelled:kotlinx.coroutines.CancellationException) { throw cancelled }
            catch(error:Exception) { pdfFeedback(error.message ?: "XOPP export preparation failed.") }
            finally { mutableUiState.update { it.copy(pdfProgress=null,xoppWorking=false) } }
        }
    }
    fun discardXopp() { preparedXopp?.close();preparedXopp=null;mutableUiState.update { it.copy(xoppExportTitle=null) } }
    fun exportXopp(destination:com.andyvale.notetaking.core.contracts.XoppDestination) {
        val prepared=preparedXopp ?: return pdfFeedback("Prepare the XOPP export again.")
        preparedXopp=null
        mutableUiState.update { it.copy(xoppExportTitle=null,xoppWorking=true) }
        exportJob=viewModelScope.launch {
            try {
                when(val outcome=prepared.publish(destination) { p->mutableUiState.update { it.copy(pdfProgress=com.andyvale.notetaking.core.contracts.PdfProgress(p.message,p.fraction,p.canCancel)) } }) {
                    is com.andyvale.notetaking.core.contracts.XoppExportOutcome.Exported->pdfFeedback("XOPP export completed: ${outcome.files} files written.")
                    is com.andyvale.notetaking.core.contracts.XoppExportOutcome.Failed->pdfFeedback(outcome.message)
                }
            } catch(cancelled:kotlinx.coroutines.CancellationException) { pdfFeedback(if((cancelled as? com.andyvale.notetaking.core.contracts.XoppExportCancellation)?.incompleteFilesRemain==true) "XOPP export canceled. Some incomplete files could not be removed from the selected directory." else "XOPP export canceled.");throw cancelled }
            catch(_:Exception) { pdfFeedback("XOPP export failed. Check the selected destination.") }
            finally { prepared.close();mutableUiState.update { it.copy(pdfProgress=null,xoppWorking=false) } }
        }.also { job->job.invokeOnCompletion { prepared.close() } }
    }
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
            } catch(cancellation:kotlinx.coroutines.CancellationException) { pdfFeedback("PDF export canceled. Check the selected file before use. It may be incomplete.");throw cancellation }
            catch(_:Exception) { pdfFeedback("PDF export failed. Check available storage and try again.") }
            finally { mutableUiState.update { it.copy(pdfProgress=null) } }
        }
    }
    fun cancelPdf() { if(mutableUiState.value.pdfProgress?.canCancel==true) exportJob?.cancel() }
    fun pdfFeedback(message:String) { mutableUiState.update { it.copy(message=message) } }

    init {
        viewModelScope.launch { visualizationPreferences?.state?.collect { value -> mutableUiState.update { it.copy(visualization=value) } } }
        viewModelScope.launch { textPreferences?.state?.collect { value -> mutableUiState.update { it.copy(textPreferences=value) } } }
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
            preferences.toolSizes(documentId).collect { sizes -> mutableUiState.update {
                it.copy(toolSizes = sizes, penSize = PenSize(sizes.sizes.pen),
                    eraserSize = EraserSize(sizes.sizes.strokeEraser),
                    regularEraserSize = EraserSize(sizes.sizes.regularEraser))
            } }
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
                        recognition?.retain(state.document)
                        mutableUiState.update { current ->
                            current.copy(
                                isLoading = false,
                                document = state.document,
                                imageFrame = current.imageFrame?.takeIf { frame ->
                                    state.document.pages.any { it.id == frame.pageId }
                                },
                                importWarning=if(current.document==null)state.document.importWarnings.takeIf { it.isNotEmpty() }?.joinToString(" ") else current.importWarning,
                                editingPageId=current.editingPageId?.takeIf { id -> state.document.pages.any { it.id==id } }
                                    ?: current.currentPageId?.takeIf { id -> state.document.pages.any { it.id==id } } ?: state.document.pages.first().id,
                                durableRevision = state.durableRevision,
                                saveStatus = state.saveStatus,
                                currentPageId = current.currentPageId
                                    ?.takeIf { selectedId ->
                                        state.document.pages.any { it.id == selectedId }
                                    }
                                    ?: state.document.pages.first().id,
                                selectedStrokeIds = if(current.selectedStrokeIds.isEmpty()) emptySet() else current.selectedStrokeIds.intersect(
                                    state.document.pages.firstOrNull { it.id == (current.editingPageId ?: current.currentPageId) }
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
                val owner=checkNotNull(session)
                if(document.pages.any { it.id==value.pageId && it.pendingContent }) {
                    owner.prioritizePage(value.pageId)
                    owner.state.first { state ->
                        state.saveStatus==SaveStatus.FAILED || state.document.pages.none { it.id==value.pageId && it.pendingContent }
                    }
                }
                val existing=owner.state.value.document.pages.firstOrNull { it.id==value.pageId }
                    ?.layers?.flatMap { it.elements }?.filterIsInstance<DocumentElement.TextElement>()?.firstOrNull { it.id==value.elementId }
                if(existing!=null && value.copy(original=existing).matchesOriginal()) {
                    if((session?.state?.value?.durableRevision ?: -1)>=document.revision)textDrafts.clear(documentId)
                    else pendingAcceptedTextRevision=document.revision
                } else mutableUiState.update { it.copy(recoverableTextDraft=value) }
            }
            com.andyvale.notetaking.core.contracts.DraftReadResult.Failed -> mutableUiState.update { it.copy(textError="The text draft could not be recovered. Existing saved notes are intact.") }
            null -> Unit
        }
    }
    fun requestLeaveText(action:()->Unit) {
        if(mutableUiState.value.textDraft==null)action()
        else { leaveTextAction=action;commitTextDraft() }
    }
    fun stayInText() { leaveTextAction=null;mutableUiState.update { it.copy(pendingDraftExit=false) } }
    fun beginText(x:Float,y:Float,width:Float=144f,height:Float=36f) = beginTextOnPage(mutableUiState.value.editingPageId ?: mutableUiState.value.currentPageId,x,y,width,height)
    fun beginTextOnPage(pageId:String?,x:Float,y:Float,width:Float,height:Float) {
        if(session==null)return
        val page=mutableUiState.value.document?.pages?.firstOrNull { it.id==pageId } ?: return
        val draft=TextDraft(documentId,page.id,identityGenerator.nextIdentity(),"",mutableUiState.value.writingStyle,x,y,widthPoints=width,minimumHeightPoints=height,heightPoints=height,contentType=mutableUiState.value.textPreferences.type)
        startTextDraft(draft)
    }
    fun editText(element:DocumentElement.TextElement) = editTextOnPage(mutableUiState.value.editingPageId ?: mutableUiState.value.currentPageId,element)
    fun convertImportedFormula(element:DocumentElement.NativeGraphic) {
        if(element.kind!=NativeGraphicKind.PDF_FORMULA)return
        requestLeaveText {
            viewModelScope.launch {
                val page=mutableUiState.value.document?.pages?.firstOrNull { p -> p.layers.any { it.elements.any { source -> source==element } } } ?: return@launch
                val fingerprint=kotlinx.coroutines.runInterruptible(kotlinx.coroutines.Dispatchers.Default) { element.conversionFingerprint() }
                startTextDraft(TextDraft(documentId,page.id,identityGenerator.nextIdentity(),"\$\$\n${element.source}\n\$\$",mutableUiState.value.writingStyle,element.xPoints,element.yPoints,
                    widthPoints=maxOf(144f,element.widthPoints),minimumHeightPoints=maxOf(24f,element.heightPoints),heightPoints=maxOf(24f,element.heightPoints),
                    contentType=TextContentType.MARKDOWN,formulaConversion=FormulaConversion(element.id,fingerprint)))
            }
        }
    }
    fun editTextOnPage(pageId:String?,element:DocumentElement.TextElement) {
        val page=mutableUiState.value.document?.pages?.firstOrNull { it.id==pageId } ?: return
        if(page.layers.none { layer -> layer.elements.any { it==element } })return
        startTextDraft(TextDraft(documentId,page.id,element.id,element.text,element.style,element.xPoints,element.yPoints,element,
            widthPoints=element.widthPoints,minimumHeightPoints=element.minimumHeightPoints,heightPoints=element.heightPoints,backgroundArgb=element.backgroundArgb))
    }
    private fun startTextDraft(draft:TextDraft) {
        if(mutableUiState.value.recoverableTextDraft!=null) {
            mutableUiState.update { it.copy(textError="Restore or discard the recovered draft before opening another text field.") };return
        }
        val accepted=pendingAcceptedTextRevision
        val current=session
        if(accepted!=null && current!=null && current.state.value.durableRevision<accepted) {
            if(current.state.value.saveStatus==SaveStatus.FAILED) {
                mutableUiState.update { it.copy(textError="The previous text is not saved yet. Retry saving before opening another field; its recovery draft is retained.") };return
            }
            val token=mutableUiState.value.manualToolToken
            pendingTextStartJob?.cancel()
            pendingTextStartJob=viewModelScope.launch {
                val saved=current.state.first { it.durableRevision>=accepted || it.saveStatus==SaveStatus.FAILED }
                pendingTextStartJob=null
                if(saved.durableRevision<accepted) {
                    mutableUiState.update { it.copy(textError="The previous text is not saved yet. Retry saving before opening another field; its recovery draft is retained.") }
                } else if(mutableUiState.value.currentPageId==draft.pageId && mutableUiState.value.manualToolToken==token)startTextDraft(draft)
            }
            return
        }
        pendingAcceptedTextRevision=null
        if(mutableUiState.value.textDraft!=null) {
            val old=mutableUiState.value.textDraft
            if(old?.original==null && old?.text?.isBlank()==true)cancelTextDraft()
            else { requestLeaveText { startTextDraft(draft) };return }
        }
        draft.requireValid()
        mutableUiState.update { it.copy(textDraft=draft,selectedTool=InkTool.WRITING,buttonTool=null,penButtonLatch=null,
            selectedStrokeIds=emptySet(),textError=null,manualToolToken=it.manualToolToken+1) }
        textDrafts?.save(draft)
    }
    fun updateTextDraft(draft:TextDraft) {
        if(mutableUiState.value.textCommitting || mutableUiState.value.textDraft?.elementId!=draft.elementId)return
        val before=mutableUiState.value.textDraft
        if(before!=null && before.text!=draft.text)formattingSelection?.takeIf { it.first==draft.elementId }?.let { range ->
            val rebased=rebaseTextSelection(before.text,draft.text,range.second,range.third)
            formattingSelection=Triple(range.first,rebased.first,rebased.second)
        }
        mutableUiState.update { it.copy(textDraft=draft,textFormattingSelection=formattingSelection?.let { range -> range.second to range.third },textError=if(draft.text.length>TextLimits.MAX_CHARACTERS) "A text box supports up to 100,000 characters. Reduce it before applying; the last recoverable draft is retained." else null) }
        if(draft.text.length<=TextLimits.MAX_CHARACTERS)textDrafts?.save(draft)
    }
    fun setWritingStyle(style:TextStyle) {
        if(mutableUiState.value.textCommitting)return
        try { style.requireValid() } catch(_:IllegalArgumentException) { return }
        mutableUiState.update { it.copy(writingStyle=style,textDraft=it.textDraft?.copy(style=style)) }
        mutableUiState.value.textDraft?.let { textDrafts?.save(it) }
    }
    fun setTextType(type:TextContentType) {
        if(mutableUiState.value.textCommitting || mutableUiState.value.textPreferences.loading)return
        textPreferences?.setType(type)
        mutableUiState.update { it.copy(textPreferences=it.textPreferences.copy(type=type)) }
        mutableUiState.value.textDraft?.let { updateTextDraft(it.copy(contentType=type)) }
    }
    fun retryTextPreferences() { textPreferences?.retry() }
    private var formattingSelection:Triple<String,Int,Int>?=null
    fun textFormattingMenu(open:Boolean) {
        formattingSelection=if(open)mutableUiState.value.textDraft?.let { Triple(it.elementId,it.selectionStart,it.selectionEnd) } else null
        mutableUiState.update { it.copy(textFormattingSelection=formattingSelection?.let { range -> range.second to range.third }) }
    }
    private var textSizeJob:kotlinx.coroutines.Job?=null
    private var textCommitWaitJob:kotlinx.coroutines.Job?=null
    fun changeTextSize(absolute:Float?=null,increase:Boolean=true) {
        val snapshot=mutableUiState.value.textDraft
        if(snapshot==null) {
            val style=mutableUiState.value.writingStyle
            setWritingStyle(if(absolute!=null)style.copy(sizePoints=absolute) else style.stepFont(false,increase));return
        }
        if(mutableUiState.value.textCommitting)return
        val selection=formattingSelection?.takeIf { it.first==snapshot.elementId }?.let { it.second to it.third }
            ?: (snapshot.selectionStart to snapshot.selectionEnd)
        val previous=textSizeJob
        textSizeJob=viewModelScope.launch {
            try {
                previous?.join()
                val source=mutableUiState.value.textDraft?.takeIf { it.elementId==snapshot.elementId } ?: return@launch
                val target=rebaseTextSelection(snapshot.text,source.text,selection.first,selection.second)
                val atomic=checkNotNull(textMeasurer).atomicRanges(source.text,source.contentType)
                val current=mutableUiState.value.textDraft?.takeIf { it.elementId==source.elementId && it.text==source.text && it.contentType==source.contentType } ?: return@launch
                val changed=current.changeFontSize(absolute=absolute,increase=increase,start=target.first,end=target.second,atomic=atomic)
                updateTextDraft(changed)
                mutableUiState.update { it.copy(writingStyle=changed.style) }
            } catch(cancelled:kotlinx.coroutines.CancellationException) { throw cancelled }
            catch(error:Exception) { mutableUiState.update { it.copy(textError=error.message ?: "Text sizing failed. The draft is retained.") } }
        }
    }
    fun setTextBackground(argb:Long) {
        if(argb !in 0..0xFFFFFFFFL || mutableUiState.value.textCommitting)return
        mutableUiState.value.textDraft?.let { updateTextDraft(it.copy(backgroundArgb=argb)) }
    }
    private var textRecoveryJob:kotlinx.coroutines.Job?=null
    fun restoreTextDraft() {
        if(textRecoveryJob?.isActive==true)return
        val value=mutableUiState.value.recoverableTextDraft ?: return
        fun activate(restored:com.andyvale.notetaking.core.document.TextDraft) {
            val document=mutableUiState.value.document ?: return
            val page=document.pages.firstOrNull { it.id==restored.pageId } ?: currentPage() ?: return
            val source=page.layers.flatMap { it.elements }.firstOrNull { it.id==restored.elementId }
            val conflict=source!=restored.original || (source!=null && restored.original==null)
            val draft=if(conflict)restored.copy(pageId=page.id,elementId=identityGenerator.nextIdentity(),original=null) else restored.copy(pageId=page.id)
            mutableUiState.update { it.copy(recoverableTextDraft=null,currentPageId=page.id,editingPageId=page.id,pageNavigationToken=it.pageNavigationToken+1) };startTextDraft(draft)
        }
        if(value.widthPoints!=null) { activate(value);return }
        val original=value.original
        if(original!=null) {
            activate(value.copy(widthPoints=original.widthPoints,minimumHeightPoints=original.minimumHeightPoints,heightPoints=original.heightPoints));return
        }
        textRecoveryJob=viewModelScope.launch {
            try {
                val measured=textMeasurer?.measure(value.text.ifBlank { "M" },value.style,null)
                    ?: com.andyvale.notetaking.core.contracts.TextMeasurement(144f,36f)
                activate(value.copy(widthPoints=measured.widthPoints,minimumHeightPoints=measured.heightPoints,heightPoints=measured.heightPoints))
            } catch(cancelled:kotlinx.coroutines.CancellationException) { throw cancelled }
            catch(_:Exception) { mutableUiState.update { it.copy(textError="The recovered text layout could not be prepared. The recovery record is retained.") } }
        }
    }
    fun discardRecoveredText() { mutableUiState.update { it.copy(recoverableTextDraft=null) };textDrafts?.clear(documentId) }
    fun retryTextDraft() { textDrafts?.retry(documentId) }
    fun cancelTextDraft() {
        if(mutableUiState.value.textCommitting || mutableUiState.value.textDraft==null)return
        mutableUiState.update { it.copy(textDraft=null,pendingDraftExit=false,textError=null) };textDrafts?.clear(documentId)
        val action=leaveTextAction;leaveTextAction=null;action?.invoke()
    }
    fun commitTextDraft() {
        val draft=mutableUiState.value.textDraft ?: return
        if(textSizeJob?.isActive==true) {
            if(textCommitWaitJob?.isActive!=true)textCommitWaitJob=viewModelScope.launch {
                while(textSizeJob?.isActive==true)textSizeJob?.join()
                if(mutableUiState.value.textDraft?.elementId==draft.elementId)commitTextDraft()
            }
            return
        }
        if(mutableUiState.value.textCommitting)return
        val current=session ?: return
        mutableUiState.update { it.copy(textCommitting=true,textError=null) }
        viewModelScope.launch {
            try {
                val unchanged=draft.matchesOriginal()
                val element=when {
                    draft.text.isBlank() -> null
                    unchanged -> draft.original
                    else -> {
                        TextLimits.requireValid(draft.text)
                        val native=draft.original?.nativeLayout==true && draft.contentType==TextContentType.PLAIN && draft.fontSizes.isEmpty()
                        val measurement=if(native)checkNotNull(textMeasurer).measureNative(draft.text,draft.style)
                            else checkNotNull(textMeasurer).measureContent(draft.text,draft.style,draft.widthPoints,draft.contentType,draft.fontSizes)
                        val width=if(native)measurement.widthPoints else draft.widthPoints ?: measurement.widthPoints
                        val minimum=if(native)measurement.heightPoints else draft.minimumHeightPoints ?: measurement.heightPoints
                        DocumentElement.TextElement(draft.elementId,draft.text,draft.style,draft.xPoints,draft.yPoints,
                            width,maxOf(minimum,measurement.heightPoints),if(native)1 else 2,minimum,draft.backgroundArgb,draft.contentType,draft.rendererVersion,draft.fontSizes,measurement.paintedBounds,native)
                    }
                }
                val layer=mutableUiState.value.document?.pages?.firstOrNull { it.id==draft.pageId }?.layers?.lastOrNull()
                    ?: error("The page no longer exists.")
                val edited=!unchanged && draft.original!=element
                if(edited) {
                    val conversion=draft.formulaConversion
                    val native=conversion?.let { source ->
                        val original=current.state.value.document.pages.firstOrNull { it.id==draft.pageId }?.layers?.flatMap { it.elements }
                            ?.filterIsInstance<DocumentElement.NativeGraphic>()?.firstOrNull { it.id==source.elementId }
                            ?: error("The original formula changed. Its conversion draft is retained.")
                        check(kotlinx.coroutines.runInterruptible(kotlinx.coroutines.Dispatchers.Default) { original.conversionFingerprint() }==source.sha256) { "The original formula changed. Its conversion draft is retained." }
                        original
                    }
                    val command=if(native!=null)DocumentCommand.ConvertFormula(identityGenerator.nextIdentity(),draft.pageId,native,element)
                    else DocumentCommand.EditElements(identityGenerator.nextIdentity(),draft.pageId,
                        draft.original?.let { mapOf(it.id to it) }.orEmpty(),
                        if(draft.original==null)emptyMap() else mapOf(draft.elementId to element),
                        if(draft.original==null && element!=null)mapOf(layer.id to listOf(element)) else emptyMap())
                    if(!submit(current,command))error("The text could not be applied. The draft is retained.")
                }
                // Retain recovery until the accepted command is durable, including screen destruction.
                val acceptedRevision=if(edited)current.state.value.document.revision else current.state.value.durableRevision
                pendingAcceptedTextRevision=acceptedRevision
                mutableUiState.update { it.copy(textDraft=null,textCommitting=false,pendingDraftExit=false,selectedStrokeIds=emptySet(),writingStyle=draft.style) }
                val action=leaveTextAction;leaveTextAction=null;action?.invoke()
                while(current.state.value.durableRevision<acceptedRevision) {
                    if(current.state.value.saveStatus==SaveStatus.FAILED)return@launch
                    kotlinx.coroutines.delay(50)
                }
                if(pendingAcceptedTextRevision==acceptedRevision) {
                    pendingAcceptedTextRevision=null
                    if(mutableUiState.value.textDraft==null)textDrafts?.clear(documentId)
                }
            } catch(cancelled:kotlinx.coroutines.CancellationException) { throw cancelled }
            catch(error:Exception) { mutableUiState.update { it.copy(textCommitting=false,textError=error.message ?: "The text could not be applied.") } }
        }
    }

    override fun onCleared() { discardXopp();recognition?.close();penDevices?.stop() }
    fun observePenButtons(report:com.andyvale.notetaking.core.contracts.PenButtonReport) { penDevices?.observe(report) }
    fun penLatchChanged(latch:com.andyvale.notetaking.core.contracts.PenButtonLatch?) {
        mutableUiState.update { if(it.penButtonLatch==latch)it else it.copy(penButtonLatch=latch) }
    }
    fun effectiveButtonTool(requested:InkTool?) { val tool=if(requested==InkTool.TEXT)InkTool.WRITING else requested; mutableUiState.update { if(it.buttonTool==tool)it else it.copy(buttonTool=tool,
        selectedStrokeIds=if(tool==InkTool.WRITING)emptySet() else it.selectedStrokeIds) } }

    fun renameDocument(title: String) {
        val currentSession = session ?: return rejectUnit("The note is not ready yet.")
        submit(currentSession, DocumentCommand.RenameDocument(identityGenerator.nextIdentity(), title))
    }

    private var readingImage: kotlinx.coroutines.Job? = null

    fun beginImageFrame(pageId: String, x: Float, y: Float, width: Float, height: Float) {
        val state = mutableUiState.value
        if (state.selectedTool != InkTool.IMAGE || state.textDraft != null || state.editingPageId != pageId) return
        val page = state.document?.pages?.firstOrNull { it.id == pageId && !it.pendingContent } ?: return
        val layer = page.layers.lastOrNull() ?: return
        if (!(x >= 0 && y >= 0 && width >= 1 && height >= 1 &&
                x + width <= page.widthPoints + .01f && y + height <= page.heightPoints + .01f)) return
        readingImage?.cancel()
        val frame = ImageFrame(identityGenerator.nextIdentity(), page.id, layer.id, x, y, width, height)
        mutableUiState.update { it.copy(imageFrame = frame, selectedStrokeIds = emptySet()) }
    }

    fun dismissImageFrame() {
        readingImage?.cancel()
        readingImage = null
        mutableUiState.update { it.copy(imageFrame = null) }
    }

    fun imagePicked(operationId: String, token: String?) {
        val frame = mutableUiState.value.imageFrame?.takeIf { it.operationId == operationId && !it.loading } ?: return
        if (token == null) return dismissImageFrame()
        val owner = session ?: return
        val importer = imageImport ?: return
        val pending = frame.copy(loading = true, failure = null)
        mutableUiState.update { it.copy(imageFrame = pending) }
        readingImage = viewModelScope.launch {
            val result = importer.read(token)
            val state = mutableUiState.value
            if (state.imageFrame != pending) return@launch
            val page = owner.state.value.document.pages.firstOrNull { it.id == frame.pageId }
            if (state.selectedTool != InkTool.IMAGE || state.editingPageId != frame.pageId ||
                state.textDraft != null || page == null || page.layers.none { it.id == frame.layerId } ||
                frame.left + frame.width > page.widthPoints + .01f || frame.top + frame.height > page.heightPoints + .01f) {
                mutableUiState.update { it.copy(imageFrame = null) }
                return@launch
            }
            when (result) {
                is ImageImportResult.Failure -> mutableUiState.update { it.copy(imageFrame = frame.copy(failure = result)) }
                is ImageImportResult.Ready -> {
                    val photo = DocumentElement.NativeGraphic(frame.operationId, frame.left, frame.top,
                        frame.width, frame.height, NativeGraphicKind.STILL_IMAGE, result.asset)
                    val command = DocumentCommand.EditElements(identityGenerator.nextIdentity(), page.id,
                        emptyMap(), emptyMap(), mapOf(frame.layerId to listOf(photo)))
                    if (submit(owner, command)) {
                        mutableUiState.update { it.copy(imageFrame = null, selectedStrokeIds = setOf(photo.id)) }
                    } else mutableUiState.update { it.copy(imageFrame = frame) }
                }
            }
        }
    }

    fun selectTool(requested: InkTool) {
        if (mutableUiState.value.imageFrame != null) dismissImageFrame()
        val tool=if(requested==InkTool.TEXT)InkTool.WRITING else requested
        mutableUiState.update { it.copy(selectedTool = tool, manualToolToken=it.manualToolToken+1, buttonTool=null, penButtonLatch=null,
                selectedStrokeIds = if(tool==InkTool.WRITING || tool==InkTool.IMAGE || it.selectedTool==InkTool.IMAGE) emptySet() else it.selectedStrokeIds, eraserTool = if (tool == InkTool.STROKE_ERASER || tool == InkTool.REGULAR_ERASER) tool else it.eraserTool, message = null) }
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
        if (pageId != (mutableUiState.value.editingPageId ?: mutableUiState.value.currentPageId)) return reject("The selected page has changed.")
        return submit(currentSession, DocumentCommand.EditStrokes(identityGenerator.nextIdentity(),pageId,expected,replacements,insertions))
    }

    fun editSelectedElements(pageId:String,expected:Map<String,DocumentElement>,replacements:Map<String,DocumentElement?>,
        insertions:Map<String,List<DocumentElement>>):Boolean {
        val current=session ?: return reject("The note is not ready yet.")
        if(pageId!=(mutableUiState.value.editingPageId ?: mutableUiState.value.currentPageId) || mutableUiState.value.textDraft!=null)return reject("Finish editing text first.")
        return submit(current,DocumentCommand.EditElements(identityGenerator.nextIdentity(),pageId,expected,replacements,insertions))
    }

    /** Viewport selection never requests a programmatic jump or clears a page-owned draft/selection. */
    fun viewportPageChanged(pageId:String) {
        session?.prioritizePage(pageId)
        if(mutableUiState.value.document?.pages?.none { it.id==pageId }!=false)return
        mutableUiState.update { if(it.currentPageId==pageId)it else it.copy(currentPageId=pageId) }
    }
    fun editingPageChanged(pageId:String) {
        if (mutableUiState.value.imageFrame?.let { it.pageId != pageId } == true) dismissImageFrame()
        mutableUiState.update { it.copy(currentPageId=pageId,editingPageId=pageId,
            selectedStrokeIds=if((it.editingPageId ?: it.currentPageId)==pageId)it.selectedStrokeIds else emptySet()) }
    }
    fun transferSelection(source:NotePage,destination:NotePage,translation:com.andyvale.notetaking.core.document.PreparedElementTranslation):Boolean {
        val current=session ?: return false
        if(mutableUiState.value.textDraft!=null)return reject("Finish editing text first.")
        val accepted=submit(current,DocumentCommand.MoveElementsToPage(identityGenerator.nextIdentity(),source,destination,translation.expected,translation.dx,translation.dy,translation))
        if(accepted)mutableUiState.update { it.copy(currentPageId=destination.id,editingPageId=destination.id,
            selectedStrokeIds=translation.expected.keys.toSet(),selectionColorRequest=null) }
        return accepted
    }

    fun newStrokeIdentity():String=identityGenerator.nextIdentity()

    fun selectionColorHandled(id:String) {
        mutableUiState.update { if(it.selectionColorRequest?.id==id) it.copy(selectionColorRequest=null) else it }
    }

    fun selectPenColor(argb: Int) {
        val state=mutableUiState.value
        if(state.textDraft!=null || state.selectedTool==InkTool.WRITING) {
            setWritingStyle((state.textDraft?.style ?: state.writingStyle).copy(colorArgb=argb.toLong() and 0xffffffffL))
            return
        }
        val target = state.selectedTool.colorTarget
        if(state.selectedStrokeIds.isNotEmpty()) {
            val pageId=state.editingPageId ?: state.currentPageId ?: return
            val colorable=state.document?.pages?.firstOrNull { it.id==pageId }?.layers?.flatMap { it.elements }
                ?.any { it.id in state.selectedStrokeIds && it !is DocumentElement.NativeGraphic }==true
            if(!colorable) { preferences.selectPenColor(argb, target ?: DrawingColorTarget.PEN);return }
            mutableUiState.update { it.copy(selectionColorRequest=SelectionColorRequest(identityGenerator.nextIdentity(),
                pageId,state.selectedStrokeIds,argb or 0xFF000000.toInt())) }
            return
        }
        preferences.selectPenColor(argb, target ?: DrawingColorTarget.PEN)
        if (target == null) selectTool(InkTool.PEN)
    }

    fun toggleFavoriteColor(argb: Int) = preferences.toggleFavoriteColor(argb)
    fun retryColorPreferences() {
        if (mutableUiState.value.penColors.saveFailed) preferences.retrySave()
        if (mutableUiState.value.toolSizes.saveFailed) preferences.retryToolSizes(documentId)
    }

    fun setInputActive(active:Boolean) { recognition?.setInputActive(active) }
    fun selectWritingOptions(options: WritingOptions) = preferences.selectWritingOptions(options)
    fun selectPenMode(mode:com.andyvale.notetaking.core.document.PenMode) = preferences.selectPenMode(mode)
    fun selectLineStyle(style:com.andyvale.notetaking.core.document.LineStyle) = preferences.selectLineStyle(style)

    fun selectPenSize(size: PenSize) {
        if (preferences.toolSizes(documentId).value.isLoading) return
        preferences.selectPenSize(documentId, size.value)
        mutableUiState.update {
            if (it.penSize == size && it.selectedTool == InkTool.PEN) return@update it
            it.copy(selectedTool = InkTool.PEN, manualToolToken=it.manualToolToken+1, buttonTool=null, penButtonLatch=null, penSize = size, message = null)
        }
    }

    fun selectEraserSize(size: EraserSize) {
        if (preferences.toolSizes(documentId).value.isLoading) return
        preferences.selectEraserSize(documentId, size.value, mutableUiState.value.eraserTool == InkTool.REGULAR_ERASER)
        mutableUiState.update {
            if (it.eraserTool == InkTool.REGULAR_ERASER) {
                it.copy(selectedTool = it.eraserTool, manualToolToken=it.manualToolToken+1, buttonTool=null, penButtonLatch=null, regularEraserSize = size, message = null)
            } else {
                it.copy(selectedTool = it.eraserTool, manualToolToken=it.manualToolToken+1, buttonTool=null, penButtonLatch=null, eraserSize = size, message = null)
            }
        }
    }

    fun eraseStrokeParts(replacements: Map<String, List<DocumentElement.InkStroke>>): Boolean = eraseStrokePartsOnPage(mutableUiState.value.editingPageId ?: mutableUiState.value.currentPageId,replacements)
    fun eraseElements(edit:com.andyvale.notetaking.engine.ink.ElementErase):Boolean {
        val current=session ?: return reject("The note is not ready yet.")
        val replacements=edit.replacements.mapValues { (_,pieces) -> pieces.map { source ->
            source.withIdentity(identityGenerator.nextIdentity(),source.captureOrderOrNull ?: 0L)
        } }
        return submit(current,DocumentCommand.EraseElementParts(identityGenerator.nextIdentity(),edit.pageId,edit.expected,replacements))
    }
    fun eraseStrokePartsOnPage(pageId:String?,replacements: Map<String, List<DocumentElement.InkStroke>>): Boolean {
        val currentSession = session ?: return reject("The note is not ready yet.")
        val page = mutableUiState.value.document?.pages?.firstOrNull { it.id==pageId } ?: return reject("The page no longer exists.")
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
        // Imported layers retain their visual order; new handwriting, like new text, is topmost.
        val layer = page.layers.lastOrNull() ?: return reject("The page has no editable layer.")
        val nextCaptureOrder = currentSession.nextCaptureOrder(page.id)
            ?: return reject("The page cannot accept new strokes.")
        val stroke = DocumentElement.InkStroke(
            id = identityGenerator.nextIdentity(),
            brush = capturedStroke.brush,
            samples = capturedStroke.samples,
            captureOrder = nextCaptureOrder,
        )
        val element:DocumentElement = if (capturedStroke.tip != StrokeTip.PRESSURE ||
            capturedStroke.pattern.style != com.andyvale.notetaking.core.document.LineStyle.CONTINUOUS)
            stroke.vectorStroke(capturedStroke.pattern, capturedStroke.tip) else stroke
        val command = if(element is DocumentElement.InkStroke)
            DocumentCommand.AddStroke(identityGenerator.nextIdentity(),page.id,layer.id,element)
        else DocumentCommand.EditElements(identityGenerator.nextIdentity(),page.id,emptyMap(),emptyMap(),mapOf(layer.id to listOf(element)))
        val accepted=submit(currentSession,command)
        if(accepted && capturedStroke.penMode==com.andyvale.notetaking.core.document.PenMode.MAGIC)
            recognition?.enqueue(page.id,element,stroke,capturedStroke.pattern)
        return accepted
    }

    fun eraseStrokes(strokeIds: Set<String>): Boolean = eraseStrokesOnPage(mutableUiState.value.editingPageId ?: mutableUiState.value.currentPageId,strokeIds)
    fun eraseStrokesOnPage(pageId:String?,strokeIds: Set<String>): Boolean {
        val currentSession = session ?: return reject("The note is not ready yet.")
        val page = mutableUiState.value.document?.pages?.firstOrNull { it.id==pageId } ?: return reject("The page no longer exists.")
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
        if (mutableUiState.value.imageFrame != null) dismissImageFrame()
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
            mutableUiState.update { it.copy(currentPageId = newPage.id, editingPageId=newPage.id, pageNavigationToken=it.pageNavigationToken+1, selectedStrokeIds = emptySet(),selectionColorRequest=null) }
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
        mutableUiState.update { it.copy(currentPageId = pageId, editingPageId=pageId, pageNavigationToken=it.pageNavigationToken+1, selectedStrokeIds = emptySet(),
            selectionColorRequest = null, pendingHistory = null, undoSequenceToken = it.undoSequenceToken + 1) }
    }
    private fun requestHistory(direction: HistoryDirection, confirmedToken: Long? = null, fromGesture: Boolean = false): Boolean {
        if (mutableUiState.value.imageFrame != null) dismissImageFrame()
        recognition?.invalidate()
        val currentSession = session ?: return reject("The note is not ready yet.")
        val visiblePages = visiblePageIds
        if (fromGesture && !currentSession.state.value.canUndo) return false
        if (!fromGesture) mutableUiState.update { it.copy(undoSequenceToken = it.undoSequenceToken + 1) }
        return when (val outcome = currentSession.requestHistory(direction, visiblePages, confirmedToken)) {
            is HistorySubmission.Applied -> {
                val after = currentSession.state.value.document
                mutableUiState.update {
                    it.copy(currentPageId = outcome.focusPageId ?: it.currentPageId?.takeIf { id -> after.pages.any { page -> page.id == id } } ?: after.pages.first().id,
                        editingPageId=outcome.focusPageId ?: it.editingPageId,
                        pageNavigationToken=if(outcome.focusPageId!=null && outcome.focusPageId !in visiblePageIds)it.pageNavigationToken+1 else it.pageNavigationToken,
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
                recognition?.retain(session.state.value.document)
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
        val currentId = currentPage()?.id ?: return
        val currentIndex = document.pages.indexOfFirst { it.id == currentId }
        if (currentIndex < 0) return
        val target = (currentIndex + offset).coerceIn(document.pages.indices)
        showPage(document.pages[target].id)
    }

    fun showPage(pageId: String) {
        if (mutableUiState.value.imageFrame != null) dismissImageFrame()
        session?.prioritizePage(pageId)
        mutableUiState.update {
            val pages = it.document?.pages ?: return@update it
            if (pages.none { page -> page.id == pageId }) return@update it
            it.copy(
                currentPageId = pageId,
                editingPageId = pageId,
                pageNavigationToken = it.pageNavigationToken + 1,
                selectedStrokeIds = emptySet(),
                selectionColorRequest = null,
                pendingHistory = null,
                undoSequenceToken = it.undoSequenceToken + 1,
                message = null,
            )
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
                    currentPageId = nextPageId, editingPageId=nextPageId, pageNavigationToken=it.pageNavigationToken+1,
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
