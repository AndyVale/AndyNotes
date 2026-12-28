package com.andyvale.notetaking.data.library

import com.andyvale.notetaking.core.contracts.HistorySubmission
import com.andyvale.notetaking.core.document.DocumentEditIndex
import com.andyvale.notetaking.core.document.DocumentHistory
import com.andyvale.notetaking.core.document.HistoryDirection
import com.andyvale.notetaking.core.contracts.CommandSubmission
import com.andyvale.notetaking.core.contracts.CreateDocumentOutcome
import com.andyvale.notetaking.core.contracts.LibrarySelection
import com.andyvale.notetaking.core.contracts.LibraryDeletionSummary
import com.andyvale.notetaking.core.contracts.DeleteLibraryItemsOutcome
import com.andyvale.notetaking.core.contracts.DeleteDocumentOutcome
import com.andyvale.notetaking.core.contracts.DeleteFolderOutcome
import com.andyvale.notetaking.core.contracts.DocumentRepository
import com.andyvale.notetaking.core.contracts.DocumentSession
import com.andyvale.notetaking.core.contracts.DocumentSessionState
import com.andyvale.notetaking.core.contracts.FolderDeletionSummary
import com.andyvale.notetaking.core.contracts.IdentityGenerator
import com.andyvale.notetaking.core.contracts.LibraryMutationOutcome
import com.andyvale.notetaking.core.contracts.LibraryState
import com.andyvale.notetaking.core.contracts.OpenDocumentOutcome
import com.andyvale.notetaking.core.contracts.SaveStatus
import com.andyvale.notetaking.core.document.CommandResult
import com.andyvale.notetaking.core.document.canMoveFolder
import com.andyvale.notetaking.core.document.DocumentCommand
import com.andyvale.notetaking.core.document.DocumentFactory
import com.andyvale.notetaking.core.document.DocumentSummary
import com.andyvale.notetaking.core.document.LibraryDocument
import com.andyvale.notetaking.core.document.LibraryFolder
import com.andyvale.notetaking.core.document.NoteDocument
import com.andyvale.notetaking.core.document.descendantIds
import com.andyvale.notetaking.core.document.normalizeLibraryName
import com.andyvale.notetaking.core.document.toSummary
import com.andyvale.notetaking.core.document.NotePage
import com.andyvale.notetaking.core.document.historyScope
import com.andyvale.notetaking.core.document.requireValid
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.lang.ref.WeakReference
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal fun interface CurrentTime {
    fun nowEpochMillis(): Long
}

@Singleton
internal class DefaultDocumentRepository @Inject constructor(
    private val store: DocumentStore,
    private val indexStore: LibraryIndexStore,
    @ApplicationScope private val applicationScope: CoroutineScope,
    private val currentTime: CurrentTime,
    private val identityGenerator: IdentityGenerator,
    private val assets: com.andyvale.notetaking.core.contracts.AssetStore? = null,
    private val textDrafts: com.andyvale.notetaking.core.contracts.TextDraftRepository? = null,
) : DocumentRepository {
    private val repositoryMutex = Mutex()
    // Readers own their session. The application scope owns verification until it
    // finishes and the save loop from the first edit until deletion or process exit.
    private val sessions = mutableMapOf<String, WeakReference<DefaultDocumentSession>>()
    private val summaries = mutableMapOf<String, DocumentSummary>()
    private var index = LibraryIndex()
    private var recoveredAssets=false
    private val mutableLibraryState = MutableStateFlow(LibraryState())
    override val libraryState: StateFlow<LibraryState> = mutableLibraryState.asStateFlow()

    init {
        applicationScope.launch { refresh() }
    }

    override suspend fun refresh() = repositoryMutex.withLock {
        mutableLibraryState.value = mutableLibraryState.value.copy(isLoading = true)
        try {
            index = indexStore.load()
            val cleanupFailures = cleanupDeletedDocuments()
            if(!recoveredAssets) store.discardInterruptedImports()
            val scan = store.scan()
            if(!recoveredAssets && scan.warnings.isEmpty()) {
                assets?.discardUnpublishedAssets(scan.summaries.mapTo(mutableSetOf()) { it.id })
                recoveredAssets=true
            }
            val visibleDocuments = scan.summaries.filterNot { it.id in index.deletedDocumentIds }
            val storedDocumentIds = scan.summaries.mapTo(mutableSetOf()) { it.id }
            val placedDocumentIds = index.placements.mapTo(mutableSetOf()) { it.documentId }
            val missingPlacements = visibleDocuments
                .asSequence()
                .map { it.id }
                .filterNot { it in placedDocumentIds }
                .map { DocumentPlacement(documentId = it, folderId = null) }
                .toList()
            val stalePlacementIds = if (scan.warnings.isEmpty()) {
                index.placements
                    .asSequence()
                    .map { it.documentId }
                    .filterNot { it in storedDocumentIds || it in index.deletedDocumentIds }
                    .toSet()
            } else {
                emptySet()
            }
            if (missingPlacements.isNotEmpty() || stalePlacementIds.isNotEmpty()) {
                persistIndex { current ->
                    current.copy(
                        placements = current.placements
                            .filterNot { it.documentId in stalePlacementIds } + missingPlacements,
                    )
                }
            }
            summaries.clear()
            visibleDocuments.associateTo(summaries) { it.id to it }
            val warnings = scan.warnings + cleanupFailures
            publishLibrary(errorMessage = warnings.firstOrNull())
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (_: Exception) {
            mutableLibraryState.value = mutableLibraryState.value.copy(
                isLoading = false,
                errorMessage = "The private note library could not be read safely.",
            )
        }
    }

    override suspend fun createBlankDocument(
        title: String,
        parentFolderId: String?,
    ): CreateDocumentOutcome = repositoryMutex.withLock {
        val safeTitle = normalizeLibraryName(title) ?: DocumentFactory.DEFAULT_TITLE
        if (parentFolderId != null && index.folders.none { it.id == parentFolderId }) {
            return@withLock CreateDocumentOutcome.Failed("The destination folder no longer exists.")
        }
        val document = DocumentFactory.blankA4(
            documentId = identityGenerator.nextIdentity(),
            pageId = identityGenerator.nextIdentity(),
            layerId = identityGenerator.nextIdentity(),
            createdAtEpochMillis = currentTime.nowEpochMillis(),
            title = safeTitle,
        )
        try {
            persistIndex { current ->
                current.copy(
                    placements = current.placements + DocumentPlacement(
                        documentId = document.id,
                        folderId = parentFolderId,
                    ),
                )
            }
            store.write(document)
            summaries[document.id] = document.toSummary()
            publishLibrary()
            CreateDocumentOutcome.Created(document.id)
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (_: Exception) {
            rollbackPlacement(document.id)
            CreateDocumentOutcome.Failed("The note could not be created in private storage.")
        }
    }

    override suspend fun importDocument(document: NoteDocument, parentFolderId: String?): CreateDocumentOutcome =
        repositoryMutex.withLock {
            if (parentFolderId != null && index.folders.none { it.id == parentFolderId })
                return@withLock CreateDocumentOutcome.Failed("The destination folder no longer exists.")
            if (document.id in summaries) return@withLock CreateDocumentOutcome.Failed("The note already exists.")
            try {
                document.importedSource?.let { source -> checkNotNull(assets).openOriginal(document.id,source).use { } }
                document.pages.mapNotNull { it.background as? com.andyvale.notetaking.core.document.PageBackground.Pdf }
                    .map { it.asset }.distinct().forEach { reference ->
                        checkNotNull(assets).openPdf(reference).use { }
                    }
                store.stageImport(document)
                kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) {
                    persistIndex { it.copy(placements=it.placements+DocumentPlacement(document.id,parentFolderId)) }
                    store.publishImport(document.id)
                    summaries[document.id]=document.toSummary()
                    publishLibrary()
                }
                CreateDocumentOutcome.Created(document.id)
            } catch (cancellation: CancellationException) {
                kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) { store.discardImport(document.id) }
                throw cancellation
            } catch (_: Exception) {
                kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) {
                    // A durable tombstone prevents a partially published import becoming visible on refresh.
                    runCatching { persistIndex { it.copy(placements=it.placements.filterNot { p -> p.documentId==document.id },
                        deletedDocumentIds=it.deletedDocumentIds+document.id) } }
                    runCatching { store.delete(document.id) }
                    runCatching { store.discardImport(document.id) }
                }
                CreateDocumentOutcome.Failed("The imported note could not be published safely. Check storage and retry.")
            }
        }

    override suspend fun durableSnapshot(documentId: String): NoteDocument? {
        val opened=openDocument(documentId) as? OpenDocumentOutcome.Opened ?: return null
        return (opened.session as DefaultDocumentSession).durableSnapshot()
    }

    override suspend fun pdfExportSnapshot(documentId:String):com.andyvale.notetaking.core.contracts.PdfExportSnapshot? {
        val snapshot=durableSnapshot(documentId) ?: return null
        return repositoryMutex.withLock {
            if(documentId in index.deletedDocumentIds || documentId !in summaries) return@withLock null
            val opened=linkedMapOf<com.andyvale.notetaking.core.document.PdfAssetReference,java.io.FileInputStream>()
            try {
                snapshot.pages.mapNotNull { it.background as? com.andyvale.notetaking.core.document.PageBackground.Pdf }
                    .map { it.asset }.distinct().forEach { opened[it]=checkNotNull(assets).openPdf(it) }
                com.andyvale.notetaking.core.contracts.PdfExportSnapshot(snapshot,opened.toMap())
            } catch(error:Exception) { opened.values.forEach { it.close() };throw error }
        }
    }

    override suspend fun openDocument(documentId: String): OpenDocumentOutcome =
        repositoryMutex.withLock { openDocumentLocked(documentId) }

    override suspend fun createFolder(
        name: String,
        parentFolderId: String?,
    ): LibraryMutationOutcome = repositoryMutex.withLock {
        val safeName = normalizeLibraryName(name)
            ?: return@withLock LibraryMutationOutcome.Failed(
                "Folder names must contain 1 to 200 visible characters.",
            )
        if (parentFolderId != null && index.folders.none { it.id == parentFolderId }) {
            return@withLock LibraryMutationOutcome.Failed("The parent folder no longer exists.")
        }
        val folder = LibraryFolder(
            id = identityGenerator.nextIdentity(),
            name = safeName,
            parentId = parentFolderId,
            createdAtEpochMillis = currentTime.nowEpochMillis(),
        )
        try {
            persistIndex { current -> current.copy(folders = current.folders + folder) }
            publishLibrary()
            LibraryMutationOutcome.Completed
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (_: Exception) {
            LibraryMutationOutcome.Failed("The folder could not be saved.")
        }
    }

    override suspend fun renameFolder(folderId: String, name: String): LibraryMutationOutcome =
        repositoryMutex.withLock {
            val safeName = normalizeLibraryName(name)
                ?: return@withLock LibraryMutationOutcome.Failed("Folder names must contain 1 to 200 visible characters.")
            val folder = index.folders.firstOrNull { it.id == folderId }
                ?: return@withLock LibraryMutationOutcome.Failed("The folder no longer exists.")
            if (folder.name == safeName) return@withLock LibraryMutationOutcome.Completed
            try {
                persistIndex { current -> current.copy(folders = current.folders.map {
                    if (it.id == folderId) it.copy(name = safeName) else it
                }) }
                publishLibrary()
                LibraryMutationOutcome.Completed
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (_: Exception) {
                LibraryMutationOutcome.Failed("The folder could not be renamed.")
            }
        }

    override suspend fun moveFolder(folderId: String, targetFolderId: String?): LibraryMutationOutcome =
        repositoryMutex.withLock {
            if (!index.folders.canMoveFolder(folderId, targetFolderId)) {
                return@withLock LibraryMutationOutcome.Failed("Choose a destination outside the folder and its subfolders.")
            }
            if (index.folders.first { it.id == folderId }.parentId == targetFolderId) {
                return@withLock LibraryMutationOutcome.Completed
            }
            try {
                persistIndex { current -> current.copy(folders = current.folders.map {
                    if (it.id == folderId) it.copy(parentId = targetFolderId) else it
                }) }
                publishLibrary()
                LibraryMutationOutcome.Completed
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (_: Exception) {
                LibraryMutationOutcome.Failed("The folder could not be moved.")
            }
        }

    override suspend fun renameDocument(
        documentId: String,
        title: String,
    ): LibraryMutationOutcome = repositoryMutex.withLock {
        val safeTitle = normalizeLibraryName(title)
            ?: return@withLock LibraryMutationOutcome.Failed(
                "Note titles must contain 1 to 200 visible characters.",
            )
        val summary = summaries[documentId]
            ?: return@withLock LibraryMutationOutcome.Failed("The note no longer exists.")
        if (summary.title == safeTitle) return@withLock LibraryMutationOutcome.Completed
        when (val opened = openDocumentLocked(documentId)) {
            is OpenDocumentOutcome.Failed -> LibraryMutationOutcome.Failed(opened.message)
            is OpenDocumentOutcome.Opened -> {
                when (val submitted = opened.session.submit(
                    DocumentCommand.RenameDocument(
                        commandId = identityGenerator.nextIdentity(),
                        title = safeTitle,
                    ),
                )) {
                    is CommandSubmission.Accepted -> {
                        val durable = opened.session.state.first { state ->
                            state.durableRevision >= submitted.visibleRevision ||
                                state.saveStatus == SaveStatus.FAILED
                        }
                        if (durable.durableRevision >= submitted.visibleRevision) {
                            summaries[documentId] = durable.document.toSummary()
                            publishLibrary()
                            LibraryMutationOutcome.Completed
                        } else {
                            LibraryMutationOutcome.Failed(
                                durable.saveErrorMessage ?: "The new title could not be saved.",
                            )
                        }
                    }
                    is CommandSubmission.Rejected -> LibraryMutationOutcome.Failed(submitted.message)
                }
            }
        }
    }

    override suspend fun moveDocument(
        documentId: String,
        targetFolderId: String?,
    ): LibraryMutationOutcome = repositoryMutex.withLock {
        if (documentId !in summaries) {
            return@withLock LibraryMutationOutcome.Failed("The note no longer exists.")
        }
        if (targetFolderId != null && index.folders.none { it.id == targetFolderId }) {
            return@withLock LibraryMutationOutcome.Failed("The destination folder no longer exists.")
        }
        val placement = index.placements.firstOrNull { it.documentId == documentId }
            ?: return@withLock LibraryMutationOutcome.Failed("The note placement is unavailable.")
        if (placement.folderId == targetFolderId) return@withLock LibraryMutationOutcome.Completed
        try {
            persistIndex { current ->
                current.copy(
                    placements = current.placements.map { candidate ->
                        if (candidate.documentId == documentId) {
                            candidate.copy(folderId = targetFolderId)
                        } else {
                            candidate
                        }
                    },
                )
            }
            publishLibrary()
            LibraryMutationOutcome.Completed
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (_: Exception) {
            LibraryMutationOutcome.Failed("The note could not be moved.")
        }
    }

    override suspend fun moveLibraryItems(
        selection: LibrarySelection,
        targetFolderId: String?,
    ): LibraryMutationOutcome = repositoryMutex.withLock {
        val validParent = selection.parentFolderId == null || index.folders.any { it.id == selection.parentFolderId }
        val directFolders = index.folders.filter { it.parentId == selection.parentFolderId }.mapTo(mutableSetOf()) { it.id }
        val directDocuments = index.placements.filter { it.folderId == selection.parentFolderId }
            .mapTo(mutableSetOf()) { it.documentId }
        if (!validParent || selection.itemCount == 0 || !directFolders.containsAll(selection.folderIds) ||
            !directDocuments.containsAll(selection.documentIds) || !summaries.keys.containsAll(selection.documentIds)) {
            return@withLock LibraryMutationOutcome.Failed("The selection changed. Select items in the current folder again.")
        }
        if (targetFolderId != null && index.folders.none { it.id == targetFolderId }) {
            return@withLock LibraryMutationOutcome.Failed("The destination folder no longer exists.")
        }
        if (targetFolderId != null && selection.folderIds.isNotEmpty()) {
            val excluded = index.folders.descendantIds(selection.folderIds)
            if (targetFolderId in excluded) {
                return@withLock LibraryMutationOutcome.Failed("Choose a destination outside every selected folder and its subfolders.")
            }
        }
        if (targetFolderId == selection.parentFolderId) return@withLock LibraryMutationOutcome.Completed
        try {
            persistIndex { current -> current.copy(
                folders = current.folders.map { folder ->
                    if (folder.id in selection.folderIds) folder.copy(parentId = targetFolderId) else folder
                },
                placements = current.placements.map { placement ->
                    if (placement.documentId in selection.documentIds) placement.copy(folderId = targetFolderId) else placement
                },
            ) }
            publishLibrary()
            LibraryMutationOutcome.Completed
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (_: Exception) {
            LibraryMutationOutcome.Failed("Nothing was moved because the library change could not be saved.")
        }
    }

    override suspend fun deleteItems(
        selection: LibrarySelection,
        confirmedSummary: LibraryDeletionSummary?,
    ): DeleteLibraryItemsOutcome = repositoryMutex.withLock {
        val validParent = selection.parentFolderId == null || index.folders.any { it.id == selection.parentFolderId }
        val directFolders = index.folders.filter { it.parentId == selection.parentFolderId }.mapTo(mutableSetOf()) { it.id }
        val directDocuments = index.placements.filter { it.folderId == selection.parentFolderId }
            .mapTo(mutableSetOf()) { it.documentId }
        if (!validParent || selection.itemCount == 0 || !directFolders.containsAll(selection.folderIds) ||
            !directDocuments.containsAll(selection.documentIds) || !summaries.keys.containsAll(selection.documentIds)) {
            return@withLock DeleteLibraryItemsOutcome.Failed("The selection changed. Select items in the current folder again.")
        }
        val folderIds = index.folders.descendantIds(selection.folderIds)
        val documentIds = index.placements.filter { it.folderId in folderIds }
            .mapTo(selection.documentIds.toMutableSet()) { it.documentId }
        val summary = LibraryDeletionSummary(selection, folderIds, documentIds)
        if (summary != confirmedSummary) return@withLock DeleteLibraryItemsOutcome.ConfirmationRequired(summary)
        try {
            persistIndex { current -> current.copy(
                folders = current.folders.filterNot { it.id in folderIds },
                placements = current.placements.filterNot { it.documentId in documentIds },
                deletedDocumentIds = current.deletedDocumentIds + documentIds,
            ) }
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (_: Exception) {
            return@withLock DeleteLibraryItemsOutcome.Failed("Nothing was deleted because the library change could not be saved.")
        }
        documentIds.mapNotNull { sessions.remove(it)?.get() }.forEach { it.closeForDeletion() }
        documentIds.forEach(summaries::remove)
        publishLibrary()
        val failedCleanup = mutableSetOf<String>()
        for (id in documentIds) {
            try { store.delete(id);assets?.deleteDocumentAssets(id);textDrafts?.deleteDocument(id) }
            catch (cancellation: CancellationException) { throw cancellation }
            catch (_: Exception) { failedCleanup += id }
        }
        val cleaned = documentIds - failedCleanup
        if (cleaned.isNotEmpty()) {
            try { persistIndex { it.copy(deletedDocumentIds = it.deletedDocumentIds - cleaned) } }
            catch (cancellation: CancellationException) { throw cancellation }
            catch (_: Exception) { /* Durable tombstones are retried by refresh. */ }
        }
        val warning = if (failedCleanup.isEmpty()) null else
            "The selected items are deleted, but some private storage cleanup will be retried later."
        publishLibrary(errorMessage = warning)
        DeleteLibraryItemsOutcome.Deleted(warning)
    }

    override suspend fun deleteDocument(
        documentId: String,
    ): DeleteDocumentOutcome = repositoryMutex.withLock {
        if (documentId !in summaries || index.placements.none { it.documentId == documentId }) {
            return@withLock DeleteDocumentOutcome.Failed("The note no longer exists.")
        }
        try {
            persistIndex { current ->
                current.copy(
                    placements = current.placements.filterNot { it.documentId == documentId },
                    deletedDocumentIds = current.deletedDocumentIds + documentId,
                )
            }
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (_: Exception) {
            return@withLock DeleteDocumentOutcome.Failed(
                "Nothing was deleted because the library change could not be saved.",
            )
        }

        sessions.remove(documentId)?.get()?.closeForDeletion()
        summaries.remove(documentId)
        publishLibrary()

        val cleanupWarning = try {
            store.delete(documentId)
            assets?.deleteDocumentAssets(documentId)
            textDrafts?.deleteDocument(documentId)
            try {
                persistIndex { current ->
                    current.copy(deletedDocumentIds = current.deletedDocumentIds - documentId)
                }
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (_: Exception) {
                // The durable tombstone is harmless and will be cleared on a later refresh.
            }
            null
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (_: Exception) {
            "The note is deleted, but private storage cleanup will be retried later."
        }
        publishLibrary(errorMessage = cleanupWarning)
        DeleteDocumentOutcome.Deleted(cleanupWarning)
    }

    override suspend fun deleteFolder(
        folderId: String,
        confirmNonEmpty: Boolean,
    ): DeleteFolderOutcome = repositoryMutex.withLock {
        val folder = index.folders.firstOrNull { it.id == folderId }
            ?: return@withLock DeleteFolderOutcome.Failed("The folder no longer exists.")
        val folderIds = index.folders.descendantIds(folderId)
        val documentIds = index.placements
            .asSequence()
            .filter { it.folderId in folderIds }
            .mapTo(mutableSetOf()) { it.documentId }
        val deletionSummary = FolderDeletionSummary(
            folderId = folder.id,
            folderName = folder.name,
            noteCount = documentIds.size,
            subfolderCount = folderIds.size - 1,
        )
        if (!confirmNonEmpty && (deletionSummary.noteCount > 0 || deletionSummary.subfolderCount > 0)) {
            return@withLock DeleteFolderOutcome.ConfirmationRequired(deletionSummary)
        }

        try {
            persistIndex { current ->
                current.copy(
                    folders = current.folders.filterNot { it.id in folderIds },
                    placements = current.placements.filterNot { it.documentId in documentIds },
                    deletedDocumentIds = current.deletedDocumentIds + documentIds,
                )
            }
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (_: Exception) {
            return@withLock DeleteFolderOutcome.Failed(
                "Nothing was deleted because the library change could not be saved.",
            )
        }

        documentIds.mapNotNull { sessions.remove(it)?.get() }.forEach { session ->
            session.closeForDeletion()
        }
        documentIds.forEach(summaries::remove)
        publishLibrary()

        val failedCleanup = mutableSetOf<String>()
        documentIds.forEach { documentId ->
            try {
                store.delete(documentId)
            assets?.deleteDocumentAssets(documentId)
            textDrafts?.deleteDocument(documentId)
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (_: Exception) {
                failedCleanup += documentId
            }
        }
        val cleanedIds = documentIds - failedCleanup
        if (cleanedIds.isNotEmpty()) {
            try {
                persistIndex { current ->
                    current.copy(deletedDocumentIds = current.deletedDocumentIds - cleanedIds)
                }
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (_: Exception) {
                // Durable tombstones keep deleted notes hidden until cleanup can be retried.
            }
        }
        val warning = if (failedCleanup.isEmpty()) {
            null
        } else {
            "The folder is deleted, but some private storage cleanup will be retried later."
        }
        publishLibrary(errorMessage = warning)
        DeleteFolderOutcome.Deleted(cleanupWarning = warning)
    }

    private suspend fun openDocumentLocked(documentId: String): OpenDocumentOutcome {
        if (documentId in index.deletedDocumentIds || documentId !in summaries) {
            return OpenDocumentOutcome.Failed("The note no longer exists.")
        }
        sessions[documentId]?.get()?.let { return OpenDocumentOutcome.Opened(it) }
        val opening = try {
            store.open(documentId)
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (_: Exception) {
            return OpenDocumentOutcome.Failed("The saved note could not be opened safely.")
        } ?: return OpenDocumentOutcome.Failed("The note no longer exists.")

        val session = DefaultDocumentSession(
            opening = opening,
            edits = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { DocumentEditIndex(opening.initial) },
            store = store,
            applicationScope = applicationScope,
            currentTime = currentTime,
            onDurable = { durableDocument ->
                applicationScope.launch {
                    repositoryMutex.withLock {
                        // A durable callback can be queued behind deletion after its save job
                        // has finished. Cleanup may already have cleared the tombstone; only
                        // notes that still have a placement can republish library metadata.
                        if (durableDocument.id !in index.deletedDocumentIds &&
                            index.placements.any { it.documentId == durableDocument.id }) {
                            summaries[durableDocument.id] = durableDocument.toSummary()
                            publishLibrary()
                        }
                    }
                }
            },
        )
        sessions[documentId] = WeakReference(session)
        return OpenDocumentOutcome.Opened(session)
    }

    private suspend fun persistIndex(mutation: (LibraryIndex) -> LibraryIndex) {
        val updated = mutation(index).copy(revision = index.revision + 1).requireValid()
        indexStore.write(updated)
        index = updated
    }

    private suspend fun rollbackPlacement(documentId: String) {
        try {
            persistIndex { current ->
                current.copy(placements = current.placements.filterNot { it.documentId == documentId })
            }
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (_: Exception) {
            // The invisible dangling placement is removed during a later clean library scan.
        }
    }

    private suspend fun cleanupDeletedDocuments(): List<String> {
        if (index.deletedDocumentIds.isEmpty()) return emptyList()
        val cleaned = mutableSetOf<String>()
        val warnings = mutableListOf<String>()
        index.deletedDocumentIds.forEach { documentId ->
            try {
                store.delete(documentId)
                assets?.deleteDocumentAssets(documentId)
                textDrafts?.deleteDocument(documentId)
                cleaned += documentId
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (_: Exception) {
                warnings += "A previously deleted note still needs private storage cleanup."
            }
        }
        if (cleaned.isNotEmpty()) {
            persistIndex { current ->
                current.copy(deletedDocumentIds = current.deletedDocumentIds - cleaned)
            }
        }
        return warnings
    }

    private fun publishLibrary(errorMessage: String? = null) {
        val folderByDocument = index.placements.associate { it.documentId to it.folderId }
        val documents = summaries.values
            .asSequence()
            .filterNot { it.id in index.deletedDocumentIds }
            .map { summary ->
                LibraryDocument(summary = summary, folderId = folderByDocument[summary.id])
            }
            .sortedByDescending { it.summary.updatedAtEpochMillis }
            .toList()
        mutableLibraryState.value = LibraryState(
            isLoading = false,
            folders = index.folders.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name }),
            documents = documents,
            errorMessage = errorMessage,
        )
    }

    companion object {
        internal fun defaultIdentityGenerator(): IdentityGenerator = IdentityGenerator {
            UUID.randomUUID().toString()
        }
    }
}

private class DefaultDocumentSession(
    opening: Opening,
    private val edits:DocumentEditIndex,
    private val store: DocumentStore,
    private val applicationScope: CoroutineScope,
    private val currentTime: CurrentTime,
    private val onDurable: (NoteDocument) -> Unit,
) : DocumentSession {
    private val lock = Any()
    private var durableDocument=opening.initial
    private var verifying=opening.initial.pages.any { it.pendingContent }
    private var blocked=false
    private val retryVerification=Channel<Unit>(Channel.CONFLATED)
    @Volatile private var priority:String?=null
    override fun nextCaptureOrder(pageId:String)=synchronized(lock) { edits.nextCaptureOrder(pageId) }
    override fun prioritizePage(pageId:String) { priority=pageId }

    // Undo entries recorded during startup refer to the original, unedited pages.
    private val originals=mutableMapOf<String,NotePage>()
    private fun NoteDocument.materialized():NoteDocument {
        if(pages.none { it.pendingContent })return this
        return copy(pages=pages.map { if(it.pendingContent) originals[it.id] ?: it else it })
    }

    private val saves = Channel<NoteDocument>(Channel.CONFLATED)
    private val history = DocumentHistory()
    private var deleted = false
    private val mutableState = MutableStateFlow(
        DocumentSessionState(
            document = opening.initial,
            durableRevision = opening.initial.revision,
            verificationPending = verifying,
            saveStatus = SaveStatus.SAVED,
        ),
    )
    override val state: StateFlow<DocumentSessionState> = mutableState.asStateFlow()
    private var saveJob: Job? = null
    private val verificationJob = if (verifying) applicationScope.launch { verifyOpening(opening) } else null

    private suspend fun verifyOpening(opening:Opening) {
        while(true) {
            try {
                val complete=opening.verify({ priority }) { batch ->
                    synchronized(lock) {
                        originals.putAll(batch)
                        val current=mutableState.value
                        val loaded=current.document.materialized()
                        edits.accept(loaded)
                        mutableState.value=current.copy(document=loaded)
                    }
                }
                finishOpening(complete)
                return
            } catch(cancelled:CancellationException) {
                throw cancelled
            } catch(_:Exception) {
                // A fallback revision can replace the whole session only before the first edit.
                val recovered=try { store.load(opening.initial.id) }
                    catch(cancelled:CancellationException) { throw cancelled }
                    catch(_:Exception) { null }
                synchronized(lock) {
                    val current=mutableState.value
                    if(recovered!=null && current.document.revision==opening.initial.revision) {
                        edits.accept(recovered)
                        durableDocument=recovered
                        verifying=false
                        originals.clear()
                        mutableState.value=DocumentSessionState(recovered,recovered.revision,SaveStatus.SAVED)
                        return
                    }
                    blocked=true
                    mutableState.value=current.copy(saveStatus=SaveStatus.FAILED,
                        saveErrorMessage="A saved page could not be verified. Changes are unsaved. Keep the app open and retry.")
                }
                retryVerification.receive()
            }
        }
    }

    private suspend fun finishOpening(complete:NoteDocument) {
        while(true) {
            val current=mutableState.value
            val document=current.document
            check(document.pages.none { it.pendingContent })
            // Validating a large edited document must not hold the pen submission lock.
            if(document.revision!=complete.revision)document.requireValid()
            synchronized(lock) {
                if(deleted)return
                if(mutableState.value===current) {
                    history.resolvePendingPages { it.materialized() }
                    originals.clear()
                    durableDocument=complete
                    verifying=false
                    mutableState.value=current.copy(verificationPending=false)
                    if(document.revision!=complete.revision)check(queue(document))
                    return
                }
            }
            kotlinx.coroutines.yield()
        }
    }

    /** Called under lock. During verification finishOpening queues the latest complete revision. */
    private fun queue(snapshot: NoteDocument): Boolean {
        if (verifying) return true
        if (saveJob == null) {
            saveJob = applicationScope.launch {
                for (revision in saves) persist(revision)
            }
        }
        return saves.trySend(snapshot).isSuccess
    }


    suspend fun durableSnapshot(): NoteDocument {
        state.first { s -> s.saveStatus==SaveStatus.FAILED || !s.verificationPending }
        val target=synchronized(lock) { mutableState.value.document.revision }
        val saved=state.first { it.durableRevision >= target || it.saveStatus == SaveStatus.FAILED }
        check(saved.saveStatus != SaveStatus.FAILED) { "Save the note successfully before exporting." }
        return synchronized(lock) { check(!deleted); durableDocument }
    }

    override fun submit(command: DocumentCommand): CommandSubmission = synchronized(lock) {
        if (deleted) return CommandSubmission.Rejected("The note was deleted.")
        val current = mutableState.value
        if(blocked)return CommandSubmission.Rejected("Retry verification before editing.")
        if(verifying && command !is DocumentCommand.RenameDocument) {
            val scope=command.historyScope()
            if(scope.requiresConfirmation || current.document.pages.any { it.pendingContent && it.id in scope.pageIds })
                return CommandSubmission.Rejected("Wait for page verification before making this change.")
        }
        if(command is DocumentCommand.RecognizeStroke && !history.canRecordRecognition(command))
            return CommandSubmission.Rejected("The source stroke is no longer available in Undo history.")
        val recoveryOnly=current.saveStatus==SaveStatus.FAILED || current.document.revision-current.durableRevision>=MAX_PENDING_REVISIONS
        when (val result = edits.apply(command, currentTime.nowEpochMillis())) {
            is CommandResult.Rejected -> CommandSubmission.Rejected(result.reason)
            is CommandResult.Applied -> {
                if(recoveryOnly && !reducesContent(current.document,result.document))
                    return CommandSubmission.Rejected("Saving is pending or failed. Retry, or use Undo/delete/erase to reduce unsaved content.")
                if (!queue(result.document)) {
                    CommandSubmission.Rejected("The edit could not be queued for saving.")
                } else {
                    edits.accept(result.document,command)
                    history.record(command, current.document, result.document)
                    mutableState.value = current.copy(
                        document = result.document,
                        saveStatus = SaveStatus.SAVING,
                        saveErrorMessage = null,
                        canUndo = true,
                        canRedo = false,
                        nextUndo = history.peek(HistoryDirection.UNDO)?.summary,
                        nextRedo = null,
                    )
                    CommandSubmission.Accepted(result.document.revision)
                }
            }
        }
    }

    override fun requestHistory(direction: HistoryDirection, visiblePageIds: Set<String>, confirmedToken: Long?): HistorySubmission = synchronized(lock) {
        if (deleted) return HistorySubmission.Rejected("The note was deleted.")
        val current = mutableState.value
        if(blocked)return HistorySubmission.Rejected("Retry verification before editing.")
        val entry = history.peek(direction)
            ?: return HistorySubmission.Rejected("There is nothing to ${direction.name.lowercase()}.")
        if (confirmedToken != null && confirmedToken != entry.summary.token)
            return HistorySubmission.Rejected("History changed. Review the current action again.")
        val scope = entry.summary.scope
        if (scope.requiresConfirmation && confirmedToken == null)
            return HistorySubmission.ConfirmationRequired(entry.summary)
        val hiddenPage=scope.pageIds.firstOrNull { it !in visiblePageIds }
        if(hiddenPage!=null) {
            // A transfer can span pages too far apart to display together. A current-token
            // confirmation authorizes both pages; ordinary page-local edits still require visibility.
            if(scope.pageIds.size>1) {
                if(confirmedToken==null)return HistorySubmission.ConfirmationRequired(entry.summary)
            } else return HistorySubmission.HiddenPage(entry.summary,hiddenPage)
        }
        val target = if (direction == HistoryDirection.UNDO) entry.before else entry.after
        val restored = target.materialized().copy(revision = current.document.revision + 1, updatedAtEpochMillis = currentTime.nowEpochMillis())
        val recoveryOnly = current.saveStatus == SaveStatus.FAILED || current.document.revision-current.durableRevision >= MAX_PENDING_REVISIONS
        if (recoveryOnly && !reducesContent(current.document, restored))
            return HistorySubmission.Rejected("Saving is pending or failed. This action would add or retain content; retry saving first.")
        if (!queue(restored))
            return HistorySubmission.Rejected("The history action could not be queued for saving.")
        edits.accept(restored)
        history.commit(direction)
        mutableState.value = current.copy(
            document = restored, saveStatus = SaveStatus.SAVING, saveErrorMessage = null,
            canUndo = history.peek(HistoryDirection.UNDO) != null,
            canRedo = history.peek(HistoryDirection.REDO) != null,
            nextUndo = history.peek(HistoryDirection.UNDO)?.summary,
            nextRedo = history.peek(HistoryDirection.REDO)?.summary,
        )
        val newPage = restored.pages.firstOrNull { page -> current.document.pages.none { it.id == page.id } }
        HistorySubmission.Applied(restored.revision, newPage?.id)
    }

    override fun retrySave() {
        synchronized(lock) {
            if (deleted) return@synchronized
            val current = mutableState.value
            mutableState.value = current.copy(
                saveStatus = SaveStatus.SAVING,
                saveErrorMessage = null,
            )
            if(blocked) {
                blocked=false
                retryVerification.trySend(Unit)
                return@synchronized
            }
            if (!queue(current.document)) {
                mutableState.value = mutableState.value.copy(
                    saveStatus = SaveStatus.FAILED,
                    saveErrorMessage = "The save worker is unavailable.",
                )
            }
        }
    }

    suspend fun closeForDeletion() {
        synchronized(lock) {
            deleted = true
            mutableState.value=mutableState.value.copy(saveStatus=SaveStatus.FAILED)
        }
        verificationJob?.cancelAndJoin()
        saveJob?.cancelAndJoin()
    }

    private suspend fun persist(snapshot: NoteDocument) {
        try {
            store.write(snapshot)
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (error: Exception) {
            synchronized(lock) {
                mutableState.value = mutableState.value.copy(
                    saveStatus = SaveStatus.FAILED,
                    saveErrorMessage = if(error is StorageLimitException) error.message else "The latest changes are not saved. Retry saving, or use Undo/erase to reduce unsaved content. The last saved revision is intact.",
                )
            }
            return
        }
        synchronized(lock) {
            if (deleted) return
            val current = mutableState.value
            val durableRevision = maxOf(current.durableRevision, snapshot.revision)
            if (snapshot.revision >= durableDocument.revision) durableDocument=snapshot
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
        onDurable(snapshot)
    }

    private fun reducesContent(before:NoteDocument,after:NoteDocument):Boolean {
        fun cost(document:NoteDocument):Long = document.pages.sumOf { page ->
            256L+page.layers.sumOf { layer -> 64L+layer.elements.sumOf { element ->
                when(element) { is com.andyvale.notetaking.core.document.DocumentElement.InkStroke -> 64L+element.samples.size.toLong()*32
                    is com.andyvale.notetaking.core.document.DocumentElement.NativeStroke -> 128L+element.points.size.toLong()*12+
                        (element.sourceInk?.samples?.size?.toLong() ?: 0L)*32+
                        (element.recognition?.original?.samples?.size?.toLong() ?: 0L)*32
                    is com.andyvale.notetaking.core.document.DocumentElement.NativeGraphic -> 128L+element.encodedAsset.length.toLong()*2
                    is com.andyvale.notetaking.core.document.DocumentElement.TextElement -> 128L+element.text.length.toLong()*4 }
            } }
        }
        return cost(after)<cost(before)
    }

    private companion object {
        const val MAX_PENDING_REVISIONS = 32L
    }
}
