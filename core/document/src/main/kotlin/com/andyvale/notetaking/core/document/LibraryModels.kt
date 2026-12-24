package com.andyvale.notetaking.core.document

import kotlinx.serialization.Serializable

const val MAX_LIBRARY_NAME_LENGTH: Int = 200

@Serializable
data class LibraryFolder(
    val id: String,
    val name: String,
    val parentId: String?,
    val createdAtEpochMillis: Long,
)

data class LibraryDocument(
    val summary: DocumentSummary,
    val folderId: String?,
)

/** Limit editable and imported names without splitting a UTF-16 surrogate pair. */
fun String.truncateLibraryName(): String {
    if (length <= MAX_LIBRARY_NAME_LENGTH) return this
    val limit = MAX_LIBRARY_NAME_LENGTH
    return take(if (this[limit - 1].isHighSurrogate() && this[limit].isLowSurrogate()) limit - 1 else limit)
}

fun normalizeLibraryName(name: String): String? {
    val normalized = name.trim()
    return normalized.takeIf {
        it.isNotEmpty() &&
            it.length <= MAX_LIBRARY_NAME_LENGTH &&
            it.none(Char::isISOControl)
    }
}

fun List<LibraryFolder>.requireValidHierarchy(): List<LibraryFolder> = apply {
    val foldersById = associateBy { folder ->
        require(folder.id.isNotBlank()) { "Folder identity must not be blank." }
        require(normalizeLibraryName(folder.name) == folder.name) { "Folder name is invalid." }
        require(folder.createdAtEpochMillis >= 0) { "Folder creation time must not be negative." }
        folder.id
    }
    require(foldersById.size == size) { "Folder identities must be unique." }
    forEach { folder ->
        require(folder.parentId == null || folder.parentId in foldersById) {
            "A folder parent no longer exists."
        }
    }
    // With unique IDs and existing parents, only a cycle can disconnect a component from all roots.
    val roots = filter { it.parentId == null }.mapTo(HashSet()) { it.id }
    require(descendantIds(roots).size == size) { "Folder hierarchy must not contain a cycle." }
}

fun List<LibraryFolder>.descendantIds(folderId: String): Set<String> = descendantIds(setOf(folderId))

/** Inclusive union of subtrees, visiting each reachable folder once without recursion. */
fun List<LibraryFolder>.descendantIds(roots: Set<String>): Set<String> {
    if (roots.isEmpty()) return emptySet()
    val children = groupBy({ it.parentId }, { it.id })
    val reached = roots.toMutableSet()
    val pending = ArrayDeque(roots)
    while (pending.isNotEmpty()) {
        for (child in children[pending.removeFirst()].orEmpty()) {
            if (reached.add(child)) pending.addLast(child)
        }
    }
    return reached
}

/** Whether a folder can be moved to an existing destination without creating a cycle. */
fun List<LibraryFolder>.canMoveFolder(folderId: String, targetFolderId: String?): Boolean =
    any { it.id == folderId } &&
        (targetFolderId == null || any { it.id == targetFolderId }) &&
        targetFolderId !in descendantIds(folderId)
