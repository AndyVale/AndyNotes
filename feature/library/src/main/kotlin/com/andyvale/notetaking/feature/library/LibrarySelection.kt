package com.andyvale.notetaking.feature.library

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
