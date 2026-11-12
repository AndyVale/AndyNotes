package com.andyvale.notetaking.feature.library

import com.andyvale.notetaking.core.contracts.LibrarySelection
import com.andyvale.notetaking.core.document.canMoveFolder

/** Typed stable identity; a note and folder may have the same raw identity in tests/imports. */
data class LibraryItemKey(val id: String, val isFolder: Boolean)

internal fun LibraryUiState.visibleItemKeys(): List<LibraryItemKey> =
    folders.filter { it.parentId == currentFolderId }.map { LibraryItemKey(it.id, true) } +
        documents.filter { it.folderId == currentFolderId }.map { LibraryItemKey(it.summary.id, false) }

/** Inclusive visual grid range, added to the selection that existed when the swipe began. */
internal fun librarySelectionRange(
    ordered: List<LibraryItemKey>, anchor: LibraryItemKey, end: LibraryItemKey, baseline: Set<LibraryItemKey>,
): Set<LibraryItemKey> {
    val first = ordered.indexOf(anchor)
    val last = ordered.indexOf(end)
    if (first < 0 || last < 0) return baseline.intersect(ordered.toSet())
    return (baseline + ordered.subList(minOf(first, last), maxOf(first, last) + 1)).intersect(ordered.toSet())
}

/** Capture a same-directory group once; native drag local state never contains paths or external URIs. */
internal fun LibraryUiState.dragSelection(anchor: LibraryItemKey): LibrarySelection? {
    if (isLoading || isWorking) return null
    val visible = visibleItemKeys().toSet()
    val items = if (isSelecting && anchor in selectedItems) selectedItems.toSet() else setOf(anchor)
    if (anchor !in visible || !visible.containsAll(items)) return null
    return LibrarySelection(currentFolderId, items.filter { it.isFolder }.mapTo(HashSet()) { it.id },
        items.filterNot { it.isFolder }.mapTo(HashSet()) { it.id })
}

/** Validate every member, not just the icon under the pointer. Storage repeats this under its lock. */
internal fun LibraryUiState.canDrop(selection: LibrarySelection, destination: String?): Boolean {
    if (isLoading || isWorking || selection.itemCount == 0 || selection.parentFolderId != currentFolderId ||
        destination == selection.parentFolderId || (destination != null && folders.none { it.id == destination })) return false
    return selection.folderIds.all { id -> folders.any { it.id == id && it.parentId == selection.parentFolderId } &&
        folders.canMoveFolder(id, destination) } && selection.documentIds.all { id ->
        documents.any { it.summary.id == id && it.folderId == selection.parentFolderId }
    }
}
