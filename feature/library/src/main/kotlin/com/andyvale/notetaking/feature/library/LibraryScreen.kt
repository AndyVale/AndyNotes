package com.andyvale.notetaking.feature.library

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.style.TextOverflow
import com.andyvale.notetaking.core.document.descendantIds
import com.andyvale.notetaking.core.document.truncateLibraryName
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
    onRenameFolder: (String, String) -> Unit = { _, _ -> },
    onMoveFolder: (String, String?) -> Unit = { _, _ -> },
    onSelectItem: (LibraryItemKey) -> Unit = {},
    onSelectAll: () -> Unit = {},
    onToggleSelection: (LibraryItemKey) -> Unit = {},
    onSelectRange: (LibraryItemKey, LibraryItemKey?, Set<LibraryItemKey>) -> Unit = { _, _, _ -> },
    onClearSelection: () -> Unit = {},
    onDeleteSelected: () -> Unit = {},
    onConfirmSelectedDeletion: () -> Unit = {},
    onDismissSelectedDeletion: () -> Unit = {},
    onImportPdf: ()->Unit = {},
    onCancelPdf: ()->Unit = {},
    onSettings: () -> Unit = {},
    onMoveItems: (com.andyvale.notetaking.core.contracts.LibrarySelection, String?) -> Unit = { _, _ -> },
) {
    state.pdfProgress?.let { progress ->
        AlertDialog(onDismissRequest={if(progress.canCancel)onCancelPdf()},
            title={Text(stringResource(R.string.library_import_file))},
            text={Column {Text(progress.message);androidx.compose.material3.CircularProgressIndicator()}},
            confirmButton={},dismissButton={if(progress.canCancel)TextButton(onClick=onCancelPdf) {Text(stringResource(R.string.library_cancel_action))}})
    }
    var showCreateFolder by rememberSaveable { mutableStateOf(false) }
    var renameDocumentId by rememberSaveable { mutableStateOf<String?>(null) }
    var renameFolderId by rememberSaveable { mutableStateOf<String?>(null) }
    var moveFolderId by rememberSaveable { mutableStateOf<String?>(null) }
    var moveDocumentId by rememberSaveable { mutableStateOf<String?>(null) }
    val latestState by rememberUpdatedState(state)
    // Save only typed identities across recreation; the repository validates this frozen group again.
    var moveSelectionParent by rememberSaveable { mutableStateOf<String?>(null) }
    var moveSelectionFolders by rememberSaveable { mutableStateOf<List<String>?>(null) }
    var moveSelectionNotes by rememberSaveable { mutableStateOf(emptyList<String>()) }
    val moveSelection = moveSelectionFolders?.let { com.andyvale.notetaking.core.contracts.LibrarySelection(
        moveSelectionParent, it.toSet(), moveSelectionNotes.toSet()) }
    fun chooseGroupDestination() {
        val current = latestState
        current.selectedItems.firstOrNull()?.let(current::dragSelection)?.let { group ->
            moveSelectionParent = group.parentFolderId
            moveSelectionFolders = group.folderIds.toList()
            moveSelectionNotes = group.documentIds.toList()
        }
    }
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
                if (state.isSelecting) {
                    FlowRow(Modifier.fillMaxWidth().heightIn(min = 64.dp).testTag("selection_toolbar"),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalArrangement = Arrangement.spacedBy(4.dp), itemVerticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.widthIn(min = 120.dp, max = 220.dp)) {
                            Text(stringResource(R.string.library_selected_count, state.selectedItems.size),
                                style = MaterialTheme.typography.titleLarge, modifier = Modifier.testTag("selection_count"))
                            Text(stringResource(R.string.library_selection_hint), style = MaterialTheme.typography.labelSmall)
                        }
                        FlowRow(verticalArrangement = Arrangement.spacedBy(4.dp), itemVerticalAlignment = Alignment.CenterVertically) {
                            TextButton(onClick = onSelectAll, enabled = !state.isWorking,
                                modifier = Modifier.testTag("select_all")) { Text(stringResource(R.string.library_select_all_action)) }
                            TextButton(onClick = onClearSelection, enabled = !state.isWorking,
                                modifier = Modifier.testTag("cancel_selection")) { Text(stringResource(R.string.library_cancel_action)) }
                            TextButton(onClick = ::chooseGroupDestination,
                                enabled = !state.isWorking && state.selectedItems.isNotEmpty(),
                                modifier = Modifier.testTag("move_selected")) { Text(stringResource(R.string.library_move_action)) }
                            IconButton(onClick = onDeleteSelected, enabled = !state.isWorking && state.selectedItems.isNotEmpty(),
                                modifier = Modifier.testTag("delete_selected")) {
                                Icon(painterResource(R.drawable.ic_bin), stringResource(R.string.library_delete_selected_action),
                                    tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(24.dp))
                            }
                        }
                    }
                } else {
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Column(modifier = Modifier.weight(1f).widthIn(min=120.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    currentFolder?.name ?: stringResource(R.string.library_title),
                                    style = MaterialTheme.typography.headlineMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f, fill = false)
                                        .testTag("library_title").then(
                                            if (currentFolder != null) Modifier.clickable(enabled = !state.isWorking) {
                                                renameFolderId = currentFolder.id
                                            } else Modifier,
                                        ).padding(vertical = 8.dp),
                                )
                                if (currentFolder == null) {
                                    IconButton(onClick = onAbout, modifier = Modifier.testTag("library_info")) {
                                        Icon(
                                            painterResource(R.drawable.ic_info),
                                            contentDescription = stringResource(R.string.library_about_action),
                                            modifier = Modifier.size(24.dp),
                                        )
                                    }
                                }
                            }
                            Text(
                                stringResource(R.string.library_private_label),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.End)) {
                            LibraryCreateAction(
                                drawable = R.drawable.ic_settings,
                                label = stringResource(R.string.library_settings),
                                enabled = !state.isWorking,
                                tag = "library_settings",
                                showAddBadge = false,
                                onClick = onSettings,
                            )
                            LibraryCreateAction(
                                drawable = R.drawable.ic_import,
                                label = stringResource(R.string.library_import_file),
                                enabled = !state.isWorking,
                                tag = "import_file",
                                showAddBadge = false,
                                onClick = onImportPdf,
                            )
                            LibraryCreateAction(
                                drawable = R.drawable.ic_folder_empty,
                                label = stringResource(R.string.library_new_folder_action),
                                enabled = !state.isWorking,
                                tag = "new_folder",
                                onClick = { showCreateFolder = true },
                            )
                            LibraryCreateAction(
                                drawable = R.drawable.ic_note,
                                label = stringResource(R.string.library_new_note_action),
                                enabled = !state.isWorking,
                                tag = "new_note",
                                onClick = onCreateNote,
                            )
                        }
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
                currentFolder == null && visibleDocuments.isEmpty() && visibleFolders.isEmpty() -> EmptyFolderMessage()
                else -> LibraryIconGrid(
                    state = state,
                    onOpenFolder = onOpenFolder,
                    onNavigateUp = onNavigateUp,
                    onDeleteFolder = onDeleteFolder,
                    onOpenDocument = onOpenDocument,
                    onRenameDocument = { renameDocumentId = it },
                    onRenameFolder = { renameFolderId = it },
                    onChooseNoteDestination = { moveDocumentId = it },
                    onChooseFolderDestination = { moveFolderId = it },
                    onDeleteDocument = onDeleteDocument,
                    onSelectItem = onSelectItem,
                    onMoveItems = onMoveItems,
                    onToggleSelection = onToggleSelection,
                    onSelectRange = onSelectRange,
                )
            }
        }
    }

    state.pendingBulkDeletion?.let { deletion ->
        val items = pluralStringResource(R.plurals.library_selected_item_count, deletion.selection.itemCount, deletion.selection.itemCount)
        val notes = pluralStringResource(R.plurals.library_note_count, deletion.allDocumentIds.size, deletion.allDocumentIds.size)
        val folders = pluralStringResource(R.plurals.library_folder_count, deletion.allFolderIds.size, deletion.allFolderIds.size)
        AlertDialog(
            onDismissRequest = { if (!state.isWorking) onDismissSelectedDeletion() },
            title = { Text(stringResource(R.string.library_delete_selected_title)) },
            text = { Text(stringResource(R.string.library_delete_selected_message, items, notes, folders)) },
            confirmButton = {
                Button(onClick = onConfirmSelectedDeletion, enabled = !state.isWorking,
                    modifier = Modifier.testTag("confirm_delete_selected")) { Text(stringResource(R.string.library_delete_action)) }
            },
            dismissButton = {
                TextButton(onClick = onDismissSelectedDeletion, enabled = !state.isWorking) { Text(stringResource(R.string.library_cancel_action)) }
            },
        )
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

    val renameFolder = state.folders.firstOrNull { it.id == renameFolderId }
    if (renameFolder != null) {
        NameInputDialog(
            title = stringResource(R.string.library_rename_folder_title),
            initialValue = renameFolder.name,
            confirmLabel = stringResource(R.string.library_rename_action),
            confirmTestTag = "confirm_rename_folder",
            onConfirm = { name ->
                renameFolderId = null
                onRenameFolder(renameFolder.id, name)
            },
            onDismiss = { renameFolderId = null },
        )
    }

    moveSelection?.let { group ->
        val allowed = remember(state, group) { state.moveDestinations(group) }
        MoveItemDialog(
            title = pluralStringResource(R.plurals.library_selected_item_count, group.itemCount, group.itemCount),
            currentFolderId = group.parentFolderId,
            folders = state.folders,
            canChooseRoot = null in allowed,
            canChooseFolder = { it in allowed },
            onMove = { destination -> moveSelectionFolders = null; onMoveItems(group, destination) },
            onDismiss = { moveSelectionFolders = null },
        )
    }

    val moveFolder = state.folders.firstOrNull { it.id == moveFolderId }
    if (moveFolder != null) {
        val excluded = remember(state.folders, moveFolder.id) { state.folders.descendantIds(moveFolder.id) }
        MoveItemDialog(
            title = moveFolder.name,
            currentFolderId = moveFolder.parentId,
            folders = state.folders,
            canChooseFolder = { it !in excluded },
            onMove = { destination ->
                moveFolderId = null
                onMoveFolder(moveFolder.id, destination)
            },
            onDismiss = { moveFolderId = null },
        )
    }

    val moveDocument = state.documents.firstOrNull { it.summary.id == moveDocumentId }
    if (moveDocument != null) {
        MoveItemDialog(
            title = moveDocument.summary.title,
            currentFolderId = moveDocument.folderId,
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

/** Compact creation controls reuse the library artwork, with a decorative add badge. */
@Composable
private fun LibraryCreateAction(
    drawable: Int,
    label: String,
    enabled: Boolean,
    tag: String,
    showAddBadge: Boolean = true,
    onClick: () -> Unit,
) {
    TextButton(
        onClick = onClick,
        enabled = enabled,
        contentPadding = PaddingValues(4.dp),
        modifier = Modifier.width(80.dp).heightIn(min = 64.dp).testTag(tag),
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.size(40.dp)) {
                Icon(
                    painterResource(drawable), contentDescription = null,
                    tint = Color.Unspecified,
                    modifier = Modifier.size(36.dp).align(Alignment.BottomStart),
                )
                if(showAddBadge) Icon(
                    painterResource(R.drawable.ic_add_badge), contentDescription = null,
                    tint = Color.Unspecified,
                    modifier = Modifier.size(14.dp).align(Alignment.TopEnd),
                )
            }
            Text(label, style = MaterialTheme.typography.labelSmall,
                textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis)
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
                onValueChange = { value = it.truncateLibraryName() },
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
private fun MoveItemDialog(
    title: String,
    currentFolderId: String?,
    folders: List<LibraryFolder>,
    onMove: (String?) -> Unit,
    onDismiss: () -> Unit,
    canChooseFolder: (String) -> Boolean = { true },
    canChooseRoot: Boolean = true,
) {
    val destinations = remember(folders) { folderDestinations(folders) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.library_move_note_title, title)) },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 480.dp)
                    .verticalScroll(rememberScrollState()),
            ) {
                TextButton(
                    onClick = { onMove(null) },
                    enabled = currentFolderId != null && canChooseRoot,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(stringResource(R.string.library_root_destination))
                }
                destinations.forEach { (folder, label) ->
                    TextButton(
                        onClick = { onMove(folder.id) },
                        enabled = currentFolderId != folder.id && canChooseFolder(folder.id),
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
