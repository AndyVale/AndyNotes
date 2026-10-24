package com.andyvale.notetaking.feature.library

import android.content.ClipData
import android.content.ClipDescription
import androidx.compose.foundation.background
import android.graphics.Canvas
import android.graphics.Point
import android.view.View
import androidx.compose.foundation.draganddrop.dragAndDropTarget
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.ui.semantics.selected
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draganddrop.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.andyvale.notetaking.core.document.canMoveFolder

/** Only a same-process drag can supply this payload; external text/URIs are never interpreted. */
internal typealias LibraryDragItem = LibraryItemKey
private const val LIBRARY_DRAG_MIME = "application/vnd.notetaking.library-item"

internal fun LibraryUiState.canDrop(item: LibraryDragItem, destination: String?): Boolean {
    if (isWorking || (destination != null && folders.none { it.id == destination })) return false
    return if (item.isFolder) {
        folders.canMoveFolder(item.id, destination) &&
            folders.first { it.id == item.id }.parentId != destination
    } else {
        documents.any { it.summary.id == item.id && it.folderId != destination }
    }
}

@Composable
internal fun LibraryIconGrid(
    state: LibraryUiState,
    onOpenFolder: (String) -> Unit,
    onNavigateUp: () -> Unit,
    onOpenDocument: (String) -> Unit,
    onRenameFolder: (String) -> Unit,
    onRenameDocument: (String) -> Unit,
    onDeleteFolder: (String) -> Unit,
    onDeleteDocument: (String) -> Unit,
    onMoveFolder: (String, String?) -> Unit,
    onMoveDocument: (String, String?) -> Unit,
    onChooseFolderDestination: (String) -> Unit,
    onChooseNoteDestination: (String) -> Unit,
    onSelectItem: (LibraryItemKey) -> Unit,
    onStartMove: () -> Unit,
    onToggleSelection: (LibraryItemKey) -> Unit,
    onSelectRange: (LibraryItemKey, LibraryItemKey?, Set<LibraryItemKey>) -> Unit,
) {
    val current = state.folders.firstOrNull { it.id == state.currentFolderId }
    val folders = state.folders.filter { it.parentId == state.currentFolderId }
    val documents = state.documents.filter { it.folderId == state.currentFolderId }
    fun move(item: LibraryDragItem, destination: String?) {
        if (item.isFolder) onMoveFolder(item.id, destination) else onMoveDocument(item.id, destination)
    }
    val gridState = rememberLazyGridState()
    LazyVerticalGrid(
        state = gridState,
        columns = GridCells.Adaptive(128.dp),
        contentPadding = PaddingValues(16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.testTag("library_grid").libraryRangeGesture(state, gridState, onToggleSelection, onSelectRange),
    ) {
        if (current != null) {
            item(key = "parent", contentType = "parent") {
                LibraryIconTile(
                    title = "..", drawable = R.drawable.ic_folder_parent,
                    tag = "parent_folder", openDescription = stringResource(R.string.library_parent_description),
                    onOpen = onNavigateUp, state = state, dropEnabled = true,
                    destination = current.parentId, onDrop = { move(it, current.parentId) },
                )
            }
        }
        items(folders, key = { "folder-${it.id}" }, contentType = { "folder" }) { folder ->
            val occupied = state.folders.any { it.parentId == folder.id } ||
                state.documents.any { it.folderId == folder.id }
            LibraryIconTile(
                title = folder.name,
                drawable = if (occupied) R.drawable.ic_folder_full else R.drawable.ic_folder_empty,
                tag = "folder_${folder.id}",
                openDescription = stringResource(if (occupied) R.string.library_open_full_folder else R.string.library_open_empty_folder, folder.name),
                onOpen = { onOpenFolder(folder.id) }, onRename = { onRenameFolder(folder.id) },
                onDelete = { onDeleteFolder(folder.id) },
                deleteDescription = stringResource(R.string.library_delete_named_folder, folder.name),
                onChooseDestination = { onChooseFolderDestination(folder.id) },
                dragItem = LibraryDragItem(folder.id, true), state = state,
                onSelect = { onSelectItem(LibraryItemKey(folder.id, true)) }, onStartMove = onStartMove,
                onToggle = { onToggleSelection(LibraryItemKey(folder.id, true)) },
                dropEnabled = true, destination = folder.id, onDrop = { move(it, folder.id) },
            )
        }
        items(documents, key = { "note-${it.summary.id}" }, contentType = { "note" }) { document ->
            LibraryIconTile(
                title = document.summary.title, drawable = R.drawable.ic_note,
                tag = "note_${document.summary.id}",
                openDescription = stringResource(R.string.library_open_named_note, document.summary.title),
                onOpen = { onOpenDocument(document.summary.id) },
                onRename = { onRenameDocument(document.summary.id) },
                onDelete = { onDeleteDocument(document.summary.id) },
                deleteDescription = stringResource(R.string.library_delete_named_note, document.summary.title),
                onChooseDestination = { onChooseNoteDestination(document.summary.id) },
                dragItem = LibraryDragItem(document.summary.id, false), state = state,
                onSelect = { onSelectItem(LibraryItemKey(document.summary.id, false)) }, onStartMove = onStartMove,
                onToggle = { onToggleSelection(LibraryItemKey(document.summary.id, false)) },
            )
        }
    }
}

@Composable
private fun LibraryIconTile(
    title: String, drawable: Int, tag: String, openDescription: String,
    onOpen: () -> Unit, state: LibraryUiState,
    onRename: (() -> Unit)? = null, onDelete: (() -> Unit)? = null,
    deleteDescription: String = "", onChooseDestination: (() -> Unit)? = null,
    dragItem: LibraryDragItem? = null, dropEnabled: Boolean = false,
    destination: String? = null, onDrop: (LibraryDragItem) -> Unit = {},
    onSelect: () -> Unit = {}, onToggle: () -> Unit = {}, onStartMove: () -> Unit = {},
) {
    var hovered by remember { mutableStateOf(false) }
    val latestState by rememberUpdatedState(state)
    val latestOnDrop by rememberUpdatedState(onDrop)
    val target = remember(destination) {
        object : DragAndDropTarget {
            override fun onEntered(event: DragAndDropEvent) { hovered = true }
            override fun onExited(event: DragAndDropEvent) { hovered = false }
            override fun onEnded(event: DragAndDropEvent) { hovered = false }
            override fun onDrop(event: DragAndDropEvent): Boolean {
                hovered = false
                val item = event.toAndroidDragEvent().localState as? LibraryDragItem ?: return false
                if (!latestState.canDrop(item, destination)) return false
                latestOnDrop(item)
                return true
            }
        }
    }
    val dropModifier = if (dropEnabled) Modifier.dragAndDropTarget(
        shouldStartDragAndDrop = { event ->
            val item = event.toAndroidDragEvent().localState as? LibraryDragItem
            item != null && event.mimeTypes().contains(LIBRARY_DRAG_MIME) && latestState.canDrop(item, destination)
        }, target = target,
    ) else Modifier
    val moveLabel = stringResource(R.string.library_move_action)
    val renameLabel = stringResource(R.string.library_rename_action)
    val selectLabel = stringResource(R.string.library_select_action)
    val selecting = state.isSelecting && dragItem != null
    val selected = dragItem in state.selectedItems
    val actions = buildList {
        if (dragItem != null && !state.isSelecting) add(CustomAccessibilityAction(selectLabel) { if (!state.isWorking) { onSelect(); true } else false })
        if (!state.isSelecting && onChooseDestination != null) add(CustomAccessibilityAction(moveLabel) { onChooseDestination(); true })
        if (!state.isSelecting && onRename != null) add(CustomAccessibilityAction(renameLabel) { onRename(); true })
    }
    Column(
        modifier = Modifier.fillMaxWidth().testTag("tile_$tag").then(dropModifier)
            .background(when { hovered -> MaterialTheme.colorScheme.secondaryContainer
                selected -> MaterialTheme.colorScheme.primaryContainer
                else -> Color.Transparent }, RoundedCornerShape(12.dp))
            .semantics { customActions = actions },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.size(width = 120.dp, height = 104.dp)) {
            val view = LocalView.current
            val source = Modifier.libraryItemGesture(
                enabled = !state.isWorking, identity = dragItem, selecting = selecting, selected = selected,
                onClick = if (selecting) onToggle else onOpen, onSelect = onSelect,
                selectLabel = selectLabel,
                onDrag = {
                    onStartMove()
                    val image = requireNotNull(view.context.getDrawable(drawable))
                    val size = (104 * view.resources.displayMetrics.density).toInt()
                    val shadow = object : View.DragShadowBuilder() {
                        override fun onProvideShadowMetrics(outSize: Point, outTouch: Point) {
                            outSize.set(size, size)
                            outTouch.set(size / 2, size / 2)
                        }
                        override fun onDrawShadow(canvas: Canvas) {
                            image.setBounds(0, 0, size, size)
                            image.draw(canvas)
                        }
                    }
                    view.startDragAndDrop(
                        ClipData(ClipDescription("Library item", arrayOf(LIBRARY_DRAG_MIME)), ClipData.Item("")),
                        shadow, dragItem, 0,
                    )
                },
            )
            Icon(
                painter = painterResource(drawable), contentDescription = openDescription,
                tint = Color.Unspecified,
                modifier = Modifier.size(104.dp).align(Alignment.Center).then(source)
                    .semantics { customActions = actions }.testTag(tag),
            )
            if (selecting) IconButton(
                onClick = onToggle, enabled = !state.isWorking,
                modifier = Modifier.align(Alignment.TopStart).testTag("select_$tag").semantics { this.selected = selected },
            ) {
                Icon(painterResource(if (selected) R.drawable.ic_selection_checked else R.drawable.ic_selection_circle),
                    contentDescription = stringResource(if (selected) R.string.library_deselect_named_item else R.string.library_select_named_item, title),
                    tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(24.dp))
            }
            if (onDelete != null && !state.isSelecting) IconButton(
                onClick = onDelete, enabled = !state.isWorking,
                modifier = Modifier.align(Alignment.BottomEnd).testTag("delete_$tag"),
            ) {
                Icon(painterResource(R.drawable.ic_bin), contentDescription = deleteDescription,
                    tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(24.dp))
            }
        }
        TextButton(
            onClick = if (selecting) onToggle else onRename ?: onOpen, enabled = !state.isWorking,
            modifier = Modifier.widthIn(max = 136.dp).heightIn(min = 48.dp).testTag("title_$tag"),
            contentPadding = PaddingValues(horizontal = 4.dp, vertical = 4.dp),
        ) {
            Text(title, maxLines = 2, overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center, style = MaterialTheme.typography.bodyMedium)
        }
    }
}
