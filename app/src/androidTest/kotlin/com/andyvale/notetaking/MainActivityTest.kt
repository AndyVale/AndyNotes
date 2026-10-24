package com.andyvale.notetaking

import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.click
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performTextInput
import androidx.test.espresso.Espresso.pressBack
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import android.os.SystemClock
import android.view.MotionEvent
import android.view.InputDevice
import androidx.compose.ui.test.SemanticsMatcher
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@HiltAndroidTest
@RunWith(AndroidJUnit4::class)
class MainActivityTest {
    @javax.inject.Inject
    lateinit var editorPreferences: com.andyvale.notetaking.core.contracts.EditorPreferencesRepository

    @get:Rule(order = 0)
    val hiltRule = HiltAndroidRule(this)

    @get:Rule(order = 1)
    val composeRule = createAndroidComposeRule<MainActivity>()

    @Before
    fun setUp() {
        hiltRule.inject()
    }

    @Test
    fun appLaunchesWithPrivateLibrary() {
        composeRule
            .onNodeWithText("Notes")
            .assertIsDisplayed()
    }

    @Test
    fun navigationStateSurvivesActivityRecreation() {
        composeRule.onNodeWithContentDescription("About").performClick()
        composeRule.onNodeWithText("About this build").assertIsDisplayed()

        composeRule.activityRule.scenario.recreate()

        composeRule.onNodeWithText("About this build").assertIsDisplayed()
    }

    @Test
    fun createBlankNote_closeAndReopen() {
        val noteName = "Reopen test ${System.nanoTime()}"
        composeRule.onNodeWithText("New Note").performClick()
        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithTag("pen_tool").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Saved · revision 0").assertIsDisplayed()
        renameOpenNote(noteName)

        composeRule.onNodeWithText("Back").performClick()
        val openMatcher = hasContentDescription("Open note $noteName")
        composeRule.onNodeWithTag("library_grid").performScrollToNode(openMatcher)
        composeRule.onNode(openMatcher).performClick()
        composeRule.onNodeWithTag("pen_tool").assertIsDisplayed()
        composeRule.onNodeWithText("Saved · revision 1").assertIsDisplayed()
    }

    @Test
    fun createFolder_openAndNavigateBack() {
        val folderName = "Device folder ${System.nanoTime()}"
        composeRule.onNodeWithText("New Folder").performClick()
        composeRule.onNode(hasSetTextAction()).performTextInput(folderName)
        composeRule.onNodeWithText("Create").performClick()
        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithText(folderName).fetchSemanticsNodes().isNotEmpty()
        }

        val folderMatcher = hasContentDescription("Open empty folder $folderName")
        composeRule.onNodeWithTag("library_grid").performScrollToNode(folderMatcher)
        composeRule.onNode(folderMatcher).performClick()
        composeRule.onNodeWithTag("parent_folder").assertIsDisplayed()

        pressBack()

        composeRule.onNodeWithText("Notes").assertIsDisplayed()
    }

    @Test
    fun createNote_deleteWithConfirmation() {
        val noteName = "Deletion test ${System.nanoTime()}"
        composeRule.onNodeWithText("New Note").performClick()
        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithTag("pen_tool").fetchSemanticsNodes().isNotEmpty()
        }
        renameOpenNote(noteName)
        composeRule.onNodeWithText("Back").performClick()
        val deleteMatcher = hasContentDescription("Delete note $noteName")
        composeRule.onNodeWithTag("library_grid").performScrollToNode(deleteMatcher)
        composeRule.onNode(deleteMatcher).performClick()
        composeRule.onNodeWithText("Delete note?").assertIsDisplayed()
        composeRule.onNodeWithText("Delete note").performClick()
        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodes(deleteMatcher).fetchSemanticsNodes().isEmpty()
        }
    }

    @Test
    fun addPage_changePaper_deleteUndoAndReopen() {
        val noteName = "Pages test ${System.nanoTime()}"
        composeRule.onNodeWithText("New Note").performClick()
        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithText("1/1").fetchSemanticsNodes().isNotEmpty()
        }

        composeRule.onNodeWithTag("add_page").performClick()
        composeRule.onNodeWithText("2/2").assertIsDisplayed()
        composeRule.onNodeWithTag("paper_settings").performClick()
        composeRule.onNodeWithText("Squares").performClick()
        composeRule.onNodeWithText("This page").performClick()
        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithText("Saved · revision 2").fetchSemanticsNodes().isNotEmpty()
        }

        composeRule.onNodeWithTag("delete_page").performClick()
        composeRule.onNodeWithText("1/1").assertIsDisplayed()
        composeRule.onNodeWithTag("undo").performClick()
        composeRule.onNodeWithText("2/2").assertIsDisplayed()
        composeRule.onNodeWithTag("paper_settings").performClick()
        composeRule.onNodeWithText("Squares").assertIsSelected()
        composeRule.onNodeWithText("Cancel").performClick()
        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithText("Saved · revision 4").fetchSemanticsNodes().isNotEmpty()
        }

        renameOpenNote(noteName)
        composeRule.onNodeWithText("Back").performClick()
        val openMatcher = hasContentDescription("Open note $noteName")
        composeRule.onNodeWithTag("library_grid").performScrollToNode(openMatcher)
        composeRule.onNode(openMatcher).performClick()
        composeRule.onNodeWithText("1/2").assertIsDisplayed()
        composeRule.onNodeWithTag("next_page").performClick()
        composeRule.onNodeWithTag("paper_settings").performClick()
        composeRule.onNodeWithText("Squares").assertIsSelected()
        composeRule.onNodeWithText("Cancel").performClick()
    }
    @Test
    fun mixedSelectionConfirmsNestedContentsAndDeletionSurvivesReopen() {
        val suffix = System.nanoTime()
        val workspace = "Selection workspace $suffix"
        val deleting = "Selected folder $suffix"
        val keeping = "Keep folder $suffix"
        val note = "Selected note $suffix"
        createLibraryFolder(workspace)
        composeRule.onNodeWithContentDescription("Open empty folder $workspace").performClick()
        createLibraryFolder(deleting)
        composeRule.onNodeWithContentDescription("Open empty folder $deleting").performClick()
        createLibraryFolder("Nested test folder")
        composeRule.onNodeWithText("New Note").performClick()
        composeRule.waitUntil(10_000) { composeRule.onAllNodesWithTag("ink_surface").fetchSemanticsNodes().isNotEmpty() }
        composeRule.onNodeWithText("Back").performClick()
        composeRule.onNodeWithTag("parent_folder").performClick()
        createLibraryFolder(keeping)
        composeRule.onNodeWithText("New Note").performClick()
        composeRule.waitUntil(10_000) { composeRule.onAllNodesWithTag("ink_surface").fetchSemanticsNodes().isNotEmpty() }
        renameOpenNote(note)
        composeRule.onNodeWithText("Back").performClick()
        composeRule.onNodeWithContentDescription("Open folder $deleting with contents").performTouchInput { longClick() }
        composeRule.onNodeWithText("1 selected").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Open note $note").performTouchInput { click() }
        composeRule.onNodeWithText("2 selected").assertIsDisplayed()
        composeRule.onNodeWithTag("delete_selected").performClick()
        composeRule.onNodeWithText("Delete 2 selected items, including 2 notes and 2 folders? Folder contents are included. This cannot be undone.").assertIsDisplayed()
        pressBack()
        composeRule.onNodeWithText("2 selected").assertIsDisplayed()
        composeRule.onNodeWithTag("delete_selected").performClick()
        composeRule.onNodeWithTag("confirm_delete_selected").performClick()
        composeRule.waitUntil(10_000) { composeRule.onAllNodesWithTag("selection_toolbar").fetchSemanticsNodes().isEmpty() }
        composeRule.onNodeWithContentDescription("Open empty folder $keeping").assertIsDisplayed()
        composeRule.onNodeWithText(deleting).assertDoesNotExist()
        composeRule.onNodeWithText(note).assertDoesNotExist()
        composeRule.onNodeWithTag("parent_folder").performClick()
        composeRule.activityRule.scenario.recreate()
        composeRule.waitUntil(10_000) { composeRule.onAllNodesWithTag("library_grid").fetchSemanticsNodes().isNotEmpty() }
        composeRule.onNodeWithTag("library_grid").performScrollToNode(hasContentDescription("Open folder $workspace with contents"))
        composeRule.onNodeWithContentDescription("Open folder $workspace with contents").performClick()
        composeRule.onNodeWithContentDescription("Open empty folder $keeping").assertIsDisplayed()
        composeRule.onNodeWithText(deleting).assertDoesNotExist()
        composeRule.onNodeWithText(note).assertDoesNotExist()
    }

    @Test
    fun selectionSwipeShrinksRangeAndBackOrParentClearsCurrentFolderSelection() {
        val suffix = System.nanoTime()
        val workspace = "Range workspace $suffix"
        createLibraryFolder(workspace)
        composeRule.onNodeWithContentDescription("Open empty folder $workspace").performClick()
        val names = (0..4).map { "Range $it" }
        names.forEach(::createLibraryFolder)
        composeRule.onNodeWithContentDescription("Open empty folder ${names[0]}").performTouchInput { down(center) }
        composeRule.mainClock.advanceTimeBy(700)
        composeRule.onNodeWithText("1 selected").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Open empty folder ${names[0]}").performTouchInput { up() }
        val grid = composeRule.onNodeWithTag("library_grid").fetchSemanticsNode().boundsInRoot
        val start = composeRule.onNodeWithContentDescription("Open empty folder ${names[2]}").fetchSemanticsNode().boundsInRoot.center - grid.topLeft
        val end = composeRule.onNodeWithContentDescription("Open empty folder ${names[4]}").fetchSemanticsNode().boundsInRoot.center - grid.topLeft
        composeRule.onNodeWithTag("library_grid").performTouchInput { down(start); moveTo(end, 150) }
        composeRule.onNodeWithText("4 selected").assertIsDisplayed()
        composeRule.onNodeWithTag("library_grid").performTouchInput { moveTo(start, 150); up() }
        composeRule.onNodeWithText("2 selected").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Open empty folder ${names[0]}").performTouchInput { click() }
        composeRule.onNodeWithText("1 selected").assertIsDisplayed()
        composeRule.onNodeWithTag("select_all").performClick()
        composeRule.onNodeWithText("5 selected").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Open empty folder ${names[0]}").performTouchInput { click() }
        composeRule.onNodeWithText("4 selected").assertIsDisplayed()
        pressBack()
        composeRule.onNodeWithTag("selection_toolbar").assertDoesNotExist()
        composeRule.onNodeWithText(workspace).assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Open empty folder ${names[2]}").performTouchInput { longClick() }
        composeRule.onNodeWithTag("parent_folder").performClick()
        composeRule.onNodeWithTag("selection_toolbar").assertDoesNotExist()
        composeRule.onNodeWithContentDescription("Open folder $workspace with contents").performClick()
        composeRule.onNodeWithTag("selection_toolbar").assertDoesNotExist()
    }

    private fun createLibraryFolder(name: String) {
        composeRule.onNodeWithText("New Folder").performClick()
        composeRule.onNode(hasSetTextAction()).performTextInput(name)
        composeRule.onNodeWithTag("confirm_create_folder").performClick()
        composeRule.waitUntil(10_000) {
            composeRule.onAllNodesWithTag("new_folder").fetchSemanticsNodes().any {
                !it.config.contains(androidx.compose.ui.semantics.SemanticsProperties.Disabled)
            }
        }
        composeRule.onNodeWithTag("library_grid").performScrollToNode(androidx.compose.ui.test.hasText(name))
        composeRule.onNodeWithText(name).assertIsDisplayed()
    }

    @Test
    fun nativeLongPressDrags_moveNoteAndFolderIntoFolderAndBackThroughParent() {
        val suffix = System.nanoTime()
        val destination = "Drag target $suffix"
        val source = "Drag source $suffix"
        val note = "Drag note $suffix"
        val workspace = "Drag workspace $suffix"
        createLibraryFolder(workspace)
        composeRule.onNodeWithContentDescription("Open empty folder $workspace").performClick()
        createLibraryFolder(destination)
        createLibraryFolder(source)
        composeRule.onNodeWithText("New Note").performClick()
        composeRule.waitUntil(10_000) { composeRule.onAllNodesWithTag("editor_title").fetchSemanticsNodes().isNotEmpty() }
        renameOpenNote(note)
        composeRule.onNodeWithText("Back").performClick()
        val noteIcon = hasContentDescription("Open note $note")
        val emptySource = hasContentDescription("Open empty folder $source")
        val emptyTarget = hasContentDescription("Open empty folder $destination")
        val fullTarget = hasContentDescription("Open folder $destination with contents")
        dragIcon(noteIcon, emptyTarget)
        composeRule.waitUntil(10_000) { composeRule.onAllNodes(noteIcon).fetchSemanticsNodes().isEmpty() }
        dragIcon(emptySource, fullTarget)
        composeRule.waitUntil(10_000) { composeRule.onAllNodes(emptySource).fetchSemanticsNodes().isEmpty() }
        composeRule.onNode(fullTarget).performClick()
        composeRule.onNodeWithTag("parent_folder").assertIsDisplayed()
        composeRule.onNode(noteIcon).assertIsDisplayed()
        composeRule.onNode(emptySource).assertIsDisplayed()
        val parent = hasContentDescription("Open parent folder")
        dragIcon(noteIcon, parent)
        composeRule.waitUntil(10_000) { composeRule.onAllNodes(noteIcon).fetchSemanticsNodes().isEmpty() }
        dragIcon(emptySource, parent)
        composeRule.waitUntil(10_000) { composeRule.onAllNodes(emptySource).fetchSemanticsNodes().isEmpty() }
        composeRule.onNode(parent).performClick()
        composeRule.onNode(noteIcon).assertIsDisplayed()
        composeRule.onNode(emptySource).assertIsDisplayed()
        composeRule.onNode(emptyTarget).assertIsDisplayed()
    }

    @Test
    fun windowTwoFingerDoubleTapUndoesPageAfterThreeFingerCancellation() {
        composeRule.onNodeWithText("New Note").performClick()
        composeRule.waitUntil(10_000) { composeRule.onAllNodesWithTag("ink_surface").fetchSemanticsNodes().isNotEmpty() }
        composeRule.onNodeWithTag("add_page").performClick()
        for (contacts in listOf(3, 2)) {
            composeRule.onNodeWithText("2/2").assertIsDisplayed()
            val center = composeRule.onNodeWithTag("ink_surface").fetchSemanticsNode().boundsInWindow.center
            val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
            fun tap() {
                val down = SystemClock.uptimeMillis()
                fun send(action: Int, count: Int) {
                    val properties = Array(count) { i -> MotionEvent.PointerProperties().apply {
                        id = i; toolType = MotionEvent.TOOL_TYPE_FINGER
                    } }
                    val coords = Array(count) { i -> MotionEvent.PointerCoords().apply {
                        x = center.x + (i - 1) * 30f; y = center.y; pressure = 0.6f; size = 0.1f
                    } }
                    val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, count,
                        properties, coords, 0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0)
                    try { check(automation.injectInputEvent(event, true)) } finally { event.recycle() }
                }
                send(MotionEvent.ACTION_DOWN, 1)
                for (i in 1 until contacts) {
                    SystemClock.sleep(120)
                    send(MotionEvent.ACTION_POINTER_DOWN or (i shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), i + 1)
                }
                SystemClock.sleep(30)
                for (i in contacts - 1 downTo 1) {
                    send(MotionEvent.ACTION_POINTER_UP or (i shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), i + 1)
                }
                send(MotionEvent.ACTION_UP, 1)
            }
            tap(); SystemClock.sleep(120); tap()
            if (contacts == 3) composeRule.onNodeWithText("2/2").assertIsDisplayed()
            else composeRule.waitUntil(10_000) { composeRule.onAllNodesWithText("1/1").fetchSemanticsNodes().isNotEmpty() }
        }
    }

    @Test
    fun paperTargetsApplyAtomicallyAndFuturePresetSurvivesReopening() {
        val name = "Paper settings test ${System.nanoTime()}"
        composeRule.onNodeWithText("New Note").performClick()
        composeRule.waitUntil(10_000) { composeRule.onAllNodesWithTag("ink_surface").fetchSemanticsNodes().isNotEmpty() }
        renameOpenNote(name)
        fun chooseFormat(format: String) {
            composeRule.onNodeWithTag("paper_settings").performClick()
            composeRule.onNodeWithTag("paper_format").performClick()
            composeRule.onNodeWithTag("paper_format_$format").performClick()
        }
        chooseFormat("A5")
        composeRule.onNodeWithTag("apply_paper_FUTURE_PAGES").performClick()
        composeRule.onNodeWithText("1/1").assertIsDisplayed()
        composeRule.onNodeWithTag("add_page").performClick()
        composeRule.onNodeWithText("2/2").assertIsDisplayed()
        chooseFormat("LETTER")
        composeRule.onNodeWithTag("paper_landscape").performClick()
        composeRule.onNodeWithTag("apply_paper_ALL_PAGES").performClick()
        composeRule.onNodeWithTag("undo").performClick()
        composeRule.onNodeWithTag("paper_settings").performClick()
        composeRule.onNodeWithText("Page size: A5").assertIsDisplayed()
        composeRule.onNodeWithText("Cancel").performClick()
        composeRule.waitUntil(10_000) { composeRule.onAllNodesWithText("Saved · revision 5").fetchSemanticsNodes().isNotEmpty() }
        composeRule.onNodeWithText("Back").performClick()
        val icon = hasContentDescription("Open note $name")
        composeRule.onNodeWithTag("library_grid").performScrollToNode(icon)
        composeRule.onNode(icon).performClick()
        composeRule.waitUntil(10_000) { composeRule.onAllNodesWithTag("ink_surface").fetchSemanticsNodes().isNotEmpty() }
        composeRule.onNodeWithTag("paper_settings").performClick()
        composeRule.onNodeWithText("Page size: A4").assertIsDisplayed()
        composeRule.onNodeWithText("Cancel").performClick()
        composeRule.onNodeWithTag("add_page").performClick()
        composeRule.onNodeWithText("2/3").assertIsDisplayed()
        composeRule.onNodeWithTag("paper_settings").performClick()
        composeRule.onNodeWithText("Page size: A5").assertIsDisplayed()
        composeRule.onNodeWithTag("paper_format").performClick()
        composeRule.onNodeWithTag("paper_format_A6").performClick()
        composeRule.onNodeWithTag("apply_paper_CURRENT_PAGE").performClick()
        composeRule.onNodeWithTag("previous_page").performClick()
        composeRule.onNodeWithTag("paper_settings").performClick()
        composeRule.onNodeWithText("Page size: A4").assertIsDisplayed()
        composeRule.onNodeWithTag("apply_paper_ALL_PAGES").performClick()
        composeRule.onNodeWithContentDescription("Paper settings. Next page: Blank, 210 × 297 mm").assertIsDisplayed()
        composeRule.waitUntil(10_000) { composeRule.onAllNodesWithText("Saved · revision 8").fetchSemanticsNodes().isNotEmpty() }
        composeRule.onNodeWithText("Back").performClick()
        composeRule.onNodeWithTag("library_grid").performScrollToNode(icon)
        composeRule.onNode(icon).performClick()
        composeRule.waitUntil(10_000) { composeRule.onAllNodesWithTag("ink_surface").fetchSemanticsNodes().isNotEmpty() }
        composeRule.onNodeWithTag("add_page").performClick()
        composeRule.onNodeWithTag("paper_settings").performClick()
        composeRule.onNodeWithText("Page size: A4").assertIsDisplayed()
        composeRule.onNodeWithText("Cancel").performClick()
    }

    @Test
    fun windowPenMenuDismissesAndFirstStylusStrokeSaves() {
        composeRule.onNodeWithText("New Note").performClick()
        composeRule.waitUntil(10_000) { composeRule.onAllNodesWithTag("ink_surface").fetchSemanticsNodes().isNotEmpty() }
        composeRule.onNodeWithTag("pen_tool").performTouchInput { longClick() }
        composeRule.onNodeWithTag("tool_menu").assertIsDisplayed()
        // Back closes a tool menu rather than navigating out of the note.
        InstrumentationRegistry.getInstrumentation().uiAutomation.performGlobalAction(
            android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK)
        composeRule.waitUntil(5_000) { composeRule.onAllNodesWithTag("tool_menu").fetchSemanticsNodes().isEmpty() }
        composeRule.onNodeWithTag("pen_tool").performTouchInput { longClick() }
        composeRule.onNodeWithTag("tool_menu").assertIsDisplayed()
        val center = composeRule.onNodeWithTag("ink_surface").fetchSemanticsNode().boundsInWindow.center
        val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
        val down = SystemClock.uptimeMillis()
        fun send(action: Int, dx: Float) {
            val properties = arrayOf(MotionEvent.PointerProperties().apply { id = 0; toolType = MotionEvent.TOOL_TYPE_STYLUS })
            val coords = arrayOf(MotionEvent.PointerCoords().apply { x = center.x + dx; y = center.y; pressure = 0.7f })
            val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, 1, properties, coords,
                0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_STYLUS, 0)
            try { check(automation.injectInputEvent(event, true)) } finally { event.recycle() }
        }
        send(MotionEvent.ACTION_DOWN, -40f)
        SystemClock.sleep(30)
        send(MotionEvent.ACTION_MOVE, 0f)
        SystemClock.sleep(30)
        send(MotionEvent.ACTION_UP, 40f)
        composeRule.waitUntil(10_000) {
            composeRule.onAllNodesWithText("Saved · revision 1").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("tool_menu").assertDoesNotExist()
        composeRule.onNodeWithText("1/1").assertIsDisplayed()
    }

    @Test
    fun menuIgnoresHeldAndCanceledContactsButAcceptsShortTap() {
        composeRule.onNodeWithText("New Note").performClick()
        composeRule.waitUntil(10_000) { composeRule.onAllNodesWithTag("ink_surface").fetchSemanticsNodes().isNotEmpty() }
        composeRule.onNodeWithTag("pen_tool").performTouchInput { longClick() }
        val canvas = composeRule.onNodeWithTag("ink_surface").fetchSemanticsNode().boundsInWindow
        val x = canvas.center.x
        val y = canvas.bottom - 80f
        val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
        var down = 0L
        fun send(action: Int, flags: Int = 0) {
            if (action == MotionEvent.ACTION_DOWN) down = SystemClock.uptimeMillis()
            val properties = arrayOf(MotionEvent.PointerProperties().apply { id = 7; toolType = MotionEvent.TOOL_TYPE_FINGER })
            val coordinates = arrayOf(MotionEvent.PointerCoords().apply { this.x = x; this.y = y; touchMajor = 60f; pressure = 1f })
            val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, 1, properties, coordinates,
                0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, flags)
            try { check(automation.injectInputEvent(event, true)) } finally { event.recycle() }
        }
        send(MotionEvent.ACTION_DOWN)
        composeRule.onNodeWithTag("tool_menu").assertIsDisplayed()
        SystemClock.sleep(android.view.ViewConfiguration.getLongPressTimeout().toLong() + 50)
        send(MotionEvent.ACTION_UP)
        composeRule.onNodeWithTag("tool_menu").assertIsDisplayed()
        send(MotionEvent.ACTION_DOWN)
        send(MotionEvent.ACTION_UP, MotionEvent.FLAG_CANCELED)
        composeRule.onNodeWithTag("tool_menu").assertIsDisplayed()
        send(MotionEvent.ACTION_DOWN)
        SystemClock.sleep(40)
        send(MotionEvent.ACTION_UP)
        composeRule.onNodeWithTag("tool_menu").assertDoesNotExist()
        // Blank toolbar space follows the same release-only rule.
        composeRule.onNodeWithTag("eraser_tool").performTouchInput { longClick() }
        composeRule.onNodeWithTag("save_status").performTouchInput {
            down(center)
            advanceEventTime(android.view.ViewConfiguration.getLongPressTimeout().toLong() + 50)
            up()
        }
        composeRule.onNodeWithTag("tool_menu").assertIsDisplayed()
        composeRule.onNodeWithTag("save_status").performTouchInput { click() }
        composeRule.onNodeWithTag("tool_menu").assertDoesNotExist()
    }

    @Test
    fun zoomPanAndLiveInkNeverPaintOverToolbar() {
        composeRule.onNodeWithText("New Note").performClick()
        composeRule.waitUntil(10_000) { composeRule.onAllNodesWithTag("ink_surface").fetchSemanticsNodes().isNotEmpty() }
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val automation = instrumentation.uiAutomation
        automation.waitForIdle(300, 5_000)
        val toolbar = composeRule.onNodeWithTag("editor_toolbar").fetchSemanticsNode().boundsInWindow
        val canvas = composeRule.onNodeWithTag("ink_surface").fetchSemanticsNode().boundsInWindow
        fun toolbarPixels(): IntArray {
            val bitmap = requireNotNull(automation.takeScreenshot())
            val width = toolbar.width.toInt()
            val height = toolbar.height.toInt()
            return IntArray(width * height).also {
                bitmap.getPixels(it, 0, width, toolbar.left.toInt(), toolbar.top.toInt(), width, height)
                bitmap.recycle()
            }
        }
        val before = toolbarPixels()
        fun canvasEdgePixel(): Int {
            val bitmap = requireNotNull(automation.takeScreenshot())
            return bitmap.getPixel(canvas.left.toInt() + 2, canvas.center.y.toInt()).also { bitmap.recycle() }
        }
        val unzoomedEdge = canvasEdgePixel()
        var down = SystemClock.uptimeMillis()
        fun fingers(action: Int, span: Float, dy: Float = 0f, dx: Float = 0f) {
            val count = if (action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_UP) 1 else 2
            val props = Array(count) { i -> MotionEvent.PointerProperties().apply { id = i; toolType = MotionEvent.TOOL_TYPE_FINGER } }
            val coords = Array(count) { i -> MotionEvent.PointerCoords().apply {
                x = canvas.center.x + dx + if (i == 0) -span else span
                y = canvas.center.y + dy
                pressure = 1f
            } }
            val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, count, props, coords,
                0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0)
            try { check(automation.injectInputEvent(event, true)) } finally { event.recycle() }
        }
        repeat(4) {
            down = SystemClock.uptimeMillis()
            fingers(MotionEvent.ACTION_DOWN, 20f)
            fingers(MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), 20f)
            for (step in 1..10) {
                SystemClock.sleep(16)
                fingers(MotionEvent.ACTION_MOVE, 20f + step * (canvas.width * 0.4f - 20f) / 10)
            }
            fingers(MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), canvas.width * 0.4f)
            fingers(MotionEvent.ACTION_UP, canvas.width * 0.4f)
        }
        automation.waitForIdle(300, 5_000)
        org.junit.Assert.assertNotEquals("Pinch must visibly enlarge the page", unzoomedEdge, canvasEdgePixel())
        for ((horizontal, vertical) in listOf(-1f to 0f, 1f to 0f, 0f to -1f, 0f to 1f)) {
            down = SystemClock.uptimeMillis()
            fingers(MotionEvent.ACTION_DOWN, 40f)
            fingers(MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), 40f)
            for (step in 1..5) {
                SystemClock.sleep(16)
                fingers(MotionEvent.ACTION_MOVE, 40f, vertical * step * canvas.height * 0.07f, horizontal * step * canvas.width * 0.07f)
            }
            fingers(MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), 40f, vertical * canvas.height * 0.35f, horizontal * canvas.width * 0.35f)
            fingers(MotionEvent.ACTION_UP, 40f, vertical * canvas.height * 0.35f, horizontal * canvas.width * 0.35f)
            automation.waitForIdle(300, 5_000)
            org.junit.Assert.assertArrayEquals(before, toolbarPixels())
        }
        down = SystemClock.uptimeMillis()
        fun pen(action: Int) {
            val props = arrayOf(MotionEvent.PointerProperties().apply { id = 0; toolType = MotionEvent.TOOL_TYPE_STYLUS })
            val coords = arrayOf(MotionEvent.PointerCoords().apply { x = canvas.center.x; y = canvas.top + 1f; pressure = 1f })
            val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, 1, props, coords,
                0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_STYLUS, 0)
            try { check(automation.injectInputEvent(event, true)) } finally { event.recycle() }
        }
        pen(MotionEvent.ACTION_DOWN)
        try {
            SystemClock.sleep(100)
            org.junit.Assert.assertArrayEquals(before, toolbarPixels())
        } finally { pen(MotionEvent.ACTION_CANCEL) }
        composeRule.onNodeWithTag("pen_tool").performTouchInput { longClick() }
        composeRule.onNodeWithTag("tool_menu").assertIsDisplayed()
    }

    @Test
    fun windowClipboardRecolorsOnlyCopiesAndPastesAcrossNotesWithoutChangingPenPreferences() {
        val name="Clipboard review ${System.nanoTime()}"
        composeRule.onNodeWithText("New Note").performClick()
        composeRule.waitUntil(10_000) { composeRule.onAllNodesWithTag("ink_surface").fetchSemanticsNodes().isNotEmpty() }
        renameOpenNote(name)
        fun saved(revision:Int) { composeRule.waitUntil(10_000) {
            composeRule.onAllNodesWithText("Saved · revision $revision").fetchSemanticsNodes().isNotEmpty()
        } }
        saved(1)
        val automation=InstrumentationRegistry.getInstrumentation().uiAutomation
        fun settled() {
            composeRule.waitUntil(5_000) { !composeRule.activity.window.decorView.rootWindowInsets.isVisible(android.view.WindowInsets.Type.ime()) }
            automation.waitForIdle(300,5_000)
        }
        settled()
        val center=composeRule.onNodeWithTag("ink_surface").fetchSemanticsNode().boundsInWindow.center
        fun send(action:Int,point:androidx.compose.ui.geometry.Offset,down:Long) {
            val props=arrayOf(MotionEvent.PointerProperties().apply { id=0;toolType=MotionEvent.TOOL_TYPE_STYLUS })
            val coords=arrayOf(MotionEvent.PointerCoords().apply { x=point.x;y=point.y;pressure=0.7f })
            val event=MotionEvent.obtain(down,SystemClock.uptimeMillis(),action,1,props,coords,0,0,1f,1f,0,0,InputDevice.SOURCE_STYLUS,0)
            try { check(automation.injectInputEvent(event,true)) } finally { event.recycle() }
        }
        fun gesture(points:List<androidx.compose.ui.geometry.Offset>) {
            val down=SystemClock.uptimeMillis()
            points.forEachIndexed { i,point ->
                send(if(i==0) MotionEvent.ACTION_DOWN else if(i==points.lastIndex) MotionEvent.ACTION_UP else MotionEvent.ACTION_MOVE,point,down)
                SystemClock.sleep(20)
            }
        }
        fun actionNode(name:String)=automation.rootInActiveWindow?.findAccessibilityNodeInfosByText(name)?.firstOrNull()
        fun action(name:String) {
            composeRule.waitUntil(10_000) { actionNode(name)!=null }
            check(requireNotNull(actionNode(name)).performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK))
        }
        gesture(listOf(center.copy(x=center.x-50),center,center.copy(x=center.x+50)));saved(2)
        composeRule.onNodeWithTag("lasso_tool").performClick().assertIsSelected()
        gesture(listOf(center,center))
        action("Copy selected strokes");saved(2)
        action("Duplicate selected strokes");saved(3)
        val penBefore=editorPreferences.penColors.value.colors
        composeRule.onNodeWithTag("pen_tool").performTouchInput { longClick() }
        composeRule.onNodeWithText("Selected strokes · Color").assertIsDisplayed()
        composeRule.onNodeWithTag("custom_color").performScrollTo().performClick()
        composeRule.onNodeWithTag("color_hex").performTextReplacement("7A23BE")
        composeRule.onNodeWithTag("apply_custom_color").performClick()
        saved(4);settled()
        org.junit.Assert.assertEquals(penBefore,editorPreferences.penColors.value.colors)
        // Close the settings without clearing selection, then cut only the new copy.
        composeRule.onNodeWithTag("pen_tool").performClick()
        action("Cut selected strokes");saved(5)
        composeRule.onNodeWithTag("undo").performClick();saved(6)
        composeRule.onNodeWithText("Back").performClick()
        composeRule.onNodeWithText("New Note").performClick()
        composeRule.waitUntil(10_000) { composeRule.onAllNodesWithTag("ink_surface").fetchSemanticsNodes().isNotEmpty() }
        saved(0);settled()
        val destination=composeRule.onNodeWithTag("ink_surface").fetchSemanticsNode().boundsInWindow.center
        val down=SystemClock.uptimeMillis()
        send(MotionEvent.ACTION_DOWN,destination,down)
        SystemClock.sleep(android.view.ViewConfiguration.getLongPressTimeout().toLong()+100)
        composeRule.waitUntil(5_000) { actionNode("Paste strokes")!=null }
        automation.waitForIdle(100,5_000)
        val pasteImage=automation.takeScreenshot()
        try { java.io.File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir,"paste-review.png")
            .outputStream().use { pasteImage.compress(android.graphics.Bitmap.CompressFormat.PNG,100,it) }
        } finally { pasteImage.recycle() }
        send(MotionEvent.ACTION_UP,destination,down)
        saved(0) // Holding Paste must cancel provisional ink rather than commit a dot.
        action("Paste strokes");saved(1)
        composeRule.onNodeWithTag("pen_tool").performTouchInput { longClick() }
        composeRule.onNodeWithText("Selected strokes · Color").assertIsDisplayed()
        org.junit.Assert.assertEquals(penBefore,editorPreferences.penColors.value.colors)
        composeRule.onNodeWithTag("pen_tool").performClick()
        composeRule.onNodeWithTag("undo").performClick();saved(2)
        composeRule.onNodeWithText("Back").performClick()
        composeRule.onNodeWithTag("library_grid").performScrollToNode(hasContentDescription("Open note $name"))
        composeRule.onNodeWithContentDescription("Open note $name").performClick();saved(6);settled()
        composeRule.onNodeWithTag("lasso_tool").performClick().assertIsSelected()
        val reopened=composeRule.onNodeWithTag("ink_surface").fetchSemanticsNode().boundsInWindow.center
        gesture(listOf(reopened.copy(x=reopened.x-120,y=reopened.y-100),reopened.copy(x=reopened.x+120,y=reopened.y+100),reopened.copy(x=reopened.x+120,y=reopened.y+100)))
        composeRule.waitUntil(5_000) { actionNode("Copy selected strokes")!=null }
        composeRule.onNodeWithTag("pen_tool").performTouchInput { longClick() }
        composeRule.onNodeWithText("Selected strokes · Mixed colors").assertIsDisplayed()
        org.junit.Assert.assertEquals(penBefore,editorPreferences.penColors.value.colors)
        val image=automation.takeScreenshot()
        try { java.io.File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir,"clipboard-review.png")
            .outputStream().use { image.compress(android.graphics.Bitmap.CompressFormat.PNG,100,it) }
        } finally { image.recycle() }
    }

    @Test
    fun windowTransformsAreUndoableAndReopenWithReachableControls() {
        val name="Transform review ${System.nanoTime()}"
        composeRule.onNodeWithText("New Note").performClick()
        composeRule.waitUntil(10_000) { composeRule.onAllNodesWithTag("ink_surface").fetchSemanticsNodes().isNotEmpty() }
        renameOpenNote(name)
        fun saved(revision:Int) { composeRule.waitUntil(10_000) {
            composeRule.onAllNodesWithText("Saved · revision $revision").fetchSemanticsNodes().isNotEmpty()
        } }
        saved(1)
        composeRule.waitUntil(5_000) { !composeRule.activity.window.decorView.rootWindowInsets.isVisible(android.view.WindowInsets.Type.ime()) }
        val automation=InstrumentationRegistry.getInstrumentation().uiAutomation
        automation.waitForIdle(300,5_000)
        val center=composeRule.onNodeWithTag("ink_surface").fetchSemanticsNode().boundsInWindow.center
        fun gesture(points:List<Pair<Float,Float>>) {
            val start=SystemClock.uptimeMillis()
            points.forEachIndexed { index,point ->
                val action=when(index) { 0->MotionEvent.ACTION_DOWN;points.lastIndex->MotionEvent.ACTION_UP;else->MotionEvent.ACTION_MOVE }
                val props=arrayOf(MotionEvent.PointerProperties().apply { id=0;toolType=MotionEvent.TOOL_TYPE_STYLUS })
                val coords=arrayOf(MotionEvent.PointerCoords().apply { x=point.first;y=point.second;pressure=0.7f })
                val event=MotionEvent.obtain(start,SystemClock.uptimeMillis(),action,1,props,coords,0,0,1f,1f,0,0,InputDevice.SOURCE_STYLUS,0)
                try { check(automation.injectInputEvent(event,true)) } finally { event.recycle() }
                SystemClock.sleep(20)
            }
        }
        gesture(listOf(center.x-50 to center.y,center.x to center.y,center.x+50 to center.y))
        saved(2)
        composeRule.onNodeWithTag("lasso_tool").performClick().assertIsSelected()
        gesture(listOf(center.x to center.y,center.x to center.y))
        fun node(label:String)=automation.rootInActiveWindow?.findAccessibilityNodeInfosByText(label)?.firstOrNull()
        fun action(label:String) {
            composeRule.waitUntil(10_000) { node(label)!=null }
            check(requireNotNull(node(label)).performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK))
        }
        action("Scale selection (drag corner; activate to enlarge)");saved(3)
        action("Rotate selection (drag; activate for 15 degrees)");saved(4)
        action("Mirror selection horizontally");saved(5)
        action("Mirror selection vertically");saved(6)
        composeRule.onNodeWithTag("undo").performClick();saved(7)
        action("Mirror selection vertically");saved(8)
        action("Resize selection width (drag side; activate to widen)");saved(9)
        action("Resize selection height (drag side; activate to heighten)");saved(10)
        automation.waitForIdle(200,5_000)
        val image=automation.takeScreenshot()
        try { java.io.File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir,"transform-review.png")
            .outputStream().use { image.compress(android.graphics.Bitmap.CompressFormat.PNG,100,it) }
        } finally { image.recycle() }
        composeRule.onNodeWithText("Back").performClick()
        composeRule.onNodeWithTag("library_grid").performScrollToNode(hasContentDescription("Open note $name"))
        composeRule.onNodeWithContentDescription("Open note $name").performClick();saved(10)
        composeRule.onNodeWithTag("lasso_tool").performClick().assertIsSelected()
        automation.waitForIdle(300,5_000)
        val point=composeRule.onNodeWithTag("ink_surface").fetchSemanticsNode().boundsInWindow.center
        gesture(listOf(point.x-140 to point.y-140,point.x+140 to point.y+140,point.x+140 to point.y+140))
        composeRule.waitUntil(10_000) { node("Mirror selection horizontally")!=null }
    }

    @Test
    fun windowLassoMovesDeletesUndoesAndReopensWhileMenusPreserveSelection() {
        val name="Lasso review ${System.nanoTime()}"
        composeRule.onNodeWithText("New Note").performClick()
        composeRule.waitUntil(10_000) { composeRule.onAllNodesWithTag("ink_surface").fetchSemanticsNodes().isNotEmpty() }
        renameOpenNote(name)
        fun saved(revision:Int) { composeRule.waitUntil(10_000) {
            composeRule.onAllNodesWithText("Saved · revision $revision").fetchSemanticsNodes().isNotEmpty()
        } }
        saved(1)
        composeRule.waitUntil(5_000) { !composeRule.activity.window.decorView.rootWindowInsets.isVisible(android.view.WindowInsets.Type.ime()) }
        val automation=InstrumentationRegistry.getInstrumentation().uiAutomation
        automation.waitForIdle(300,5_000)
        val center=composeRule.onNodeWithTag("ink_surface").fetchSemanticsNode().boundsInWindow.center
        fun gesture(points:List<Pair<Float,Float>>) {
            val start=SystemClock.uptimeMillis()
            points.forEachIndexed { index,point ->
                val action=when(index) { 0->MotionEvent.ACTION_DOWN;points.lastIndex->MotionEvent.ACTION_UP;else->MotionEvent.ACTION_MOVE }
                val props=arrayOf(MotionEvent.PointerProperties().apply { id=0;toolType=MotionEvent.TOOL_TYPE_STYLUS })
                val coords=arrayOf(MotionEvent.PointerCoords().apply { x=point.first;y=point.second;pressure=0.7f })
                val event=MotionEvent.obtain(start,SystemClock.uptimeMillis(),action,1,props,coords,0,0,1f,1f,0,0,InputDevice.SOURCE_STYLUS,0)
                try { check(automation.injectInputEvent(event,true)) } finally { event.recycle() }
                SystemClock.sleep(20)
            }
        }
        gesture(listOf(center.x-50 to center.y,center.x to center.y,center.x+50 to center.y))
        saved(2)
        composeRule.onNodeWithTag("lasso_tool").performClick().assertIsSelected()
        gesture(listOf(center.x-90 to center.y-90,center.x+90 to center.y+90,center.x+90 to center.y+90))
        fun deleteNode():android.view.accessibility.AccessibilityNodeInfo? =
            automation.rootInActiveWindow?.findAccessibilityNodeInfosByText("Delete selected strokes")?.firstOrNull()
        composeRule.waitUntil(10_000) { deleteNode()!=null }
        saved(2) // Selection is not a document edit.
        composeRule.onNodeWithTag("lasso_tool").performTouchInput { longClick() }
        composeRule.onNodeWithTag("lasso_rectangle").assertIsSelected()
        composeRule.onNodeWithTag("lasso_inclusive").assertIsSelected()
        composeRule.onNodeWithTag("lasso_tool").performClick()
        composeRule.waitUntil(5_000) { deleteNode()!=null }
        composeRule.onNodeWithTag("paper_settings").performClick()
        composeRule.onNodeWithText("Cancel").performClick()
        composeRule.waitUntil(5_000) { deleteNode()!=null }
        gesture(listOf(center.x to center.y,center.x+70 to center.y+40,center.x+70 to center.y+40))
        saved(3)
        composeRule.waitUntil(5_000) { deleteNode()!=null }
        // Keep a review image of this synthetic note, never a user's existing note.
        val image=automation.takeScreenshot()
        try {
            java.io.File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir,"lasso-review.png")
                .outputStream().use { image.compress(android.graphics.Bitmap.CompressFormat.PNG,100,it) }
        } finally { image.recycle() }
        check(requireNotNull(deleteNode()).performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK))
        saved(4)
        composeRule.onNodeWithTag("undo").performClick();saved(5)
        composeRule.onNodeWithTag("undo").performClick();saved(6)
        composeRule.onNodeWithText("Back").performClick()
        composeRule.onNodeWithTag("library_grid").performScrollToNode(hasContentDescription("Open note $name"))
        composeRule.onNodeWithContentDescription("Open note $name").performClick();saved(6)
        composeRule.onNodeWithTag("lasso_tool").performClick()
        automation.waitForIdle(300,5_000)
        val reopenedCenter=composeRule.onNodeWithTag("ink_surface").fetchSemanticsNode().boundsInWindow.center
        gesture(listOf(reopenedCenter.x-100 to reopenedCenter.y-100,reopenedCenter.x+100 to reopenedCenter.y+100,reopenedCenter.x+100 to reopenedCenter.y+100))
        composeRule.waitUntil(10_000) { deleteNode()!=null }
    }

    @Test
    fun windowBothErasersCommitUndoAndReopen() {
        val name="Eraser handoff ${System.nanoTime()}"
        composeRule.onNodeWithText("New Note").performClick()
        composeRule.waitUntil(10_000) { composeRule.onAllNodesWithTag("ink_surface").fetchSemanticsNodes().isNotEmpty() }
        renameOpenNote(name)
        fun saved(revision: Int) {
            composeRule.waitUntil(10_000) { composeRule.onAllNodesWithText("Saved · revision $revision").fetchSemanticsNodes().isNotEmpty() }
        }
        saved(1)
        // Rename closes the IME asynchronously. Window resizing intentionally cancels pen
        // input, so inject only after the editor has settled, as with a real visible canvas.
        composeRule.waitUntil(5_000) {
            !composeRule.activity.window.decorView.rootWindowInsets.isVisible(android.view.WindowInsets.Type.ime())
        }
        InstrumentationRegistry.getInstrumentation().uiAutomation.waitForIdle(300,5_000)
        val center=composeRule.onNodeWithTag("ink_surface").fetchSemanticsNode().boundsInWindow.center
        val automation=InstrumentationRegistry.getInstrumentation().uiAutomation
        fun gesture(line: Boolean) {
            val down=SystemClock.uptimeMillis()
            fun send(action: Int,dx: Float) {
                val properties=arrayOf(MotionEvent.PointerProperties().apply { id=0; toolType=MotionEvent.TOOL_TYPE_STYLUS })
                val coords=arrayOf(MotionEvent.PointerCoords().apply { x=center.x+dx; y=center.y; pressure=0.7f })
                val event=MotionEvent.obtain(down,SystemClock.uptimeMillis(),action,1,properties,coords,0,0,1f,1f,0,0,InputDevice.SOURCE_STYLUS,0)
                try { check(automation.injectInputEvent(event,true)) } finally { event.recycle() }
            }
            send(MotionEvent.ACTION_DOWN,if(line) -150f else 0f)
            if(line) for(x in -100..100 step 50) { SystemClock.sleep(15); send(MotionEvent.ACTION_MOVE,x.toFloat()) }
            send(MotionEvent.ACTION_UP,if(line) 150f else 0f)
        }
        gesture(true); saved(2)
        composeRule.onNodeWithTag("eraser_tool").performTouchInput { longClick() }
        gesture(false); saved(3)
        composeRule.onNodeWithTag("undo").performClick(); saved(4)
        composeRule.onNodeWithTag("eraser_tool").performTouchInput { longClick() }
        composeRule.onNodeWithTag("regular_eraser_mode").performClick()
        gesture(false); saved(5)
        composeRule.onNodeWithTag("undo").performClick(); saved(6)
        // Cut again, then verify that the accepted fragment command survives reopening.
        gesture(false); saved(7)
        composeRule.onNodeWithText("Back").performClick()
        composeRule.onNodeWithTag("library_grid").performScrollToNode(hasContentDescription("Open note $name"))
        composeRule.onNodeWithContentDescription("Open note $name").performClick()
        saved(7)
        composeRule.onNodeWithText("1/1").assertIsDisplayed()
    }

    @Test
    fun renameWithDockedKeyboardKeepsFieldStillAndRetainsDraftOnRecreation() {
        composeRule.onNodeWithText("New Note").performClick()
        composeRule.waitUntil(10_000) { composeRule.onAllNodesWithTag("ink_surface").fetchSemanticsNodes().isNotEmpty() }
        composeRule.onNodeWithTag("editor_title").performClick()
        composeRule.onNodeWithTag("rename_note_field").performClick()
        val instrumentation=InstrumentationRegistry.getInstrumentation()
        val automation=instrumentation.uiAutomation
        val originalFlags=automation.serviceInfo.flags
        automation.serviceInfo=automation.serviceInfo.apply {
            flags=flags or android.accessibilityservice.AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
        }
        try {
            composeRule.waitUntil(5_000) { automation.windows.any { it.type==android.view.accessibility.AccessibilityWindowInfo.TYPE_INPUT_METHOD } }
            automation.waitForIdle(300,5_000)
            fun fieldBounds(): android.graphics.Rect {
                fun find(node: android.view.accessibility.AccessibilityNodeInfo?): android.graphics.Rect? {
                    if(node==null) return null
                    if(node.isEditable && node.isFocused) return android.graphics.Rect().also(node::getBoundsInScreen)
                    for(i in 0 until node.childCount) find(node.getChild(i))?.let { return it }
                    return null
                }
                return requireNotNull(find(automation.rootInActiveWindow)) { "Focused rename field missing" }
            }
            val samples=mutableListOf(fieldBounds())
            for(letter in "landscapecheck") {
                composeRule.onNodeWithTag("rename_note_field").performTextInput(letter.toString())
                SystemClock.sleep(40)
                samples+=fieldBounds()
            }
            check(samples.maxOf { it.top }-samples.minOf { it.top }<=2) { "Rename field moved while typing: $samples" }
            check(samples.maxOf { it.height() }-samples.minOf { it.height() }<=2) { "Rename field height changed" }
            instrumentation.sendStatus(0,android.os.Bundle().apply {
                putString("stream","Rename field top range: ${samples.minOf { it.top }}–${samples.maxOf { it.top }} px; keyboard visible\n")
            })
            composeRule.activityRule.scenario.recreate()
            composeRule.onNodeWithTag("rename_note_field").assertTextContains("landscapecheck",substring=true)
            composeRule.onNodeWithText("Cancel").performClick()
            composeRule.onNodeWithTag("editor_title").assertTextContains("Untitled note")
        } finally {
            automation.serviceInfo=automation.serviceInfo.apply { flags=originalFlags }
        }
    }

    private fun dragIcon(source: SemanticsMatcher, target: SemanticsMatcher) {
        composeRule.waitUntil(10_000) { composeRule.onAllNodes(source).fetchSemanticsNodes().isNotEmpty() }
        val from = composeRule.onNode(source).fetchSemanticsNode().boundsInWindow.center
        val to = composeRule.onNode(target).fetchSemanticsNode().boundsInWindow.center
        val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
        val downTime = SystemClock.uptimeMillis()
        fun send(action: Int, x: Float, y: Float) {
            val event = MotionEvent.obtain(downTime, SystemClock.uptimeMillis(), action, x, y, 0)
            event.source = InputDevice.SOURCE_TOUCHSCREEN
            try { check(automation.injectInputEvent(event, true)) } finally { event.recycle() }
        }
        send(MotionEvent.ACTION_DOWN, from.x, from.y)
        // Long-press recognition runs on Compose's test clock, not shell wall time.
        composeRule.mainClock.advanceTimeBy(1_000)
        val delta = to - from
        val step = delta / delta.getDistance() * 40f
        send(MotionEvent.ACTION_MOVE, from.x + step.x, from.y + step.y)
        SystemClock.sleep(100)
        send(MotionEvent.ACTION_MOVE, to.x, to.y)
        SystemClock.sleep(100)
        send(MotionEvent.ACTION_UP, to.x, to.y)
        composeRule.waitForIdle()
    }

    private fun renameOpenNote(name: String) {
        composeRule.onNodeWithTag("editor_title").performClick()
        composeRule.onNode(hasSetTextAction()).performTextReplacement(name)
        composeRule.onNodeWithTag("confirm_rename_note").performClick()
        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithText(name).fetchSemanticsNodes().isNotEmpty()
        }
    }
}
