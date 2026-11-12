package com.andyvale.notetaking

import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import androidx.compose.ui.test.*
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import com.andyvale.notetaking.core.contracts.CreateDocumentOutcome
import com.andyvale.notetaking.core.contracts.DeleteFolderOutcome
import com.andyvale.notetaking.core.contracts.DocumentRepository
import com.andyvale.notetaking.core.contracts.LibraryMutationOutcome
import com.andyvale.notetaking.core.document.DocumentElement
import com.andyvale.notetaking.core.document.DocumentFactory
import com.andyvale.notetaking.core.document.NativePoint
import com.andyvale.notetaking.core.document.NoteDocument
import com.andyvale.notetaking.core.document.NoteLayer
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/** Actual Android drag sessions, confined to synthetic folders in the separate proof application. */
@HiltAndroidTest
class LibraryBatchDragTest {
    @get:Rule(order = 0) val hilt = HiltAndroidRule(this)
    @get:Rule(order = 1) val compose = createAndroidComposeRule<MainActivity>()
    @javax.inject.Inject lateinit var repository: DocumentRepository
    private var workspaceId: String? = null

    @Before fun inject() {
        check(InstrumentationRegistry.getInstrumentation().targetContext.packageName.endsWith(".xoppexportproof")) {
            "Batch-drag device tests require the isolated export-proof application."
        }
        hilt.inject()
    }

    @After fun removeOnlyOwnedFixture() {
        workspaceId?.let { id ->
            runBlocking {
                assertTrue(repository.deleteFolder(id, confirmNonEmpty = true) is DeleteFolderOutcome.Deleted)
            }
        }
    }

    @Test fun selectedFolderAndNotesMoveTogetherIntoFolderAndBackThroughParent() {
        val fixture = fixture()
        openWorkspace(fixture)
        holdToSelect("folder_${fixture.movingFolder}")
        compose.onNodeWithTag("note_${fixture.firstNote}").performTouchInput { click() }
        compose.onNodeWithTag("note_${fixture.secondNote}").performTouchInput { click() }
        compose.onNodeWithText("3 selected").assertIsDisplayed()
        val preview = java.io.File(compose.activity.cacheDir, "batch-move-selection.png")
        preview.outputStream().use { output -> compose.onRoot().captureToImage().asAndroidBitmap().compress(android.graphics.Bitmap.CompressFormat.PNG, 100, output) }

        dragIcon("note_${fixture.firstNote}", "folder_${fixture.destination}")
        awaitPlacement(fixture, fixture.destination)
        compose.onNodeWithTag("selection_toolbar").assertDoesNotExist()
        compose.onNodeWithTag("folder_${fixture.movingFolder}").assertDoesNotExist()
        compose.onNodeWithTag("note_${fixture.firstNote}").assertDoesNotExist()
        compose.onNodeWithTag("note_${fixture.secondNote}").assertDoesNotExist()
        assertPreserved(fixture)

        compose.onNodeWithTag("folder_${fixture.destination}").performClick()
        compose.onNodeWithTag("parent_folder").assertIsDisplayed()
        holdToSelect("note_${fixture.firstNote}")
        compose.onNodeWithTag("select_all").performClick()
        compose.onNodeWithText("3 selected").assertIsDisplayed()
        dragIcon("folder_${fixture.movingFolder}", "parent_folder")
        awaitPlacement(fixture, fixture.workspace)
        compose.onNodeWithTag("selection_toolbar").assertDoesNotExist()
        compose.onNodeWithTag("parent_folder").performClick()
        compose.onNodeWithTag("folder_${fixture.movingFolder}").assertIsDisplayed()
        compose.onNodeWithTag("note_${fixture.firstNote}").assertIsDisplayed()
        compose.onNodeWithTag("note_${fixture.secondNote}").assertIsDisplayed()

        // Recreate the actual activity and refresh the durable hierarchy, not just the tile positions.
        compose.activityRule.scenario.recreate()
        runBlocking { repository.refresh() }
        awaitPlacement(fixture, fixture.workspace)
        assertPreserved(fixture)
    }

    @Test fun browsingHoldAndDragMovesOnlyTheInitiatingNote() {
        val fixture = fixture()
        openWorkspace(fixture)
        compose.onNodeWithTag("selection_toolbar").assertDoesNotExist()

        // Continue the very first browsing contact into a drag without releasing to select first.
        dragIcon("note_${fixture.firstNote}", "folder_${fixture.destination}")
        compose.waitUntil(10_000) {
            repository.libraryState.value.documents.single { it.summary.id == fixture.firstNote }.folderId == fixture.destination
        }
        compose.onNodeWithTag("selection_toolbar").assertDoesNotExist()
        val state = repository.libraryState.value
        assertEquals(fixture.workspace, state.folders.single { it.id == fixture.movingFolder }.parentId)
        assertEquals(fixture.movingFolder, state.folders.single { it.id == fixture.nestedFolder }.parentId)
        assertEquals(fixture.nestedFolder, state.documents.single { it.summary.id == fixture.nestedNote }.folderId)
        assertEquals(fixture.workspace, state.documents.single { it.summary.id == fixture.secondNote }.folderId)
        assertEquals(fixture.workspace, state.documents.single { it.summary.id == fixture.unselectedNote }.folderId)
        assertPreserved(fixture)
    }

    @Test fun canceledAndInvalidNativeDragsKeepTheWholeSelectionAndEveryPlacement() {
        val fixture = fixture()
        openWorkspace(fixture)
        holdToSelect("folder_${fixture.movingFolder}")
        compose.onNodeWithTag("note_${fixture.firstNote}").performTouchInput { click() }
        compose.onNodeWithText("2 selected").assertIsDisplayed()

        dragIcon("note_${fixture.firstNote}", "folder_${fixture.destination}", cancel = true)
        compose.onNodeWithText("2 selected").assertIsDisplayed()
        compose.onNodeWithTag("folder_${fixture.movingFolder}").assertIsSelected()
        compose.onNodeWithTag("note_${fixture.firstNote}").assertIsSelected()
        assertPlacement(fixture, fixture.workspace)

        // The selected folder is part of the payload, so it cannot be a destination for that group.
        dragIcon("note_${fixture.firstNote}", "folder_${fixture.movingFolder}")
        compose.onNodeWithText("2 selected").assertIsDisplayed()
        compose.onNodeWithTag("folder_${fixture.movingFolder}").assertIsSelected()
        compose.onNodeWithTag("note_${fixture.firstNote}").assertIsSelected()
        assertPlacement(fixture, fixture.workspace)
        assertPreserved(fixture)
    }

    private data class Fixture(
        val workspace: String,
        val movingFolder: String,
        val destination: String,
        val nestedFolder: String,
        val firstNote: String,
        val secondNote: String,
        val nestedNote: String,
        val unselectedNote: String,
        val originalNotes: Map<String, NoteDocument>,
    )

    private fun fixture(): Fixture = runBlocking {
        val suffix = UUID.randomUUID().toString().take(8)
        suspend fun folder(name: String, parent: String?): String {
            assertEquals(LibraryMutationOutcome.Completed, repository.createFolder("$name $suffix", parent))
            return repository.libraryState.value.folders.single { it.name == "$name $suffix" && it.parentId == parent }.id
        }
        suspend fun note(name: String, parent: String): String {
            val id = UUID.randomUUID().toString()
            val blank = DocumentFactory.blankA4(id, "$id-page", "$id-layer", 0)
            val stroke = DocumentElement.NativeStroke("$id-stroke", listOf(NativePoint(20f, 30f), NativePoint(80f, 50f)),
                3f, emptyList(), 0xff123456L, false)
            val document = blank.copy(title = "$name $suffix", pages = listOf(blank.pages.single().copy(
                layers = listOf(NoteLayer("$id-layer", listOf(stroke))))))
            assertTrue(repository.importDocument(document, parent) is CreateDocumentOutcome.Created)
            return id
        }
        val workspace = folder("Batch workspace", null)
        workspaceId = workspace
        val moving = folder("A moving folder", workspace)
        val destination = folder("Z target", workspace)
        val nested = folder("Nested folder", moving)
        val first = note("First selected note", workspace)
        val second = note("Second selected note", workspace)
        val nestedNote = note("Nested note", nested)
        val unselected = note("Unselected note", workspace)
        Fixture(workspace, moving, destination, nested, first, second, nestedNote, unselected,
            listOf(first, second, nestedNote, unselected).associateWith { checkNotNull(repository.durableSnapshot(it)) })
    }

    private fun openWorkspace(fixture: Fixture) {
        compose.waitUntil(10_000) { compose.onAllNodesWithTag("library_grid").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("library_grid").performScrollToNode(hasTestTag("folder_${fixture.workspace}"))
        compose.onNodeWithTag("folder_${fixture.workspace}").performClick()
        compose.onNodeWithTag("folder_${fixture.movingFolder}").assertIsDisplayed()
    }

    private fun holdToSelect(tag: String) {
        compose.onNodeWithTag(tag).performTouchInput { down(center) }
        compose.mainClock.advanceTimeBy(1_000)
        compose.onNodeWithTag("selection_toolbar").assertIsDisplayed()
        compose.onNodeWithTag(tag).performTouchInput { up() }
        compose.onNodeWithTag(tag).assertIsSelected()
    }

    private fun awaitPlacement(fixture: Fixture, destination: String) {
        compose.waitUntil(10_000) {
            val state = repository.libraryState.value
            state.folders.single { it.id == fixture.movingFolder }.parentId == destination &&
                state.documents.filter { it.summary.id in setOf(fixture.firstNote, fixture.secondNote) }
                    .let { it.size == 2 && it.all { note -> note.folderId == destination } }
        }
        assertPlacement(fixture, destination)
    }

    private fun assertPlacement(fixture: Fixture, destination: String) {
        val state = repository.libraryState.value
        assertEquals(destination, state.folders.single { it.id == fixture.movingFolder }.parentId)
        assertEquals(fixture.movingFolder, state.folders.single { it.id == fixture.nestedFolder }.parentId)
        assertEquals(fixture.nestedFolder, state.documents.single { it.summary.id == fixture.nestedNote }.folderId)
        for (id in listOf(fixture.firstNote, fixture.secondNote)) {
            assertEquals(destination, state.documents.single { it.summary.id == id }.folderId)
        }
        assertEquals(fixture.workspace, state.documents.single { it.summary.id == fixture.unselectedNote }.folderId)
    }

    private fun assertPreserved(fixture: Fixture) = runBlocking {
        for ((id, before) in fixture.originalNotes) assertEquals(before, repository.durableSnapshot(id))
    }

    private fun dragIcon(sourceTag: String, targetTag: String, cancel: Boolean = false) {
        val from = compose.onNodeWithTag(sourceTag).fetchSemanticsNode().boundsInWindow.center
        val to = compose.onNodeWithTag(targetTag).fetchSemanticsNode().boundsInWindow.center
        val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
        val downTime = SystemClock.uptimeMillis()
        fun send(action: Int, x: Float, y: Float) {
            val event = MotionEvent.obtain(downTime, SystemClock.uptimeMillis(), action, x, y, 0)
            event.source = InputDevice.SOURCE_TOUCHSCREEN
            try { check(automation.injectInputEvent(event, true)) } finally { event.recycle() }
        }
        send(MotionEvent.ACTION_DOWN, from.x, from.y)
        compose.mainClock.advanceTimeBy(1_000)
        // Native events also carry wall-clock uptime; wait through the real platform hold threshold.
        SystemClock.sleep(650)
        val delta = to - from
        val step = delta / delta.getDistance() * 40f
        send(MotionEvent.ACTION_MOVE, from.x + step.x, from.y + step.y)
        SystemClock.sleep(100)
        if (cancel) {
            InstrumentationRegistry.getInstrumentation().runOnMainSync { compose.activity.window.decorView.cancelDragAndDrop() }
            send(MotionEvent.ACTION_CANCEL, from.x + step.x, from.y + step.y)
        } else {
            send(MotionEvent.ACTION_MOVE, to.x, to.y)
            SystemClock.sleep(100)
            send(MotionEvent.ACTION_UP, to.x, to.y)
        }
        compose.waitForIdle()
    }
}
