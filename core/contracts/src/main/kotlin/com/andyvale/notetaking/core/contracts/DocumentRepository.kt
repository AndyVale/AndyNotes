package com.andyvale.notetaking.core.contracts

import com.andyvale.notetaking.core.document.DocumentCommand
import com.andyvale.notetaking.core.document.LibraryDocument
import com.andyvale.notetaking.core.document.LibraryFolder
import com.andyvale.notetaking.core.document.NoteDocument
import kotlinx.coroutines.flow.StateFlow

data class LibraryState(
    val isLoading: Boolean = true,
    val folders: List<LibraryFolder> = emptyList(),
    val documents: List<LibraryDocument> = emptyList(),
    val errorMessage: String? = null,
)

sealed interface CreateDocumentOutcome {
    data class Created(val documentId: String) : CreateDocumentOutcome
    data class Failed(val message: String) : CreateDocumentOutcome
}

sealed interface OpenDocumentOutcome {
    data class Opened(val session: DocumentSession) : OpenDocumentOutcome
    data class Failed(val message: String) : OpenDocumentOutcome
}

sealed interface LibraryMutationOutcome {
    data object Completed : LibraryMutationOutcome
    data class Failed(val message: String) : LibraryMutationOutcome
}

data class FolderDeletionSummary(
    val folderId: String,
    val folderName: String,
    val noteCount: Int,
    val subfolderCount: Int,
)

sealed interface DeleteFolderOutcome {
    data class Deleted(val cleanupWarning: String? = null) : DeleteFolderOutcome
    data class ConfirmationRequired(val summary: FolderDeletionSummary) : DeleteFolderOutcome
    data class Failed(val message: String) : DeleteFolderOutcome
}

sealed interface DeleteDocumentOutcome {
    data class Deleted(val cleanupWarning: String? = null) : DeleteDocumentOutcome
    data class Failed(val message: String) : DeleteDocumentOutcome
}

/** Direct children selected in one directory. Folder and document identities are distinct. */
data class LibrarySelection(
    val parentFolderId: String?,
    val folderIds: Set<String> = emptySet(),
    val documentIds: Set<String> = emptySet(),
) {
    val itemCount: Int get() = folderIds.size + documentIds.size
}

/** Exact deletion closure, used to re-confirm if folder contents change before confirmation. */
data class LibraryDeletionSummary(
    val selection: LibrarySelection,
    val allFolderIds: Set<String>,
    val allDocumentIds: Set<String>,
)

sealed interface DeleteLibraryItemsOutcome {
    data class ConfirmationRequired(val summary: LibraryDeletionSummary) : DeleteLibraryItemsOutcome
    data class Deleted(val cleanupWarning: String? = null) : DeleteLibraryItemsOutcome
    data class Failed(val message: String) : DeleteLibraryItemsOutcome
}

enum class SaveStatus {
    SAVED,
    SAVING,
    FAILED,
}

data class DocumentSessionState(
    val document: NoteDocument,
    val durableRevision: Long,
    val saveStatus: SaveStatus,
    val saveErrorMessage: String? = null,
    val canUndo: Boolean = false,
)

sealed interface CommandSubmission {
    data class Accepted(val visibleRevision: Long) : CommandSubmission
    data class Rejected(val message: String) : CommandSubmission
}

interface DocumentSession {
    val state: StateFlow<DocumentSessionState>

    /** Queues one completed edit. Individual pointer samples never cross this boundary. */
    fun submit(command: DocumentCommand): CommandSubmission

    /** Restores the document content before the most recent accepted edit as a new revision. */
    fun undo(): CommandSubmission

    fun retrySave()
}

interface DocumentRepository {
    val libraryState: StateFlow<LibraryState>

    suspend fun refresh()

    suspend fun createBlankDocument(
        title: String,
        parentFolderId: String? = null,
    ): CreateDocumentOutcome

    suspend fun importDocument(document: NoteDocument, parentFolderId: String?): CreateDocumentOutcome =
        CreateDocumentOutcome.Failed("Import is unavailable.")

    /** Capture one exact immutable revision after its contents have reached private durable storage. */
    suspend fun durableSnapshot(documentId: String): NoteDocument? = null
    suspend fun pdfExportSnapshot(documentId:String):PdfExportSnapshot? = durableSnapshot(documentId)?.let { PdfExportSnapshot(it,emptyMap()) }

    suspend fun openDocument(documentId: String): OpenDocumentOutcome

    suspend fun createFolder(name: String, parentFolderId: String?): LibraryMutationOutcome

    suspend fun renameFolder(folderId: String, name: String): LibraryMutationOutcome

    /** Moves the entire subtree; rejects self/descendant destinations atomically. */
    suspend fun moveFolder(folderId: String, targetFolderId: String?): LibraryMutationOutcome

    suspend fun renameDocument(documentId: String, title: String): LibraryMutationOutcome

    suspend fun moveDocument(documentId: String, targetFolderId: String?): LibraryMutationOutcome

    /**
     * Always confirms first. Revalidates direct-child membership and the entire deletion
     * closure under the repository lock. Publishes all removals in one durable index update;
     * physical cleanup failures retain tombstones and return an explicit warning.
     */
    suspend fun deleteItems(
        selection: LibrarySelection,
        confirmedSummary: LibraryDeletionSummary? = null,
    ): DeleteLibraryItemsOutcome

    suspend fun deleteDocument(documentId: String): DeleteDocumentOutcome

    suspend fun deleteFolder(
        folderId: String,
        confirmNonEmpty: Boolean,
    ): DeleteFolderOutcome
}

fun interface IdentityGenerator {
    fun nextIdentity(): String
}
