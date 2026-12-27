package com.andyvale.notetaking.data.library

import com.andyvale.notetaking.core.contracts.HistorySubmission
import com.andyvale.notetaking.core.document.recognized
import com.andyvale.notetaking.core.document.ShapeGeometry
import com.andyvale.notetaking.core.document.ShapeKind
import com.andyvale.notetaking.core.document.NativePoint
import com.andyvale.notetaking.core.document.StrokePattern
import com.andyvale.notetaking.core.document.HistoryDirection
import com.andyvale.notetaking.core.contracts.CommandSubmission
import com.andyvale.notetaking.core.contracts.CreateDocumentOutcome
import com.andyvale.notetaking.core.contracts.DeleteLibraryItemsOutcome
import com.andyvale.notetaking.core.contracts.LibrarySelection
import com.andyvale.notetaking.core.contracts.DeleteDocumentOutcome
import com.andyvale.notetaking.core.contracts.DeleteFolderOutcome
import com.andyvale.notetaking.core.contracts.IdentityGenerator
import com.andyvale.notetaking.core.contracts.LibraryMutationOutcome
import com.andyvale.notetaking.core.contracts.OpenDocumentOutcome
import com.andyvale.notetaking.core.contracts.SaveStatus
import com.andyvale.notetaking.core.document.DocumentCommand
import com.andyvale.notetaking.core.document.DocumentElement
import com.andyvale.notetaking.core.document.DocumentFactory
import com.andyvale.notetaking.core.document.InkBrush
import com.andyvale.notetaking.core.document.InkBrushFamily
import com.andyvale.notetaking.core.document.LibraryFolder
import com.andyvale.notetaking.core.document.NoteDocument
import com.andyvale.notetaking.core.document.PaperSettings
import com.andyvale.notetaking.core.document.PaperSettingsTarget
import com.andyvale.notetaking.core.document.PageBackground
import com.andyvale.notetaking.core.document.paperSettings
import com.andyvale.notetaking.core.document.StrokeSample
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class DefaultDocumentRepositoryTest {
    @Test fun vectorAppendRejectsDuplicateBatchWithoutAdvancingOrder()=runTest {
        val scope=testApplicationScope()
        val initial=blankDocument()
        val repo=repository(FakeDocumentStore(initial),scope)
        advanceUntilIdle()
        val session=(repo.openDocument(initial.id) as OpenDocumentOutcome.Opened).session
        val ink=addStrokeCommand().stroke
        val vector=ink.recognized(ShapeGeometry(ShapeKind.LINE,listOf(NativePoint(0f,0f),NativePoint(3f,4f))),StrokePattern())
        fun insert(vararg values:DocumentElement)=session.submit(DocumentCommand.EditElements("add","page",
            emptyMap(),emptyMap(),mapOf("layer" to values.toList())))
        assertTrue(insert(vector,ink.copy(captureOrder=1)) is CommandSubmission.Rejected)
        assertEquals(0L,session.nextCaptureOrder("page"))
        assertTrue(insert(vector) is CommandSubmission.Accepted)
        assertEquals(1L,session.nextCaptureOrder("page"))
        assertTrue(session.submit(addStrokeCommand()) is CommandSubmission.Rejected)
        assertTrue(session.undo() is CommandSubmission.Accepted)
        assertEquals(0L,session.nextCaptureOrder("page"))
        assertTrue(session.submit(addStrokeCommand()) is CommandSubmission.Accepted)
        assertEquals(1L,session.nextCaptureOrder("page"))
        scope.cancel()
    }
    @Test fun startupEditsWaitForVerificationAndUndoNeverRestoresEmptyPages()=runTest {
        val scope=testApplicationScope()
        val initial=blankDocument()
        val first=initial.pages.single()
        val second=first.copy(id="other",layers=listOf(first.layers.single().copy(id="other-layer",
            elements=listOf(addStrokeCommand("existing").stroke))))
        val full=initial.copy(pages=listOf(first,second))
        val disk=FakeDocumentStore(full)
        val gate=CompletableDeferred<Unit>()
        var fail=true
        val store=object:DocumentStore by disk {
            override suspend fun open(id:String)=Opening(initial.copy(pages=listOf(first,
                second.copy(layers=listOf(second.layers.single().copy(elements=emptyList())),pendingContent=true)))) {
                gate.await()
                check(!fail)
                second
            }
        }
        val repo=repository(store,scope)
        advanceUntilIdle()
        val session=(repo.openDocument(initial.id) as OpenDocumentOutcome.Opened).session
        assertTrue(session.submit(addStrokeCommand().copy(pageId="other",layerId="other-layer")) is CommandSubmission.Rejected)
        assertTrue(session.submit(addStrokeCommand()) is CommandSubmission.Accepted)
        val export=async { runCatching { repo.durableSnapshot(initial.id) } }
        runCurrent()
        assertFalse(export.isCompleted)
        assertEquals(SaveStatus.SAVING,session.state.value.saveStatus)
        assertEquals(0,disk.writeCount)
        gate.complete(Unit)
        advanceUntilIdle()
        assertTrue(export.await().isFailure)
        assertEquals(SaveStatus.FAILED,session.state.value.saveStatus)
        assertEquals(0,disk.writeCount)
        assertEquals(1,session.state.value.document.pages.first().layers.single().elements.size)
        fail=false
        session.retrySave()
        advanceUntilIdle()
        assertEquals(SaveStatus.SAVED,session.state.value.saveStatus)
        assertEquals(second,disk.document?.pages?.last())
        assertEquals(1L,session.nextCaptureOrder(second.id))
        assertTrue(session.submit(addStrokeCommand("existing")) is CommandSubmission.Rejected)
        assertTrue(session.undo() is CommandSubmission.Accepted)
        advanceUntilIdle()
        assertEquals(full.pages,disk.document?.pages)
        assertTrue(session.redo() is CommandSubmission.Accepted)
        advanceUntilIdle()
        assertEquals(second,disk.document?.pages?.last())
        scope.cancel()
    }
    @Test fun recognitionPreservesFreehandWhenTheSaveWorkerHasFailed()=runTest {
        val initial=blankDocument();val store=FakeDocumentStore(initial,failWrites=true)
        val scope=testApplicationScope();val repo=repository(store,scope);advanceUntilIdle()
        val session=(repo.openDocument(initial.id) as OpenDocumentOutcome.Opened).session
        val add=addStrokeCommand();val source=add.stroke
        assertTrue(session.submit(add) is CommandSubmission.Accepted);advanceUntilIdle()
        assertEquals(SaveStatus.FAILED,session.state.value.saveStatus)
        val shape=source.recognized(ShapeGeometry(ShapeKind.LINE,listOf(NativePoint(1f,2f),NativePoint(30f,2f))),StrokePattern())
        val command=DocumentCommand.RecognizeStroke("recognize","page",source,shape)
        assertTrue(session.submit(command) is CommandSubmission.Rejected)
        assertEquals(source,session.state.value.document.pages.single().layers.single().elements.single())
        store.failWrites=false;session.retrySave();advanceUntilIdle()
        assertTrue(session.submit(command) is CommandSubmission.Accepted);advanceUntilIdle()
        assertEquals(shape,store.document!!.pages.single().layers.single().elements.single())
        scope.cancel()
    }

    @Test fun crossPageMoveAddsOneUndoEntryBeforeAndAfterSaving()=runTest {
        val blank=blankDocument()
        val stroke=addStrokeCommand().stroke
        val first=blank.pages.single().copy(layers=listOf(com.andyvale.notetaking.core.document.NoteLayer("layer",listOf(stroke))))
        val second=first.copy(id="second",layers=listOf(com.andyvale.notetaking.core.document.NoteLayer("second-layer",emptyList())))
        val initial=blank.copy(pages=listOf(first,second))
        val scope=testApplicationScope()
        val repository=repository(FakeDocumentStore(initial),scope)
        advanceUntilIdle()
        val session=(repository.openDocument(initial.id) as OpenDocumentOutcome.Opened).session
        val visible=setOf(first.id,second.id)
        val sources=mapOf(stroke.id to stroke)
        val prepared=com.andyvale.notetaking.core.document.PreparedElementTranslation.prepare(sources,5f,10f)
        assertTrue(session.submit(DocumentCommand.MoveElementsToPage("transfer",first,second,sources,5f,10f,prepared)) is CommandSubmission.Accepted)
        val moved=session.state.value.document
        assertEquals(0L,session.nextCaptureOrder(first.id))
        assertEquals(1L,session.nextCaptureOrder(second.id))
        assertTrue(session.submit(addStrokeCommand()) is CommandSubmission.Rejected)
        assertEquals(initial.revision+1,moved.revision)
        assertEquals(visible,session.state.value.nextUndo?.scope?.pageIds)
        repeat(2) {
            assertTrue(session.requestHistory(HistoryDirection.UNDO,visible) is HistorySubmission.Applied)
            assertEquals(initial.pages,session.state.value.document.pages)
            assertEquals(1L,session.nextCaptureOrder(first.id))
            assertEquals(0L,session.nextCaptureOrder(second.id))
            assertFalse(session.state.value.canUndo)
            assertTrue(session.requestHistory(HistoryDirection.REDO,visible) is HistorySubmission.Applied)
            assertEquals(moved.pages,session.state.value.document.pages)
            assertEquals(1L,session.nextCaptureOrder(second.id))
            assertTrue(session.submit(addStrokeCommand()) is CommandSubmission.Rejected)
            assertFalse(session.state.value.canRedo)
            advanceUntilIdle()
        }
        scope.cancel()
    }

    @Test fun distantTransferUndoAndRedoConfirmHiddenPagesWithoutRequiringSimultaneousVisibility()=runTest {
        val blank=blankDocument();val stroke=addStrokeCommand().stroke
        val first=blank.pages.single().copy(layers=listOf(com.andyvale.notetaking.core.document.NoteLayer("layer",listOf(stroke))))
        val second=first.copy(id="second",layers=listOf(com.andyvale.notetaking.core.document.NoteLayer("second-layer",emptyList())))
        val initial=blank.copy(pages=listOf(first,second))
        val store=FakeDocumentStore(initial);val scope=testApplicationScope()
        val repository=repository(store,scope);advanceUntilIdle()
        val session=(repository.openDocument(initial.id) as OpenDocumentOutcome.Opened).session
        val sources=mapOf(stroke.id to stroke)
        val prepared=com.andyvale.notetaking.core.document.PreparedElementTranslation.prepare(sources,5f,10f)
        assertTrue(session.submit(DocumentCommand.MoveElementsToPage("transfer",first,second,sources,5f,10f,prepared)) is CommandSubmission.Accepted)
        advanceUntilIdle()
        val moved=session.state.value.document
        val undo=session.requestHistory(HistoryDirection.UNDO,setOf(second.id)) as HistorySubmission.ConfirmationRequired
        assertEquals(moved,session.state.value.document)
        assertTrue(session.requestHistory(HistoryDirection.UNDO,setOf(second.id),undo.summary.token+1) is HistorySubmission.Rejected)
        assertTrue(session.requestHistory(HistoryDirection.UNDO,setOf(second.id),undo.summary.token) is HistorySubmission.Applied)
        advanceUntilIdle();assertEquals(initial.pages,session.state.value.document.pages)
        val redo=session.requestHistory(HistoryDirection.REDO,setOf(first.id)) as HistorySubmission.ConfirmationRequired
        assertTrue(session.requestHistory(HistoryDirection.REDO,setOf(first.id),redo.summary.token) is HistorySubmission.Applied)
        advanceUntilIdle();assertEquals(moved.pages,session.state.value.document.pages)
        assertTrue(session.requestHistory(HistoryDirection.UNDO,setOf(first.id,second.id)) is HistorySubmission.Applied)
        advanceUntilIdle();assertEquals(initial.pages,session.state.value.document.pages)
        scope.cancel()
    }

    @Test fun hiddenHistoryNeverConsumesAnEntryAndRedoAlsoRequiresVisibility() = runTest {
        val initial=blankDocument();val store=FakeDocumentStore(initial);val scope=testApplicationScope()
        val repository=repository(store,scope);advanceUntilIdle()
        val session=(repository.openDocument(initial.id) as OpenDocumentOutcome.Opened).session
        session.submit(addStrokeCommand());advanceUntilIdle()
        val before=session.state.value
        assertTrue(session.requestHistory(HistoryDirection.UNDO,emptySet()) is HistorySubmission.HiddenPage)
        assertEquals(before,session.state.value)
        assertTrue(session.requestHistory(HistoryDirection.UNDO,setOf("page")) is HistorySubmission.Applied)
        advanceUntilIdle();assertEquals(2L,session.state.value.durableRevision)
        assertTrue(session.requestHistory(HistoryDirection.REDO,emptySet()) is HistorySubmission.HiddenPage)
        assertTrue(session.requestHistory(HistoryDirection.REDO,setOf("page")) is HistorySubmission.Applied)
        advanceUntilIdle();assertEquals(3L,session.state.value.durableRevision)
        assertEquals(addStrokeCommand().stroke,store.document!!.pages.single().layers.single().elements.single())
        scope.cancel()
    }

    @Test fun broadActionsRequireCurrentTokenAndStaleConfirmationCannotApplyANewEdit() = runTest {
        val initial=blankDocument();val store=FakeDocumentStore(initial);val scope=testApplicationScope()
        val repository=repository(store,scope);advanceUntilIdle()
        val session=(repository.openDocument(initial.id) as OpenDocumentOutcome.Opened).session
        val page=initial.pages.single().copy(id="second",layers=listOf(com.andyvale.notetaking.core.document.NoteLayer("other",emptyList())))
        session.submit(DocumentCommand.AddPage("newpage","page",page));advanceUntilIdle()
        val warning=session.requestHistory(HistoryDirection.UNDO,setOf("second")) as HistorySubmission.ConfirmationRequired
        assertEquals(2,session.state.value.document.pages.size)
        session.submit(addStrokeCommand());advanceUntilIdle()
        assertTrue(session.requestHistory(HistoryDirection.UNDO,setOf("page"),warning.summary.token) is HistorySubmission.Rejected)
        assertEquals(2L,session.state.value.document.revision)
        assertTrue(session.requestHistory(HistoryDirection.UNDO,setOf("page")) is HistorySubmission.Applied)
        val current=session.requestHistory(HistoryDirection.UNDO,setOf("second")) as HistorySubmission.ConfirmationRequired
        assertTrue(session.requestHistory(HistoryDirection.UNDO,setOf("second"),current.summary.token) is HistorySubmission.Applied)
        advanceUntilIdle();assertEquals(1,store.document!!.pages.size)
        val redo=session.requestHistory(HistoryDirection.REDO,setOf("page")) as HistorySubmission.ConfirmationRequired
        val restored=session.requestHistory(HistoryDirection.REDO,setOf("page"),redo.summary.token) as HistorySubmission.Applied
        assertEquals("second",restored.focusPageId)
        advanceUntilIdle();assertEquals(2,store.document!!.pages.size)
        scope.cancel()
    }

    @Test fun rejectedRedoPreservesHistoryUntilSavingRecoversAndNewEditsClearIt() = runTest {
        val initial=blankDocument();val store=FakeDocumentStore(initial);val scope=testApplicationScope()
        val repository=repository(store,scope);advanceUntilIdle()
        val session=(repository.openDocument(initial.id) as OpenDocumentOutcome.Opened).session
        session.submit(addStrokeCommand());advanceUntilIdle()
        store.failWrites=true;session.undo();advanceUntilIdle()
        val before=session.state.value
        assertTrue(session.redo() is CommandSubmission.Rejected)
        assertEquals(before,session.state.value)
        store.failWrites=false;session.retrySave();advanceUntilIdle()
        assertTrue(session.redo() is CommandSubmission.Accepted);advanceUntilIdle()
        session.undo();advanceUntilIdle()
        session.submit(addStrokeCommand("fresh"));advanceUntilIdle()
        assertFalse(session.state.value.canRedo)
        assertTrue(session.redo() is CommandSubmission.Rejected)
        scope.cancel()
    }

    @Test
    fun selectedStrokeMoveAndDeleteAreSeparateDurableUndoEntriesAndStaleSourcesReject() = runTest {
        val source=addStrokeCommand().stroke
        val initial=blankDocument().let { it.copy(pages=listOf(it.pages.single().copy(layers=listOf(it.pages.single().layers.single().copy(elements=listOf(source)))))) }
        val store=FakeDocumentStore(initial)
        val scope=testApplicationScope()
        val repository=repository(store,scope)
        advanceUntilIdle()
        val session=(repository.openDocument(initial.id) as OpenDocumentOutcome.Opened).session
        val moved=source.copy(samples=source.samples.map { it.copy(xPoints=it.xPoints+100) })
        assertTrue(session.submit(DocumentCommand.EditStrokes("move","page",mapOf(source.id to source),mapOf(source.id to moved))) is CommandSubmission.Accepted)
        advanceUntilIdle()
        assertEquals(moved,store.document!!.pages.single().layers.single().elements.single())
        assertTrue(session.submit(DocumentCommand.EditStrokes("stale","page",mapOf(source.id to source),mapOf(source.id to null))) is CommandSubmission.Rejected)
        assertTrue(session.submit(DocumentCommand.EditStrokes("delete","page",mapOf(moved.id to moved),mapOf(moved.id to null))) is CommandSubmission.Accepted)
        advanceUntilIdle()
        assertTrue(store.document!!.pages.single().layers.single().elements.isEmpty())
        assertTrue(session.undo() is CommandSubmission.Accepted)
        advanceUntilIdle()
        assertEquals(moved,store.document!!.pages.single().layers.single().elements.single())
        assertTrue(session.undo() is CommandSubmission.Accepted)
        advanceUntilIdle()
        assertEquals(source,store.document!!.pages.single().layers.single().elements.single())
        assertFalse(session.state.value.canUndo)
        scope.cancel()
    }

    @Test
    fun allPaperSettingsAndFuturePresetAreOneDurableUndoableEdit() = runTest {
        val initial = blankDocument().copy(newPagePreset = PaperSettings(300f, 400f, PageBackground.Ruled()))
        val store = FakeDocumentStore(initial)
        val scope = testApplicationScope()
        val repository = repository(store, scope)
        advanceUntilIdle()
        val session = (repository.openDocument(initial.id) as OpenDocumentOutcome.Opened).session
        val settings = PaperSettings(500f, 600f, PageBackground.SquareGrid())
        val command = DocumentCommand.ChangePaperSettings("all-paper", initial.pages.single().id, settings, PaperSettingsTarget.ALL_PAGES)
        assertTrue(session.submit(command) is CommandSubmission.Accepted)
        advanceUntilIdle()
        assertEquals(settings, store.document?.newPagePreset)
        assertTrue(store.document!!.pages.all { it.paperSettings() == settings })
        assertEquals(1L, session.state.value.document.revision)
        assertTrue(session.undo() is CommandSubmission.Accepted)
        advanceUntilIdle()
        assertEquals(initial.pages, store.document?.pages)
        assertEquals(initial.newPagePreset, store.document?.newPagePreset)
        assertFalse(session.state.value.canUndo)
        assertTrue(session.state.value.canRedo)
        assertTrue(session.redo() is CommandSubmission.Accepted)
        advanceUntilIdle()
        assertEquals(settings, store.document?.newPagePreset)
        assertTrue(store.document!!.pages.all { it.paperSettings() == settings })
        scope.cancel()
    }

    @Test
    fun acceptedEdit_isSavingUntilDurableWriteCompletes() = runTest {
        val initial = blankDocument()
        val store = FakeDocumentStore(initial)
        val applicationScope = testApplicationScope()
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
        val applicationScope = testApplicationScope()
        val repository = repository(store, applicationScope)
        advanceUntilIdle()
        val session = (repository.openDocument(initial.id) as OpenDocumentOutcome.Opened).session

        session.submit(addStrokeCommand())
        advanceUntilIdle()

        assertEquals(SaveStatus.FAILED, session.state.value.saveStatus)
        assertTrue(session.submit(addStrokeCommand("second")) is CommandSubmission.Rejected)

        store.failWrites = false
        session.retrySave()
        advanceUntilIdle()

        assertEquals(SaveStatus.SAVED, session.state.value.saveStatus)
        assertEquals(1L, session.state.value.durableRevision)
        applicationScope.cancel()
    }

    @Test
    fun failedSaveAllowsReducingUndoAndErasingWithoutLosingThePreviousRevision() = runTest {
        val initial=blankDocument();val store=FakeDocumentStore(initial,failWrites=true)
        val scope=testApplicationScope();val repository=repository(store,scope)
        advanceUntilIdle()
        val session=(repository.openDocument(initial.id) as OpenDocumentOutcome.Opened).session
        session.submit(addStrokeCommand());advanceUntilIdle()
        assertEquals(SaveStatus.FAILED,session.state.value.saveStatus)
        assertTrue(session.undo() is CommandSubmission.Accepted)
        advanceUntilIdle()
        assertEquals(0L,session.state.value.durableRevision)
        assertTrue(session.state.value.document.pages.single().layers.single().elements.isEmpty())
        store.failWrites=false;session.retrySave();advanceUntilIdle()
        assertEquals(SaveStatus.SAVED,session.state.value.saveStatus)
        assertTrue(session.submit(addStrokeCommand("second")) is CommandSubmission.Accepted)
        advanceUntilIdle();store.failWrites=true
        session.submit(addStrokeCommand("third"));advanceUntilIdle()
        assertTrue(session.submit(DocumentCommand.EraseStrokes("recover","page","layer",setOf("third"))) is CommandSubmission.Accepted)
        advanceUntilIdle();store.failWrites=false;session.retrySave();advanceUntilIdle()
        assertEquals(SaveStatus.SAVED,session.state.value.saveStatus)
        scope.cancel()
    }

    @Test
    fun undo_restoresLastEditAsNewDurableRevision() = runTest {
        val initial = blankDocument()
        val store = FakeDocumentStore(initial)
        val applicationScope = testApplicationScope()
        val repository = repository(store, applicationScope)
        advanceUntilIdle()
        val session = (repository.openDocument(initial.id) as OpenDocumentOutcome.Opened).session

        session.submit(addStrokeCommand())
        advanceUntilIdle()
        assertTrue(session.state.value.canUndo)

        val undo = session.undo()
        advanceUntilIdle()

        assertTrue(undo is CommandSubmission.Accepted)
        assertTrue(session.state.value.document.pages.single().layers.single().elements.isEmpty())
        assertEquals(2L, session.state.value.document.revision)
        assertEquals(2L, session.state.value.durableRevision)
        assertFalse(session.state.value.canUndo)
        applicationScope.cancel()
    }

    @Test
    fun undo_restoresStrokesRemovedByEraser() = runTest {
        val initial = blankDocument()
        val store = FakeDocumentStore(initial)
        val applicationScope = testApplicationScope()
        val repository = repository(store, applicationScope)
        advanceUntilIdle()
        val session = (repository.openDocument(initial.id) as OpenDocumentOutcome.Opened).session
        session.submit(addStrokeCommand())
        advanceUntilIdle()
        session.submit(
            DocumentCommand.EraseStrokes(
                commandId = "erase",
                pageId = "page",
                layerId = "layer",
                strokeIds = setOf("stroke"),
            ),
        )
        advanceUntilIdle()
        assertTrue(session.state.value.document.pages.single().layers.single().elements.isEmpty())

        session.undo()
        advanceUntilIdle()

        assertEquals(
            listOf("stroke"),
            session.state.value.document.pages.single().layers.single().elements.map { it.id },
        )
        assertEquals(3L, session.state.value.durableRevision)
        applicationScope.cancel()
    }

    @Test
    fun createDuringInitialRefresh_isNotLostWhenStaleScanCompletes() = runTest {
        val scanStarted = CompletableDeferred<Unit>()
        val releaseScan = CompletableDeferred<Unit>()
        val store = FakeDocumentStore(
            initialDocument = null,
            scanStarted = scanStarted,
            releaseScan = releaseScan,
        )
        val applicationScope = testApplicationScope()
        val repository = repository(store, applicationScope)
        runCurrent()
        scanStarted.await()

        val creation = async { repository.createBlankDocument("Untitled note") }
        runCurrent()
        releaseScan.complete(Unit)
        advanceUntilIdle()

        assertTrue(creation.await() is CreateDocumentOutcome.Created)
        assertEquals(
            listOf("generated-0"),
            repository.libraryState.value.documents.map { it.summary.id },
        )
        applicationScope.cancel()
    }

    @Test
    fun renameDocument_usesOrderedSaveAndPublishesDurableTitle() = runTest {
        val store = FakeDocumentStore(blankDocument())
        val applicationScope = testApplicationScope()
        val repository = repository(store, applicationScope)
        advanceUntilIdle()

        val outcome = repository.renameDocument("document", "  Physics  ")
        assertEquals(LibraryMutationOutcome.Completed, outcome)
        advanceUntilIdle()

        assertEquals("Physics", store.document?.title)
        assertEquals("Physics", repository.libraryState.value.documents.single().summary.title)
        assertEquals(1L, repository.libraryState.value.documents.single().summary.durableRevision)
        applicationScope.cancel()
    }

    @Test
    fun nestedFoldersAndMove_persistAcrossRepositoryRecreation() = runTest {
        val store = FakeDocumentStore(null)
        val indexStore = FakeLibraryIndexStore()
        val firstScope = testApplicationScope()
        val first = repository(store, firstScope, indexStore)
        advanceUntilIdle()

        assertEquals(LibraryMutationOutcome.Completed, first.createFolder("Courses", null))
        val coursesId = first.libraryState.value.folders.single().id
        assertEquals(LibraryMutationOutcome.Completed, first.createFolder("Physics", coursesId))
        val physicsId = first.libraryState.value.folders.first { it.name == "Physics" }.id
        val created = first.createBlankDocument("Lecture 1", coursesId) as CreateDocumentOutcome.Created
        assertEquals(LibraryMutationOutcome.Completed, first.moveDocument(created.documentId, physicsId))
        firstScope.cancel()

        val secondScope = testApplicationScope()
        val recreated = repository(store, secondScope, indexStore)
        advanceUntilIdle()

        assertEquals(coursesId, recreated.libraryState.value.folders.first { it.name == "Physics" }.parentId)
        assertEquals(
            physicsId,
            recreated.libraryState.value.documents.single().folderId,
        )
        secondScope.cancel()
    }

    @Test
    fun nonEmptyFolder_requiresConfirmationThenDeletesDescendants() = runTest {
        val store = FakeDocumentStore(null)
        val applicationScope = testApplicationScope()
        val repository = repository(store, applicationScope)
        advanceUntilIdle()
        repository.createFolder("Courses", null)
        val coursesId = repository.libraryState.value.folders.single().id
        repository.createFolder("Physics", coursesId)
        val physicsId = repository.libraryState.value.folders.first { it.name == "Physics" }.id
        val documentId = (repository.createBlankDocument(
            "Lecture 1",
            physicsId,
        ) as CreateDocumentOutcome.Created).documentId

        val request = repository.deleteFolder(coursesId, confirmNonEmpty = false)

        assertTrue(request is DeleteFolderOutcome.ConfirmationRequired)
        request as DeleteFolderOutcome.ConfirmationRequired
        assertEquals(1, request.summary.noteCount)
        assertEquals(1, request.summary.subfolderCount)
        assertTrue(documentId in store.documentIds)

        val deletion = repository.deleteFolder(coursesId, confirmNonEmpty = true)

        assertTrue(deletion is DeleteFolderOutcome.Deleted)
        assertTrue(repository.libraryState.value.folders.isEmpty())
        assertTrue(repository.libraryState.value.documents.isEmpty())
        assertFalse(documentId in store.documentIds)
        applicationScope.cancel()
    }

    @Test
    fun deleteDocument_removesPlacementAndPrivateData() = runTest {
        val store = FakeDocumentStore(blankDocument())
        val indexStore = FakeLibraryIndexStore(
            LibraryIndex(placements = listOf(DocumentPlacement("document", null))),
        )
        val applicationScope = testApplicationScope()
        val repository = repository(store, applicationScope, indexStore)
        advanceUntilIdle()

        val outcome = repository.deleteDocument("document")

        assertTrue(outcome is DeleteDocumentOutcome.Deleted)
        assertTrue(repository.libraryState.value.documents.isEmpty())
        assertFalse("document" in store.documentIds)
        assertTrue(indexStore.index.placements.isEmpty())
        assertTrue(indexStore.index.deletedDocumentIds.isEmpty())
        applicationScope.cancel()
    }

    @Test
    fun failedMetadataWrite_preventsDocumentDeletion() = runTest {
        val store = FakeDocumentStore(blankDocument())
        val indexStore = FakeLibraryIndexStore(
            LibraryIndex(placements = listOf(DocumentPlacement("document", null))),
        )
        val applicationScope = testApplicationScope()
        val repository = repository(store, applicationScope, indexStore)
        advanceUntilIdle()
        indexStore.failWrites = true

        val outcome = repository.deleteDocument("document")

        assertTrue(outcome is DeleteDocumentOutcome.Failed)
        assertEquals("document", repository.libraryState.value.documents.single().summary.id)
        assertTrue("document" in store.documentIds)
        assertTrue(store.deletedDocumentIds.isEmpty())
        applicationScope.cancel()
    }

    @Test
    fun failedMetadataWrite_preventsFolderDeletion() = runTest {
        val store = FakeDocumentStore(null)
        val indexStore = FakeLibraryIndexStore()
        val applicationScope = testApplicationScope()
        val repository = repository(store, applicationScope, indexStore)
        advanceUntilIdle()
        repository.createFolder("Keep", null)
        val folderId = repository.libraryState.value.folders.single().id
        indexStore.failWrites = true

        val outcome = repository.deleteFolder(folderId, confirmNonEmpty = true)

        assertTrue(outcome is DeleteFolderOutcome.Failed)
        assertEquals(folderId, repository.libraryState.value.folders.single().id)
        assertNull(store.deletedDocumentIds.singleOrNull())
        applicationScope.cancel()
    }

    @Test
    fun folderRenameAndMove_persistSubtreeWithoutRewritingNotes_andRejectCycles() = runTest {
        val store = FakeDocumentStore(blankDocument())
        val scope = testApplicationScope()
        val indexStore = FakeLibraryIndexStore(LibraryIndex(folders = listOf(
            LibraryFolder("a", "A", null, 0), LibraryFolder("b", "B", "a", 0),
            LibraryFolder("c", "C", "b", 0), LibraryFolder("target", "Target", null, 0)),
            placements = listOf(DocumentPlacement("document", "c"))))
        val repo = repository(store, scope, indexStore)
        advanceUntilIdle()
        assertTrue(repo.moveFolder("b", "c") is LibraryMutationOutcome.Failed)
        assertTrue(repo.moveFolder("b", "b") is LibraryMutationOutcome.Failed)
        assertTrue(repo.moveFolder("b", "missing") is LibraryMutationOutcome.Failed)
        assertTrue(repo.renameFolder("b", "  Renamed  ") is LibraryMutationOutcome.Completed)
        assertTrue(repo.moveFolder("b", "target") is LibraryMutationOutcome.Completed)
        assertEquals("Renamed", indexStore.index.folders.first { it.id == "b" }.name)
        assertEquals("target", indexStore.index.folders.first { it.id == "b" }.parentId)
        assertEquals("b", indexStore.index.folders.first { it.id == "c" }.parentId)
        assertEquals("c", indexStore.index.placements.single().folderId)
        assertEquals(blankDocument(), store.document)
        val reopened = repository(store, scope, indexStore)
        advanceUntilIdle()
        assertEquals("target", reopened.libraryState.value.folders.first { it.id == "b" }.parentId)
        assertTrue(reopened.moveFolder("b", null) is LibraryMutationOutcome.Completed)
        assertNull(indexStore.index.folders.first { it.id == "b" }.parentId)
        scope.cancel()
    }

    @Test
    fun folderMutationWriteFailure_keepsOriginalHierarchy() = runTest {
        val scope = testApplicationScope()
        val indexStore = FakeLibraryIndexStore(LibraryIndex(folders = listOf(
            LibraryFolder("a", "A", null, 0), LibraryFolder("b", "B", "a", 0))))
        val repo = repository(FakeDocumentStore(blankDocument()), scope, indexStore)
        advanceUntilIdle()
        val before = repo.libraryState.value.folders
        indexStore.failWrites = true
        assertTrue(repo.moveFolder("b", null) is LibraryMutationOutcome.Failed)
        assertTrue(repo.renameFolder("b", "New name") is LibraryMutationOutcome.Failed)
        assertEquals(before, repo.libraryState.value.folders)
        assertEquals(before, indexStore.index.folders)
        scope.cancel()
    }

    @Test
    fun batchMovePublishesMixedSelectionInOneRevisionAndPreservesSubtreesAcrossReopen() = runTest {
        val store = FakeDocumentStore(blankDocument())
        store.write(blankDocument().copy(id = "nested"))
        store.write(blankDocument().copy(id = "keep"))
        val scope = testApplicationScope()
        val indexStore = bulkIndex()
        val repo = repository(store, scope, indexStore)
        advanceUntilIdle()
        val before = indexStore.index
        val documentWrites = store.writeCount
        val indexWrites = indexStore.writeCount
        val nestedSession = (repo.openDocument("nested") as OpenDocumentOutcome.Opened).session
        val nestedContents = nestedSession.state.value.document
        val selection = LibrarySelection(null, setOf("a", "empty"), setOf("document"))

        assertEquals(LibraryMutationOutcome.Completed, repo.moveLibraryItems(selection, "keeper"))

        assertEquals(indexWrites + 1, indexStore.writeCount)
        assertEquals(before.revision + 1, indexStore.index.revision)
        assertEquals("keeper", indexStore.index.folders.first { it.id == "a" }.parentId)
        assertEquals("keeper", indexStore.index.folders.first { it.id == "empty" }.parentId)
        assertEquals("a", indexStore.index.folders.first { it.id == "b" }.parentId)
        assertEquals("keeper", indexStore.index.placements.first { it.documentId == "document" }.folderId)
        assertEquals("b", indexStore.index.placements.first { it.documentId == "nested" }.folderId)
        assertEquals(before.deletedDocumentIds, indexStore.index.deletedDocumentIds)
        assertEquals(documentWrites, store.writeCount)
        assertTrue(store.deletedDocumentIds.isEmpty())
        assertEquals(nestedContents, nestedSession.state.value.document)
        val reopened = repository(store, scope, indexStore)
        advanceUntilIdle()
        assertEquals(repo.libraryState.value, reopened.libraryState.value)

        assertEquals(LibraryMutationOutcome.Completed,
            reopened.moveLibraryItems(selection.copy(parentFolderId = "keeper"), null))
        assertEquals(before.folders, indexStore.index.folders)
        assertEquals(before.placements, indexStore.index.placements)
        assertEquals(documentWrites, store.writeCount)
        scope.cancel()
    }

    @Test
    fun batchMoveRejectsInvalidMembershipAndAnyUnsafeDestinationWithoutPartialChanges() = runTest {
        val store = FakeDocumentStore(blankDocument())
        store.write(blankDocument().copy(id = "nested"))
        store.write(blankDocument().copy(id = "keep"))
        val scope = testApplicationScope()
        val indexStore = bulkIndex()
        val repo = repository(store, scope, indexStore)
        advanceUntilIdle()
        val before = indexStore.index
        val visible = repo.libraryState.value
        val writes = indexStore.writeCount
        val selection = LibrarySelection(null, setOf("a", "empty"), setOf("document"))
        val invalid = listOf(
            selection to "missing",
            selection to "a",
            selection to "b",
            selection to "empty",
            selection.copy(parentFolderId = "missing") to "keeper",
            selection.copy(documentIds = setOf("document", "missing")) to "keeper",
            selection.copy(folderIds = setOf("a", "b")) to "keeper",
            LibrarySelection("a", setOf("b"), setOf("document")) to "keeper",
            LibrarySelection(null) to "keeper",
            LibrarySelection(null, documentIds = setOf("missing")) to null,
        )
        for ((selected, target) in invalid) {
            assertTrue(repo.moveLibraryItems(selected, target) is LibraryMutationOutcome.Failed)
            assertEquals(before, indexStore.index)
            assertEquals(visible, repo.libraryState.value)
        }
        assertEquals(writes, indexStore.writeCount)
        assertTrue(store.deletedDocumentIds.isEmpty())
        scope.cancel()
    }

    @Test
    fun batchMoveWriteFailureAndStaleSelectionLeaveEveryRemainingItemInPlace() = runTest {
        val store = FakeDocumentStore(blankDocument())
        store.write(blankDocument().copy(id = "nested"))
        store.write(blankDocument().copy(id = "keep"))
        val scope = testApplicationScope()
        val indexStore = bulkIndex()
        val repo = repository(store, scope, indexStore)
        advanceUntilIdle()
        val selection = LibrarySelection(null, setOf("a", "empty"), setOf("document"))
        val before = indexStore.index
        val visible = repo.libraryState.value
        indexStore.failWrites = true
        assertTrue(repo.moveLibraryItems(selection, "keeper") is LibraryMutationOutcome.Failed)
        assertEquals(before, indexStore.index)
        assertEquals(visible, repo.libraryState.value)
        indexStore.failWrites = false
        assertEquals(LibraryMutationOutcome.Completed, repo.moveDocument("document", "keeper"))
        val changed = indexStore.index
        assertTrue(repo.moveLibraryItems(selection, "keeper") is LibraryMutationOutcome.Failed)
        assertEquals(changed, indexStore.index)
        assertEquals(LibraryMutationOutcome.Completed, repo.moveFolder("a", "keeper"))
        val folderChanged = indexStore.index
        assertTrue(repo.moveLibraryItems(selection.copy(documentIds = emptySet()), "keeper") is LibraryMutationOutcome.Failed)
        assertEquals(folderChanged, indexStore.index)
        assertNull(indexStore.index.folders.first { it.id == "empty" }.parentId)
        scope.cancel()
    }

    @Test
    fun batchMoveToSourceDirectoryValidatesThenCompletesWithoutWriting() = runTest {
        val scope = testApplicationScope()
        val indexStore = bulkIndex()
        val repo = repository(FakeDocumentStore(blankDocument()), scope, indexStore)
        advanceUntilIdle()
        val before = indexStore.index
        val writes = indexStore.writeCount
        assertEquals(LibraryMutationOutcome.Completed,
            repo.moveLibraryItems(LibrarySelection(null, setOf("a", "empty"), setOf("document")), null))
        assertTrue(repo.moveLibraryItems(LibrarySelection(null, setOf("missing")), null) is LibraryMutationOutcome.Failed)
        assertEquals(before, indexStore.index)
        assertEquals(writes, indexStore.writeCount)
        scope.cancel()
    }

    @Test
    fun bulkDeletionConfirmsExactClosureAndRemovesMixedItemsAtomicallyAcrossReopen() = runTest {
        val store = FakeDocumentStore(blankDocument())
        store.write(blankDocument().copy(id = "nested"))
        store.write(blankDocument().copy(id = "keep"))
        val indexStore = bulkIndex()
        val scope = testApplicationScope()
        val repo = repository(store, scope, indexStore)
        advanceUntilIdle()
        val selection = LibrarySelection(null, setOf("a", "empty"), setOf("document"))
        val before = indexStore.index
        val pending = (repo.deleteItems(selection) as DeleteLibraryItemsOutcome.ConfirmationRequired).summary
        assertEquals(setOf("a", "b", "empty"), pending.allFolderIds)
        assertEquals(setOf("document", "nested"), pending.allDocumentIds)
        assertEquals(before, indexStore.index)
        assertTrue(store.deletedDocumentIds.isEmpty())
        val session = (repo.openDocument("nested") as OpenDocumentOutcome.Opened).session
        assertTrue(repo.deleteItems(selection, pending) is DeleteLibraryItemsOutcome.Deleted)
        assertEquals(setOf("keep"), store.documentIds)
        assertEquals(listOf("keeper"), repo.libraryState.value.folders.map { it.id })
        assertEquals(listOf("keep"), repo.libraryState.value.documents.map { it.summary.id })
        assertTrue(session.submit(addStrokeCommand()) is CommandSubmission.Rejected)
        val reopened = repository(store, scope, indexStore)
        advanceUntilIdle()
        assertEquals(listOf("keep"), reopened.libraryState.value.documents.map { it.summary.id })
        assertEquals(listOf("keeper"), reopened.libraryState.value.folders.map { it.id })
        scope.cancel()
    }

    @Test
    fun bulkDeletionWriteFailureChangesNothingAndCleanupFailureStaysHiddenUntilRetry() = runTest {
        val store = FakeDocumentStore(blankDocument())
        store.write(blankDocument().copy(id = "nested"))
        store.write(blankDocument().copy(id = "keep"))
        val indexStore = bulkIndex()
        val scope = testApplicationScope()
        val repo = repository(store, scope, indexStore)
        advanceUntilIdle()
        val selection = LibrarySelection(null, setOf("a"), setOf("document"))
        val pending = (repo.deleteItems(selection) as DeleteLibraryItemsOutcome.ConfirmationRequired).summary
        val before = repo.libraryState.value
        indexStore.failWrites = true
        assertTrue(repo.deleteItems(selection, pending) is DeleteLibraryItemsOutcome.Failed)
        assertEquals(before, repo.libraryState.value)
        assertTrue(store.deletedDocumentIds.isEmpty())
        indexStore.failWrites = false
        store.failDeletes = setOf("nested")
        val deleted = repo.deleteItems(selection, pending) as DeleteLibraryItemsOutcome.Deleted
        assertTrue(deleted.cleanupWarning != null)
        assertTrue("nested" in indexStore.index.deletedDocumentIds)
        assertTrue("nested" in store.documentIds)
        repo.refresh()
        assertEquals(listOf("keep"), repo.libraryState.value.documents.map { it.summary.id })
        store.failDeletes = emptySet()
        repo.refresh()
        assertTrue(indexStore.index.deletedDocumentIds.isEmpty())
        assertEquals(setOf("keep"), store.documentIds)
        scope.cancel()
    }

    @Test
    fun changedContentsRequireFreshConfirmationAndInvalidMembershipNeverDeletes() = runTest {
        val store = FakeDocumentStore(blankDocument())
        val scope = testApplicationScope()
        val indexStore = FakeLibraryIndexStore(LibraryIndex(folders = listOf(
            LibraryFolder("a", "A", null, 0), LibraryFolder("b", "B", "a", 0)),
            placements = listOf(DocumentPlacement("document", null))))
        val repo = repository(store, scope, indexStore)
        advanceUntilIdle()
        val selection = LibrarySelection(null, setOf("a"))
        val old = (repo.deleteItems(selection) as DeleteLibraryItemsOutcome.ConfirmationRequired).summary
        val added = repo.createBlankDocument("Later", "b") as CreateDocumentOutcome.Created
        val fresh = (repo.deleteItems(selection, old) as DeleteLibraryItemsOutcome.ConfirmationRequired).summary
        assertEquals(setOf(added.documentId), fresh.allDocumentIds)
        assertTrue(store.deletedDocumentIds.isEmpty())
        assertTrue(repo.deleteItems(LibrarySelection(null)) is DeleteLibraryItemsOutcome.Failed)
        assertTrue(repo.deleteItems(LibrarySelection(null, setOf("b"))) is DeleteLibraryItemsOutcome.Failed)
        assertTrue(repo.deleteItems(LibrarySelection("a", documentIds = setOf("document"))) is DeleteLibraryItemsOutcome.Failed)
        repo.moveFolder("b", null)
        assertTrue(repo.deleteItems(selection, fresh) is DeleteLibraryItemsOutcome.ConfirmationRequired)
        repo.moveFolder("a", "b")
        assertTrue(repo.deleteItems(selection, old) is DeleteLibraryItemsOutcome.Failed)
        assertTrue(store.deletedDocumentIds.isEmpty())
        scope.cancel()
    }

    @Test
    fun queuedDurableCallbackCannotRepublishNoteAfterBulkDeletionClearsTombstone() = runTest {
        val store = FakeDocumentStore(blankDocument())
        val scope = testApplicationScope()
        val indexStore = FakeLibraryIndexStore(LibraryIndex(placements = listOf(DocumentPlacement("document", null))))
        val repo = repository(store, scope, indexStore)
        advanceUntilIdle()
        val session = (repo.openDocument("document") as OpenDocumentOutcome.Opened).session
        val selection = LibrarySelection(null, documentIds = setOf("document"))
        val pending = (repo.deleteItems(selection) as DeleteLibraryItemsOutcome.ConfirmationRequired).summary
        session.submit(addStrokeCommand())
        val deletion = async { repo.deleteItems(selection, pending) }
        advanceUntilIdle()
        assertTrue(deletion.await() is DeleteLibraryItemsOutcome.Deleted)
        assertTrue(indexStore.index.deletedDocumentIds.isEmpty())
        assertTrue(repo.libraryState.value.documents.isEmpty())
        assertTrue(store.documentIds.isEmpty())
        scope.cancel()
    }

    private fun bulkIndex() = FakeLibraryIndexStore(LibraryIndex(folders = listOf(
        LibraryFolder("a", "A", null, 0), LibraryFolder("b", "B", "a", 0),
        LibraryFolder("empty", "Empty", null, 0), LibraryFolder("keeper", "Keeper", null, 0)),
        placements = listOf(DocumentPlacement("document", null), DocumentPlacement("nested", "b"), DocumentPlacement("keep", "keeper"))))

    private fun TestScope.testApplicationScope(): CoroutineScope =
        CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))

    private fun repository(
        store: DocumentStore,
        scope: CoroutineScope,
        indexStore: LibraryIndexStore = FakeLibraryIndexStore(),
    ) = DefaultDocumentRepository(
        store = store,
        indexStore = indexStore,
        applicationScope = scope,
        currentTime = CurrentTime { 10 },
        identityGenerator = SequenceIdentityGenerator(),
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

private class SequenceIdentityGenerator : IdentityGenerator {
    private var next = 0
    override fun nextIdentity(): String = "generated-${next++}"
}

private class FakeLibraryIndexStore(
    var index: LibraryIndex = LibraryIndex(),
    var failWrites: Boolean = false,
) : LibraryIndexStore {
    var writeCount = 0
        private set
    override suspend fun load(): LibraryIndex = index

    override suspend fun write(index: LibraryIndex) {
        if (failWrites) error("metadata unavailable")
        writeCount++
        this.index = index
    }
}

private class FakeDocumentStore(
    initialDocument: NoteDocument?,
    var failWrites: Boolean = false,
    private val scanStarted: CompletableDeferred<Unit>? = null,
    private val releaseScan: CompletableDeferred<Unit>? = null,
) : DocumentStore {
    private val documents = mutableMapOf<String, NoteDocument>()
    val deletedDocumentIds = mutableListOf<String>()
    var writeCount = 0
        private set
    var failDeletes: Set<String> = emptySet()

    init {
        if (initialDocument != null) documents[initialDocument.id] = initialDocument
    }

    val document: NoteDocument?
        get() = documents.values.singleOrNull()

    val documentIds: Set<String>
        get() = documents.keys

    override suspend fun scan(): StoreScan {
        val snapshot = documents.values.toList()
        scanStarted?.complete(Unit)
        releaseScan?.await()
        return StoreScan(snapshot, emptyList())
    }

    override suspend fun load(documentId: String): NoteDocument? = documents[documentId]

    override suspend fun write(document: NoteDocument) {
        if (failWrites) error("disk full")
        writeCount++
        documents[document.id] = document
    }

    override suspend fun delete(documentId: String) {
        deletedDocumentIds += documentId
        if (documentId in failDeletes) error("private storage unavailable")
        documents.remove(documentId)
    }
}
