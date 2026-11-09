package com.andyvale.notetaking.feature.editor

import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import androidx.test.core.app.ActivityScenario
import com.andyvale.notetaking.core.document.*
import com.andyvale.notetaking.engine.ink.InkEditorView
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.*
import org.junit.Test

/** Deliberately stalled geometry proves input availability, independent of device speed. */
class PatternedPublicationDeviceTest {
    @Test fun dashedSinglePageKeepsAcceptingPenWhilePreparing() = successive(LineStyle.DASHED, false)
    @Test fun dottedSinglePageKeepsAcceptingPenWhilePreparing() = successive(LineStyle.DOTTED, false)
    @Test fun dashedScrollPageKeepsAcceptingPenWhilePreparing() = successive(LineStyle.DASHED, true)
    @Test fun dottedScrollPageKeepsAcceptingPenWhilePreparing() = successive(LineStyle.DOTTED, true)

    private fun successive(style: LineStyle, scroll: Boolean) {
        var page = DocumentFactory.blankA4("doc", "page", "layer", 0).pages.single()
        var captures = 0
        val first = CompletableDeferred<Unit>()
        val second = CompletableDeferred<Unit>()
        var preparing = 0
        var finishThird: (() -> Unit)? = null
        ActivityScenario.launch(PreloadTestActivity::class.java).use { scenario ->
            fun show(surface: PdfEditorSurface) = surface.showDocument(page, emptySet(), listOf(page), scroll, page.id, 0)
            scenario.onActivity { show(it.surface) }
            await(scenario) { it.ink.visibility == View.VISIBLE && it.ink.width > 0 }
            scenario.onActivity { activity ->
                val surface = activity.surface
                surface.beforePagePreparation = { source ->
                    if (source.layers.single().elements.size == 1) { preparing = 1; first.await() }
                    if (source.layers.single().elements.size == 2) { preparing = 2; second.await() }
                }
                surface.ink.lineStyle = style
                surface.ink.onStrokeCompleted = { capture ->
                    val source = DocumentElement.InkStroke("pen-${++captures}", capture.brush, capture.samples, captures.toLong())
                    val layer = page.layers.single()
                    page = page.copy(layers = listOf(layer.copy(elements = layer.elements + source.patterned(capture.pattern))))
                    show(surface)
                    true
                }
                draw(surface.ink)
                assertEquals(1, captures)
                assertEquals("Pen lift must not hide the page", View.VISIBLE, surface.ink.visibility)
                assertTrue("The editing page must stay ready", surface.ink.onIsPageReady(page.id))
                draw(surface.ink)
                assertEquals("A second stroke must commit before preparation finishes", 2, captures)
                finishThird = begin(surface.ink)
            }
            await(scenario) { preparing == 1 }
            first.complete(Unit)
            await(scenario) { preparing == 2 }
            scenario.onActivity {
                assertEquals(View.VISIBLE, it.surface.ink.visibility)
                assertTrue(it.surface.ink.onIsPageReady(page.id))
                assertTrue("Only the prefix has been prepared", it.surface.ink.needsPagePreparation(page))
                checkNotNull(finishThird).invoke()
                assertEquals("Prefix publication must preserve an active contact", 3, captures)
            }
            second.complete(Unit)
            await(scenario) { !it.ink.needsPagePreparation(page) }
            scenario.onActivity {
                assertEquals(3, page.layers.single().elements.size)
                assertEquals(View.VISIBLE, it.surface.ink.visibility)
                assertTrue(it.surface.ink.onIsPageReady(page.id))
            }
        }
    }

    @Test fun undoDuringPreparationCannotPublishTheRemovedStroke() {
        val blank = DocumentFactory.blankA4("doc", "page", "layer", 0).pages.single()
        val gate = CompletableDeferred<Unit>()
        var started = false
        ActivityScenario.launch(PreloadTestActivity::class.java).use { scenario ->
            scenario.onActivity { it.surface.showPage(blank, emptySet()) }
            await(scenario) { it.ink.visibility == View.VISIBLE && it.ink.width > 0 }
            scenario.onActivity {
                val surface = it.surface
                surface.beforePagePreparation = { started = true; gate.await() }
                surface.ink.lineStyle = LineStyle.DOTTED
                surface.ink.onStrokeCompleted = { capture ->
                    val source = DocumentElement.InkStroke("removed", capture.brush, capture.samples, 1)
                    surface.showPage(blank.copy(layers = listOf(blank.layers.single().copy(elements = listOf(source.patterned(capture.pattern))))), emptySet())
                    true
                }
                draw(surface.ink)
            }
            await(scenario) { started }
            scenario.onActivity { it.surface.ink.inputResetToken++; it.surface.showPage(blank, emptySet()) }
            gate.complete(Unit)
            await(scenario) { !it.ink.needsPagePreparation(blank) && it.ink.visibility == View.VISIBLE }
            scenario.onActivity { assertEquals("page", it.surface.ink.editingPageId) }
        }
    }

    @Test fun changingPageWhilePreparingCannotRestoreThePreviousPage() {
        val blank = DocumentFactory.blankA4("doc", "page", "layer", 0).pages.single()
        val next = blank.copy(id = "next", layers = listOf(NoteLayer("next-layer", emptyList())))
        val gate = CompletableDeferred<Unit>()
        var started = false
        ActivityScenario.launch(PreloadTestActivity::class.java).use { scenario ->
            scenario.onActivity { it.surface.showPage(blank, emptySet()) }
            await(scenario) { it.ink.visibility == View.VISIBLE && it.ink.width > 0 }
            scenario.onActivity {
                val surface = it.surface
                surface.beforePagePreparation = { started = true; gate.await() }
                surface.ink.lineStyle = LineStyle.DASHED
                surface.ink.onStrokeCompleted = { capture ->
                    val source = DocumentElement.InkStroke("old-page-pen", capture.brush, capture.samples, 1)
                    surface.showPage(blank.copy(layers = listOf(blank.layers.single().copy(elements = listOf(source.patterned(capture.pattern))))), emptySet())
                    true
                }
                draw(surface.ink)
            }
            await(scenario) { started }
            scenario.onActivity { it.surface.showPage(next, emptySet()) }
            gate.complete(Unit)
            await(scenario) { it.ink.editingPageId == "next" && it.ink.visibility == View.VISIBLE }
            scenario.onActivity { assertFalse(it.surface.ink.needsPagePreparation(next)) }
        }
    }

    private fun await(scenario: ActivityScenario<PreloadTestActivity>, predicate: (PdfEditorSurface) -> Boolean) {
        val end = SystemClock.elapsedRealtime() + 15000
        while (SystemClock.elapsedRealtime() < end) {
            var done = false
            scenario.onActivity { done = predicate(it.surface) }
            if (done) return
            SystemClock.sleep(25)
        }
        fail("Patterned publication timed out")
    }

    private fun draw(view: InkEditorView) = begin(view).invoke()

    private fun begin(view: InkEditorView): () -> Unit {
        val bounds = view.pageViewportBounds("page")
        val x = bounds?.centerX() ?: view.width / 2f
        val y = bounds?.centerY() ?: view.height / 2f
        val down = SystemClock.uptimeMillis()
        fun send(i: Int, action: Int) {
            val pointer = MotionEvent.PointerProperties().apply { id = 0; toolType = MotionEvent.TOOL_TYPE_STYLUS }
            val coords = MotionEvent.PointerCoords().apply { this.x = x + i * 30; this.y = y; pressure = .5f + i * .2f; size = .01f }
            val event = MotionEvent.obtain(down, down + i * 20, action, 1, arrayOf(pointer), arrayOf(coords), 0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_STYLUS, 0)
            try { view.dispatchTouchEvent(event) } finally { event.recycle() }
        }
        send(0, MotionEvent.ACTION_DOWN)
        send(1, MotionEvent.ACTION_MOVE)
        return { send(2, MotionEvent.ACTION_UP) }
    }
}
