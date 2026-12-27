package com.andyvale.notetaking

import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import androidx.compose.ui.test.*
import androidx.compose.ui.geometry.Offset
import com.andyvale.notetaking.core.document.DocumentFactory
import java.util.UUID
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import com.andyvale.notetaking.core.contracts.*
import com.andyvale.notetaking.engine.ink.InkEditorView
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import javax.inject.Inject
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

/** Full window input and durable publication, restricted to the separate proof application. */
@HiltAndroidTest
class ViewportUiTest {
    @get:Rule(order = 0) val hilt = HiltAndroidRule(this)
    @get:Rule(order = 1) val compose = createAndroidComposeRule<MainActivity>()
    @Inject lateinit var repository: DocumentRepository
    @Inject lateinit var visualization: PageVisualizationPreferences
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    private fun View.findInk(): InkEditorView? = when (this) {
        is InkEditorView -> this
        is ViewGroup -> (0 until childCount).firstNotNullOfOrNull { getChildAt(it).findInk() }
        else -> null
    }

    @Test fun firstSavedStrokePreservesZoomedPagePosition(): Unit = runBlocking {
        check(instrumentation.targetContext.packageName.endsWith(".xoppproof"))
        hilt.inject()
        val previous = visualization.state.first { !it.isLoading }.mode
        val title = "Viewport proof ${System.nanoTime()}"
        val id = (repository.createBlankDocument(title) as CreateDocumentOutcome.Created).documentId
        try {
            visualization.select(PageVisualizationMode.SCROLL_PAGES)
            val session = (repository.openDocument(id) as OpenDocumentOutcome.Opened).session
            val page = session.state.value.document.pages.single()
            val open = hasContentDescription("Open note $title")
            compose.waitUntil(10_000) { compose.onAllNodes(open).fetchSemanticsNodes().isNotEmpty() }
            compose.onNode(open).performClick()
            compose.waitUntil(10_000) { compose.onAllNodesWithTag("ink_surface").fetchSemanticsNodes().isNotEmpty() }
            fun bounds() = compose.runOnIdle {
                val ink = checkNotNull(compose.activity.window.decorView.findInk())
                checkNotNull(ink.pageViewportBounds(page.id))
            }
            compose.waitUntil(10_000) { compose.activity.hasWindowFocus() }
            val initial = bounds()
            val canvas = compose.onNodeWithTag("ink_surface").fetchSemanticsNode().boundsInWindow
            val x = canvas.center.x
            val y = canvas.center.y
            var down = SystemClock.uptimeMillis()
            fun send(action: Int, span: Float, pen: Boolean = false) {
                val count = if (pen || action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_UP) 1 else 2
                val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, count,
                    Array(count) { i -> MotionEvent.PointerProperties().apply {
                        this.id = i
                        toolType = if (pen) MotionEvent.TOOL_TYPE_STYLUS else MotionEvent.TOOL_TYPE_FINGER
                    } },
                    Array(count) { i -> MotionEvent.PointerCoords().apply {
                        this.x = x + if (i == 0) -span else span
                        this.y = y
                        pressure = .6f
                        size = .01f
                    } }, 0, 0, 1f, 1f, 0, 0,
                    if (pen) InputDevice.SOURCE_STYLUS else InputDevice.SOURCE_TOUCHSCREEN, 0)
                try { assertTrue(instrumentation.uiAutomation.injectInputEvent(event, true)) }
                finally { event.recycle() }
            }
            send(MotionEvent.ACTION_DOWN, 30f)
            send(MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), 30f)
            // Deliver a sequence of pinch frames even on a fast emulator where
            // the window can otherwise coalesce the entire gesture into one MOVE.
            for (i in 1..10) {
                send(MotionEvent.ACTION_MOVE, 30f + canvas.width * .03f * i)
                SystemClock.sleep(20)
            }
            send(MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), 30f + canvas.width * .3f)
            send(MotionEvent.ACTION_UP, 30f + canvas.width * .3f)
            val positioned = bounds()
            assertTrue("Pinch did not position the page: $initial -> $positioned",positioned.width() > initial.width() * 1.5f && positioned.top < -100)
            down = SystemClock.uptimeMillis()
            send(MotionEvent.ACTION_DOWN, 30f, true)
            send(MotionEvent.ACTION_MOVE, 0f, true)
            send(MotionEvent.ACTION_UP, -30f, true)
            compose.waitUntil(10_000) { session.state.value.durableRevision > 0 }
            assertEquals(positioned, bounds())
            val saved = checkNotNull(repository.durableSnapshot(id))
            val element = saved.pages.single().layers.single().elements.single()
            // The first finger lands on the selection. A second finger takes
            // over before any selection edit. Two taps must reach session Undo.
            compose.runOnIdle {
                val ink = checkNotNull(compose.activity.window.decorView.findInk())
                ink.setSelectedStrokeIds(setOf(element.id))
            }
            repeat(2) {
                down = SystemClock.uptimeMillis()
                send(MotionEvent.ACTION_DOWN, 30f)
                send(MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), 30f)
                send(MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), 30f)
                send(MotionEvent.ACTION_UP, 30f)
            }
            compose.waitUntil(10_000) {
                session.state.value.let { it.canRedo && it.durableRevision > saved.revision }
            }
            assertEquals(saved.revision + 1, checkNotNull(repository.durableSnapshot(id)).revision)
            assertEquals(positioned, bounds())
            compose.onNodeWithText("Back").performClick()
        } finally {
            visualization.select(previous)
            repository.deleteDocument(id)
        }
    }

    @Test fun longPageNavigation(): Unit = runBlocking {
        check(instrumentation.targetContext.packageName.endsWith(".uitest"))
        hilt.inject()
        val previous = visualization.state.first { !it.isLoading }.mode
        val id = UUID.randomUUID().toString()
        val title = "Navigation proof ${System.nanoTime()}"
        val base = DocumentFactory.blankA4(id, "page", "layer", 0)
        val pages = List(200) { DocumentFactory.blankA4(id, "page-$it", "layer-$it", 0).pages.single() }
        assertTrue(repository.importDocument(base.copy(title = title, pages = pages), null) is CreateDocumentOutcome.Created)
        try {
            for (mode in listOf(PageVisualizationMode.SCROLL_PAGES, PageVisualizationMode.SINGLE_PAGE)) {
                visualization.select(mode)
                val open = hasContentDescription("Open note $title")
                compose.waitUntil(10_000) { compose.onAllNodesWithTag("library_grid").fetchSemanticsNodes().isNotEmpty() }
                compose.onNodeWithTag("library_grid").performScrollToNode(open)
                compose.onNode(open).performClick()
                compose.waitUntil(10_000) { compose.onAllNodesWithTag("ink_surface").fetchSemanticsNodes().isNotEmpty() }
                val status = compose.onNodeWithTag("page_status")
                val thumb = compose.onNodeWithTag("page_thumb")
                if (mode == PageVisualizationMode.SCROLL_PAGES) {
                    compose.waitUntil(10_000) { compose.onAllNodesWithTag("page_thumb").fetchSemanticsNodes().isNotEmpty() }
                    val start = thumb.fetchSemanticsNode().boundsInRoot.center
                    val bottom = compose.onNodeWithTag("ink_surface").fetchSemanticsNode().boundsInRoot.bottom
                    compose.onRoot().performTouchInput {
                        down(start)
                        moveTo(Offset(start.x, bottom / 2))
                        cancel()
                    }
                    status.assertTextEquals("1/200")
                    compose.onNodeWithTag("page_preview").assertDoesNotExist()
                    compose.onRoot().performTouchInput {
                        down(start)
                        moveTo(Offset(start.x, bottom / 2))
                        moveTo(Offset(start.x, bottom - 1f))
                    }
                    // Without lifting, a pause must load the destination and resume live scrolling.
                    compose.waitUntil(5_000) {
                        compose.runOnIdle {
                            compose.activity.window.decorView.findInk()?.scrollFraction == 1f
                        }
                    }
                    status.assertTextEquals("200/200")
                    compose.onNodeWithTag("page_preview").assertTextEquals("200/200")
                    compose.onRoot().performTouchInput { up() }
                    val end = thumb.fetchSemanticsNode().boundsInRoot.center
                    val travel = end.y - start.y
                    // A long slow drag crosses page boundaries without lifting or snapping.
                    compose.onRoot().performTouchInput {
                        down(end)
                        moveTo(end - Offset(0f, travel * .05f), 400)
                    }
                    val intermediate = status.fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsProperties.Text].first().text
                    assertTrue(intermediate.substringBefore('/').toInt() in 188..192)
                    compose.onRoot().performTouchInput { moveTo(end - Offset(0f, travel * .10f), 400) }
                    val beforeRelease = compose.runOnIdle {
                        checkNotNull(compose.activity.window.decorView.findInk()?.scrollFraction)
                    }
                    assertEquals(.90f, beforeRelease, .002f)
                    compose.onRoot().performTouchInput { up() }
                    compose.runOnIdle {
                        assertEquals(beforeRelease, checkNotNull(compose.activity.window.decorView.findInk()?.scrollFraction), .0001f)
                    }
                } else thumb.assertDoesNotExist()
                status.performClick()
                val input = compose.onNodeWithTag("page_number")
                for (value in listOf("0", "201", "9999999999999", "2.5")) {
                    input.performTextReplacement(value)
                    compose.onNodeWithTag("page_go").assertIsNotEnabled()
                }
                input.performTextReplacement("170")
                input.performImeAction()
                status.assertTextEquals("170/200")
                compose.waitUntil(10_000) {
                    compose.runOnIdle {
                        val ink = checkNotNull(compose.activity.window.decorView.findInk())
                        ink.editingPageId == pages[169].id &&
                            (mode == PageVisualizationMode.SINGLE_PAGE || pages[169].id in ink.visibleStackPages)
                    }
                }
                if (mode == PageVisualizationMode.SCROLL_PAGES) {
                    thumb.assertIsDisplayed()
                    compose.onNodeWithTag("ink_surface").performTouchInput {
                        val span = Offset(width * 0.1f, 0f)
                        pinch(center - span, center - span * 3f, center + span, center + span * 3f)
                    }
                    compose.waitUntil(5_000) {
                        compose.onAllNodesWithTag("page_thumb").fetchSemanticsNodes().isEmpty()
                    }
                    compose.runOnIdle {
                        val ink = checkNotNull(compose.activity.window.decorView.findInk())
                        assertTrue(checkNotNull(ink.pageViewportBounds(pages[169].id)).width() > ink.width)
                    }
                }
                compose.onNodeWithText("Back").performClick()
            }
        } finally {
            visualization.select(previous)
            repository.deleteDocument(id)
        }
    }
}
