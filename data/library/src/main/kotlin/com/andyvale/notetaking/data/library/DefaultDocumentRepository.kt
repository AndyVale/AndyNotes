package com.andyvale.notetaking.data.library

import com.andyvale.notetaking.core.contracts.CommandSubmission
import com.andyvale.notetaking.core.contracts.CreateDocumentOutcome
import com.andyvale.notetaking.core.contracts.DocumentRepository
import com.andyvale.notetaking.core.contracts.DocumentSession
import com.andyvale.notetaking.core.contracts.DocumentSessionState
import com.andyvale.notetaking.core.contracts.LibraryState
import com.andyvale.notetaking.core.contracts.OpenDocumentOutcome
import com.andyvale.notetaking.core.contracts.SaveStatus
import com.andyvale.notetaking.core.contracts.IdentityGenerator
import com.andyvale.notetaking.core.document.CommandResult
import com.andyvale.notetaking.core.document.DocumentCommand
import com.andyvale.notetaking.core.document.DocumentFactory
import com.andyvale.notetaking.core.document.DocumentSummary
import com.andyvale.notetaking.core.document.NoteDocument
import com.andyvale.notetaking.core.document.applyCommand
import com.andyvale.notetaking.core.document.toSummary
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal fun interface CurrentTime {
    fun nowEpochMillis(): Long
}

@Singleton
internal class DefaultDocumentRepository @Inject constructor(
    private val store: DocumentStore,
    @ApplicationScope private val applicationScope: CoroutineScope,
    private val currentTime: CurrentTime,
    private val identityGenerator: IdentityGenerator,
) : DocumentRepository {
    private val repositoryMutex = Mutex()
    private val sessions = mutableMapOf<String, DefaultDocumentSession>()
    private val mutableLibraryState = MutableStateFlow(LibraryState())
    override val libraryState: StateFlow<LibraryState> = mutableLibraryState.asStateFlow()

    init {
        applicationScope.launch { refresh() }
    }

    override suspend fun refresh() = repositoryMutex.withLock {
        mutableLibraryState.value = mutableLibraryState.value.copy(isLoading = true)
        try {
            val scan = store.scan()
            mutableLibraryState.value = LibraryState(
                isLoading = false,
                documents = scan.documents.map { it.toSummary() },
                errorMessage = if (scan.warnings.isEmpty()) null else scan.warnings.first(),
            )
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (_: Exception) {
            mutableLibraryState.value = LibraryState(
                isLoading = false,
                documents = mutableLibraryState.value.documents,
                errorMessage = "The private note library could not be read.",
            )
        }
    }

    override suspend fun createBlankDocument(title: String): CreateDocumentOutcome =
        repositoryMutex.withLock {
            val safeTitle = title.trim().ifBlank { DocumentFactory.DEFAULT_TITLE }
            val document = DocumentFactory.blankA4(
                documentId = identityGenerator.nextIdentity(),
                pageId = identityGenerator.nextIdentity(),
                layerId = identityGenerator.nextIdentity(),
                createdAtEpochMillis = currentTime.nowEpochMillis(),
                title = safeTitle,
            )
            try {
                store.write(document)
                updateSummary(document.toSummary())
                CreateDocumentOutcome.Created(document.id)
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (_: Exception) {
                CreateDocumentOutcome.Failed("The note could not be created in private storage.")
            }
        }

    override suspend fun openDocument(documentId: String): OpenDocumentOutcome =
        repositoryMutex.withLock {
            sessions[documentId]?.let { return@withLock OpenDocumentOutcome.Opened(it) }
            val document = try {
                store.load(documentId)
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (_: Exception) {
                return@withLock OpenDocumentOutcome.Failed(
                    "The saved note could not be opened safely.",
                )
            } ?: return@withLock OpenDocumentOutcome.Failed("The note no longer exists.")

            val session = DefaultDocumentSession(
                initialDocument = document,
                store = store,
                applicationScope = applicationScope,
                currentTime = currentTime,
                onDurable = { summary ->
                    repositoryMutex.withLock { updateSummary(summary) }
                },
            )
            sessions[documentId] = session
            OpenDocumentOutcome.Opened(session)
        }

    private fun updateSummary(summary: DocumentSummary) {
        val current = mutableLibraryState.value.documents
        mutableLibraryState.value = LibraryState(
            isLoading = false,
            documents = (current.filterNot { it.id == summary.id } + summary)
                .sortedByDescending { it.updatedAtEpochMillis },
            errorMessage = mutableLibraryState.value.errorMessage,
        )
    }

    companion object {
        internal fun defaultIdentityGenerator(): IdentityGenerator = IdentityGenerator {
            UUID.randomUUID().toString()
        }
    }
}

private class DefaultDocumentSession(
    initialDocument: NoteDocument,
    private val store: DocumentStore,
    applicationScope: CoroutineScope,
    private val currentTime: CurrentTime,
    private val onDurable: suspend (DocumentSummary) -> Unit,
) : DocumentSession {
    private val lock = Any()
    private val saves = Channel<NoteDocument>(Channel.CONFLATED)
    private val mutableState = MutableStateFlow(
        DocumentSessionState(
            document = initialDocument,
            durableRevision = initialDocument.revision,
            saveStatus = SaveStatus.SAVED,
        ),
    )
    override val state: StateFlow<DocumentSessionState> = mutableState.asStateFlow()

    init {
        applicationScope.launch {
            for (snapshot in saves) persist(snapshot)
        }
    }

    override fun submit(command: DocumentCommand): CommandSubmission = synchronized(lock) {
        val current = mutableState.value
        if (current.saveStatus == SaveStatus.FAILED) {
            return CommandSubmission.Rejected(
                "Saving has failed. Retry before making more changes.",
            )
        }
        if (current.document.revision - current.durableRevision >= MAX_PENDING_REVISIONS) {
            return CommandSubmission.Rejected(
                "Saving is falling behind. Wait for the note to finish saving.",
            )
        }
        when (val result = current.document.applyCommand(command, currentTime.nowEpochMillis())) {
            is CommandResult.Rejected -> CommandSubmission.Rejected(result.reason)
            is CommandResult.Applied -> {
                mutableState.value = current.copy(
                    document = result.document,
                    saveStatus = SaveStatus.SAVING,
                    saveErrorMessage = null,
                )
                if (saves.trySend(result.document).isFailure) {
                    mutableState.value = mutableState.value.copy(
                        saveStatus = SaveStatus.FAILED,
                        saveErrorMessage = "The save worker is unavailable.",
                    )
                    CommandSubmission.Rejected("The edit could not be queued for saving.")
                } else {
                    CommandSubmission.Accepted(result.document.revision)
                }
            }
        }
    }

    override fun retrySave() {
        synchronized(lock) {
            val current = mutableState.value
            if (current.document.revision == current.durableRevision) return@synchronized
            mutableState.value = current.copy(
                saveStatus = SaveStatus.SAVING,
                saveErrorMessage = null,
            )
            if (saves.trySend(current.document).isFailure) {
                mutableState.value = mutableState.value.copy(
                    saveStatus = SaveStatus.FAILED,
                    saveErrorMessage = "The save worker is unavailable.",
                )
            }
        }
    }

    private suspend fun persist(snapshot: NoteDocument) {
        try {
            store.write(snapshot)
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (_: Exception) {
            synchronized(lock) {
                mutableState.value = mutableState.value.copy(
                    saveStatus = SaveStatus.FAILED,
                    saveErrorMessage = "The latest changes are not saved. Check storage and retry.",
                )
            }
            return
        }
        synchronized(lock) {
            val current = mutableState.value
            val durableRevision = maxOf(current.durableRevision, snapshot.revision)
            mutableState.value = current.copy(
                durableRevision = durableRevision,
                saveStatus = if (current.document.revision == durableRevision) {
                    SaveStatus.SAVED
                } else {
                    SaveStatus.SAVING
                },
                saveErrorMessage = null,
            )
        }
        onDurable(snapshot.toSummary())
    }

    private companion object {
        const val MAX_PENDING_REVISIONS = 32L
    }
}
