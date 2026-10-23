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
    viewModel: LibraryViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val backState = rememberNavigationEventState(currentInfo = NavigationEventInfo.None)
    NavigationBackHandler(
        state = backState,
        isBackEnabled = state.currentFolderId != null,
        onBackCompleted = viewModel::navigateUp,
    )
    val currentOnOpenDocument by rememberUpdatedState(onOpenDocument)
    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            when (event) {
                is LibraryEvent.OpenDocument -> currentOnOpenDocument(event.documentId)
            }
        }
    }
    LibraryScreen(
        state = state,
        onCreateNote = viewModel::createNote,
        onCreateFolder = viewModel::createFolder,
        onOpenFolder = viewModel::openFolder,
        onNavigateUp = viewModel::navigateUp,
        onOpenDocument = viewModel::openDocument,
        onRenameFolder = viewModel::renameFolder,
        onMoveFolder = viewModel::moveFolder,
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
    )
}
