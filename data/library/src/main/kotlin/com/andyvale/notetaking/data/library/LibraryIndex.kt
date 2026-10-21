package com.andyvale.notetaking.data.library

import com.andyvale.notetaking.core.document.LibraryFolder
import com.andyvale.notetaking.core.document.requireValidHierarchy
import kotlinx.serialization.Serializable

@Serializable
internal data class DocumentPlacement(
    val documentId: String,
    val folderId: String?,
)

@Serializable
internal data class LibraryIndex(
    val revision: Long = 0,
    val folders: List<LibraryFolder> = emptyList(),
    val placements: List<DocumentPlacement> = emptyList(),
    val deletedDocumentIds: Set<String> = emptySet(),
)

internal fun LibraryIndex.requireValid(): LibraryIndex = apply {
    require(revision >= 0) { "Library revision must not be negative." }
    folders.requireValidHierarchy()
    folders.forEach { folder ->
        require(SAFE_INTERNAL_ID.matches(folder.id)) { "Folder identity is invalid." }
    }
    val folderIds = folders.mapTo(mutableSetOf()) { it.id }
    val documentIds = mutableSetOf<String>()
    placements.forEach { placement ->
        require(SAFE_INTERNAL_ID.matches(placement.documentId)) { "Document identity is invalid." }
        require(documentIds.add(placement.documentId)) { "Document placement must be unique." }
        require(placement.folderId == null || placement.folderId in folderIds) {
            "Document folder no longer exists."
        }
        require(placement.documentId !in deletedDocumentIds) {
            "Deleted documents cannot retain a folder placement."
        }
    }
    deletedDocumentIds.forEach { documentId ->
        require(SAFE_INTERNAL_ID.matches(documentId)) { "Deleted document identity is invalid." }
    }
}

internal fun LibraryIndex.folderIdFor(documentId: String): String? =
    placements.firstOrNull { it.documentId == documentId }?.folderId

internal val SAFE_INTERNAL_ID = Regex("[A-Za-z0-9_-]{1,64}")
