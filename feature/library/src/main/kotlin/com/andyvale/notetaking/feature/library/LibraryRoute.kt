package com.andyvale.notetaking.feature.library

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState

@Composable
fun LibraryRoute(
    onOpenDocument: (String) -> Unit,
    onAbout: () -> Unit,
    onSettings: () -> Unit = {},
    viewModel: LibraryViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val backState = rememberNavigationEventState(currentInfo = NavigationEventInfo.None)
    NavigationBackHandler(
        state = backState,
        isBackEnabled = state.isSelecting || state.currentFolderId != null,
        onBackCompleted = { if (state.isSelecting) viewModel.clearSelection() else viewModel.navigateUp() },
    )
    val currentOnOpenDocument by rememberUpdatedState(onOpenDocument)
    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            when (event) {
                is LibraryEvent.OpenDocument -> currentOnOpenDocument(event.documentId)
            }
        }
    }
    val importPicker=androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if(uris.isNotEmpty())viewModel.importFiles(uris.map { it.toString() })
    }
    LibraryScreen(
        state = state,
        onImportPdf={importPicker.launch(arrayOf("*/*"))},
        onCancelPdf=viewModel::cancelPdf,
        onCreateNote = viewModel::createNote,
        onCreateFolder = viewModel::createFolder,
        onOpenFolder = viewModel::openFolder,
        onNavigateUp = viewModel::navigateUp,
        onOpenDocument = viewModel::openDocument,
        onRenameFolder = viewModel::renameFolder,
        onMoveFolder = viewModel::moveFolder,
        onMoveItems = viewModel::moveItems,
        onRenameDocument = viewModel::renameDocument,
        onMoveDocument = viewModel::moveDocument,
        onDeleteDocument = viewModel::requestDocumentDeletion,
        onConfirmDocumentDeletion = viewModel::confirmDocumentDeletion,
        onDismissDocumentDeletion = viewModel::dismissDocumentDeletion,
        onDeleteFolder = viewModel::requestFolderDeletion,
        onConfirmFolderDeletion = viewModel::confirmFolderDeletion,
        onDismissFolderDeletion = viewModel::dismissFolderDeletion,
        onRetry = viewModel::retryLoad,
        onAbout = onAbout,
        onSettings = onSettings,
        onSelectItem = viewModel::selectItem,
        onSelectAll = viewModel::selectAll,
        onToggleSelection = viewModel::toggleSelection,
        onSelectRange = viewModel::selectRange,
        onClearSelection = viewModel::clearSelection,
        onDeleteSelected = viewModel::requestSelectedDeletion,
        onConfirmSelectedDeletion = viewModel::confirmSelectedDeletion,
        onDismissSelectedDeletion = viewModel::dismissSelectedDeletion,
    )
}
