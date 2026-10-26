package com.andyvale.notetaking.feature.editor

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
    val exportPicker=androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.CreateDocument("application/pdf")) { uri ->
        uri?.let { viewModel.exportPdf(it.toString(),exportMode) }
    }
    EditorScreen(
        state = state,
        pdfPages=pdfPages,
        onExportPdf={ mode ->
            exportMode=mode
            val suffix=if(mode==PdfExportMode.WITH_ANNOTATIONS) "-annotations.pdf" else ".pdf"
            exportPicker.launch((state.document?.title ?: "Note")+suffix)
        },
        onCancelPdf=viewModel::cancelPdf,
        onPdfFeedback=viewModel::pdfFeedback,
        onBack = onBack,
        onRequestLeaveText = viewModel::requestLeaveText,
        onBeginText = viewModel::beginText,
        onEditText = viewModel::editText,
        onTextDraftChanged = viewModel::updateTextDraft,
        onWritingStyle = viewModel::setWritingStyle,
        onCommitText = viewModel::commitTextDraft,
        onCancelText = viewModel::cancelTextDraft,
        onStayText = viewModel::stayInText,
        onRestoreText = viewModel::restoreTextDraft,
        onDiscardRecoveredText = viewModel::discardRecoveredText,
        onRetryTextDraft = viewModel::retryTextDraft,
        onElementSelectionEdit = viewModel::editSelectedElements,
        onRenameDocument = viewModel::renameDocument,
        onSelectTool = viewModel::selectTool,
        onSelectPenSize = viewModel::selectPenSize,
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
    onBeginText:(Float,Float)->Unit = {_,_->},
    onEditText:(DocumentElement.TextElement)->Unit = {},
    onTextDraftChanged:(com.andyvale.notetaking.core.document.TextDraft)->Unit = {},
    onWritingStyle:(com.andyvale.notetaking.core.document.TextStyle)->Unit = {},
    onCommitText:()->Unit = {}, onCancelText:()->Unit = {}, onStayText:()->Unit = {},
    onRestoreText:()->Unit = {}, onDiscardRecoveredText:()->Unit = {}, onRetryTextDraft:()->Unit = {},
    onElementSelectionEdit: ((String,Map<String,DocumentElement>,Map<String,DocumentElement?>,Map<String,List<DocumentElement>>)->Boolean)? = null,
) {
    var showRename by rememberSaveable { mutableStateOf(false) }
    var openTool by rememberSaveable { mutableStateOf<String?>(null) }
    var showPaper by rememberSaveable { mutableStateOf(false) }
    val backState = androidx.navigationevent.compose.rememberNavigationEventState(
        currentInfo = androidx.navigationevent.NavigationEventInfo.None)
    if (androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner.current != null) {
        androidx.navigationevent.compose.NavigationBackHandler(backState,
            isBackEnabled = openTool != null || state.textDraft!=null, onBackCompleted = { if(openTool!=null)openTool=null else onRequestLeaveText(onBack) })
    }
    val document = state.document
    val currentPageIndex = document?.pages?.indexOfFirst { it.id == state.currentPageId }
        ?.takeIf { it >= 0 } ?: 0
    val currentPage = document?.pages?.getOrNull(currentPageIndex)
    val dismissTool by androidx.compose.runtime.rememberUpdatedState<() -> Unit>({ openTool = null })
    val keyboard=androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
    val openToolSettings:(String?)->Unit={ tool -> if(tool=="writing")keyboard?.hide();openTool=tool }
    val compactTextControls=state.textDraft!=null
    Scaffold(modifier = modifier.fillMaxSize(),contentWindowInsets=androidx.compose.foundation.layout.WindowInsets.safeDrawing.union(androidx.compose.foundation.layout.WindowInsets.ime)) { innerPadding ->
        Column(Modifier.fillMaxSize().padding(innerPadding)) {
            CompactEditorToolbar(
                onExportPdf={ mode -> onRequestLeaveText { onExportPdf(mode) } },
                state = state, onWritingStyle=onWritingStyle, compactForText=compactTextControls, pageIndex = currentPageIndex, openTool = openTool,
                onOpenTool = openToolSettings,
                onBack = { openTool = null; onRequestLeaveText(onBack) },
                onRename = { openTool = null; onRequestLeaveText { showRename = true } },
                onLassoSettings = onLassoSettings,
                onSelectTool = { tool -> if(tool==InkTool.WRITING && state.textDraft!=null)Unit else onRequestLeaveText { onSelectTool(tool) } },
                onSelectPenSize = { size -> onRequestLeaveText { onSelectPenSize(size) } },
                onSelectEraserSize = { size -> onRequestLeaveText { onSelectEraserSize(size) } },
                onSelectPenColor = { color -> onRequestLeaveText { onSelectPenColor(color) } },
                onToggleFavoriteColor = onToggleFavoriteColor,
                onRetryColors = onRetryColorPreferences,
                onPreviousPage = { openTool = null; onRequestLeaveText(onPreviousPage) },
                onNextPage = { openTool = null; onRequestLeaveText(onNextPage) },
                onAddPage = { openTool = null; onRequestLeaveText(onAddPage) },
                onDeletePage = { openTool = null; onRequestLeaveText(onDeletePage) },
                onPaper = { openTool = null; onRequestLeaveText { showPaper = true } },
                onUndo = { openTool = null; onUndo() },
                onRedo = { openTool = null; onRedo() },
            )
            if(state.textDraft!=null) TextDraftBar(state,onCommitText,onCancelText,onRetryTextDraft,
                compactTextControls,openTool=="writing",openToolSettings,onWritingStyle,{onRequestLeaveText(onBack)})
            if(state.recoverableTextDraft!=null) Row(Modifier.fillMaxWidth().padding(horizontal=16.dp),verticalAlignment=Alignment.CenterVertically) {
                Text(stringResource(R.string.editor_recover_text),Modifier.weight(1f))
                TextButton(onClick=onRestoreText) { Text(stringResource(R.string.editor_restore_text)) }
                TextButton(onClick=onDiscardRecoveredText) { Text(stringResource(R.string.editor_discard_text)) }
            }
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
                    state.isLoading || state.penColors.isLoading -> CircularProgressIndicator()
                    page == null -> Text(stringResource(R.string.editor_unavailable))
                    showInkSurface -> AndroidView(
                        factory = { context -> PdfEditorSurface(context,pdfPages) },
                        modifier = Modifier
                            .fillMaxSize()
                            .testTag("ink_surface"),
                        update = { surface ->
                            val view=surface.ink
                            view.onTextPlacementRequested=onBeginText
                            view.onEditTextRequested=onEditText
                            view.onTextDraftChanged=onTextDraftChanged
                            view.textDraft=state.textDraft
                            view.textCommitting=state.textCommitting
                            view.onElementSelectionEdit=onElementSelectionEdit
                            view.inputResetToken=state.inputResetToken
                            view.undoSequenceToken=state.undoSequenceToken
                            surface.feedback=onPdfFeedback
                            surface.onDisplayedPagesChanged=onDisplayedPagesChanged
                            view.onPdfFeedback=onPdfFeedback
                            view.onPenButtonReport=onPenButtonReport
                            view.onEffectiveToolChanged=onEffectiveButtonTool
                            view.onPenLatchChanged=onPenLatchChanged
                            view.shortcutProfiles=state.penShortcutProfiles
                            view.connectedPenDevices=state.connectedPenDevices
                            view.tool = state.selectedTool
                            view.manualToolToken=state.manualToolToken
                            view.restorePenLatch(state.penButtonLatch)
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
                            surface.showPage(page,state.selectedStrokeIds,document.pages)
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
            }
        }
    }

    state.pdfProgress?.let { progress ->
        AlertDialog(onDismissRequest={ if(progress.canCancel)onCancelPdf() },
            title={ Text(stringResource(R.string.editor_export_pdf)) },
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
    if(state.pendingDraftExit) AlertDialog(onDismissRequest=onStayText,
        title={Text(stringResource(R.string.editor_finish_text))},
        text={Text(stringResource(R.string.editor_finish_text_detail))},
        confirmButton={TextButton(onClick=onCommitText,enabled=!state.textCommitting && state.textDraft?.text?.isNotBlank()==true) { Text(stringResource(R.string.editor_apply_text)) }},
        dismissButton={Row { TextButton(onClick=onCancelText,enabled=!state.textCommitting) { Text(stringResource(R.string.editor_discard_text)) };TextButton(onClick=onStayText) { Text(stringResource(R.string.editor_stay_text)) } }})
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
