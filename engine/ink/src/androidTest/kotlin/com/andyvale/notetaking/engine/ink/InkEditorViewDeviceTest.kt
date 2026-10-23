package com.andyvale.notetaking.engine.ink

import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.andyvale.notetaking.core.document.DocumentElement
import com.andyvale.notetaking.core.document.DocumentFactory
import com.andyvale.notetaking.core.document.InkBrush
import com.andyvale.notetaking.core.document.InkBrushFamily
import com.andyvale.notetaking.core.document.StrokeSample
import com.andyvale.notetaking.core.document.intersectsEraser
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class InkEditorViewDeviceTest {
    @Test
    fun pressureCurveMakesHighPressureStrokeWider() {
        val lowPressure = testStroke(pressure = 0.15f).toSdkStroke()
        val highPressure = testStroke(pressure = 0.95f).toSdkStroke()

        val lowHeight = requireNotNull(lowPressure.shape.computeBoundingBox()).height
        val highHeight = requireNotNull(highPressure.shape.computeBoundingBox()).height

        assertTrue(
            "Expected high pressure ($highHeight) to be visibly wider than low pressure ($lowHeight).",
            highHeight > lowHeight * 1.5f,
        )
    }

    @Test
    fun eraserSizeControlsHitTarget_withoutUsingStylusPressure() {
        ActivityScenario.launch(InkTestActivity::class.java).use { scenario ->
            awaitInkSurfaceLayout(scenario)
            scenario.onActivity { activity ->
                val view = activity.inkView
                val blankPage = blankPage()
                view.setPage(blankPage)
                val viewCenterX = view.width / 2f
                val viewCenterY = view.height / 2f
                val documentCenter = view.documentPointForTesting(viewCenterX, viewCenterY)
                val nearbyStroke = testStrokeAt(
                    xPoints = documentCenter.first + 10f,
                    yPoints = documentCenter.second,
                )
                val inkedPage = blankPage.copy(
                    layers = listOf(
                        blankPage.layers.single().copy(elements = listOf(nearbyStroke)),
                    ),
                )
                view.setPage(inkedPage)
                view.tool = InkTool.STROKE_ERASER
                var erasedIds = emptySet<String>()
                view.onStrokesErased = { ids ->
                    erasedIds = ids
                    true
                }

                view.eraserSize = EraserSize(0)
                dispatchStylusTap(view, viewCenterX, viewCenterY, pressure = 1f)
                assertTrue("High pressure must not enlarge the eraser.", erasedIds.isEmpty())

                view.eraserSize = EraserSize(100)
                dispatchStylusTap(view, viewCenterX, viewCenterY, pressure = 1f)
                assertEquals(setOf(nearbyStroke.id), erasedIds)
            }
        }
    }

    @Test
    fun stylusHoverShowsContinuousPenAndEraserPreviews() {
        ActivityScenario.launch(InkTestActivity::class.java).use { scenario ->
            awaitInkSurfaceLayout(scenario)
            scenario.onActivity { activity ->
                val view = activity.inkView
                view.setPage(blankPage())
                val centerX = view.width / 2f
                val centerY = view.height / 2f

                view.penSize = PenSize(0)
                dispatchHover(view, MotionEvent.ACTION_HOVER_ENTER, centerX, centerY)
                assertTrue(view.isHoverPreviewVisibleForTesting)
                assertTrue(!view.isEraserHoverPreviewForTesting)
                val minimumPenRadius = view.hoverPreviewRadiusForTesting

                view.penSize = PenSize(100)
                assertTrue(view.hoverPreviewRadiusForTesting > minimumPenRadius)

                view.tool = InkTool.STROKE_ERASER
                view.eraserSize = EraserSize(0)
                assertTrue(view.isEraserHoverPreviewForTesting)
                val minimumEraserRadius = view.hoverPreviewRadiusForTesting

                view.eraserSize = EraserSize(100)
                assertTrue(view.hoverPreviewRadiusForTesting > minimumEraserRadius)

                dispatchHover(view, MotionEvent.ACTION_HOVER_EXIT, centerX, centerY)
                assertTrue(!view.isHoverPreviewVisibleForTesting)
            }
        }
    }

    @Test
    fun fingerIsIgnored_stylusCommits_andStylusEraserRemovesWholeStroke() {
        ActivityScenario.launch(InkTestActivity::class.java).use { scenario ->
            awaitInkSurfaceLayout(scenario)
            val captured = AtomicReference<CapturedStroke>()
            val penLatch = CountDownLatch(1)
            scenario.onActivity { activity ->
                val page = blankPage()
                activity.inkView.setPage(page)
                activity.inkView.penSize = PenSize(75)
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
            assertEquals(PenSize(75).points, captured.get().brush.sizePoints, 0f)
            assertTrue(captured.get().samples.any { it.pressure == 0.7f })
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

    private fun testStroke(pressure: Float) = DocumentElement.InkStroke(
        id = "stroke-$pressure",
        brush = InkBrush(
            family = InkBrushFamily.PRESSURE_PEN,
            colorArgb = 0xFF000000,
            sizePoints = PenSize.DEFAULT.points,
            epsilonPoints = 0.1f,
        ),
        samples = listOf(
            StrokeSample(10f, 100f, 0, pressure = pressure),
            StrokeSample(60f, 100f, 50, pressure = pressure),
            StrokeSample(110f, 100f, 100, pressure = pressure),
        ),
        captureOrder = 0,
    )

    private fun testStrokeAt(xPoints: Float, yPoints: Float) = DocumentElement.InkStroke(
        id = "nearby-stroke",
        brush = InkBrush(
            family = InkBrushFamily.PRESSURE_PEN,
            colorArgb = 0xFF000000,
            sizePoints = PenSize(0).points,
            epsilonPoints = 0.1f,
        ),
        samples = listOf(StrokeSample(xPoints, yPoints, 0, pressure = 0.5f)),
        captureOrder = 0,
    )

    private fun dispatchStylusTap(
        view: InkEditorView,
        x: Float,
        y: Float,
        pressure: Float,
    ) {
        val downTime = SystemClock.uptimeMillis()
        val down = event(
            action = MotionEvent.ACTION_DOWN,
            stylus = true,
            x = x,
            y = y,
            downTime = downTime,
            pressure = pressure,
        )
        val up = event(
            action = MotionEvent.ACTION_UP,
            stylus = true,
            x = x,
            y = y,
            downTime = downTime,
            elapsedTimeMillis = 10,
            pressure = pressure,
        )
        try {
            assertTrue(view.dispatchTouchEvent(down))
            assertTrue(view.dispatchTouchEvent(up))
        } finally {
            down.recycle()
            up.recycle()
        }
    }

    private fun dispatchHover(
        view: InkEditorView,
        action: Int,
        x: Float,
        y: Float,
    ) {
        val hoverEvent = event(
            action = action,
            stylus = true,
            x = x,
            y = y,
            pressure = 0f,
        )
        try {
            assertTrue(view.dispatchHoverEventForTesting(hoverEvent))
        } finally {
            hoverEvent.recycle()
        }
    }

    private fun event(
        action: Int,
        stylus: Boolean,
        x: Float = 500f,
        y: Float = 500f,
        downTime: Long = SystemClock.uptimeMillis(),
        elapsedTimeMillis: Long = 0,
        pressure: Float = 0.7f,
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
                this.pressure = pressure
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
            pointerAction(MotionEvent.ACTION_POINTER_DOWN),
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
            pointerAction(MotionEvent.ACTION_POINTER_UP),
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
            pointerAction(MotionEvent.ACTION_POINTER_DOWN),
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
            pointerAction(MotionEvent.ACTION_POINTER_UP),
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

    private fun pointerAction(action: Int): Int =
        action or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT)

    private data class TestPointer(
        val id: Int,
        val x: Float,
        val y: Float,
    )
}
