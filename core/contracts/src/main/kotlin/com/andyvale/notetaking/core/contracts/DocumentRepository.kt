package com.andyvale.notetaking.core.contracts

import com.andyvale.notetaking.core.document.DocumentCommand
import com.andyvale.notetaking.core.document.DocumentSummary
import com.andyvale.notetaking.core.document.NoteDocument
import kotlinx.coroutines.flow.StateFlow

data class LibraryState(
    val isLoading: Boolean = true,
    val documents: List<DocumentSummary> = emptyList(),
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
)

sealed interface CommandSubmission {
    data class Accepted(val visibleRevision: Long) : CommandSubmission
    data class Rejected(val message: String) : CommandSubmission
}

interface DocumentSession {
    val state: StateFlow<DocumentSessionState>

    /** Queues one completed edit. Individual pointer samples never cross this boundary. */
    fun submit(command: DocumentCommand): CommandSubmission

    fun retrySave()
}

interface DocumentRepository {
    val libraryState: StateFlow<LibraryState>

    suspend fun refresh()

    suspend fun createBlankDocument(title: String): CreateDocumentOutcome

    suspend fun openDocument(documentId: String): OpenDocumentOutcome
}

fun interface IdentityGenerator {
    fun nextIdentity(): String
}
