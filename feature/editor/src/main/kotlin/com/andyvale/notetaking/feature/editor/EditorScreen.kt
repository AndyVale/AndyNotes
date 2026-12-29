package com.andyvale.notetaking.feature.editor

import com.andyvale.notetaking.core.contracts.WritingOptions
import com.andyvale.notetaking.core.document.overflows
import com.andyvale.notetaking.core.document.containsDeviceImages
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.remember
import com.andyvale.notetaking.core.document.stepFont
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.draw.clipToBounds
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.andyvale.notetaking.core.contracts.PdfExportMode
import com.andyvale.notetaking.core.contracts.SaveStatus
import com.andyvale.notetaking.core.document.DocumentElement
import com.andyvale.notetaking.core.document.DocumentFactory
import com.andyvale.notetaking.core.document.PageBackground
import com.andyvale.notetaking.engine.ink.CapturedStroke
import com.andyvale.notetaking.engine.ink.EraserSize
import com.andyvale.notetaking.engine.ink.InkEditorView
import com.andyvale.notetaking.engine.ink.InkTool
import com.andyvale.notetaking.engine.ink.PenSize

private class TextInputOwner { var view:InkEditorView?=null }

@Composable
fun EditorRoute(
    documentId: String,
    onBack: () -> Unit,
    pdfPages: com.andyvale.notetaking.engine.pdf.PdfPageProvider? = null,
) {
    val viewModel = hiltViewModel<EditorViewModel, EditorViewModel.Factory>(
        creationCallback = { factory -> factory.create(documentId) },
    )
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    var exportMode by rememberSaveable { mutableStateOf(PdfExportMode.VIEWING_PRINTING) }
    var exportOverflow by rememberSaveable { mutableStateOf<PdfExportMode?>(null) }
    val exportPicker=androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.CreateDocument("application/pdf")) { uri ->
        uri?.let { viewModel.exportPdf(it.toString(),exportMode) }
    }
    val blockedExport = stringResource(R.string.editor_image_export)
    val launchExport:(PdfExportMode)->Unit={ mode ->
        exportMode=mode
        val suffix=if(mode==PdfExportMode.WITH_ANNOTATIONS) "-annotations.pdf" else ".pdf"
        exportPicker.launch((viewModel.uiState.value.document?.title ?: "Note")+suffix)
    }
    exportOverflow?.let { mode -> AlertDialog(onDismissRequest={exportOverflow=null},
        title={Text(stringResource(R.string.editor_text_overflow_title))},text={Text(stringResource(R.string.editor_text_overflow_export))},
        confirmButton={TextButton(onClick={exportOverflow=null;launchExport(mode)},modifier=Modifier.testTag("confirm_text_overflow_export")) { Text(stringResource(R.string.editor_export_anyway)) }},
        dismissButton={TextButton(onClick={exportOverflow=null}) { Text(stringResource(R.string.editor_cancel_action)) }}) }
    var xoppPickerPending by rememberSaveable { mutableStateOf(false) }
    var standaloneWarning by rememberSaveable { mutableStateOf(false) }
    val xoppFolderPicker=androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.OpenDocumentTree()) { uri ->
        xoppPickerPending=false
        if(uri==null)viewModel.discardXopp() else viewModel.exportXopp(com.andyvale.notetaking.core.contracts.XoppDestination.Directory(uri.toString()))
    }
    val xoppFilePicker=androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.CreateDocument("application/x-xopp")) { uri ->
        xoppPickerPending=false
        if(uri==null)viewModel.discardXopp() else viewModel.exportXopp(com.andyvale.notetaking.core.contracts.XoppDestination.Standalone(uri.toString(),true))
    }
    if(state.importWarning!=null)AlertDialog(onDismissRequest=viewModel::dismissImportWarning,
        title={Text(stringResource(R.string.editor_import_notice))},text={Text(state.importWarning.orEmpty())},confirmButton={TextButton(onClick=viewModel::dismissImportWarning) { Text(stringResource(R.string.editor_ok)) }})
    if(state.xoppExportTitle!=null && !xoppPickerPending && !standaloneWarning)AlertDialog(onDismissRequest=viewModel::discardXopp,
        title={Text(stringResource(R.string.editor_export_xopp))},
        text={Column {
            Text(stringResource(R.string.editor_xopp_folder_detail))
            if(state.xoppSupportsStandalone)TextButton(onClick={standaloneWarning=true},modifier=Modifier.testTag("xopp_standalone")) { Text(stringResource(R.string.editor_xopp_standalone)) }
        }},
        confirmButton={TextButton(onClick={xoppPickerPending=true;xoppFolderPicker.launch(null)},modifier=Modifier.testTag("xopp_directory")) { Text(stringResource(R.string.editor_xopp_directory)) }},
        dismissButton={TextButton(onClick=viewModel::discardXopp) { Text(stringResource(R.string.editor_cancel_action)) }})
    if(standaloneWarning)AlertDialog(onDismissRequest={standaloneWarning=false},
        title={Text(stringResource(R.string.editor_xopp_standalone))},text={Text(stringResource(R.string.editor_xopp_metadata_warning))},
        confirmButton={TextButton(onClick={standaloneWarning=false;xoppPickerPending=true;xoppFilePicker.launch((state.xoppExportTitle ?: "Note")+".xopp")},modifier=Modifier.testTag("confirm_xopp_standalone")) { Text(stringResource(R.string.editor_export_anyway)) }},
        dismissButton={TextButton(onClick={standaloneWarning=false}) { Text(stringResource(R.string.editor_cancel_action)) }})
    EditorScreen(
        state = state,
        pdfPages=pdfPages,
        onExportPdf={ mode ->
            // Read the accepted revision, not the composition captured before auto-apply.
            val document=viewModel.uiState.value.document
            if (document?.containsDeviceImages == true) viewModel.pdfFeedback(blockedExport)
            else if(document?.pages?.any { p -> p.layers.any { l -> l.elements.filterIsInstance<DocumentElement.TextElement>().any { it.overflows(p) } } }==true)
                exportOverflow=mode else launchExport(mode)
        },
        onExportXopp=viewModel::prepareXopp,
        onBeginImage = viewModel::beginImageFrame,
        onImagePicked = viewModel::imagePicked,
        onDismissImage = viewModel::dismissImageFrame,
        onCancelPdf=viewModel::cancelPdf,
        onPdfFeedback=viewModel::pdfFeedback,
        onBack = onBack,
        onRequestLeaveText = viewModel::requestLeaveText,
        onBeginText = viewModel::beginText,
        onEditText = viewModel::editText,
        onConvertFormula = viewModel::convertImportedFormula,
        onTextDraftChanged = viewModel::updateTextDraft,
        onWritingStyle = viewModel::setWritingStyle,
        onTextType = viewModel::setTextType,
        onTextFormattingMenu = viewModel::textFormattingMenu,
        onTextSize = viewModel::changeTextSize,
        onRetryTextPreferences = viewModel::retryTextPreferences,
        onTextBackground = viewModel::setTextBackground,
        onCommitText = viewModel::commitTextDraft,
        onCancelText = viewModel::cancelTextDraft,
        onStayText = viewModel::stayInText,
        onRestoreText = viewModel::restoreTextDraft,
        onDiscardRecoveredText = viewModel::discardRecoveredText,
        onRetryTextDraft = viewModel::retryTextDraft,
        onElementSelectionEdit = viewModel::editSelectedElements,
        onViewportPageChanged = viewModel::viewportPageChanged,
        onEditingPageChanged = viewModel::editingPageChanged,
        onTransferSelection = viewModel::transferSelection,
        onPageStrokesErased = viewModel::eraseStrokesOnPage,
        onPageStrokePartsErased = viewModel::eraseStrokePartsOnPage,
        onElementsErased = viewModel::eraseElements,
        onBeginPageText = viewModel::beginTextOnPage,
        onEditPageText = viewModel::editTextOnPage,
        onRenameDocument = viewModel::renameDocument,
        onSelectTool = viewModel::selectTool,
        onSelectPenSize = viewModel::selectPenSize,
        onSelectLineStyle = viewModel::selectLineStyle,
        onWritingOptions = viewModel::selectWritingOptions,
        onSelectPenMode = viewModel::selectPenMode,
        onInputActivityChanged = viewModel::setInputActive,
        onSelectEraserSize = viewModel::selectEraserSize,
        onStrokeCompleted = viewModel::addStroke,
        onLassoSettings = viewModel::setLassoSettings,
        onSelectionChanged = viewModel::setStrokeSelection,
        onSelectionEdit = viewModel::editSelectedStrokes,
        onSelectionError = viewModel::selectionError,
        onSelectionColorHandled = viewModel::selectionColorHandled,
        newStrokeIdentity = viewModel::newStrokeIdentity,
        onStrokesErased = viewModel::eraseStrokes,
        onStrokePartsErased = viewModel::eraseStrokeParts,
        onPreviousPage = viewModel::showPreviousPage,
        onNextPage = viewModel::showNextPage,
        onShowPage = viewModel::showPage,
        onAddPage = viewModel::addPage,
        onDeletePage = viewModel::requestPageDeletion,
        onConfirmPageDeletion = viewModel::confirmPageDeletion,
        onDismissPageDeletion = viewModel::dismissPageDeletion,
        onChangeBackground = viewModel::changePageBackground,
        onUndo = viewModel::undo,
        onRedo = viewModel::redo,
        onGestureUndo = viewModel::undoFromGesture,
        onPenButtonReport = viewModel::observePenButtons,
        onEffectiveButtonTool = viewModel::effectiveButtonTool,
        onPenLatchChanged = viewModel::penLatchChanged,
        onDisplayedPagesChanged = viewModel::setVisiblePages,
        onConfirmHistory = viewModel::confirmHistory,
        onDismissHistory = viewModel::dismissHistory,
        onGoToHistoryPage = viewModel::goToHistoryPage,
        onRetrySave = viewModel::retrySave,
        onSelectPenColor = viewModel::selectPenColor,
        onToggleFavoriteColor = viewModel::toggleFavoriteColor,
        onRetryColorPreferences = viewModel::retryColorPreferences,
        onApplyPaperSettings = viewModel::requestPaperSettings,
        onConfirmPaperResize = viewModel::confirmPaperResize,
        onDismissPaperResize = viewModel::dismissPaperResize,
    )
}

@Composable
fun EditorScreen(
    state: EditorUiState,
    onBack: () -> Unit,
    onSelectTool: (InkTool) -> Unit,
    onSelectPenSize: (PenSize) -> Unit,
    onSelectEraserSize: (EraserSize) -> Unit,
    onStrokeCompleted: (CapturedStroke) -> Boolean,
    onStrokesErased: (Set<String>) -> Boolean,
    onPreviousPage: () -> Unit,
    onNextPage: () -> Unit,
    onAddPage: () -> Unit,
    onDeletePage: () -> Unit,
    onConfirmPageDeletion: () -> Unit,
    onDismissPageDeletion: () -> Unit,
    onChangeBackground: (PageBackground) -> Unit,
    onUndo: () -> Unit,
    onRetrySave: () -> Unit,
    modifier: Modifier = Modifier,
    showInkSurface: Boolean = true,
    onStrokePartsErased: (Map<String, List<DocumentElement.InkStroke>>) -> Boolean = { false },
    onRenameDocument: (String) -> Unit = {},
    onSelectPenColor: (Int) -> Unit = {},
    onInputActivityChanged: (Boolean) -> Unit = {},
    onWritingOptions: (WritingOptions) -> Unit = {},
    onSelectPenMode: (com.andyvale.notetaking.core.document.PenMode) -> Unit = {},
    onSelectLineStyle: (com.andyvale.notetaking.core.document.LineStyle) -> Unit = {},
    onToggleFavoriteColor: (Int) -> Unit = {},
    onRetryColorPreferences: () -> Unit = {},
    onApplyPaperSettings: (com.andyvale.notetaking.core.document.PaperSettings, com.andyvale.notetaking.core.document.PaperSettingsTarget) -> Unit = { paper, _ -> onChangeBackground(paper.background) },
    onConfirmPaperResize: () -> Unit = {},
    onDismissPaperResize: () -> Unit = {},
    onLassoSettings: (com.andyvale.notetaking.core.document.LassoSettings) -> Unit = {},
    onSelectionChanged: (Set<String>) -> Unit = {},
    onSelectionEdit: (String, Map<String, DocumentElement.InkStroke>, Map<String, DocumentElement.InkStroke?>,Map<String,List<DocumentElement.InkStroke>>) -> Boolean = { _,_,_,_ -> false },
    onSelectionColorHandled: (String) -> Unit = {},
    newStrokeIdentity: () -> String = { java.util.UUID.randomUUID().toString() },
    onSelectionError: () -> Unit = {},
    pdfPages: com.andyvale.notetaking.engine.pdf.PdfPageProvider? = null,
    onExportPdf: (PdfExportMode) -> Unit = {},
    onExportXopp:()->Unit = {},
    onCancelPdf: () -> Unit = {},
    onPdfFeedback: (String)->Unit = {},
    onRedo: () -> Unit = {},
    onGestureUndo: () -> Boolean = { false },
    onPenButtonReport: (com.andyvale.notetaking.core.contracts.PenButtonReport)->Unit = {},
    onEffectiveButtonTool: (InkTool?)->Unit = {},
    onPenLatchChanged: (com.andyvale.notetaking.core.contracts.PenButtonLatch?)->Unit = {},
    onDisplayedPagesChanged: (Set<String>) -> Unit = {},
    onConfirmHistory: () -> Unit = {},
    onDismissHistory: () -> Unit = {},
    onGoToHistoryPage: () -> Unit = {},
    onRequestLeaveText: ((()->Unit)->Unit) = { it() },
    onBeginText:(Float,Float,Float,Float)->Unit = {_,_,_,_->},
    onEditText:(DocumentElement.TextElement)->Unit = {},
    onTextDraftChanged:(com.andyvale.notetaking.core.document.TextDraft)->Unit = {},
    onWritingStyle:(com.andyvale.notetaking.core.document.TextStyle)->Unit = {},
    onTextFormattingMenu:(Boolean)->Unit = {},
    onTextType:(com.andyvale.notetaking.core.document.TextContentType)->Unit = {},
    onTextSize:(Float?,Boolean)->Unit = { value,increase ->
        val style=state.textDraft?.style ?: state.writingStyle
        onWritingStyle(if(value!=null)style.copy(sizePoints=value) else style.stepFont(false,increase))
    },
    onRetryTextPreferences:()->Unit = {},
    onTextBackground:(Long)->Unit = {},
    onCommitText:()->Unit = {}, onCancelText:()->Unit = {}, onStayText:()->Unit = {},
    onRestoreText:()->Unit = {}, onDiscardRecoveredText:()->Unit = {}, onRetryTextDraft:()->Unit = {},
    onElementSelectionEdit: ((String,Map<String,DocumentElement>,Map<String,DocumentElement?>,Map<String,List<DocumentElement>>)->Boolean)? = null,
    onShowPage: (String) -> Unit = {},
    onViewportPageChanged:(String)->Unit={},
    onEditingPageChanged:(String)->Unit={},
    onTransferSelection:(com.andyvale.notetaking.core.document.NotePage,com.andyvale.notetaking.core.document.NotePage,com.andyvale.notetaking.core.document.PreparedElementTranslation)->Boolean={_,_,_->false},
    onPageStrokesErased:((String,Set<String>)->Boolean)?=null,
    onPageStrokePartsErased:((String,Map<String,List<DocumentElement.InkStroke>>)->Boolean)?=null,
    onElementsErased:(com.andyvale.notetaking.engine.ink.ElementErase)->Boolean={false},
    onConvertFormula:(DocumentElement.NativeGraphic)->Unit={},
    onBeginImage: (String, Float, Float, Float, Float) -> Unit = { _, _, _, _, _ -> },
    onImagePicked: (String, String?) -> Unit = { _, _ -> },
    onDismissImage: () -> Unit = {},
    onBeginPageText:((String?,Float,Float,Float,Float)->Unit)?=null,
    onEditPageText:((String?,DocumentElement.TextElement)->Unit)?=null,
) {
    val chooseImage = rememberImagePicker(onImagePicked, onPdfFeedback)
    val projectedFrame = remember { mutableStateOf<android.graphics.RectF?>(null) }
    val inputOwner=remember { TextInputOwner() }
    androidx.compose.runtime.DisposableEffect(Unit) { onDispose { inputOwner.view=null } }
    fun leaveText(action:()->Unit) {
        val input=inputOwner.view
        if(input==null)onRequestLeaveText(action) else input.afterPendingTextEdits { onRequestLeaveText(action) }
    }
    val writingAnchor=remember { ToolMenuAnchor() }
    var showRename by rememberSaveable { mutableStateOf(false) }
    var formulaToConvert by remember { mutableStateOf<DocumentElement.NativeGraphic?>(null) }
    var openTool by rememberSaveable { mutableStateOf<String?>(null) }
    LaunchedEffect(openTool) { onTextFormattingMenu(openTool=="writing") }
    var textFocusToken by rememberSaveable { mutableStateOf(0L) }
    var showPaper by rememberSaveable { mutableStateOf(false) }
    var showTextBackground by rememberSaveable { mutableStateOf(false) }
    var customTextBackground by rememberSaveable { mutableStateOf(false) }
    val backState = androidx.navigationevent.compose.rememberNavigationEventState(
        currentInfo = androidx.navigationevent.NavigationEventInfo.None)
    if (androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner.current != null) {
        androidx.navigationevent.compose.NavigationBackHandler(backState,
            isBackEnabled = openTool != null || state.textDraft!=null || state.imageFrame != null,
            onBackCompleted = {
                if (openTool != null) openTool = null
                else if (state.imageFrame != null) onDismissImage()
                else leaveText(onBack)
            })
    }
    val document = state.document
    val currentPageIndex = document?.pages?.indexOfFirst { it.id == state.currentPageId }
        ?.takeIf { it >= 0 } ?: 0
    val currentPage = document?.pages?.getOrNull(currentPageIndex)
    var showPageEntry by rememberSaveable { mutableStateOf(false) }
    val scrollPosition = remember(state.visualization.mode) { mutableStateOf<Float?>(null) }
    var canvasBusy by remember { mutableStateOf(false) }
    fun jump(index: Int) {
        val id = document?.pages?.getOrNull(index)?.id ?: return
        openTool = null
        leaveText { onShowPage(id) }
    }
    if (showPageEntry && document != null) {
        PageEntryDialog(currentPageIndex, document.pages.size, onDismiss = { showPageEntry = false }) {
            showPageEntry = false
            jump(it)
        }
    }
    val dismissTool by androidx.compose.runtime.rememberUpdatedState<() -> Unit>({ openTool = null })
    val openToolSettings:(String?)->Unit={ next ->
        if(openTool=="writing" && next==null && state.textDraft!=null)textFocusToken++
        openTool=next
    }
    Scaffold(modifier = modifier.fillMaxSize(),contentWindowInsets=androidx.compose.foundation.layout.WindowInsets.safeDrawing.union(androidx.compose.foundation.layout.WindowInsets.ime)) { innerPadding ->
        Column(Modifier.fillMaxSize().padding(innerPadding)) {
            CompactEditorToolbar(
                onExportPdf={ mode -> leaveText { onExportPdf(mode) } },
                onExportXopp={leaveText { onExportXopp() }},
                state = state, onWritingStyle=onWritingStyle,
                onWritingAnchorPlaced={writingAnchor.coordinates=it}, pageIndex = currentPageIndex, openTool = openTool,
                onCommitText=onCommitText,onCancelText=onCancelText,onRetryTextDraft=onRetryTextDraft,
                onOpenTool = openToolSettings,
                onBack = { openTool = null; if (state.imageFrame != null) onDismissImage() else leaveText(onBack) },
                onRename = { openTool = null; leaveText { showRename = true } },
                onLassoSettings = onLassoSettings,
                onSelectTool = { tool -> if(tool==InkTool.WRITING && state.textDraft!=null)Unit else leaveText { onSelectTool(tool) } },
                onSelectPenSize = { size -> leaveText { onSelectPenSize(size) } },
                onSelectLineStyle = onSelectLineStyle,
                onWritingOptions = onWritingOptions,
                onSelectPenMode = onSelectPenMode,
                onSelectEraserSize = { size -> leaveText { onSelectEraserSize(size) } },
                onSelectPenColor = { color -> if(state.textDraft!=null || state.selectedTool==InkTool.WRITING)onSelectPenColor(color) else leaveText { onSelectPenColor(color) } },
                onToggleFavoriteColor = onToggleFavoriteColor,
                onRetryColors = onRetryColorPreferences,
                onPreviousPage = { openTool = null; leaveText(onPreviousPage) },
                onPageEntry = { openTool = null; showPageEntry = true },
                onNextPage = { openTool = null; leaveText(onNextPage) },
                onAddPage = { openTool = null; leaveText(onAddPage) },
                onDeletePage = { openTool = null; leaveText(onDeletePage) },
                onPaper = { openTool = null; leaveText { showPaper = true } },
                onUndo = { openTool = null; onUndo() },
                onRedo = { openTool = null; onRedo() },
            )
            if(state.recoverableTextDraft!=null) Row(Modifier.fillMaxWidth().padding(horizontal=16.dp),verticalAlignment=Alignment.CenterVertically) {
                Text(stringResource(R.string.editor_recover_text),Modifier.weight(1f))
                TextButton(onClick=onRestoreText) { Text(stringResource(R.string.editor_restore_text)) }
                TextButton(onClick=onDiscardRecoveredText) { Text(stringResource(R.string.editor_discard_text)) }
            }
            val activeDraft=state.textDraft
            val activePage=document?.pages?.getOrNull(currentPageIndex)
            val draftPage=activeDraft?.let { draft -> document?.pages?.firstOrNull { it.id==draft.pageId } } ?: activePage
            val textOverflow=activePage!=null && (activePage.layers.any { layer -> layer.elements.filterIsInstance<DocumentElement.TextElement>().any { it.overflows(activePage) } } ||
                (activeDraft!=null && draftPage!=null && (activeDraft.xPoints+minOf(0f,activeDraft.paintedBounds?.left ?: 0f)<0 || activeDraft.yPoints+minOf(0f,activeDraft.paintedBounds?.top ?: 0f)<0 || activeDraft.xPoints+maxOf(activeDraft.widthPoints ?: 0f,activeDraft.paintedBounds?.right ?: 0f)>draftPage.widthPoints || activeDraft.yPoints+maxOf(activeDraft.heightPoints ?: 0f,activeDraft.paintedBounds?.bottom ?: 0f)>draftPage.heightPoints)))
            if(textOverflow)Text(stringResource(R.string.editor_text_overflow),Modifier.padding(horizontal=16.dp).testTag("text_overflow"),color=MaterialTheme.colorScheme.error)
            state.textError?.let { Text(it,Modifier.padding(horizontal=16.dp).testTag("text_error"),color=MaterialTheme.colorScheme.error) }
            state.pendingHistory?.let { notice ->
                androidx.compose.foundation.layout.FlowRow(
                    modifier = Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.secondaryContainer)
                        .padding(horizontal = 16.dp).testTag("history_notice"),
                    itemVerticalAlignment = Alignment.CenterVertically,
                ) {
                    val action = stringResource(if (notice.direction == com.andyvale.notetaking.core.document.HistoryDirection.UNDO)
                        R.string.editor_undo_action else R.string.editor_redo_action)
                    Text(if (notice.hiddenPageId != null) stringResource(R.string.editor_history_hidden, action,
                        (document?.pages?.indexOfFirst { it.id == notice.hiddenPageId } ?: -1) + 1)
                        else if(notice.summary.scope.pageIds.size>1)stringResource(R.string.editor_history_transfer_confirm,action,
                            document?.pages?.mapIndexedNotNull { i,p -> (i+1).takeIf { p.id in notice.summary.scope.pageIds } }?.joinToString(", ").orEmpty())
                        else stringResource(R.string.editor_history_confirm, action),
                        color = MaterialTheme.colorScheme.onSecondaryContainer)
                    TextButton(onClick = if (notice.hiddenPageId != null) onGoToHistoryPage else onConfirmHistory,
                        modifier = Modifier.testTag("history_action")) {
                        Text(if (notice.hiddenPageId != null) stringResource(R.string.editor_history_go_to_page) else action)
                    }
                    TextButton(onClick = onDismissHistory, modifier = Modifier.testTag("dismiss_history")) {
                        Text(stringResource(R.string.editor_cancel_action))
                    }
                }
            }
            state.message?.let { message ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.errorContainer)
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = message,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.weight(1f),
                    )
                    if (state.saveStatus == SaveStatus.FAILED) {
                        OutlinedButton(onClick = onRetrySave) {
                            Text(stringResource(R.string.editor_retry_save_action))
                        }
                    }
                }
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .testTag("editor_canvas")
                    .then(if (!showInkSurface) Modifier.dismissOnFilteredContact(dismissTool) else Modifier)
                    .clipToBounds()
                    .background(Color(0xFFE8E8E8)),
                contentAlignment = Alignment.Center,
            ) {
                val page = document?.pages?.getOrNull(currentPageIndex)
                when {
                    state.isLoading || state.penColors.isLoading || state.toolSizes.isLoading || state.visualization.isLoading -> CircularProgressIndicator()
                    page == null -> Text(stringResource(R.string.editor_unavailable))
                    showInkSurface -> AndroidView(
                        factory = { context -> PdfEditorSurface(context,pdfPages) },
                        modifier = Modifier
                            .fillMaxSize()
                            .testTag("ink_surface"),
                        update = { surface ->
                            val view=surface.ink
                            inputOwner.view=view
                            view.onImageRectangleRequested = onBeginImage
                            view.onDismissImageFrame = onDismissImage
                            view.onImageBounds = { projectedFrame.value = it }
                            view.onTextRectangleRequested={ x,y,w,h ->
                                if(onBeginPageText!=null)onBeginPageText(view.editingPageId,x,y,w,h) else onBeginText(x,y,w,h)
                            }
                            view.onSelectPageTextRequested={ action -> leaveText(action) }
                            view.onFinishTextRequested={leaveText {}}
                            view.onTextBackgroundRequested={showTextBackground=true}
                            view.onEditTextRequested={ element ->
                                val owner=view.editingPageId
                                leaveText { if(onEditPageText!=null)onEditPageText(owner,element) else onEditText(element) }
                            }
                            view.onTextDraftChanged=onTextDraftChanged
                            view.textDraft=state.textDraft
                            view.textKeyboardRequestToken=textFocusToken
                            view.textCommitting=state.textCommitting
                            view.onElementSelectionEdit=onElementSelectionEdit
                            view.inputResetToken=state.inputResetToken
                            view.undoSequenceToken=state.undoSequenceToken
                            surface.onScrollPosition = { scrollPosition.value = it }
                            surface.onInputActivityChanged = {
                                canvasBusy = it
                                onInputActivityChanged(it)
                            }
                            surface.feedback=onPdfFeedback
                            surface.onDisplayedPagesChanged=onDisplayedPagesChanged
                            surface.onViewportPageChanged=onViewportPageChanged
                            surface.onEditingPageChanged=onEditingPageChanged
                            surface.beforeEditingPage={ action -> leaveText(action) }
                            view.onMoveSelectionToPage=onTransferSelection
                            view.onPageStrokesErased=onPageStrokesErased
                            view.onPageStrokePartsErased=onPageStrokePartsErased
                            view.onElementsErased=onElementsErased
                            view.onConvertFormulaRequested={formulaToConvert=it}
                            view.onPdfFeedback=onPdfFeedback
                            view.onPenButtonReport=onPenButtonReport
                            view.onEffectiveToolChanged=onEffectiveButtonTool
                            view.onPenLatchChanged=onPenLatchChanged
                            view.shortcutProfiles=state.penShortcutProfiles
                            view.connectedPenDevices=state.connectedPenDevices
                            view.tool = state.selectedTool
                            view.manualToolToken=state.manualToolToken
                            view.restorePenLatch(state.penButtonLatch)
                            view.stageRecognizedGeometry(state.recognizedGeometry)
                            view.writingOptions = state.penColors.writing
                            view.penMode = state.penColors.penMode
                            view.lineStyle = state.penColors.lineStyle
                            view.penSize = state.penSize
                            view.penColorArgb = state.penColors.colors.selectedArgb
                            view.eraserSize = state.eraserSize
                            view.regularEraserSize = state.regularEraserSize
                            view.eraserTool = state.eraserTool
                            view.onStrokePartsErased = onStrokePartsErased
                            view.onMenuDismissRequested = dismissTool
                            view.onUndo = onGestureUndo
                            view.onStrokeCompleted = onStrokeCompleted
                            view.onStrokesErased = onStrokesErased
                            view.lassoSettings = state.lassoSettings
                            view.onSelectionChanged = onSelectionChanged
                            view.onSelectionEdit = onSelectionEdit
                            view.onSelectionError = onSelectionError
                            view.newStrokeIdentity=newStrokeIdentity
                            val scroll=state.visualization.mode==com.andyvale.notetaking.core.contracts.PageVisualizationMode.SCROLL_PAGES
                            val editing=if(scroll)document.pages.firstOrNull { it.id==(state.textDraft?.pageId ?: state.editingPageId) } ?: page else page
                            surface.showDocument(editing,state.selectedStrokeIds,document.pages,scroll,page.id,state.pageNavigationToken)
                            val frame = state.imageFrame
                            view.setImageFrame(frame?.pageId, frame?.let {
                                android.graphics.RectF(it.left, it.top, it.left + it.width, it.top + it.height)
                            })
                            state.selectionColorRequest?.let { request ->
                                if(view.recolorSelection(request.pageId,request.strokeIds,request.argb)) onSelectionColorHandled(request.id)
                            }
                        },
                    )
                    else -> Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(24.dp)
                            .background(Color.White),
                    )
                }
                state.imageFrame?.let { ImageChooser(it, projectedFrame, chooseImage, onDismissImage) }
                if (document != null && document.pages.size > 1 &&
                    state.visualization.mode == com.andyvale.notetaking.core.contracts.PageVisualizationMode.SCROLL_PAGES
                ) {
                    PageScrollbar(
                        currentPageIndex, document.pages.size, Modifier.align(Alignment.CenterEnd),
                        position = scrollPosition,
                        canDrag = { !canvasBusy || state.textDraft != null },
                        previewIndex = { inputOwner.view?.previewPageIndex(it) ?: currentPageIndex },
                        onScroll = { inputOwner.view?.scrollToFraction(it) },
                        onJump = ::jump,
                    )
                }
                if(openTool=="writing")AnchoredWritingMenu(writingAnchor) {
                    WritingMenu(state.textDraft?.style ?: state.writingStyle,onWritingStyle,state.textDraft?.contentType ?: state.textPreferences.type,onTextType,state.textPreferences,onRetryTextPreferences,onTextSize,displaySize=state.textDraft?.let { draft ->
                        val range=state.textFormattingSelection ?: (draft.selectionStart to draft.selectionEnd)
                        if(range.first==range.second)draft.style.sizePoints else com.andyvale.notetaking.core.document.fontSizeAt(draft.style.sizePoints,draft.fontSizes,minOf(range.first,range.second))
                    } ?: state.writingStyle.sizePoints)
                }
            }
        }
    }

    state.pdfProgress?.let { progress ->
        AlertDialog(onDismissRequest={ if(progress.canCancel)onCancelPdf() },
            title={ Text(stringResource(if(state.xoppWorking)R.string.editor_export_xopp else R.string.editor_export_pdf)) },
            text={ Column { Text(progress.message);CircularProgressIndicator() } },
            confirmButton={},dismissButton={ if(progress.canCancel) TextButton(onClick=onCancelPdf) { Text(stringResource(R.string.editor_cancel_action)) } })
    }
    if (showPaper && currentPage != null) {
        PaperSettingsDialog(currentPage, document?.newPagePreset, mixedPdf=document?.pages?.any { it.background is PageBackground.Pdf }==true, onDismiss = { showPaper = false }, onApply = { settings, target ->
            showPaper = false
            onApplyPaperSettings(settings, target)
        })
    }
    if (state.pendingPaperChange != null) {
        AlertDialog(onDismissRequest = onDismissPaperResize,
            title = { Text(stringResource(R.string.editor_resize_warning_title)) },
            text = { Text(stringResource(R.string.editor_resize_warning_message)) },
            confirmButton = { TextButton(onConfirmPaperResize, modifier = Modifier.testTag("confirm_paper_resize")) {
                Text(stringResource(R.string.editor_resize_confirm))
            } },
            dismissButton = { TextButton(onDismissPaperResize) { Text(stringResource(R.string.editor_cancel_action)) } })
    }
    val closeTextBackground:()->Unit={showTextBackground=false;textFocusToken++}
    formulaToConvert?.let { formula -> AlertDialog(onDismissRequest={formulaToConvert=null},
        title={Text(stringResource(R.string.editor_convert_formula_title))},
        text={Text(stringResource(R.string.editor_convert_formula_message))},
        confirmButton={TextButton(onClick={formulaToConvert=null;leaveText { onConvertFormula(formula) }},modifier=Modifier.testTag("confirm_formula_conversion")) { Text(stringResource(R.string.editor_convert_formula_action)) }},
        dismissButton={TextButton(onClick={formulaToConvert=null}) { Text(stringResource(R.string.editor_cancel_action)) }}) }
    if(showTextBackground && state.textDraft!=null) AlertDialog(onDismissRequest=closeTextBackground,
        title={Text(stringResource(R.string.editor_text_background))},
        text={ Column {
            androidx.compose.foundation.layout.FlowRow {
                TransparentBackgroundButton(state.textDraft.backgroundArgb==0L) { onTextBackground(0L);closeTextBackground() }
                (state.penColors.colors.favorites+listOf(0xffffffff.toInt(),0xffffff00.toInt(),0xff000000.toInt())).distinct().forEach { color ->
                    PenColorSwatch(color,state.textDraft.backgroundArgb.toInt(),true,{onTextBackground(it.toLong() and 0xffffffffL);closeTextBackground()},"text_background_${hexColor(color)}")
                }
            }
            TextButton(onClick={showTextBackground=false;customTextBackground=true}) { Text(stringResource(R.string.editor_custom_color)) }
        } },confirmButton={TextButton(onClick=closeTextBackground) { Text(stringResource(R.string.editor_close)) }})
    if(customTextBackground && state.textDraft!=null)CustomPenColorDialog(state.textDraft.backgroundArgb.toInt(),{customTextBackground=false;textFocusToken++},{onTextBackground(it.toLong() and 0xffffffffL);customTextBackground=false;textFocusToken++})
    if (showRename) {
        RenameNoteDialog(state.document?.title.orEmpty(),onDismiss={ showRename=false },onConfirm={ name ->
            showRename=false
            onRenameDocument(name)
        })
    }

    state.pendingPageDeletion?.let { deletion ->
        AlertDialog(
            onDismissRequest = onDismissPageDeletion,
            title = { Text(stringResource(R.string.editor_delete_page_title)) },
            text = {
                Text(stringResource(R.string.editor_delete_page_message, deletion.pageNumber))
            },
            confirmButton = {
                Button(onClick = onConfirmPageDeletion) {
                    Text(stringResource(R.string.editor_delete_page_confirm))
                }
            },
            dismissButton = {
                TextButton(onClick = onDismissPageDeletion) {
                    Text(stringResource(R.string.editor_cancel_action))
                }
            },
        )
    }
}

@Preview(name = "Editor phone", widthDp = 400, heightDp = 500, showBackground = true)
@Preview(name = "Editor tablet", widthDp = 900, heightDp = 1000, showBackground = true)
@Composable
private fun EditorScreenPreview() {
    val document = DocumentFactory.blankA4(
        documentId = "document",
        pageId = "page",
        layerId = "layer",
        createdAtEpochMillis = 0,
    )
    MaterialTheme {
        EditorScreen(
            state = EditorUiState(isLoading = false, document = document),
            onBack = {},
            onSelectTool = {},
            onSelectPenSize = {},
            onSelectEraserSize = {},
            onStrokeCompleted = { false },
            onStrokesErased = { false },
            onPreviousPage = {},
            onNextPage = {},
            onAddPage = {},
            onDeletePage = {},
            onConfirmPageDeletion = {},
            onDismissPageDeletion = {},
            onChangeBackground = {},
            onUndo = {},
            onRetrySave = {},
            showInkSurface = false,
        )
    }
}
