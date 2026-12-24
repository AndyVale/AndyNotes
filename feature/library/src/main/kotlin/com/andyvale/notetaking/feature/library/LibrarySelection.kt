package com.andyvale.notetaking.feature.library

import com.andyvale.notetaking.core.contracts.LibrarySelection
import com.andyvale.notetaking.core.document.descendantIds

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
internal fun LibraryUiState.canDrop(selection: LibrarySelection, destination: String?): Boolean =
    destination in moveDestinations(selection)

/** Null is the library root. A stale selection has no legal destinations. */
internal fun LibraryUiState.moveDestinations(selection: LibrarySelection): Set<String?> {
    if (isLoading || isWorking || selection.itemCount == 0 || selection.parentFolderId != currentFolderId) {
        return emptySet()
    }
    val visible = visibleItemKeys().toHashSet()
    if (selection.folderIds.any { LibraryItemKey(it, true) !in visible } ||
        selection.documentIds.any { LibraryItemKey(it, false) !in visible }) return emptySet()

    val excluded = folders.descendantIds(selection.folderIds)
    return buildSet {
        if (currentFolderId != null) add(null)
        for (folder in folders) {
            if (folder.id != currentFolderId && folder.id !in excluded) add(folder.id)
        }
    }
}
