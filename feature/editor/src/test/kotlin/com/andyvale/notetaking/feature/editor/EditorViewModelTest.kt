package com.andyvale.notetaking.feature.editor

import com.andyvale.notetaking.core.contracts.ImageImport
import com.andyvale.notetaking.core.contracts.ImageImportResult
import com.andyvale.notetaking.core.document.GraphicAsset
import com.andyvale.notetaking.core.contracts.DrawingColorTarget
import com.andyvale.notetaking.core.contracts.WritingOptions
import com.andyvale.notetaking.core.document.DocumentHistory
import com.andyvale.notetaking.core.document.HistoryDirection
import com.andyvale.notetaking.core.contracts.HistorySubmission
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
import com.andyvale.notetaking.core.document.PaperSettings
import com.andyvale.notetaking.core.document.PaperSettingsTarget
import com.andyvale.notetaking.core.document.paperSettings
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
import org.junit.Assert.assertFalse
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

    @Test fun highlighterUndoAndRedoKeepTheOriginalPressureAndAlpha()=runTest(dispatcher.scheduler) {
        val session=FakeDocumentSession(blankDocument())
        val vm=EditorViewModel("document",FakeRepository(session),SequenceIds(),FakeColorPreferences())
        runCurrent()
        val source=stroke()
        val mark=com.andyvale.notetaking.engine.ink.CapturedStroke(source.brush,source.samples,"page",
            tip=com.andyvale.notetaking.core.document.StrokeTip.HIGHLIGHTER)
        assertTrue(vm.addStroke(mark))
        runCurrent()
        fun marks()=session.state.value.document.pages.single().layers.single().elements
        val saved=marks().single() as DocumentElement.NativeStroke
        assertTrue(saved.highlighter)
        assertEquals(127L,saved.colorArgb ushr 24)
        assertEquals(source.samples,saved.sourceInk?.samples)
        vm.setVisiblePages(setOf("page"))
        vm.undo()
        runCurrent()
        assertTrue(marks().isEmpty())
        vm.redo()
        runCurrent()
        assertEquals(saved,marks().single())
    }

    @Test fun patternedCaptureKeepsItsFrozenStyleAndSourceThroughUndoRedo()=runTest(dispatcher.scheduler) {
        val session=FakeDocumentSession(blankDocument())
        val preferences=FakeColorPreferences()
        val vm=EditorViewModel("document",FakeRepository(session),SequenceIds(),preferences)
        runCurrent()
        val source=stroke()
        val pattern=com.andyvale.notetaking.core.document.StrokePattern(com.andyvale.notetaking.core.document.LineStyle.DASHED)
        vm.selectLineStyle(com.andyvale.notetaking.core.document.LineStyle.DOTTED);runCurrent()
        assertTrue(vm.addStroke(com.andyvale.notetaking.engine.ink.CapturedStroke(source.brush,source.samples,"page",pattern)))
        runCurrent()
        val saved=session.state.value.document.pages.single().layers.single().elements.single() as DocumentElement.NativeStroke
        assertEquals(pattern,saved.pattern);assertEquals(source.samples,saved.sourceInk!!.samples)
        assertEquals(com.andyvale.notetaking.core.document.LineStyle.DOTTED,vm.uiState.value.penColors.lineStyle)
        vm.setVisiblePages(setOf("page"));vm.undo();runCurrent()
        assertTrue(session.state.value.document.pages.single().layers.single().elements.isEmpty())
        vm.redo();runCurrent()
        assertEquals(saved,session.state.value.document.pages.single().layers.single().elements.single())
    }

    @Test fun erasingASecondPatternedStrokeKeepsItsCaptureOrder()=runTest(dispatcher.scheduler) {
        val session=FakeDocumentSession(blankDocument())
        val vm=EditorViewModel("document",FakeRepository(session),SequenceIds(),FakeColorPreferences());runCurrent()
        val source=stroke().copy(samples=listOf(StrokeSample(0f,0f,0,0.5f),StrokeSample(30f,0f,40,0.8f)))
        val pattern=com.andyvale.notetaking.core.document.StrokePattern(com.andyvale.notetaking.core.document.LineStyle.DASHED)
        repeat(2) {
            assertTrue(vm.addStroke(com.andyvale.notetaking.engine.ink.CapturedStroke(source.brush,source.samples,"page",pattern)));runCurrent()
        }
        val original=session.state.value.document.pages.single().layers.single().elements.last() as DocumentElement.NativeStroke
        assertEquals(1L,original.sourceInk!!.captureOrder)
        val fragment=original.copy(points=listOf(com.andyvale.notetaking.core.document.NativePoint(2f,0f),com.andyvale.notetaking.core.document.NativePoint(30f,0f)),pattern=pattern.advanced(2.0))
        assertTrue(vm.eraseElements(com.andyvale.notetaking.engine.ink.ElementErase("page",mapOf(original.id to original),mapOf(original.id to listOf(fragment)))))
        runCurrent()
        val saved=session.state.value.document.pages.single().layers.single().elements.last() as DocumentElement.NativeStroke
        val savedSource=checkNotNull(saved.sourceInk)
        assertEquals(1L,savedSource.captureOrder)
        assertEquals(fragment.pattern,saved.pattern);assertEquals(source.samples,savedSource.samples)
    }

    @Test
    fun delayedStrokeTargetsItsSourcePageAndDoesNotFallbackWhenItWasDeleted() = runTest(dispatcher.scheduler) {
        val blank=blankDocument()
        val second=blank.pages.single().copy(id="second",layers=listOf(com.andyvale.notetaking.core.document.NoteLayer("second-layer",emptyList())))
        val session=FakeDocumentSession(blank.copy(pages=blank.pages+second))
        val vm=EditorViewModel("document",FakeRepository(session),SequenceIds(),FakeColorPreferences())
        runCurrent();vm.showNextPage();runCurrent()
        val ink=stroke()
        assertTrue(vm.addStroke(com.andyvale.notetaking.engine.ink.CapturedStroke(ink.brush,ink.samples,"page")))
        runCurrent()
        val saved=session.state.value.document
        assertEquals(1,saved.pages.first().layers.single().elements.size)
        assertTrue(saved.pages.last().layers.single().elements.isEmpty())
        assertEquals("second",vm.uiState.value.currentPageId)
        val revision=saved.revision
        assertTrue(!vm.addStroke(com.andyvale.notetaking.engine.ink.CapturedStroke(ink.brush,ink.samples,"missing-page")))
        assertEquals(revision,session.state.value.document.revision)
        assertTrue(session.state.value.document.pages.last().layers.single().elements.isEmpty())
        val token=vm.uiState.value.inputResetToken
        vm.setVisiblePages(setOf("second"));vm.undo();runCurrent()
        assertEquals(token,vm.uiState.value.inputResetToken)
        assertEquals("page",vm.uiState.value.pendingHistory?.hiddenPageId)
        assertEquals(revision,session.state.value.document.revision)
        vm.goToHistoryPage();runCurrent()
        assertEquals(revision,session.state.value.document.revision)
        vm.setVisiblePages(setOf("page"));vm.undo();runCurrent()
        assertEquals(token+1,vm.uiState.value.inputResetToken)
    }

    @Test
    fun selectionColorRequestsLeavePenPreferencesUnchangedAndUndoCancelsPendingRequests() = runTest(dispatcher.scheduler) {
        val blank=blankDocument();val source=stroke()
        val doc=blank.copy(pages=listOf(blank.pages.single().copy(layers=listOf(blank.pages.single().layers.single().copy(elements=listOf(source))))))
        val preferences=FakeColorPreferences();val before=preferences.penColors.value.colors
        val session=FakeDocumentSession(doc)
        val vm=EditorViewModel("document",FakeRepository(session),SequenceIds(),preferences)
        runCurrent();vm.setStrokeSelection(setOf(source.id))
        vm.selectPenColor(0xFF0000FF.toInt())
        val first=requireNotNull(vm.uiState.value.selectionColorRequest)
        vm.selectPenColor(0xFF00FF00.toInt())
        val latest=requireNotNull(vm.uiState.value.selectionColorRequest)
        vm.selectionColorHandled(first.id)
        assertEquals(latest,vm.uiState.value.selectionColorRequest)
        assertEquals(before,preferences.penColors.value.colors)
        val recolored=source.copy(brush=source.brush.copy(colorArgb=0xFF00FF00))
        assertTrue(vm.editSelectedStrokes("page",mapOf(source.id to source),mapOf(source.id to recolored)))
        vm.selectionColorHandled(latest.id);runCurrent()
        assertEquals(recolored,vm.currentPageForTest().layers.single().elements.single())
        assertEquals(before,preferences.penColors.value.colors)
        vm.selectPenColor(0xFF112233.toInt());vm.undoAfterReview();runCurrent()
        assertNull(vm.uiState.value.selectionColorRequest)
        assertEquals(source,vm.currentPageForTest().layers.single().elements.single())
        vm.setStrokeSelection(emptySet());vm.selectPenColor(0xFF445566.toInt());runCurrent()
        assertEquals(0xFF445566.toInt(),preferences.penColors.value.colors.selectedArgb)
        assertEquals(0xFF445566.toInt(),preferences.penColors.value.colors.recent.first())
    }

    @Test fun toolbarColorsFollowTheDrawingToolWithoutChangingTheOtherTool() = runTest(dispatcher.scheduler) {
        val preferences = FakeColorPreferences()
        val vm = EditorViewModel("document",FakeRepository(FakeDocumentSession(blankDocument())),SequenceIds(),preferences)
        runCurrent()
        vm.selectTool(InkTool.HIGHLIGHTER)
        vm.selectPenColor(0xFF123456.toInt())
        runCurrent()
        assertEquals(InkTool.HIGHLIGHTER, vm.uiState.value.selectedTool)
        assertEquals(0x7F123456, vm.uiState.value.penColors.writing.highlighterArgb)
        assertEquals(0xFF000000.toInt(), vm.uiState.value.penColors.colors.selectedArgb)
        vm.selectTool(InkTool.PEN)
        vm.selectPenColor(0xFFABCDEF.toInt())
        runCurrent()
        assertEquals(0x7F123456, vm.uiState.value.penColors.writing.highlighterArgb)
        assertEquals(0xFFABCDEF.toInt(), vm.uiState.value.penColors.colors.selectedArgb)
    }

    @Test fun pinnedColorRecolorsSelectionWithUndoRedoWithoutChangingPenOrRecentPreferences() = runTest(dispatcher.scheduler) {
        val source=stroke();val blank=blankDocument()
        val document=blank.copy(pages=listOf(blank.pages.single().copy(layers=listOf(blank.pages.single().layers.single().copy(elements=listOf(source))))))
        val preferences=FakeColorPreferences()
        preferences.penColors.value=com.andyvale.notetaking.core.contracts.PenColorState(
            com.andyvale.notetaking.core.contracts.PenColorPreferences(selectedArgb=0xFF445566.toInt(),
                favorites=com.andyvale.notetaking.core.contracts.PenColorPreferences.INITIAL_FAVORITES,recent=listOf(0xFF445566.toInt())))
        val before=preferences.penColors.value.colors
        val session=FakeDocumentSession(document)
        val vm=EditorViewModel("document",FakeRepository(session),SequenceIds(),preferences)
        runCurrent();vm.selectTool(InkTool.LASSO);vm.setStrokeSelection(setOf(source.id))
        val blue=before.favorites[1];vm.selectPenColor(blue)
        val request=requireNotNull(vm.uiState.value.selectionColorRequest)
        val recolored=source.copy(brush=source.brush.copy(colorArgb=blue.toLong() and 0xFFFFFFFF))
        assertTrue(vm.editSelectedStrokes(request.pageId,mapOf(source.id to source),mapOf(source.id to recolored)))
        vm.selectionColorHandled(request.id);runCurrent()
        assertEquals(1L,session.state.value.document.revision)
        assertEquals(setOf(source.id),vm.uiState.value.selectedStrokeIds)
        assertEquals(InkTool.LASSO,vm.uiState.value.selectedTool)
        assertEquals(before,preferences.penColors.value.colors)
        vm.undoAfterReview();runCurrent();assertEquals(source,vm.currentPageForTest().layers.single().elements.single())
        vm.redo();runCurrent();assertEquals(recolored,vm.currentPageForTest().layers.single().elements.single())
        assertEquals(setOf(source.id),vm.uiState.value.selectedStrokeIds)
        assertEquals(before,preferences.penColors.value.colors)
        val revision=session.state.value.document.revision
        vm.setStrokeSelection(emptySet());vm.selectTool(InkTool.STROKE_ERASER);vm.selectPenColor(blue);runCurrent()
        assertEquals(InkTool.PEN,vm.uiState.value.selectedTool)
        assertEquals(blue,preferences.penColors.value.colors.selectedArgb)
        assertEquals(before.recent,preferences.penColors.value.colors.recent)
        assertEquals(revision,session.state.value.document.revision)
    }

    @Test
    fun lassoPreferencesDoNotChangeEraserAndSelectionEditsUndoAndPrune() = runTest(dispatcher.scheduler) {
        val blank=blankDocument(); val source=stroke()
        val initial=blank.copy(pages=listOf(blank.pages.single().copy(layers=listOf(blank.pages.single().layers.single().copy(elements=listOf(source))))))
        val session=FakeDocumentSession(initial)
        val vm=EditorViewModel("document",FakeRepository(session),SequenceIds(),FakeColorPreferences())
        runCurrent()
        vm.selectTool(InkTool.REGULAR_ERASER)
        vm.selectTool(InkTool.LASSO)
        val settings=com.andyvale.notetaking.core.document.LassoSettings(com.andyvale.notetaking.core.document.LassoShape.FREEHAND,com.andyvale.notetaking.core.document.LassoInclusion.EXCLUSIVE)
        vm.setLassoSettings(settings)
        vm.setStrokeSelection(setOf(source.id))
        assertEquals(InkTool.REGULAR_ERASER,vm.uiState.value.eraserTool)
        assertEquals(0L,vm.uiState.value.document?.revision)
        val moved=source.copy(samples=source.samples.map { it.copy(xPoints=it.xPoints+20) })
        assertTrue(vm.editSelectedStrokes("page",mapOf(source.id to source),mapOf(source.id to moved)))
        runCurrent()
        assertEquals(setOf(source.id),vm.uiState.value.selectedStrokeIds)
        vm.undoAfterReview(); runCurrent()
        assertEquals(source,vm.currentPageForTest().layers.single().elements.single())
        assertEquals(setOf(source.id),vm.uiState.value.selectedStrokeIds)
        assertTrue(vm.editSelectedStrokes("page",mapOf(source.id to source),mapOf(source.id to null)))
        runCurrent()
        assertTrue(vm.uiState.value.selectedStrokeIds.isEmpty())
        vm.undoAfterReview(); runCurrent()
        assertEquals(source,vm.currentPageForTest().layers.single().elements.single())
        vm.setStrokeSelection(setOf(source.id))
        vm.addPage(); runCurrent()
        assertTrue(vm.uiState.value.selectedStrokeIds.isEmpty())
        assertEquals(settings,vm.uiState.value.lassoSettings)
    }

    @Test
    fun futurePaperPresetSurvivesNewViewModelAndUndoRestoresChangesAtomically() = runTest(dispatcher.scheduler) {
        val session = FakeDocumentSession(blankDocument())
        val repository = FakeRepository(session)
        val vm = EditorViewModel("document", repository, SequenceIds(), FakeColorPreferences())
        runCurrent()
        val preset = PaperSettings(300f, 400f, PageBackground.SquareGrid())
        vm.requestPaperSettings(preset, PaperSettingsTarget.FUTURE_PAGES)
        runCurrent()
        assertEquals(blankDocument().pages, vm.uiState.value.document?.pages)
        val reopened = EditorViewModel("document", repository, SequenceIds(), FakeColorPreferences())
        runCurrent()
        reopened.addPage()
        runCurrent()
        assertEquals(preset, reopened.currentPageForTest().paperSettings())
        assertEquals(1, reopened.currentPageForTest().layers.size)
        val all = PaperSettings(500f, 600f, PageBackground.Ruled())
        reopened.requestPaperSettings(all, PaperSettingsTarget.ALL_PAGES)
        runCurrent()
        assertTrue(reopened.uiState.value.document!!.pages.all { it.paperSettings() == all })
        assertEquals(all, reopened.uiState.value.document?.newPagePreset)
        reopened.undoAfterReview()
        runCurrent()
        assertEquals(preset, reopened.currentPageForTest().paperSettings())
        assertEquals(preset, reopened.uiState.value.document?.newPagePreset)
        assertEquals(blankDocument().pages[0], reopened.uiState.value.document?.pages?.first())
    }

    @Test
    fun allPagesUpdatesMatchingPagesWithDifferentFuturePresetAndNewPagesUseIt() = runTest(dispatcher.scheduler) {
        val document = blankDocument()
        val session = FakeDocumentSession(document.copy(newPagePreset = PaperSettings(300f, 400f, PageBackground.Ruled())))
        val repository = FakeRepository(session)
        val vm = EditorViewModel("document", repository, SequenceIds(), FakeColorPreferences())
        runCurrent()
        val settings = document.pages.single().paperSettings()
        vm.requestPaperSettings(settings, PaperSettingsTarget.ALL_PAGES)
        runCurrent()
        assertEquals(settings, vm.uiState.value.document?.newPagePreset)
        val reopened = EditorViewModel("document", repository, SequenceIds(), FakeColorPreferences())
        runCurrent()
        reopened.addPage()
        runCurrent()
        assertEquals(settings, reopened.currentPageForTest().paperSettings())
    }

    @Test
    fun shrinkingInkRequiresConfirmationAndCancellationMakesNoEdit() = runTest(dispatcher.scheduler) {
        val blank = blankDocument()
        val ink = stroke().copy(samples = listOf(StrokeSample(500f, 700f, 0, pressure = 0.5f)))
        val document = blank.copy(pages = listOf(blank.pages.single().copy(layers =
            listOf(blank.pages.single().layers.single().copy(elements = listOf(ink))))))
        val vm = EditorViewModel("document", FakeRepository(FakeDocumentSession(document)), SequenceIds(), FakeColorPreferences())
        runCurrent()
        val small = PaperSettings(300f, 400f, PageBackground.Blank)
        vm.requestPaperSettings(small, PaperSettingsTarget.CURRENT_PAGE)
        assertNotNull(vm.uiState.value.pendingPaperChange)
        assertEquals(document, vm.uiState.value.document)
        vm.dismissPaperResize()
        assertEquals(document, vm.uiState.value.document)
        vm.requestPaperSettings(small, PaperSettingsTarget.CURRENT_PAGE)
        vm.confirmPaperResize()
        runCurrent()
        assertEquals(small, vm.currentPageForTest().paperSettings())
        assertEquals(listOf(ink), vm.currentPageForTest().layers.single().elements)
        vm.undoAfterReview()
        runCurrent()
        assertEquals(document.pages, vm.uiState.value.document?.pages)
    }

    @Test
    fun pageActions_inheritPaperDeleteBlankAndUndo() = runTest(dispatcher.scheduler) {
        val document = blankDocument().copy(
            pages = listOf(
                blankDocument().pages.single().copy(background = PageBackground.Ruled()),
            ),
        )
        val session = FakeDocumentSession(document)
        val viewModel = EditorViewModel("document", FakeRepository(session), SequenceIds(), FakeColorPreferences())
        runCurrent()

        viewModel.addPage()
        runCurrent()

        assertEquals(2, viewModel.uiState.value.document?.pages?.size)
        assertTrue(viewModel.currentPageForTest().background is PageBackground.Ruled)
        assertTrue(viewModel.uiState.value.canUndo)

        viewModel.undoAfterReview()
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

        viewModel.undoAfterReview()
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
                SequenceIds(), FakeColorPreferences(),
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
                SequenceIds(), FakeColorPreferences(),
            )
            runCurrent()

            viewModel.selectPenSize(PenSize(75))
            assertEquals(InkTool.PEN, viewModel.uiState.value.selectedTool)
            assertEquals(PenSize(75), viewModel.uiState.value.penSize)

            viewModel.selectEraserSize(EraserSize(10))
            assertEquals(InkTool.STROKE_ERASER, viewModel.uiState.value.selectedTool)
            assertEquals(EraserSize(10), viewModel.uiState.value.eraserSize)
            assertEquals(PenSize(75), viewModel.uiState.value.penSize)
        }

    @Test fun toolSizesArePerNoteAndReopenWithoutEditingTheDocument() = runTest(dispatcher.scheduler) {
        val preferences = FakeColorPreferences()
        val session = FakeDocumentSession(blankDocument())
        val first = EditorViewModel("document", FakeRepository(session), SequenceIds(), preferences)
        runCurrent()
        assertEquals(PenSize(10), first.uiState.value.penSize)
        assertEquals(EraserSize(10), first.uiState.value.eraserSize)
        assertEquals(EraserSize(10), first.uiState.value.regularEraserSize)
        val before = session.state.value.document
        first.selectPenSize(PenSize(32))
        first.selectEraserSize(EraserSize(47))
        first.selectTool(InkTool.REGULAR_ERASER)
        first.selectEraserSize(EraserSize(68))
        runCurrent()
        val otherSession = FakeDocumentSession(blankDocument().copy(id = "other"))
        val other = EditorViewModel("other", FakeRepository(otherSession), SequenceIds(), preferences)
        runCurrent()
        assertEquals(PenSize(10), other.uiState.value.penSize)
        assertEquals(EraserSize(10), other.uiState.value.eraserSize)
        assertEquals(EraserSize(10), other.uiState.value.regularEraserSize)
        other.selectPenSize(PenSize(21))
        other.selectEraserSize(EraserSize(35))
        other.selectTool(InkTool.REGULAR_ERASER)
        other.selectEraserSize(EraserSize(56))
        runCurrent()
        val reopened = EditorViewModel("document", FakeRepository(session), SequenceIds(), preferences)
        runCurrent()
        assertEquals(PenSize(32), reopened.uiState.value.penSize)
        assertEquals(PenSize(21), other.uiState.value.penSize)
        assertEquals(EraserSize(35), other.uiState.value.eraserSize)
        assertEquals(EraserSize(56), other.uiState.value.regularEraserSize)
        assertEquals(EraserSize(47), reopened.uiState.value.eraserSize)
        assertEquals(EraserSize(68), reopened.uiState.value.regularEraserSize)
        preferences.selectPenColor(0xFF123456.toInt())
        runCurrent()
        assertEquals(PenSize(32), reopened.uiState.value.penSize)
        assertEquals(before, session.state.value.document)
    }

    @Test
    fun eraserModes_retainSeparateSizesAcrossPenSelection() = runTest(dispatcher.scheduler) {
        val vm = EditorViewModel("document", FakeRepository(FakeDocumentSession(blankDocument())), SequenceIds(), FakeColorPreferences())
        runCurrent()
        vm.selectEraserSize(EraserSize(20))
        vm.selectTool(InkTool.REGULAR_ERASER)
        vm.selectEraserSize(EraserSize(42))
        vm.selectTool(InkTool.PEN)
        assertEquals(InkTool.REGULAR_ERASER, vm.uiState.value.eraserTool)
        vm.selectTool(InkTool.STROKE_ERASER)
        assertEquals(EraserSize(20), vm.uiState.value.eraserSize)
        assertEquals(EraserSize(42), vm.uiState.value.regularEraserSize)
    }

    @Test
    fun regularErase_isOneUndoableEditWithNewPieceIdentities() = runTest(dispatcher.scheduler) {
        val original = stroke()
        val initial = (blankDocument().applyCommand(DocumentCommand.AddStroke("add", "page", "layer", original), 2) as CommandResult.Applied).document
        val vm = EditorViewModel("document", FakeRepository(FakeDocumentSession(initial)), SequenceIds(), FakeColorPreferences())
        runCurrent()
        assertTrue(vm.eraseStrokeParts(mapOf(original.id to listOf(original, original))))
        runCurrent()
        val pieces = vm.currentPageForTest().layers.single().elements
        assertEquals(2, pieces.size)
        assertEquals(2, pieces.map { it.id }.distinct().size)
        assertTrue(pieces.none { it.id == original.id })
        vm.undoAfterReview()
        runCurrent()
        assertEquals(initial.pages, vm.uiState.value.document?.pages)
    }

    @Test fun broadHistoryRequiresReviewRestoresFocusAndRejectsStalePrompts() = runTest(dispatcher.scheduler) {
        val session=FakeDocumentSession(blankDocument())
        val vm=EditorViewModel("document",FakeRepository(session),SequenceIds(),FakeColorPreferences())
        runCurrent();vm.addPage();runCurrent()
        val added=vm.uiState.value.currentPageId
        val revision=session.state.value.document.revision
        assertTrue(!vm.undoFromGesture());runCurrent()
        assertEquals(revision,session.state.value.document.revision)
        assertNotNull(vm.uiState.value.pendingHistory)
        vm.confirmHistory();runCurrent()
        assertEquals(1,session.state.value.document.pages.size)
        assertTrue(vm.uiState.value.canRedo)
        vm.redo();runCurrent();assertEquals(1,session.state.value.document.pages.size)
        vm.confirmHistory();runCurrent()
        assertEquals(added,vm.uiState.value.currentPageId)
        vm.undo();runCurrent();assertNotNull(vm.uiState.value.pendingHistory)
        vm.changePageBackground(PageBackground.Ruled());runCurrent()
        val edited=session.state.value.document.revision
        assertNull(vm.uiState.value.pendingHistory)
        vm.confirmHistory();runCurrent();assertEquals(edited,session.state.value.document.revision)
    }

    @Test fun onlyDisplayedPagesMayUndoAndGestureAcceptanceRollsWithoutResettingItsSequence() = runTest(dispatcher.scheduler) {
        val session=FakeDocumentSession(blankDocument())
        val vm=EditorViewModel("document",FakeRepository(session),SequenceIds(),FakeColorPreferences())
        runCurrent()
        val stroke=stroke()
        vm.addStroke(com.andyvale.notetaking.engine.ink.CapturedStroke(stroke.brush,stroke.samples));runCurrent()
        assertTrue(!vm.undoFromGesture());runCurrent()
        assertNotNull(vm.uiState.value.pendingHistory)
        val sequence=vm.uiState.value.undoSequenceToken
        vm.setVisiblePages(setOf("page"))
        assertTrue(vm.undoFromGesture());runCurrent()
        assertEquals(sequence,vm.uiState.value.undoSequenceToken)
        assertNull(vm.uiState.value.pendingHistory)
        assertTrue(vm.uiState.value.canRedo)
        vm.redo();runCurrent()
        assertEquals(1,session.state.value.document.pages.single().layers.single().elements.size)
        assertTrue(vm.uiState.value.undoSequenceToken>sequence)
        vm.selectTool(InkTool.LASSO);runCurrent()
        assertTrue(vm.uiState.value.canUndo)
    }

    private fun EditorViewModel.undoAfterReview() {
        setVisiblePages(setOfNotNull(uiState.value.currentPageId))
        undo()
        if (uiState.value.pendingHistory?.hiddenPageId != null) {
            goToHistoryPage();setVisiblePages(setOfNotNull(uiState.value.currentPageId));undo()
        }
        if (uiState.value.pendingHistory != null) confirmHistory()
    }

    private fun EditorViewModel.currentPageForTest() = uiState.value.document!!.pages
        .first { it.id == uiState.value.currentPageId }

    @Test fun typingIsOneUndoableEditAndCancelDoesNotChangeDocumentOrPenPreferences()=runTest(dispatcher.scheduler) {
        val session=FakeDocumentSession(blankDocument());val prefs=FakeColorPreferences();val drafts=FakeDrafts()
        val vm=EditorViewModel("document",FakeRepository(session),SequenceIds(),prefs,textDrafts=drafts,
            textMeasurer=com.andyvale.notetaking.core.contracts.TextMeasurer { _,_,_->com.andyvale.notetaking.core.contracts.TextMeasurement(80f,30f) })
        runCurrent();val colors=prefs.penColors.value
        vm.beginText(20f,30f);vm.updateTextDraft(vm.uiState.value.textDraft!!.copy(text="Hello café\nαβ",selectionStart=5,selectionEnd=5));runCurrent()
        assertEquals(0,session.state.value.document.revision)
        assertEquals(5,drafts.value?.selectionStart)
        vm.commitTextDraft();runCurrent()
        assertNull(vm.uiState.value.textDraft);assertEquals(1,session.state.value.document.revision)
        val text=session.state.value.document.pages.single().layers.single().elements.single() as DocumentElement.TextElement
        vm.editText(text);vm.updateTextDraft(vm.uiState.value.textDraft!!.copy(text="Canceled"));vm.cancelTextDraft();runCurrent()
        assertEquals(text,session.state.value.document.pages.single().layers.single().elements.single())
        assertEquals(colors,prefs.penColors.value)
        vm.setVisiblePages(setOf("page"));vm.undo();runCurrent()
        assertTrue(session.state.value.document.pages.single().layers.single().elements.isEmpty())
        vm.redo();runCurrent();assertEquals(text,session.state.value.document.pages.single().layers.single().elements.single())
    }
    @Test fun leavingAutomaticallyAppliesAndFailedLayoutRetainsDraft()=runTest(dispatcher.scheduler) {
        val session=FakeDocumentSession(blankDocument());var leave=0
        val vm=EditorViewModel("document",FakeRepository(session),SequenceIds(),FakeColorPreferences(),
            textMeasurer=com.andyvale.notetaking.core.contracts.TextMeasurer { _,_,_->error("Unsupported text layout") })
        runCurrent();vm.beginText(20f,30f);vm.updateTextDraft(vm.uiState.value.textDraft!!.copy(text="Draft"))
        vm.requestLeaveText { leave++ };runCurrent();assertTrue(!vm.uiState.value.pendingDraftExit);assertEquals(0,leave)
        vm.stayInText();assertNotNull(vm.uiState.value.textDraft)
        vm.requestLeaveText { leave++ };vm.commitTextDraft();runCurrent()
        assertNotNull(vm.uiState.value.textDraft);assertEquals(0,leave);assertNotNull(vm.uiState.value.textError)
        assertEquals(0,session.state.value.document.revision)
        vm.cancelTextDraft();assertEquals(1,leave)
    }
    @Test fun automaticLeaveRetainsUnwrappedNoOpAndDeletingTextIsOneUndoableEdit()=runTest(dispatcher.scheduler) {
        val old=DocumentElement.TextElement("old","Unwrapped",com.andyvale.notetaking.core.document.TextStyle(),1f,2f,60f,15f)
        val document=blankDocument().let { it.copy(pages=listOf(it.pages.single().copy(layers=listOf(com.andyvale.notetaking.core.document.NoteLayer("layer",listOf(old)))))) }
        val session=FakeDocumentSession(document);val prefs=FakeColorPreferences()
        val vm=EditorViewModel("document",FakeRepository(session),SequenceIds(),prefs,
            textMeasurer=com.andyvale.notetaking.core.contracts.TextMeasurer { _,_,_->error("No layout is needed for no-op/deletion") })
        runCurrent();val colors=prefs.penColors.value
        vm.editText(old);var left=false;vm.requestLeaveText { left=true };runCurrent()
        assertTrue(left);assertEquals(0,session.state.value.document.revision)
        assertEquals(old,session.state.value.document.pages.single().layers.single().elements.single())
        vm.editText(old);vm.selectPenColor(0xff123456.toInt())
        assertEquals(0xff123456L,vm.uiState.value.textDraft!!.style.colorArgb)
        assertEquals(colors,prefs.penColors.value)
        vm.updateTextDraft(vm.uiState.value.textDraft!!.copy(text="",selectionStart=0,selectionEnd=0))
        vm.requestLeaveText {};runCurrent()
        assertTrue(session.state.value.document.pages.single().layers.single().elements.isEmpty())
        vm.setVisiblePages(setOf("page"));vm.undo();runCurrent()
        assertEquals(old,session.state.value.document.pages.single().layers.single().elements.single())
    }
    @Test fun recoveredDraftRestoresCursorAndConflictBecomesANewBox()=runTest(dispatcher.scheduler) {
        val old=DocumentElement.TextElement("old","Before",com.andyvale.notetaking.core.document.TextStyle(),1f,2f,60f,15f)
        val changed=old.copy(text="Changed on page")
        val document=blankDocument().let { it.copy(pages=listOf(it.pages.single().copy(layers=listOf(com.andyvale.notetaking.core.document.NoteLayer("layer",listOf(changed)))))) }
        val drafts=FakeDrafts().apply { value=com.andyvale.notetaking.core.document.TextDraft("document","page",old.id,"Recover me",old.style,1f,2f,old,3,5) }
        val vm=EditorViewModel("document",FakeRepository(FakeDocumentSession(document)),SequenceIds(),FakeColorPreferences(),textDrafts=drafts)
        runCurrent();assertNotNull(vm.uiState.value.recoverableTextDraft);vm.restoreTextDraft()
        val recovered=vm.uiState.value.textDraft!!
        assertNull(recovered.original);assertTrue(recovered.elementId!=old.id)
        assertEquals(3,recovered.selectionStart);assertEquals(5,recovered.selectionEnd)
        assertEquals(changed,vm.uiState.value.document!!.pages.single().layers.single().elements.single())
    }

    @Test fun formatConversionPreservesSourceAndFailedMarkdownCanEscapeToPlainAsOneEdit()=runTest(dispatcher.scheduler) {
        val session=FakeDocumentSession(blankDocument());val drafts=FakeDrafts()
        val measurer=object:com.andyvale.notetaking.core.contracts.TextMeasurer {
            override suspend fun measure(text:String,style:com.andyvale.notetaking.core.document.TextStyle,widthPoints:Float?)=
                com.andyvale.notetaking.core.contracts.TextMeasurement(100f,40f)
            override suspend fun measureContent(text:String,style:com.andyvale.notetaking.core.document.TextStyle,widthPoints:Float?,type:com.andyvale.notetaking.core.document.TextContentType,sizes:List<com.andyvale.notetaking.core.document.TextSizeRange>):com.andyvale.notetaking.core.contracts.TextMeasurement {
                if(type==com.andyvale.notetaking.core.document.TextContentType.MARKDOWN)error("Unsupported formula. Edit source or use Plain text.")
                return measure(text,style,widthPoints)
            }
        }
        val vm=EditorViewModel("document",FakeRepository(session),SequenceIds(),FakeColorPreferences(),textDrafts=drafts,textMeasurer=measurer)
        runCurrent();vm.beginText(20f,30f)
        val source="**literal** source <script>untrusted</script>"
        vm.updateTextDraft(vm.uiState.value.textDraft!!.copy(text=source,selectionStart=2,selectionEnd=9))
        vm.setTextType(com.andyvale.notetaking.core.document.TextContentType.MARKDOWN)
        assertEquals(source,vm.uiState.value.textDraft!!.text);assertEquals(0,session.state.value.document.revision)
        var left=false;vm.requestLeaveText { left=true };runCurrent()
        assertFalse(left);assertEquals(source,drafts.value!!.text);assertNotNull(vm.uiState.value.textError)
        vm.setTextType(com.andyvale.notetaking.core.document.TextContentType.PLAIN)
        assertEquals(source,vm.uiState.value.textDraft!!.text)
        vm.requestLeaveText { left=true };runCurrent();assertTrue(left)
        val saved=session.state.value.document.pages.single().layers.single().elements.single() as DocumentElement.TextElement
        assertEquals(source,saved.text);assertEquals(com.andyvale.notetaking.core.document.TextContentType.PLAIN,saved.contentType)
        assertEquals(1,session.state.value.document.revision)
        vm.setVisiblePages(setOf("page"));vm.undo();runCurrent()
        assertTrue(session.state.value.document.pages.single().layers.single().elements.isEmpty())
    }
    @Test fun formattingMenuKeepsTheSelectedCharactersWhenNumericFocusCollapsesCaret()=runTest(dispatcher.scheduler) {
        val session=FakeDocumentSession(blankDocument())
        val vm=EditorViewModel("document",FakeRepository(session),SequenceIds(),FakeColorPreferences(),textMeasurer=com.andyvale.notetaking.core.contracts.TextMeasurer { _,_,_->com.andyvale.notetaking.core.contracts.TextMeasurement(100f,40f) })
        runCurrent();vm.beginText(10f,20f)
        vm.updateTextDraft(vm.uiState.value.textDraft!!.copy(text="abc def",selectionStart=0,selectionEnd=3))
        vm.textFormattingMenu(true)
        vm.updateTextDraft(vm.uiState.value.textDraft!!.copy(selectionStart=7,selectionEnd=7))
        vm.changeTextSize(22.25f);runCurrent()
        assertEquals(listOf(com.andyvale.notetaking.core.document.TextSizeRange(0,3,22.25f)),vm.uiState.value.textDraft!!.fontSizes)
        assertEquals(7,vm.uiState.value.textDraft!!.selectionStart)
        assertEquals(0,session.state.value.document.revision)
        vm.textFormattingMenu(false);vm.changeTextSize(18.5f);runCurrent()
        assertEquals(18.5f,vm.uiState.value.textDraft!!.style.sizePoints,0f);assertTrue(vm.uiState.value.textDraft!!.fontSizes.isEmpty())
    }

    @Test fun leavingWaitsForOrderedSizingAndMenuClosureCannotChangeItsTarget()=runTest(dispatcher.scheduler) {
        val session=FakeDocumentSession(blankDocument())
        val measurer=object:com.andyvale.notetaking.core.contracts.TextMeasurer {
            override suspend fun measure(text:String,style:com.andyvale.notetaking.core.document.TextStyle,widthPoints:Float?)=com.andyvale.notetaking.core.contracts.TextMeasurement(100f,40f)
            override suspend fun measureContent(text:String,style:com.andyvale.notetaking.core.document.TextStyle,widthPoints:Float?,type:com.andyvale.notetaking.core.document.TextContentType,sizes:List<com.andyvale.notetaking.core.document.TextSizeRange>)=measure(text,style,widthPoints)
            override suspend fun atomicRanges(text:String,type:com.andyvale.notetaking.core.document.TextContentType):List<com.andyvale.notetaking.core.document.TextSourceRange> { kotlinx.coroutines.delay(50);return emptyList() }
        }
        val vm=EditorViewModel("document",FakeRepository(session),SequenceIds(),FakeColorPreferences(),textMeasurer=measurer)
        runCurrent();vm.beginText(10f,20f)
        vm.updateTextDraft(vm.uiState.value.textDraft!!.copy(text="abc def",selectionStart=0,selectionEnd=3))
        vm.textFormattingMenu(true);vm.updateTextDraft(vm.uiState.value.textDraft!!.copy(selectionStart=7,selectionEnd=7))
        vm.changeTextSize(22.25f);vm.changeTextSize(increase=true);vm.changeTextSize(increase=true)
        vm.textFormattingMenu(false);var left=false;vm.requestLeaveText { left=true };runCurrent()
        assertFalse(left);assertEquals(0,session.state.value.document.revision)
        testScheduler.advanceTimeBy(151);runCurrent()
        assertTrue(left);assertNull(vm.uiState.value.textDraft)
        val saved=session.state.value.document.pages.single().layers.single().elements.single() as DocumentElement.TextElement
        assertEquals(listOf(com.andyvale.notetaking.core.document.TextSizeRange(0,3,24.25f)),saved.fontSizes)
        assertEquals(1,session.state.value.document.revision)
    }

    @Test fun nextVisitWaitsUntilThePreviousAcceptedSourceIsDurable()=runTest(dispatcher.scheduler) {
        val session=FakeDocumentSession(blankDocument(),autoSave=false);val drafts=FakeDrafts()
        val vm=EditorViewModel("document",FakeRepository(session),SequenceIds(),FakeColorPreferences(),textDrafts=drafts,
            textMeasurer=com.andyvale.notetaking.core.contracts.TextMeasurer { _,_,_->com.andyvale.notetaking.core.contracts.TextMeasurement(100f,40f) })
        runCurrent();vm.beginText(10f,20f);vm.updateTextDraft(vm.uiState.value.textDraft!!.copy(text="First source"))
        vm.commitTextDraft();runCurrent();assertEquals("First source",drafts.value!!.text)
        vm.beginText(30f,40f);runCurrent();assertNull(vm.uiState.value.textDraft);assertEquals("First source",drafts.value!!.text)
        session.state.value=session.state.value.copy(durableRevision=1,saveStatus=SaveStatus.SAVED);runCurrent()
        val next=vm.uiState.value.textDraft!!;assertEquals("",next.text)
        vm.updateTextDraft(next.copy(text="Second source"));vm.commitTextDraft();runCurrent()
        testScheduler.advanceTimeBy(51);runCurrent()
        assertEquals(next.elementId,drafts.value!!.elementId);assertEquals("Second source",drafts.value!!.text)
        session.state.value=session.state.value.copy(saveStatus=SaveStatus.FAILED)
        testScheduler.advanceTimeBy(51);runCurrent()
    }
    @Test fun failedAcceptedSaveSurvivesReopeningAndCannotBeOverwrittenByAnotherVisit()=runTest(dispatcher.scheduler) {
        val session=FakeDocumentSession(blankDocument(),autoSave=false);val drafts=FakeDrafts();val repository=FakeRepository(session)
        val vm=EditorViewModel("document",repository,SequenceIds(),FakeColorPreferences(),textDrafts=drafts,
            textMeasurer=com.andyvale.notetaking.core.contracts.TextMeasurer { _,_,_->com.andyvale.notetaking.core.contracts.TextMeasurement(100f,40f) })
        runCurrent();vm.beginText(10f,20f);vm.updateTextDraft(vm.uiState.value.textDraft!!.copy(text="Retain failed save"));vm.commitTextDraft();runCurrent()
        session.state.value=session.state.value.copy(saveStatus=SaveStatus.FAILED);testScheduler.advanceTimeBy(51);runCurrent()
        val reopened=EditorViewModel("document",repository,SequenceIds(),FakeColorPreferences(),textDrafts=drafts)
        runCurrent();reopened.beginText(30f,40f)
        assertNull(reopened.uiState.value.textDraft);assertNotNull(reopened.uiState.value.textError)
        assertEquals("Retain failed save",drafts.value!!.text)
        reopened.cancelTextDraft();assertEquals("Retain failed save",drafts.value!!.text)
    }
    @Test fun anUnresolvedRecoveredDraftCannotBeReplacedByCreatingAnotherField()=runTest(dispatcher.scheduler) {
        val drafts=FakeDrafts().apply { value=com.andyvale.notetaking.core.document.TextDraft("document","page","recovered","Recover this",com.andyvale.notetaking.core.document.TextStyle(),10f,20f) }
        val vm=EditorViewModel("document",FakeRepository(FakeDocumentSession(blankDocument())),SequenceIds(),FakeColorPreferences(),textDrafts=drafts)
        runCurrent();vm.beginText(30f,40f)
        assertNull(vm.uiState.value.textDraft);assertEquals("Recover this",drafts.value!!.text)
        assertNotNull(vm.uiState.value.recoverableTextDraft);assertNotNull(vm.uiState.value.textError)
    }

    @Test fun emptyAndUnchangedVisitsDoNotWaitForAnUnrelatedPendingSave()=runTest(dispatcher.scheduler) {
        val old=DocumentElement.TextElement("old","Unwrapped",com.andyvale.notetaking.core.document.TextStyle(),1f,2f,60f,15f)
        val document=blankDocument().let { it.copy(revision=1,pages=listOf(it.pages.single().copy(layers=listOf(com.andyvale.notetaking.core.document.NoteLayer("layer",listOf(old)))))) }
        val session=FakeDocumentSession(document,autoSave=false)
        session.state.value=session.state.value.copy(durableRevision=0,saveStatus=SaveStatus.SAVING)
        val drafts=FakeDrafts()
        val vm=EditorViewModel("document",FakeRepository(session),SequenceIds(),FakeColorPreferences(),textDrafts=drafts)
        runCurrent();vm.beginText(10f,20f);vm.commitTextDraft();runCurrent();assertNull(drafts.value)
        vm.editText(old);vm.commitTextDraft();runCurrent();assertNull(drafts.value)
        vm.beginText(30f,40f);assertNotNull(vm.uiState.value.textDraft)
        assertEquals(1,session.state.value.document.revision)
    }

    @Test fun viewportSelectionKeepsDraftAndEditingOwnerWithoutRequestingAJump()=runTest(dispatcher.scheduler) {
        val initial=blankDocument();val first=initial.pages.single()
        val second=first.copy(id="second",layers=listOf(com.andyvale.notetaking.core.document.NoteLayer("second-layer",emptyList())))
        val session=FakeDocumentSession(initial.copy(pages=listOf(first,second)))
        val vm=EditorViewModel("document",FakeRepository(session),SequenceIds(),FakeColorPreferences())
        runCurrent();vm.beginText(10f,20f)
        val draft=checkNotNull(vm.uiState.value.textDraft)
        val token=vm.uiState.value.pageNavigationToken
        vm.viewportPageChanged("second");runCurrent()
        assertEquals("second",vm.uiState.value.currentPageId)
        assertEquals("page",vm.uiState.value.editingPageId)
        assertEquals(draft,vm.uiState.value.textDraft)
        assertEquals(token,vm.uiState.value.pageNavigationToken)
        assertEquals(0L,session.state.value.document.revision)
    }
    @Test fun eraseCallbackTargetsItsExplicitPageAfterViewportSelectionChanges()=runTest(dispatcher.scheduler) {
        val initial=blankDocument();val first=initial.pages.single().copy(layers=listOf(com.andyvale.notetaking.core.document.NoteLayer("layer",listOf(stroke()))))
        val second=initial.pages.single().copy(id="second",layers=listOf(com.andyvale.notetaking.core.document.NoteLayer("second-layer",emptyList())))
        val session=FakeDocumentSession(initial.copy(pages=listOf(first,second)))
        val vm=EditorViewModel("document",FakeRepository(session),SequenceIds(),FakeColorPreferences());runCurrent()
        vm.viewportPageChanged("second")
        assertTrue(vm.eraseStrokesOnPage(first.id,setOf(stroke().id)));runCurrent()
        assertTrue(session.state.value.document.pages[0].layers.single().elements.isEmpty())
        assertEquals(second,session.state.value.document.pages[1])
        assertFalse(vm.eraseStrokesOnPage("missing",setOf(stroke().id)))
    }
    @Test fun transferSelectionRetainsIdentitiesAndUsesBothPagesForHistoryVisibility()=runTest(dispatcher.scheduler) {
        val initial=blankDocument();val first=initial.pages.single().copy(layers=listOf(com.andyvale.notetaking.core.document.NoteLayer("layer",listOf(stroke()))))
        val second=initial.pages.single().copy(id="second",layers=listOf(com.andyvale.notetaking.core.document.NoteLayer("second-layer",emptyList())))
        val session=FakeDocumentSession(initial.copy(pages=listOf(first,second)))
        val vm=EditorViewModel("document",FakeRepository(session),SequenceIds(),FakeColorPreferences());runCurrent()
        val translated=com.andyvale.notetaking.core.document.PreparedElementTranslation.prepare(mapOf(stroke().id to stroke()),5f,10f)
        assertTrue(vm.transferSelection(first,second,translated));runCurrent()
        assertEquals("second",vm.uiState.value.editingPageId)
        assertEquals(setOf(stroke().id),vm.uiState.value.selectedStrokeIds)
        assertEquals(1L,session.state.value.document.revision)
        vm.setVisiblePages(setOf(second.id));vm.undo();assertNotNull(vm.uiState.value.pendingHistory)
        vm.dismissHistory();vm.setVisiblePages(setOf(first.id,second.id));vm.undo();runCurrent()
        assertEquals(first,session.state.value.document.pages[0]);assertEquals(second,session.state.value.document.pages[1])
        vm.redo();runCurrent()
        assertTrue(session.state.value.document.pages[0].layers.single().elements.isEmpty())
        assertEquals(stroke().id,session.state.value.document.pages[1].layers.single().elements.single().id)
    }

    @Test fun staleFailedAndCanceledImageChoicesLeaveNoHistoryOrBlankFrames() = runTest(dispatcher.scheduler) {
        val session = FakeDocumentSession(blankDocument())
        val vm = EditorViewModel("document", FakeRepository(session), SequenceIds(), FakeColorPreferences(),
            imageImport = ImageImport { token ->
                if (token == "bad") ImageImportResult.Failure.INVALID
                else {
                    kotlinx.coroutines.delay(100)
                    ImageImportResult.Ready(GraphicAsset.fromBytes(byteArrayOf(1)))
                }
            })
        runCurrent()
        vm.selectTool(InkTool.IMAGE)
        fun begin(): String {
            vm.beginImageFrame("page", 10f, 20f, 100f, 80f)
            return checkNotNull(vm.uiState.value.imageFrame).operationId
        }
        val canceled = begin()
        vm.imagePicked(canceled, null)
        assertNull(vm.uiState.value.imageFrame)
        val active = begin()
        vm.imagePicked(canceled, "old")
        assertFalse(checkNotNull(vm.uiState.value.imageFrame).loading)
        vm.imagePicked(active, "bad")
        runCurrent()
        assertEquals(ImageImportResult.Failure.INVALID, vm.uiState.value.imageFrame?.failure)
        vm.imagePicked(active, "late")
        runCurrent()
        assertTrue(checkNotNull(vm.uiState.value.imageFrame).loading)
        vm.selectTool(InkTool.PEN)
        dispatcher.scheduler.advanceUntilIdle()
        assertNull(vm.uiState.value.imageFrame)
        assertFalse(session.state.value.canUndo)
        assertEquals(blankDocument(), session.state.value.document)
    }

    @Test fun mixedImageAndHandwritingMoveAcrossPagesAsOneEdit() = runTest(dispatcher.scheduler) {
        val blank = blankDocument()
        val first = blank.pages.single().copy(layers = listOf(com.andyvale.notetaking.core.document.NoteLayer("layer", listOf(stroke()))))
        val second = blank.pages.single().copy(id = "next", layers = listOf(com.andyvale.notetaking.core.document.NoteLayer("top", emptyList())))
        val session = FakeDocumentSession(blank.copy(pages = listOf(first, second)))
        val asset = GraphicAsset.fromBytes(byteArrayOf(1))
        val vm = EditorViewModel("document", FakeRepository(session), SequenceIds(), FakeColorPreferences(),
            imageImport = ImageImport { ImageImportResult.Ready(asset) })
        runCurrent()
        vm.setVisiblePages(setOf(first.id, second.id))
        vm.selectTool(InkTool.IMAGE)
        vm.beginImageFrame("page", 10f, 20f, 100f, 80f)
        val operation = checkNotNull(vm.uiState.value.imageFrame).operationId
        vm.imagePicked(operation, "valid")
        runCurrent()
        vm.imagePicked(operation, "duplicate result")
        runCurrent()
        val source = session.state.value.document.pages.first()
        val elements = source.layers.single().elements.associateBy { it.id }
        assertEquals(2, elements.size)
        assertEquals(setOf(operation), vm.uiState.value.selectedStrokeIds)
        assertEquals(1L, session.state.value.document.revision)
        val move = com.andyvale.notetaking.core.document.PreparedElementTranslation.prepare(elements, 5f, 10f)
        assertTrue(vm.transferSelection(source, second, move))
        runCurrent()
        val moved = session.state.value.document.pages
        assertTrue(moved.first().layers.single().elements.isEmpty())
        val photo = moved.last().layers.single().elements.filterIsInstance<DocumentElement.NativeGraphic>().single()
        assertEquals(15f, photo.xPoints)
        assertEquals(30f, photo.yPoints)
        assertTrue(photo.asset === asset)
        vm.undo()
        runCurrent()
        assertEquals(listOf(source, second), session.state.value.document.pages)
        vm.redo()
        runCurrent()
        assertEquals(moved, session.state.value.document.pages)
    }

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

private class FakeDocumentSession(initial: NoteDocument,private val autoSave:Boolean=true) : DocumentSession {
    override val state = MutableStateFlow(
        DocumentSessionState(initial, initial.revision, SaveStatus.SAVED),
    )
    private val history = DocumentHistory()

    override fun submit(command: DocumentCommand): CommandSubmission {
        val current = state.value
        return when (val result = current.document.applyCommand(command, 10)) {
            is CommandResult.Rejected -> CommandSubmission.Rejected(result.reason)
            is CommandResult.Applied -> {
                history.record(command,current.document,result.document)
                state.value = current.copy(
                    document = result.document,
                    durableRevision = if(autoSave)result.document.revision else current.durableRevision,
                    saveStatus = if(autoSave)SaveStatus.SAVED else SaveStatus.SAVING,
                    canUndo = true,
                    canRedo = false,
                    nextUndo = history.peek(HistoryDirection.UNDO)?.summary,
                    nextRedo = null,
                )
                CommandSubmission.Accepted(result.document.revision)
            }
        }
    }

    override fun requestHistory(direction: HistoryDirection, visiblePageIds: Set<String>, confirmedToken: Long?): HistorySubmission {
        val entry=history.peek(direction) ?: return HistorySubmission.Rejected("There is nothing to restore.")
        if(confirmedToken!=null && confirmedToken!=entry.summary.token) return HistorySubmission.Rejected("Stale confirmation.")
        if(entry.summary.scope.requiresConfirmation && confirmedToken==null) return HistorySubmission.ConfirmationRequired(entry.summary)
        entry.summary.scope.pageIds.firstOrNull { it !in visiblePageIds }?.let {
            if(entry.summary.scope.pageIds.size>1) {
                if(confirmedToken==null)return HistorySubmission.ConfirmationRequired(entry.summary)
            } else return HistorySubmission.HiddenPage(entry.summary,it)
        }
        val before=state.value.document
        val restored=(if(direction==HistoryDirection.UNDO)entry.before else entry.after).copy(revision=before.revision+1)
        history.commit(direction)
        state.value=state.value.copy(document=restored,durableRevision=restored.revision,
            canUndo=history.peek(HistoryDirection.UNDO)!=null,canRedo=history.peek(HistoryDirection.REDO)!=null,
            nextUndo=history.peek(HistoryDirection.UNDO)?.summary,nextRedo=history.peek(HistoryDirection.REDO)?.summary)
        return HistorySubmission.Applied(restored.revision,restored.pages.firstOrNull { p -> before.pages.none { it.id==p.id } }?.id)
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
    override suspend fun renameFolder(folderId: String, name: String) = LibraryMutationOutcome.Completed
    override suspend fun moveFolder(folderId: String, targetFolderId: String?) = LibraryMutationOutcome.Completed

    override suspend fun renameDocument(documentId: String, title: String) =
        LibraryMutationOutcome.Failed("not needed")
    override suspend fun moveDocument(documentId: String, targetFolderId: String?) =
        LibraryMutationOutcome.Failed("not needed")
    override suspend fun deleteItems(
        selection: com.andyvale.notetaking.core.contracts.LibrarySelection,
        confirmedSummary: com.andyvale.notetaking.core.contracts.LibraryDeletionSummary?,
    ): com.andyvale.notetaking.core.contracts.DeleteLibraryItemsOutcome =
        com.andyvale.notetaking.core.contracts.DeleteLibraryItemsOutcome.Failed("not needed")

    override suspend fun deleteDocument(documentId: String) =
        DeleteDocumentOutcome.Failed("not needed")
    override suspend fun deleteFolder(folderId: String, confirmNonEmpty: Boolean) =
        DeleteFolderOutcome.Failed("not needed")
}

private class SequenceIds : IdentityGenerator {
    private var next = 0
    override fun nextIdentity(): String = "generated-${next++}"
}

private class FakeColorPreferences : com.andyvale.notetaking.core.contracts.EditorPreferencesRepository {
    override val penColors = MutableStateFlow(com.andyvale.notetaking.core.contracts.PenColorState())
    override fun selectWritingOptions(options: WritingOptions) { penColors.value=penColors.value.copy(writing=options) }
    override fun selectPenMode(mode:com.andyvale.notetaking.core.document.PenMode) { penColors.value=penColors.value.copy(penMode=mode) }
    override fun selectLineStyle(style: com.andyvale.notetaking.core.document.LineStyle) { penColors.value=penColors.value.copy(lineStyle=style) }
    override fun selectPenColor(argb: Int, target: DrawingColorTarget) { penColors.value = penColors.value.selectColor(target, argb) }
    override fun toggleFavoriteColor(argb: Int) { penColors.value = penColors.value.copy(colors = penColors.value.colors.toggleFavorite(argb)) }
    private val noteSizes = mutableMapOf<String, MutableStateFlow<com.andyvale.notetaking.core.contracts.ToolSizeState>>()
    override fun toolSizes(documentId: String) = noteSizes.getOrPut(documentId) {
        MutableStateFlow(com.andyvale.notetaking.core.contracts.ToolSizeState())
    }
    override fun selectPenSize(documentId: String, value: Int) {
        val state = toolSizes(documentId)
        state.value = state.value.copy(sizes = state.value.sizes.copy(pen = value))
    }
    override fun selectEraserSize(documentId: String, value: Int, regular: Boolean) {
        val state = toolSizes(documentId)
        val sizes = state.value.sizes
        state.value = state.value.copy(sizes = if (regular) sizes.copy(regularEraser = value) else sizes.copy(strokeEraser = value))
    }
    override fun retryToolSizes(documentId: String) = Unit
    override fun retrySave() = Unit
}

private class FakeDrafts:com.andyvale.notetaking.core.contracts.TextDraftRepository {
    var value:com.andyvale.notetaking.core.document.TextDraft?=null
    override val writes=MutableStateFlow<Map<String,com.andyvale.notetaking.core.contracts.DraftWriteState>>(emptyMap())
    override suspend fun read(documentId:String)=com.andyvale.notetaking.core.contracts.DraftReadResult.Ready(value)
    override fun save(draft:com.andyvale.notetaking.core.document.TextDraft) { value=draft }
    override fun clear(documentId:String) { value=null }
    override fun retry(documentId:String) {}
    override suspend fun deleteDocument(documentId:String) { value=null }
}
