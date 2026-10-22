package com.andyvale.notetaking.feature.library

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.andyvale.notetaking.core.document.DocumentSummary
import com.andyvale.notetaking.core.document.LibraryDocument
import com.andyvale.notetaking.core.document.LibraryFolder

@Composable
fun LibraryScreen(
    state: LibraryUiState,
    onCreateNote: () -> Unit,
    onCreateFolder: (String) -> Unit,
    onOpenFolder: (String) -> Unit,
    onNavigateUp: () -> Unit,
    onOpenDocument: (String) -> Unit,
    onRenameDocument: (String, String) -> Unit,
    onMoveDocument: (String, String?) -> Unit,
    onDeleteDocument: (String) -> Unit,
    onConfirmDocumentDeletion: () -> Unit,
    onDismissDocumentDeletion: () -> Unit,
    onDeleteFolder: (String) -> Unit,
    onConfirmFolderDeletion: () -> Unit,
    onDismissFolderDeletion: () -> Unit,
    onRetry: () -> Unit,
    onAbout: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var showCreateFolder by rememberSaveable { mutableStateOf(false) }
    var renameDocumentId by rememberSaveable { mutableStateOf<String?>(null) }
    var moveDocumentId by rememberSaveable { mutableStateOf<String?>(null) }
    val currentFolder = state.folders.firstOrNull { it.id == state.currentFolderId }
    val visibleFolders = state.folders.filter { it.parentId == state.currentFolderId }
    val visibleDocuments = state.documents.filter { it.folderId == state.currentFolderId }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        contentWindowInsets = WindowInsets.safeDrawing,
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (currentFolder != null) {
                        TextButton(onClick = onNavigateUp) {
                            Text(stringResource(R.string.library_up_action))
                        }
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            currentFolder?.name ?: stringResource(R.string.library_title),
                            style = MaterialTheme.typography.headlineMedium,
                            maxLines = 1,
                        )
                        Text(
                            stringResource(R.string.library_private_label),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    TextButton(onClick = onAbout) {
                        Text(stringResource(R.string.library_about_action))
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                ) {
                    OutlinedButton(
                        onClick = { showCreateFolder = true },
                        enabled = !state.isWorking,
                        modifier = Modifier.testTag("new_folder"),
                    ) {
                        Text(stringResource(R.string.library_new_folder_action))
                    }
                    Button(
                        onClick = onCreateNote,
                        enabled = !state.isWorking,
                        modifier = Modifier.testTag("new_note"),
                    ) {
                        Text(
                            stringResource(
                                if (state.isWorking) {
                                    R.string.library_working_label
                                } else {
                                    R.string.library_new_note_action
                                },
                            ),
                        )
                    }
                }
            }

            state.errorMessage?.let { message ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = message,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedButton(onClick = onRetry) {
                        Text(stringResource(R.string.library_retry_action))
                    }
                }
            }

            when {
                state.isLoading && state.documents.isEmpty() && state.folders.isEmpty() -> {
                    CircularProgressIndicator(
                        modifier = Modifier
                            .align(Alignment.CenterHorizontally)
                            .padding(32.dp),
                    )
                }
                visibleDocuments.isEmpty() && visibleFolders.isEmpty() -> EmptyFolderMessage()
                else -> LibraryGrid(
                    folders = visibleFolders,
                    documents = visibleDocuments,
                    onOpenFolder = onOpenFolder,
                    onDeleteFolder = onDeleteFolder,
                    onOpenDocument = onOpenDocument,
                    onRenameDocument = { renameDocumentId = it },
                    onMoveDocument = { moveDocumentId = it },
                    onDeleteDocument = onDeleteDocument,
                )
            }
        }
    }

    if (showCreateFolder) {
        NameInputDialog(
            title = stringResource(R.string.library_create_folder_title),
            initialValue = "",
            confirmLabel = stringResource(R.string.library_create_action),
            confirmTestTag = "confirm_create_folder",
            onConfirm = { name ->
                showCreateFolder = false
                onCreateFolder(name)
            },
            onDismiss = { showCreateFolder = false },
        )
    }

    val renameDocument = state.documents.firstOrNull { it.summary.id == renameDocumentId }
    if (renameDocument != null) {
        NameInputDialog(
            title = stringResource(R.string.library_rename_note_title),
            initialValue = renameDocument.summary.title,
            confirmLabel = stringResource(R.string.library_rename_action),
            confirmTestTag = "confirm_rename_note",
            onConfirm = { title ->
                renameDocumentId = null
                onRenameDocument(renameDocument.summary.id, title)
            },
            onDismiss = { renameDocumentId = null },
        )
    }

    val moveDocument = state.documents.firstOrNull { it.summary.id == moveDocumentId }
    if (moveDocument != null) {
        MoveNoteDialog(
            document = moveDocument,
            folders = state.folders,
            onMove = { folderId ->
                moveDocumentId = null
                onMoveDocument(moveDocument.summary.id, folderId)
            },
            onDismiss = { moveDocumentId = null },
        )
    }

    state.pendingDeletion?.let { deletion ->
        val noteCount = pluralStringResource(
            R.plurals.library_note_count,
            deletion.noteCount,
            deletion.noteCount,
        )
        val subfolderCount = pluralStringResource(
            R.plurals.library_subfolder_count,
            deletion.subfolderCount,
            deletion.subfolderCount,
        )
        AlertDialog(
            onDismissRequest = onDismissFolderDeletion,
            title = { Text(stringResource(R.string.library_delete_non_empty_title)) },
            text = {
                Text(
                    stringResource(
                        R.string.library_delete_non_empty_message,
                        deletion.folderName,
                        noteCount,
                        subfolderCount,
                    ),
                )
            },
            confirmButton = {
                Button(
                    onClick = onConfirmFolderDeletion,
                    enabled = !state.isWorking,
                ) {
                    Text(stringResource(R.string.library_delete_everything_action))
                }
            },
            dismissButton = {
                TextButton(onClick = onDismissFolderDeletion) {
                    Text(stringResource(R.string.library_cancel_action))
                }
            },
        )
    }

    state.pendingNoteDeletion?.let { deletion ->
        AlertDialog(
            onDismissRequest = onDismissDocumentDeletion,
            title = { Text(stringResource(R.string.library_delete_note_title)) },
            text = {
                Text(stringResource(R.string.library_delete_note_message, deletion.title))
            },
            confirmButton = {
                Button(
                    onClick = onConfirmDocumentDeletion,
                    enabled = !state.isWorking,
                ) {
                    Text(stringResource(R.string.library_delete_note_action))
                }
            },
            dismissButton = {
                TextButton(onClick = onDismissDocumentDeletion) {
                    Text(stringResource(R.string.library_cancel_action))
                }
            },
        )
    }
}

@Composable
private fun LibraryGrid(
    folders: List<LibraryFolder>,
    documents: List<LibraryDocument>,
    onOpenFolder: (String) -> Unit,
    onDeleteFolder: (String) -> Unit,
    onOpenDocument: (String) -> Unit,
    onRenameDocument: (String) -> Unit,
    onMoveDocument: (String) -> Unit,
    onDeleteDocument: (String) -> Unit,
) {
    LazyVerticalGrid(
        columns = GridCells.Adaptive(minSize = 280.dp),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        items(folders, key = { "folder-${it.id}" }, contentType = { "folder" }) { folder ->
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp)) {
                    TextButton(onClick = { onOpenFolder(folder.id) }) {
                        Text(folder.name, style = MaterialTheme.typography.titleMedium)
                    }
                    Text(
                        stringResource(R.string.library_folder_label),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                    ) {
                        TextButton(onClick = { onDeleteFolder(folder.id) }) {
                            Text(stringResource(R.string.library_delete_action))
                        }
                    }
                }
            }
        }
        items(
            items = documents,
            key = { "note-${it.summary.id}" },
            contentType = { "note" },
        ) { document ->
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp)) {
                    Text(document.summary.title, style = MaterialTheme.typography.titleMedium)
                    Text(
                        stringResource(
                            R.string.library_saved_revision,
                            document.summary.durableRevision,
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                    ) {
                        TextButton(onClick = { onOpenDocument(document.summary.id) }) {
                            Text(stringResource(R.string.library_open_action))
                        }
                        TextButton(onClick = { onRenameDocument(document.summary.id) }) {
                            Text(stringResource(R.string.library_rename_action))
                        }
                        TextButton(onClick = { onMoveDocument(document.summary.id) }) {
                            Text(stringResource(R.string.library_move_action))
                        }
                        TextButton(
                            onClick = { onDeleteDocument(document.summary.id) },
                            modifier = Modifier.testTag("delete_note"),
                        ) {
                            Text(stringResource(R.string.library_delete_action))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun EmptyFolderMessage() {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(
            stringResource(R.string.library_empty_title),
            style = MaterialTheme.typography.titleLarge,
        )
        Text(
            stringResource(R.string.library_empty_body),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun NameInputDialog(
    title: String,
    initialValue: String,
    confirmLabel: String,
    confirmTestTag: String,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var value by rememberSaveable(initialValue) { mutableStateOf(initialValue) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = value,
                onValueChange = { value = it.take(200) },
                label = { Text(stringResource(R.string.library_name_label)) },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .imePadding(),
            )
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(value) },
                enabled = value.trim().isNotEmpty(),
                modifier = Modifier.testTag(confirmTestTag),
            ) {
                Text(confirmLabel)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.library_cancel_action))
            }
        },
    )
}

@Composable
private fun MoveNoteDialog(
    document: LibraryDocument,
    folders: List<LibraryFolder>,
    onMove: (String?) -> Unit,
    onDismiss: () -> Unit,
) {
    val destinations = folderDestinations(folders)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.library_move_note_title, document.summary.title)) },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 480.dp)
                    .verticalScroll(rememberScrollState()),
            ) {
                TextButton(
                    onClick = { onMove(null) },
                    enabled = document.folderId != null,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(stringResource(R.string.library_root_destination))
                }
                destinations.forEach { (folder, label) ->
                    TextButton(
                        onClick = { onMove(folder.id) },
                        enabled = document.folderId != folder.id,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(label)
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.library_cancel_action))
            }
        },
    )
}

internal fun folderDestinations(
    folders: List<LibraryFolder>,
): List<Pair<LibraryFolder, String>> {
    val byId = folders.associateBy { it.id }
    fun path(folder: LibraryFolder): String {
        val names = mutableListOf(folder.name)
        var parentId = folder.parentId
        while (parentId != null) {
            val parent = byId[parentId] ?: break
            names += parent.name
            parentId = parent.parentId
        }
        return names.asReversed().joinToString(" / ")
    }
    return folders.map { it to path(it) }.sortedBy { it.second.lowercase() }
}

@Preview(name = "Library phone", widthDp = 400, heightDp = 500, showBackground = true)
@Preview(name = "Library tablet", widthDp = 900, heightDp = 1000, showBackground = true)
@Composable
private fun LibraryScreenPreview() {
    val lectures = LibraryFolder("lectures", "Lectures", null, 0)
    val mathematics = LibraryFolder("math", "Mathematics", lectures.id, 0)
    MaterialTheme {
        LibraryScreen(
            state = LibraryUiState(
                isLoading = false,
                folders = listOf(lectures, mathematics),
                documents = listOf(
                    LibraryDocument(
                        summary = DocumentSummary(
                            id = "note",
                            title = "Untitled note",
                            durableRevision = 3,
                            updatedAtEpochMillis = 0,
                        ),
                        folderId = null,
                    ),
                ),
            ),
            onCreateNote = {},
            onCreateFolder = {},
            onOpenFolder = {},
            onNavigateUp = {},
            onOpenDocument = {},
            onRenameDocument = { _, _ -> },
            onMoveDocument = { _, _ -> },
            onDeleteDocument = {},
            onConfirmDocumentDeletion = {},
            onDismissDocumentDeletion = {},
            onDeleteFolder = {},
            onConfirmFolderDeletion = {},
            onDismissFolderDeletion = {},
            onRetry = {},
            onAbout = {},
        )
    }
}
