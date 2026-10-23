package com.andyvale.notetaking.engine.ink

import android.os.Bundle
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import com.andyvale.notetaking.core.document.DocumentFactory
import com.andyvale.notetaking.core.document.DocumentElement
import com.andyvale.notetaking.core.document.InkBrush
import com.andyvale.notetaking.core.document.InkBrushFamily
import com.andyvale.notetaking.core.document.StrokeSample
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Synthetic, disposable pages only. Timing output is evidence, not a flaky wall-clock assertion. */
class EraserPerformanceTest {
    @Test fun crowdedPageFeedback() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        ActivityScenario.launch(InkTestActivity::class.java).use { scenario ->
            instrumentation.waitForIdleSync()
            for (count in listOf(1000, 5000)) for (regular in listOf(false, true)) {
                val blank = DocumentFactory.blankA4("perf", "page-$count-$regular", "layer", 0).pages.single()
                val strokes = List(count) { i ->
                    val x = 20f + (i % 40) * 14f
                    val y = 20f + (i / 40) * 6f
                    DocumentElement.InkStroke("stroke-$i", InkBrush(InkBrushFamily.PRESSURE_PEN,
                        0xFF000000, 1f, 0.1f), List(128) { j ->
                        StrokeSample(x + j * 0.075f, y + if (j % 2 == 0) 0.1f else 0f, j.toLong(), pressure = 0.5f)
                    }, i.toLong())
                }
                val page = blank.copy(layers = listOf(blank.layers.single().copy(elements = strokes)))
                val firstFrameReady = CountDownLatch(1)
                var view: InkEditorView? = null
                var x = 0f; var y = 0f; var step = 0f
                scenario.onActivity { activity ->
                    view = activity.inkView
                    activity.inkView.setPage(page)
                    // UI idle alone does not wait for initial RenderThread cache preparation.
                    activity.inkView.viewTreeObserver.registerFrameCommitCallback { firstFrameReady.countDown() }
                    activity.inkView.invalidate()
                    activity.inkView.tool = if (regular) InkTool.REGULAR_ERASER else InkTool.STROKE_ERASER
                    activity.inkView.eraserSize = EraserSize(0)
                    activity.inkView.regularEraserSize = EraserSize(0)
                    // Locate document (25,20) using the current fitted page transform.
                    val a = activity.inkView.documentPointForTesting(0f, 0f)
                    val b = activity.inkView.documentPointForTesting(100f, 100f)
                    val scale = 100f / (b.first - a.first)
                    x = (25f - a.first) * scale; y = (20f - a.second) * scale; step = 14f * scale
                    activity.inkView.onStrokesErased = { ids ->
                        activity.inkView.setPage(page.copy(layers = listOf(page.layers.single().copy(elements = strokes.filterNot { it.id in ids }))))
                        true
                    }
                    activity.inkView.onStrokePartsErased = { replacements ->
                        activity.inkView.setPage(page.copy(layers = listOf(page.layers.single().copy(elements = strokes.flatMap { source ->
                            replacements[source.id]?.mapIndexed { n, piece -> piece.copy(id = "${source.id}-piece-$n") } ?: listOf(source)
                        }))))
                        true
                    }
                }
                instrumentation.waitForIdleSync()
                assertTrue("Initial page frame was not submitted", firstFrameReady.await(20, TimeUnit.SECONDS))
                val dispatch = mutableListOf<Double>()
                val feedback = mutableListOf<Double>()
                val start = SystemClock.uptimeMillis()
                for (i in 0..20) {
                    val draw = CountDownLatch(1)
                    val begin = System.nanoTime()
                    scenario.onActivity {
                        val v = requireNotNull(view)
                        v.onEraserPreviewDrawnForTesting = {
                            feedback += (System.nanoTime() - begin) / 1e6
                            draw.countDown()
                        }
                        val before = System.nanoTime()
                        send(v, if (i == 0) MotionEvent.ACTION_DOWN else MotionEvent.ACTION_MOVE,
                            x + minOf(i, 20) * step, y, start)
                        dispatch += (System.nanoTime() - before) / 1e6
                    }
                    assertTrue("No frame drawn", draw.await(20, TimeUnit.SECONDS))
                    SystemClock.sleep(20)
                }
                scenario.onActivity { send(requireNotNull(view), MotionEvent.ACTION_UP, x+20*step, y, start) }
                val deadline = SystemClock.uptimeMillis()+10000
                var busy = true
                while (busy && SystemClock.uptimeMillis()<deadline) {
                    scenario.onActivity { busy=it.inkView.eraserPendingForTesting }
                    SystemClock.sleep(5)
                }
                assertTrue("Eraser did not finish", !busy)
                val message = "ERASER count=$count regular=$regular dispatchP95=${percentile(dispatch)} dispatchMax=${dispatch.max()} drawP95=${percentile(feedback)} drawFirst=${feedback.first()} drawMax=${feedback.max()}"
                instrumentation.sendStatus(0, Bundle().apply { putString("stream", "$message\n") })
                scenario.onActivity {
                    it.inkView.onEraserPreviewDrawnForTesting = null
                    it.inkView.setPage(blank.copy(id = "clear-$count-$regular"))
                }
            }
        }
    }
    private fun percentile(values: List<Double>) = values.sorted()[((values.size - 1) * 0.95).toInt()]
    private fun send(view: InkEditorView, action: Int, x: Float, y: Float, start: Long) {
        val properties = arrayOf(MotionEvent.PointerProperties().apply { id = 0; toolType = MotionEvent.TOOL_TYPE_STYLUS })
        val coords = arrayOf(MotionEvent.PointerCoords().apply { this.x = x; this.y = y; pressure = 0.5f })
        val event = MotionEvent.obtain(start, SystemClock.uptimeMillis(), action, 1, properties, coords,
            0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_STYLUS, 0)
        try { view.dispatchTouchEvent(event) } finally { event.recycle() }
    }
}
