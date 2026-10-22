package com.andyvale.notetaking.feature.editor

import com.andyvale.notetaking.core.contracts.CommandSubmission
import com.andyvale.notetaking.core.contracts.CreateDocumentOutcome
import com.andyvale.notetaking.core.contracts.DeleteDocumentOutcome
import com.andyvale.notetaking.core.contracts.DeleteFolderOutcome
import com.andyvale.notetaking.core.contracts.DocumentRepository
import com.andyvale.notetaking.core.contracts.DocumentSession
import com.andyvale.notetaking.core.contracts.DocumentSessionState
import com.andyvale.notetaking.core.contracts.IdentityGenerator
import com.andyvale.notetaking.core.contracts.LibraryMutationOutcome
import com.andyvale.notetaking.core.contracts.LibraryState
import com.andyvale.notetaking.core.contracts.OpenDocumentOutcome
import com.andyvale.notetaking.core.contracts.SaveStatus
import com.andyvale.notetaking.core.document.CommandResult
import com.andyvale.notetaking.core.document.DocumentCommand
import com.andyvale.notetaking.core.document.DocumentElement
import com.andyvale.notetaking.core.document.DocumentFactory
import com.andyvale.notetaking.core.document.InkBrush
import com.andyvale.notetaking.core.document.InkBrushFamily
import com.andyvale.notetaking.core.document.NoteDocument
import com.andyvale.notetaking.core.document.PageBackground
import com.andyvale.notetaking.core.document.StrokeSample
import com.andyvale.notetaking.core.document.applyCommand
import com.andyvale.notetaking.engine.ink.EraserSize
import com.andyvale.notetaking.engine.ink.InkTool
import com.andyvale.notetaking.engine.ink.PenSize
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class EditorViewModelTest {
    private val dispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun pageActions_inheritPaperDeleteBlankAndUndo() = runTest(dispatcher.scheduler) {
        val document = blankDocument().copy(
            pages = listOf(
                blankDocument().pages.single().copy(background = PageBackground.Ruled()),
            ),
        )
        val session = FakeDocumentSession(document)
        val viewModel = EditorViewModel("document", FakeRepository(session), SequenceIds())
        runCurrent()

        viewModel.addPage()
        runCurrent()

        assertEquals(2, viewModel.uiState.value.document?.pages?.size)
        assertTrue(viewModel.currentPageForTest().background is PageBackground.Ruled)
        assertTrue(viewModel.uiState.value.canUndo)

        viewModel.undo()
        runCurrent()
        assertEquals(1, viewModel.uiState.value.document?.pages?.size)

        viewModel.addPage()
        runCurrent()
        viewModel.changePageBackground(PageBackground.SquareGrid())
        runCurrent()
        assertTrue(viewModel.currentPageForTest().background is PageBackground.SquareGrid)

        viewModel.requestPageDeletion()
        runCurrent()
        assertNull(viewModel.uiState.value.pendingPageDeletion)
        assertEquals(1, viewModel.uiState.value.document?.pages?.size)

        viewModel.undo()
        runCurrent()
        assertEquals(2, viewModel.uiState.value.document?.pages?.size)
        assertTrue(viewModel.currentPageForTest().background is PageBackground.SquareGrid)
    }

    @Test
    fun inkedPage_requiresConfirmationAndLastPageCannotBeDeleted() =
        runTest(dispatcher.scheduler) {
            val initial = blankDocument()
            val inked = (initial.applyCommand(
                DocumentCommand.AddStroke(
                    commandId = "ink",
                    pageId = "page",
                    layerId = "layer",
                    stroke = stroke(),
                ),
                updatedAtEpochMillis = 2,
            ) as CommandResult.Applied).document
            val secondPage = initial.pages.single().copy(
                id = "page-2",
                layers = listOf(initial.pages.single().layers.single().copy(id = "layer-2")),
            )
            val document = inked.copy(pages = inked.pages + secondPage)
            val viewModel = EditorViewModel(
                "document",
                FakeRepository(FakeDocumentSession(document)),
                SequenceIds(),
            )
            runCurrent()

            viewModel.requestPageDeletion()
            assertNotNull(viewModel.uiState.value.pendingPageDeletion)
            assertEquals(2, viewModel.uiState.value.document?.pages?.size)

            viewModel.confirmPageDeletion()
            runCurrent()
            assertEquals(1, viewModel.uiState.value.document?.pages?.size)

            viewModel.requestPageDeletion()
            assertEquals("A note must keep at least one page.", viewModel.uiState.value.message)
        }

    @Test
    fun selectingSize_activatesItsToolAndRetainsIndependentSelections() =
        runTest(dispatcher.scheduler) {
            val viewModel = EditorViewModel(
                "document",
                FakeRepository(FakeDocumentSession(blankDocument())),
                SequenceIds(),
            )
            runCurrent()

            viewModel.selectPenSize(PenSize.LARGE)
            assertEquals(InkTool.PEN, viewModel.uiState.value.selectedTool)
            assertEquals(PenSize.LARGE, viewModel.uiState.value.penSize)

            viewModel.selectEraserSize(EraserSize.SMALL)
            assertEquals(InkTool.STROKE_ERASER, viewModel.uiState.value.selectedTool)
            assertEquals(EraserSize.SMALL, viewModel.uiState.value.eraserSize)
            assertEquals(PenSize.LARGE, viewModel.uiState.value.penSize)
        }

    private fun EditorViewModel.currentPageForTest() = uiState.value.document!!.pages
        .first { it.id == uiState.value.currentPageId }

    private fun blankDocument() = DocumentFactory.blankA4(
        documentId = "document",
        pageId = "page",
        layerId = "layer",
        createdAtEpochMillis = 1,
    )

    private fun stroke() = DocumentElement.InkStroke(
        id = "stroke",
        brush = InkBrush(InkBrushFamily.PRESSURE_PEN, 0xFF000000, 2.4f, 0.1f),
        samples = listOf(StrokeSample(10f, 10f, 0, pressure = 0.5f)),
        captureOrder = 0,
    )
}

private class FakeDocumentSession(initial: NoteDocument) : DocumentSession {
    override val state = MutableStateFlow(
        DocumentSessionState(initial, initial.revision, SaveStatus.SAVED),
    )
    private val history = ArrayDeque<NoteDocument>()

    override fun submit(command: DocumentCommand): CommandSubmission {
        val current = state.value
        return when (val result = current.document.applyCommand(command, 10)) {
            is CommandResult.Rejected -> CommandSubmission.Rejected(result.reason)
            is CommandResult.Applied -> {
                history.addLast(current.document)
                state.value = current.copy(
                    document = result.document,
                    durableRevision = result.document.revision,
                    canUndo = true,
                )
                CommandSubmission.Accepted(result.document.revision)
            }
        }
    }

    override fun undo(): CommandSubmission {
        val previous = history.removeLastOrNull()
            ?: return CommandSubmission.Rejected("There is nothing to undo.")
        val restored = previous.copy(revision = state.value.document.revision + 1)
        state.value = state.value.copy(
            document = restored,
            durableRevision = restored.revision,
            canUndo = history.isNotEmpty(),
        )
        return CommandSubmission.Accepted(restored.revision)
    }

    override fun retrySave() = Unit
}

private class FakeRepository(private val session: DocumentSession) : DocumentRepository {
    override val libraryState = MutableStateFlow(LibraryState(isLoading = false))
    override suspend fun refresh() = Unit
    override suspend fun createBlankDocument(title: String, parentFolderId: String?) =
        CreateDocumentOutcome.Failed("not needed")
    override suspend fun openDocument(documentId: String) = OpenDocumentOutcome.Opened(session)
    override suspend fun createFolder(name: String, parentFolderId: String?) =
        LibraryMutationOutcome.Failed("not needed")
    override suspend fun renameDocument(documentId: String, title: String) =
        LibraryMutationOutcome.Failed("not needed")
    override suspend fun moveDocument(documentId: String, targetFolderId: String?) =
        LibraryMutationOutcome.Failed("not needed")
    override suspend fun deleteDocument(documentId: String) =
        DeleteDocumentOutcome.Failed("not needed")
    override suspend fun deleteFolder(folderId: String, confirmNonEmpty: Boolean) =
        DeleteFolderOutcome.Failed("not needed")
}

private class SequenceIds : IdentityGenerator {
    private var next = 0
    override fun nextIdentity(): String = "generated-${next++}"
}
