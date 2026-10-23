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
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.performClick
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
    fun nativeLongPressDrags_moveNoteAndFolderIntoFolderAndBackThroughParent() {
        val suffix = System.nanoTime()
        val destination = "Drag target $suffix"
        val source = "Drag source $suffix"
        val note = "Drag note $suffix"
        fun createFolder(name: String) {
            composeRule.onNodeWithText("New Folder").performClick()
            composeRule.onNode(hasSetTextAction()).performTextInput(name)
            composeRule.onNodeWithText("Create").performClick()
            composeRule.waitUntil(10_000) {
                composeRule.onAllNodesWithText(name).fetchSemanticsNodes().isNotEmpty()
            }
        }
        createFolder(destination)
        createFolder(source)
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
        send(MotionEvent.ACTION_MOVE, to.x, to.y)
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
