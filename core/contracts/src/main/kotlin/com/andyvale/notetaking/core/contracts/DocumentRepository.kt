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

    suspend fun openDocument(documentId: String): OpenDocumentOutcome

    suspend fun createFolder(name: String, parentFolderId: String?): LibraryMutationOutcome

    suspend fun renameFolder(folderId: String, name: String): LibraryMutationOutcome

    /** Moves the entire subtree; rejects self/descendant destinations atomically. */
    suspend fun moveFolder(folderId: String, targetFolderId: String?): LibraryMutationOutcome

    suspend fun renameDocument(documentId: String, title: String): LibraryMutationOutcome

    suspend fun moveDocument(documentId: String, targetFolderId: String?): LibraryMutationOutcome

    suspend fun deleteDocument(documentId: String): DeleteDocumentOutcome

    suspend fun deleteFolder(
        folderId: String,
        confirmNonEmpty: Boolean,
    ): DeleteFolderOutcome
}

fun interface IdentityGenerator {
    fun nextIdentity(): String
}
