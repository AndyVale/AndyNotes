package com.andyvale.notetaking.engine.ink

import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.ViewConfiguration
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.andyvale.notetaking.core.document.DocumentElement
import com.andyvale.notetaking.core.document.DocumentFactory
import com.andyvale.notetaking.core.document.intersectsEraser
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class InkEditorViewDeviceTest {
    @Test
    fun fingerIsIgnored_stylusCommits_andStylusEraserRemovesWholeStroke() {
        ActivityScenario.launch(InkTestActivity::class.java).use { scenario ->
            awaitInkSurfaceLayout(scenario)
            val captured = AtomicReference<CapturedStroke>()
            val penLatch = CountDownLatch(1)
            scenario.onActivity { activity ->
                val page = blankPage()
                activity.inkView.setPage(page)
                activity.inkView.onStrokeCompleted = { stroke ->
                    captured.set(stroke)
                    penLatch.countDown()
                    true
                }

                assertTrue(activity.inkView.dispatchTouchEvent(event(MotionEvent.ACTION_DOWN, false)))
                assertTrue(activity.inkView.dispatchTouchEvent(event(MotionEvent.ACTION_UP, false)))

                val downTime = SystemClock.uptimeMillis()
                val centerX = activity.inkView.width / 2f
                val centerY = activity.inkView.height / 2f
                assertTrue(
                    activity.inkView.dispatchTouchEvent(
                        event(
                            MotionEvent.ACTION_DOWN,
                            true,
                            centerX - 50f,
                            centerY - 50f,
                            downTime,
                            0,
                        ),
                    ),
                )
                assertTrue(
                    activity.inkView.dispatchTouchEvent(
                        event(MotionEvent.ACTION_MOVE, true, centerX, centerY, downTime, 10),
                    ),
                )
                assertTrue(
                    activity.inkView.dispatchTouchEvent(
                        event(
                            MotionEvent.ACTION_UP,
                            true,
                            centerX + 50f,
                            centerY + 50f,
                            downTime,
                            20,
                        ),
                    ),
                )
            }

            assertTrue("Stylus stroke was not completed.", penLatch.await(5, TimeUnit.SECONDS))
            assertNotNull(captured.get())
            assertTrue(captured.get().samples.isNotEmpty())
            val capturedDomainStroke = DocumentElement.InkStroke(
                id = "stroke",
                brush = captured.get().brush,
                samples = captured.get().samples,
                captureOrder = 0,
            )
            val blankPage = blankPage()
            assertTrue(
                "Captured samples did not cross the document center: ${captured.get().samples}",
                capturedDomainStroke.intersectsEraser(
                    fromXPoints = blankPage.widthPoints / 2f,
                    fromYPoints = blankPage.heightPoints / 2f,
                    toXPoints = blankPage.widthPoints / 2f,
                    toYPoints = blankPage.heightPoints / 2f,
                    eraserRadiusPoints = 10f,
                ),
            )

            val erased = AtomicReference<Set<String>>()
            val eraserLatch = CountDownLatch(1)
            scenario.onActivity { activity ->
                val page = blankPage().copy(
                    layers = listOf(
                        blankPage().layers.single().copy(
                            elements = listOf(
                                capturedDomainStroke,
                            ),
                        ),
                    ),
                )
                activity.inkView.setPage(page)
                activity.inkView.tool = InkTool.STROKE_ERASER
                activity.inkView.onStrokesErased = { ids ->
                    erased.set(ids)
                    eraserLatch.countDown()
                    true
                }
                val downTime = SystemClock.uptimeMillis()
                val centerX = activity.inkView.width / 2f
                val centerY = activity.inkView.height / 2f
                assertTrue(
                    activity.inkView.dispatchTouchEvent(
                        event(MotionEvent.ACTION_DOWN, true, centerX, centerY, downTime, 0),
                    ),
                )
                assertTrue(
                    activity.inkView.dispatchTouchEvent(
                        event(MotionEvent.ACTION_UP, true, centerX, centerY, downTime, 10),
                    ),
                )
            }

            assertTrue("Stylus eraser was not completed.", eraserLatch.await(5, TimeUnit.SECONDS))
            assertEquals(setOf("stroke"), erased.get())
        }
    }

    @Test
    fun twoFingerPinchAndPanMoveViewport() {
        ActivityScenario.launch(InkTestActivity::class.java).use { scenario ->
            awaitInkSurfaceLayout(scenario)
            scenario.onActivity { activity ->
                activity.inkView.setPage(blankPage())
                val start = SystemClock.uptimeMillis()

                dispatchPinch(
                    view = activity.inkView,
                    downTime = start,
                    focusX = 540f,
                    focusY = 700f,
                )

                assertTrue(activity.inkView.viewportScaleForTesting > 1f)
                val panBefore = activity.inkView.viewportPanForTesting
                dispatchTwoFingerPan(
                    view = activity.inkView,
                    downTime = start + 500,
                )
                assertTrue(activity.inkView.viewportPanForTesting.second > panBefore.second)
            }
        }
    }

    @Test
    fun realisticThreeFingerTapRequestsUndoExactlyOnceOnFirstRelease() {
        ActivityScenario.launch(InkTestActivity::class.java).use { scenario ->
            awaitInkSurfaceLayout(scenario)
            val undoCount = AtomicInteger(0)
            scenario.onActivity { activity ->
                activity.inkView.setPage(blankPage())
                activity.inkView.onUndoRequested = { undoCount.incrementAndGet() }
                val configuration = ViewConfiguration.get(activity)
                val scaleBefore = activity.inkView.viewportScaleForTesting
                val panBefore = activity.inkView.viewportPanForTesting
                val drift = minOf(
                    configuration.scaledTouchSlop * 2f,
                    configuration.scaledDoubleTapSlop - 1f,
                )
                assertTrue(drift > configuration.scaledTouchSlop)
                val start = SystemClock.uptimeMillis()

                activity.inkView.dispatchFingerEvent(
                    start,
                    0,
                    MotionEvent.ACTION_DOWN,
                    pointer(4, 420f, 700f),
                )
                activity.inkView.dispatchFingerEvent(
                    start,
                    18,
                    pointerAction(MotionEvent.ACTION_POINTER_DOWN, 1),
                    pointer(4, 423f, 698f),
                    pointer(9, 540f, 700f),
                )
                activity.inkView.dispatchFingerEvent(
                    start,
                    37,
                    pointerAction(MotionEvent.ACTION_POINTER_DOWN, 2),
                    pointer(4, 426f, 701f),
                    pointer(9, 542f, 697f),
                    pointer(15, 660f, 700f),
                )
                activity.inkView.dispatchFingerEvent(
                    start,
                    78,
                    MotionEvent.ACTION_MOVE,
                    pointer(4, 420f + drift, 700f - (drift / 3f)),
                    pointer(9, 540f + (drift / 2f), 700f + (drift / 4f)),
                    pointer(15, 660f - (drift / 3f), 700f + (drift / 2f)),
                )
                activity.inkView.dispatchFingerEvent(
                    start,
                    105,
                    pointerAction(MotionEvent.ACTION_POINTER_UP, 2),
                    pointer(4, 420f + drift, 700f - (drift / 3f)),
                    pointer(9, 540f + (drift / 2f), 700f + (drift / 4f)),
                    pointer(15, 660f - (drift / 3f), 700f + (drift / 2f)),
                )
                assertEquals(1, undoCount.get())
                assertEquals(scaleBefore, activity.inkView.viewportScaleForTesting, 0f)
                assertEquals(panBefore, activity.inkView.viewportPanForTesting)

                activity.inkView.dispatchFingerEvent(
                    start,
                    125,
                    pointerAction(MotionEvent.ACTION_POINTER_UP, 1),
                    pointer(4, 420f + drift, 700f - (drift / 3f)),
                    pointer(9, 540f + (drift / 2f), 700f + (drift / 4f)),
                )
                activity.inkView.dispatchFingerEvent(
                    start,
                    145,
                    MotionEvent.ACTION_UP,
                    pointer(4, 420f + drift, 700f - (drift / 3f)),
                )
                assertEquals(1, undoCount.get())
            }
        }
    }

    @Test
    fun threeFingerUndoRejectsFourFingersExcessiveMovementAndActivePinch() {
        ActivityScenario.launch(InkTestActivity::class.java).use { scenario ->
            awaitInkSurfaceLayout(scenario)
            val undoCount = AtomicInteger(0)
            scenario.onActivity { activity ->
                activity.inkView.setPage(blankPage())
                activity.inkView.onUndoRequested = { undoCount.incrementAndGet() }
                val start = SystemClock.uptimeMillis()

                dispatchFourFingerTap(activity.inkView, start)
                assertEquals(0, undoCount.get())

                dispatchThreeFingerMove(
                    view = activity.inkView,
                    downTime = start + 500,
                    distance = ViewConfiguration.get(activity).scaledDoubleTapSlop + 20f,
                )
                assertEquals(0, undoCount.get())

                dispatchPinchWithThirdFinger(activity.inkView, start + 1_000)
                assertEquals(0, undoCount.get())
                assertTrue(activity.inkView.viewportScaleForTesting > 1f)

                beginThreeFingerGesture(activity.inkView, start + 1_500)
                activity.inkView.dispatchFingerEvent(
                    start + 1_500,
                    30,
                    MotionEvent.ACTION_CANCEL,
                    pointer(0, 420f, 700f),
                    pointer(1, 540f, 700f),
                    pointer(2, 660f, 700f),
                )
                assertEquals(0, undoCount.get())

                beginThreeFingerGesture(activity.inkView, start + 2_000)
                activity.inkView.dispatchTouchEvent(
                    event(
                        action = MotionEvent.ACTION_DOWN,
                        stylus = true,
                        downTime = start + 2_030,
                    ),
                )
                activity.inkView.dispatchTouchEvent(
                    event(
                        action = MotionEvent.ACTION_UP,
                        stylus = true,
                        downTime = start + 2_030,
                        elapsedTimeMillis = 10,
                    ),
                )
                assertEquals(0, undoCount.get())
            }
        }
    }

    @Test
    fun pinchFocusRemainsStableAtTclPortraitAndLandscapeSizes() {
        ActivityScenario.launch(InkTestActivity::class.java).use { scenario ->
            awaitInkSurfaceLayout(scenario)
            scenario.onActivity { activity ->
                assertPinchFocusPreserved(
                    view = activity.inkView,
                    pageId = "portrait-page",
                    width = 1_440,
                    height = 2_200,
                    focusX = 480f,
                    focusY = 800f,
                    downTime = SystemClock.uptimeMillis(),
                )
                assertPinchFocusPreserved(
                    view = activity.inkView,
                    pageId = "landscape-page",
                    width = 2_200,
                    height = 1_440,
                    focusX = 850f,
                    focusY = 650f,
                    downTime = SystemClock.uptimeMillis() + 500,
                )
            }
        }
    }

    private fun awaitInkSurfaceLayout(scenario: ActivityScenario<InkTestActivity>) {
        val layoutLatch = CountDownLatch(1)
        scenario.onActivity { activity ->
            if (activity.inkView.isLaidOut) {
                layoutLatch.countDown()
            } else {
                activity.inkView.addOnLayoutChangeListener(
                    object : android.view.View.OnLayoutChangeListener {
                        override fun onLayoutChange(
                            view: android.view.View,
                            left: Int,
                            top: Int,
                            right: Int,
                            bottom: Int,
                            oldLeft: Int,
                            oldTop: Int,
                            oldRight: Int,
                            oldBottom: Int,
                        ) {
                            view.removeOnLayoutChangeListener(this)
                            layoutLatch.countDown()
                        }
                    },
                )
            }
        }
        assertTrue("Ink surface was not laid out.", layoutLatch.await(5, TimeUnit.SECONDS))
    }

    private fun blankPage(pageId: String = "page") = DocumentFactory.blankA4(
        documentId = "document",
        pageId = pageId,
        layerId = "layer",
        createdAtEpochMillis = 0,
    ).pages.single()

    private fun event(
        action: Int,
        stylus: Boolean,
        x: Float = 500f,
        y: Float = 500f,
        downTime: Long = SystemClock.uptimeMillis(),
        elapsedTimeMillis: Long = 0,
    ): MotionEvent {
        val pointerProperties = arrayOf(
            MotionEvent.PointerProperties().apply {
                id = 0
                toolType = if (stylus) {
                    MotionEvent.TOOL_TYPE_STYLUS
                } else {
                    MotionEvent.TOOL_TYPE_FINGER
                }
            },
        )
        val pointerCoordinates = arrayOf(
            MotionEvent.PointerCoords().apply {
                this.x = x
                this.y = y
                pressure = 0.7f
                size = 0.1f
            },
        )
        return MotionEvent.obtain(
            downTime,
            downTime + elapsedTimeMillis,
            action,
            1,
            pointerProperties,
            pointerCoordinates,
            0,
            0,
            1f,
            1f,
            0,
            0,
            if (stylus) InputDevice.SOURCE_STYLUS else InputDevice.SOURCE_TOUCHSCREEN,
            0,
        )
    }

    private fun dispatchPinch(
        view: InkEditorView,
        downTime: Long,
        focusX: Float,
        focusY: Float,
    ) {
        val startHalfSpan = 120f
        val endHalfSpan = 240f
        view.dispatchFingerEvent(
            downTime,
            0,
            MotionEvent.ACTION_DOWN,
            pointer(0, focusX - startHalfSpan, focusY),
        )
        view.dispatchFingerEvent(
            downTime,
            10,
            pointerAction(MotionEvent.ACTION_POINTER_DOWN, 1),
            pointer(0, focusX - startHalfSpan, focusY),
            pointer(1, focusX + startHalfSpan, focusY),
        )
        val middleHalfSpan = (startHalfSpan + endHalfSpan) / 2f
        view.dispatchFingerEvent(
            downTime,
            30,
            MotionEvent.ACTION_MOVE,
            pointer(0, focusX - middleHalfSpan, focusY),
            pointer(1, focusX + middleHalfSpan, focusY),
        )
        view.dispatchFingerEvent(
            downTime,
            50,
            MotionEvent.ACTION_MOVE,
            pointer(0, focusX - endHalfSpan, focusY),
            pointer(1, focusX + endHalfSpan, focusY),
        )
        view.dispatchFingerEvent(
            downTime,
            60,
            pointerAction(MotionEvent.ACTION_POINTER_UP, 1),
            pointer(0, focusX - endHalfSpan, focusY),
            pointer(1, focusX + endHalfSpan, focusY),
        )
        view.dispatchFingerEvent(
            downTime,
            70,
            MotionEvent.ACTION_UP,
            pointer(0, focusX - endHalfSpan, focusY),
        )
    }

    private fun dispatchTwoFingerPan(
        view: InkEditorView,
        downTime: Long,
    ) {
        val startY = 700f
        val endY = 900f
        view.dispatchFingerEvent(
            downTime,
            0,
            MotionEvent.ACTION_DOWN,
            pointer(0, 420f, startY),
        )
        view.dispatchFingerEvent(
            downTime,
            10,
            pointerAction(MotionEvent.ACTION_POINTER_DOWN, 1),
            pointer(0, 420f, startY),
            pointer(1, 660f, startY),
        )
        view.dispatchFingerEvent(
            downTime,
            30,
            MotionEvent.ACTION_MOVE,
            pointer(0, 420f, (startY + endY) / 2f),
            pointer(1, 660f, (startY + endY) / 2f),
        )
        view.dispatchFingerEvent(
            downTime,
            50,
            MotionEvent.ACTION_MOVE,
            pointer(0, 420f, endY),
            pointer(1, 660f, endY),
        )
        view.dispatchFingerEvent(
            downTime,
            60,
            pointerAction(MotionEvent.ACTION_POINTER_UP, 1),
            pointer(0, 420f, endY),
            pointer(1, 660f, endY),
        )
        view.dispatchFingerEvent(
            downTime,
            70,
            MotionEvent.ACTION_UP,
            pointer(0, 420f, endY),
        )
    }

    private fun dispatchFourFingerTap(view: InkEditorView, downTime: Long) {
        view.dispatchFingerEvent(
            downTime,
            0,
            MotionEvent.ACTION_DOWN,
            pointer(0, 360f, 700f),
        )
        view.dispatchFingerEvent(
            downTime,
            10,
            pointerAction(MotionEvent.ACTION_POINTER_DOWN, 1),
            pointer(0, 360f, 700f),
            pointer(1, 480f, 700f),
        )
        view.dispatchFingerEvent(
            downTime,
            20,
            pointerAction(MotionEvent.ACTION_POINTER_DOWN, 2),
            pointer(0, 360f, 700f),
            pointer(1, 480f, 700f),
            pointer(2, 600f, 700f),
        )
        view.dispatchFingerEvent(
            downTime,
            30,
            pointerAction(MotionEvent.ACTION_POINTER_DOWN, 3),
            pointer(0, 360f, 700f),
            pointer(1, 480f, 700f),
            pointer(2, 600f, 700f),
            pointer(3, 720f, 700f),
        )
        view.dispatchFingerEvent(
            downTime,
            40,
            pointerAction(MotionEvent.ACTION_POINTER_UP, 3),
            pointer(0, 360f, 700f),
            pointer(1, 480f, 700f),
            pointer(2, 600f, 700f),
            pointer(3, 720f, 700f),
        )
        finishThreeFingerGesture(view, downTime)
    }

    private fun dispatchThreeFingerMove(
        view: InkEditorView,
        downTime: Long,
        distance: Float,
    ) {
        beginThreeFingerGesture(view, downTime)
        view.dispatchFingerEvent(
            downTime,
            30,
            MotionEvent.ACTION_MOVE,
            pointer(0, 420f + distance, 700f),
            pointer(1, 540f, 700f),
            pointer(2, 660f, 700f),
        )
        view.dispatchFingerEvent(
            downTime,
            40,
            pointerAction(MotionEvent.ACTION_POINTER_UP, 2),
            pointer(0, 420f + distance, 700f),
            pointer(1, 540f, 700f),
            pointer(2, 660f, 700f),
        )
        finishTwoFingerGesture(view, downTime, 50)
    }

    private fun dispatchPinchWithThirdFinger(view: InkEditorView, downTime: Long) {
        view.dispatchFingerEvent(
            downTime,
            0,
            MotionEvent.ACTION_DOWN,
            pointer(0, 420f, 700f),
        )
        view.dispatchFingerEvent(
            downTime,
            10,
            pointerAction(MotionEvent.ACTION_POINTER_DOWN, 1),
            pointer(0, 420f, 700f),
            pointer(1, 660f, 700f),
        )
        view.dispatchFingerEvent(
            downTime,
            30,
            MotionEvent.ACTION_MOVE,
            pointer(0, 360f, 700f),
            pointer(1, 720f, 700f),
        )
        view.dispatchFingerEvent(
            downTime,
            50,
            MotionEvent.ACTION_MOVE,
            pointer(0, 300f, 700f),
            pointer(1, 780f, 700f),
        )
        view.dispatchFingerEvent(
            downTime,
            70,
            pointerAction(MotionEvent.ACTION_POINTER_DOWN, 2),
            pointer(0, 300f, 700f),
            pointer(1, 780f, 700f),
            pointer(2, 540f, 900f),
        )
        view.dispatchFingerEvent(
            downTime,
            90,
            pointerAction(MotionEvent.ACTION_POINTER_UP, 2),
            pointer(0, 300f, 700f),
            pointer(1, 780f, 700f),
            pointer(2, 540f, 900f),
        )
        finishTwoFingerGesture(view, downTime, 100)
    }

    private fun beginThreeFingerGesture(view: InkEditorView, downTime: Long) {
        view.dispatchFingerEvent(
            downTime,
            0,
            MotionEvent.ACTION_DOWN,
            pointer(0, 420f, 700f),
        )
        view.dispatchFingerEvent(
            downTime,
            10,
            pointerAction(MotionEvent.ACTION_POINTER_DOWN, 1),
            pointer(0, 420f, 700f),
            pointer(1, 540f, 700f),
        )
        view.dispatchFingerEvent(
            downTime,
            20,
            pointerAction(MotionEvent.ACTION_POINTER_DOWN, 2),
            pointer(0, 420f, 700f),
            pointer(1, 540f, 700f),
            pointer(2, 660f, 700f),
        )
    }

    private fun finishThreeFingerGesture(
        view: InkEditorView,
        downTime: Long,
    ) {
        view.dispatchFingerEvent(
            downTime,
            50,
            pointerAction(MotionEvent.ACTION_POINTER_UP, 2),
            pointer(0, 420f, 700f),
            pointer(1, 540f, 700f),
            pointer(2, 660f, 700f),
        )
        finishTwoFingerGesture(view, downTime, 60)
    }

    private fun finishTwoFingerGesture(
        view: InkEditorView,
        downTime: Long,
        elapsedTimeMillis: Long,
    ) {
        view.dispatchFingerEvent(
            downTime,
            elapsedTimeMillis,
            pointerAction(MotionEvent.ACTION_POINTER_UP, 1),
            pointer(0, 420f, 700f),
            pointer(1, 540f, 700f),
        )
        view.dispatchFingerEvent(
            downTime,
            elapsedTimeMillis + 10,
            MotionEvent.ACTION_UP,
            pointer(0, 420f, 700f),
        )
    }

    private fun assertPinchFocusPreserved(
        view: InkEditorView,
        pageId: String,
        width: Int,
        height: Int,
        focusX: Float,
        focusY: Float,
        downTime: Long,
    ) {
        view.setPage(blankPage(pageId))
        view.layout(0, 0, width, height)
        val before = view.documentPointForTesting(focusX, focusY)

        dispatchPinch(
            view = view,
            downTime = downTime,
            focusX = focusX,
            focusY = focusY,
        )

        val after = view.documentPointForTesting(focusX, focusY)
        assertTrue(view.viewportScaleForTesting > 1.1f)
        assertEquals("Document X moved under the pinch focus.", before.first, after.first, 0.75f)
        assertEquals("Document Y moved under the pinch focus.", before.second, after.second, 0.75f)
    }

    private fun InkEditorView.dispatchFingerEvent(
        downTime: Long,
        elapsedTimeMillis: Long,
        action: Int,
        vararg pointers: TestPointer,
    ) {
        val properties = Array(pointers.size) { index ->
            MotionEvent.PointerProperties().apply {
                id = pointers[index].id
                toolType = MotionEvent.TOOL_TYPE_FINGER
            }
        }
        val coordinates = Array(pointers.size) { index ->
            MotionEvent.PointerCoords().apply {
                x = pointers[index].x
                y = pointers[index].y
                pressure = 0.7f
                size = 0.1f
            }
        }
        val event = MotionEvent.obtain(
            downTime,
            downTime + elapsedTimeMillis,
            action,
            pointers.size,
            properties,
            coordinates,
            0,
            0,
            1f,
            1f,
            0,
            0,
            InputDevice.SOURCE_TOUCHSCREEN,
            0,
        )
        try {
            assertTrue(dispatchTouchEvent(event))
        } finally {
            event.recycle()
        }
    }

    private fun pointer(id: Int, x: Float, y: Float) = TestPointer(id, x, y)

    private fun pointerAction(action: Int, index: Int): Int =
        action or (index shl MotionEvent.ACTION_POINTER_INDEX_SHIFT)

    private data class TestPointer(
        val id: Int,
        val x: Float,
        val y: Float,
    )
}
