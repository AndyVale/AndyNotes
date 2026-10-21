package com.andyvale.notetaking.data.library

import com.andyvale.notetaking.core.contracts.CommandSubmission
import com.andyvale.notetaking.core.contracts.CreateDocumentOutcome
import com.andyvale.notetaking.core.contracts.IdentityGenerator
import com.andyvale.notetaking.core.contracts.OpenDocumentOutcome
import com.andyvale.notetaking.core.contracts.SaveStatus
import com.andyvale.notetaking.core.document.DocumentCommand
import com.andyvale.notetaking.core.document.DocumentElement
import com.andyvale.notetaking.core.document.DocumentFactory
import com.andyvale.notetaking.core.document.InkBrush
import com.andyvale.notetaking.core.document.InkBrushFamily
import com.andyvale.notetaking.core.document.NoteDocument
import com.andyvale.notetaking.core.document.StrokeSample
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class DefaultDocumentRepositoryTest {
    @Test
    fun acceptedEdit_isSavingUntilDurableWriteCompletes() = runTest {
        val initial = blankDocument()
        val store = FakeDocumentStore(initial)
        val applicationScope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        val repository = repository(store, applicationScope)
        advanceUntilIdle()
        val session = (repository.openDocument(initial.id) as OpenDocumentOutcome.Opened).session

        val submission = session.submit(addStrokeCommand())

        assertTrue(submission is CommandSubmission.Accepted)
        assertEquals(SaveStatus.SAVING, session.state.value.saveStatus)
        assertEquals(0, session.state.value.durableRevision)

        advanceUntilIdle()

        assertEquals(SaveStatus.SAVED, session.state.value.saveStatus)
        assertEquals(1L, session.state.value.durableRevision)
        assertEquals(1L, store.document?.revision)
        applicationScope.cancel()
    }

    @Test
    fun failedWrite_blocksMoreEditsUntilRetrySucceeds() = runTest {
        val initial = blankDocument()
        val store = FakeDocumentStore(initial, failWrites = true)
        val applicationScope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        val repository = repository(store, applicationScope)
        advanceUntilIdle()
        val session = (repository.openDocument(initial.id) as OpenDocumentOutcome.Opened).session

        session.submit(addStrokeCommand())
        advanceUntilIdle()

        assertEquals(SaveStatus.FAILED, session.state.value.saveStatus)
        assertTrue(session.submit(addStrokeCommand("second")).let { it is CommandSubmission.Rejected })

        store.failWrites = false
        session.retrySave()
        advanceUntilIdle()

        assertEquals(SaveStatus.SAVED, session.state.value.saveStatus)
        assertEquals(1L, session.state.value.durableRevision)
        applicationScope.cancel()
    }

    @Test
    fun createDuringInitialRefresh_isNotLostWhenStaleScanCompletes() = runTest {
        val scanStarted = CompletableDeferred<Unit>()
        val releaseScan = CompletableDeferred<Unit>()
        val store = FakeDocumentStore(
            document = null,
            scanStarted = scanStarted,
            releaseScan = releaseScan,
        )
        val applicationScope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        val repository = repository(store, applicationScope)
        runCurrent()
        scanStarted.await()

        val creation = async { repository.createBlankDocument("Untitled note") }
        runCurrent()
        releaseScan.complete(Unit)
        advanceUntilIdle()

        assertTrue(creation.await() is CreateDocumentOutcome.Created)
        assertEquals(listOf("generated"), repository.libraryState.value.documents.map { it.id })
        applicationScope.cancel()
    }

    private fun repository(
        store: DocumentStore,
        scope: CoroutineScope,
    ) = DefaultDocumentRepository(
        store = store,
        applicationScope = scope,
        currentTime = CurrentTime { 10 },
        identityGenerator = IdentityGenerator { "generated" },
    )

    private fun blankDocument(): NoteDocument = DocumentFactory.blankA4(
        documentId = "document",
        pageId = "page",
        layerId = "layer",
        createdAtEpochMillis = 1,
    )

    private fun addStrokeCommand(id: String = "stroke") = DocumentCommand.AddStroke(
        commandId = "command-$id",
        pageId = "page",
        layerId = "layer",
        stroke = DocumentElement.InkStroke(
            id = id,
            brush = InkBrush(
                InkBrushFamily.PRESSURE_PEN,
                colorArgb = 0xFF000000,
                sizePoints = 2.4f,
                epsilonPoints = 0.1f,
            ),
            samples = listOf(StrokeSample(1f, 2f, 0, pressure = 0.5f)),
            captureOrder = 0,
        ),
    )
}

private class FakeDocumentStore(
    var document: NoteDocument?,
    var failWrites: Boolean = false,
    private val scanStarted: CompletableDeferred<Unit>? = null,
    private val releaseScan: CompletableDeferred<Unit>? = null,
) : DocumentStore {
    override suspend fun scan(): StoreScan {
        val snapshot = document
        scanStarted?.complete(Unit)
        releaseScan?.await()
        return StoreScan(listOfNotNull(snapshot), emptyList())
    }

    override suspend fun load(documentId: String): NoteDocument? =
        document?.takeIf { it.id == documentId }

    override suspend fun write(document: NoteDocument) {
        if (failWrites) error("disk full")
        this.document = document
    }
}
