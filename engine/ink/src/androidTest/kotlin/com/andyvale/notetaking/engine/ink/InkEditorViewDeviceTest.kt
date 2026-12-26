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
import com.andyvale.notetaking.core.document.PageBackground
import com.andyvale.notetaking.core.document.StrokeSample
import com.andyvale.notetaking.core.document.intersectsEraser
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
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
    fun finishedStrokeNavigation_retainsTheCapturedSourcePage() {
        ActivityScenario.launch(InkTestActivity::class.java).use { scenario ->
            awaitInkSurfaceLayout(scenario)
            val completed = CountDownLatch(1)
            val captured = AtomicReference<CapturedStroke>()
            scenario.onActivity { activity ->
                val view=activity.inkView
                view.setPage(blankPage("source"))
                view.onStrokeCompleted={ captured.set(it);completed.countDown();true }
                dispatchStylusTap(view,view.width/2f,view.height/2f,.5f)
                // The SDK hands a finished stroke back asynchronously, after page navigation.
                view.setPage(blankPage("destination"))
            }
            assertTrue(completed.await(5,TimeUnit.SECONDS))
            assertEquals("source",captured.get().pageId)
        }
    }

    @Test
    fun explicitHistoryReset_cancelsTheActivePenContact() {
        ActivityScenario.launch(InkTestActivity::class.java).use { scenario ->
            awaitInkSurfaceLayout(scenario)
            val completed=CountDownLatch(1)
            scenario.onActivity { activity ->
                val view=activity.inkView;val source=blankPage()
                view.setPage(source)
                view.onStrokeCompleted={ completed.countDown();true }
                val now=SystemClock.uptimeMillis();val x=view.width/2f;val y=view.height/2f
                for((action,time) in listOf(MotionEvent.ACTION_DOWN to 0L,MotionEvent.ACTION_MOVE to 10L)) {
                    val input=event(action,true,x,y,now,time)
                    try { view.dispatchTouchEvent(input) } finally { input.recycle() }
                }
                view.inputResetToken++
                view.setPage(source.copy())
                val up=event(MotionEvent.ACTION_UP,true,x,y,now,20)
                try { view.dispatchTouchEvent(up) } finally { up.recycle() }
            }
            assertTrue("History must not commit an explicitly canceled contact",!completed.await(300,TimeUnit.MILLISECONDS))
        }
    }

    @Test
    fun canceledPalm_doesNotCancelActivePen() {
        for(separateDevices in listOf(false,true)) {
            ActivityScenario.launch(InkTestActivity::class.java).use { scenario ->
                awaitInkSurfaceLayout(scenario)
                val completed=CountDownLatch(1)
                scenario.onActivity { activity ->
                    val view=activity.inkView;view.setPage(blankPage())
                    view.onStrokeCompleted={ completed.countDown();true }
                    val x=view.width/2f;val y=view.height/2f;val now=SystemClock.uptimeMillis()
                    val palm=pointer(if(separateDevices)1 else 7,x+250,y+250)
                    val pen=pointer(1,x,y).copy(tool=MotionEvent.TOOL_TYPE_STYLUS)
                    if(separateDevices) {
                        view.dispatchFingerEvent(now,0,MotionEvent.ACTION_DOWN,palm,deviceId=10)
                        view.dispatchFingerEvent(now,10,MotionEvent.ACTION_DOWN,pen,deviceId=20)
                        view.dispatchFingerEvent(now,20,MotionEvent.ACTION_CANCEL,palm,flags=MotionEvent.FLAG_CANCELED,deviceId=10)
                        view.dispatchFingerEvent(now,30,MotionEvent.ACTION_UP,pen,deviceId=20)
                    } else {
                        view.dispatchFingerEvent(now,0,MotionEvent.ACTION_DOWN,palm)
                        view.dispatchFingerEvent(now,10,pointerAction(MotionEvent.ACTION_POINTER_DOWN),palm,pen)
                        view.dispatchFingerEvent(now,20,MotionEvent.ACTION_POINTER_UP,palm,pen,flags=MotionEvent.FLAG_CANCELED)
                        view.dispatchFingerEvent(now,30,MotionEvent.ACTION_UP,pen)
                    }
                }
                assertTrue("Only the rejected palm contact should be canceled",completed.await(5,TimeUnit.SECONDS))
            }
        }
    }

    @Test
    fun samePagePublication_doesNotCancelTheNextActivePenStroke() {
        ActivityScenario.launch(InkTestActivity::class.java).use { scenario ->
            awaitInkSurfaceLayout(scenario)
            val completed = CountDownLatch(1)
            scenario.onActivity { activity ->
                val view = activity.inkView
                val source = blankPage()
                view.setPage(source)
                view.onStrokeCompleted = { completed.countDown(); true }
                val start = SystemClock.uptimeMillis()
                val x = view.width / 2f; val y = view.height / 2f
                fun send(action: Int, dx: Float, elapsed: Long) {
                    val input = event(action, true, x + dx, y, start, elapsed)
                    try { view.dispatchTouchEvent(input) } finally { input.recycle() }
                }
                send(MotionEvent.ACTION_DOWN, -60f, 0)
                send(MotionEvent.ACTION_MOVE, -20f, 10)
                // Publication of a previous edit while the next pen contact is already down.
                val previousStroke = testStroke(.5f)
                view.setPage(source.copy(layers = listOf(source.layers.single().copy(elements = listOf(previousStroke)))))
                send(MotionEvent.ACTION_MOVE, 20f, 20)
                send(MotionEvent.ACTION_UP, 60f, 30)
            }
            assertTrue("An ordinary same-page publication must not swallow the active pen stroke", completed.await(5, TimeUnit.SECONDS))
        }
    }

    @Test
    fun palmHeldAfterPenLift_allowsRepeatedUndoPinchAndPan() {
        ActivityScenario.launch(InkTestActivity::class.java).use { scenario ->
            awaitInkSurfaceLayout(scenario)
            scenario.onActivity { activity ->
                val view = activity.inkView
                view.setPage(blankPage())
                val start = SystemClock.uptimeMillis()
                val x = view.width / 2f
                val y = view.height / 2f
                val palm = pointer(7, x + 250f, y + 250f)
                val pen = pointer(1, x, y).copy(tool = MotionEvent.TOOL_TYPE_ERASER)
                view.dispatchFingerEvent(start, 0, MotionEvent.ACTION_DOWN, palm)
                view.dispatchFingerEvent(start, 10, pointerAction(MotionEvent.ACTION_POINTER_DOWN), palm, pen)
                view.dispatchFingerEvent(start, 20, pointerAction(MotionEvent.ACTION_POINTER_UP), palm, pen)
            }
            awaitEraserIdle(scenario)
            scenario.onActivity { activity ->
                val view = activity.inkView
                val start = SystemClock.uptimeMillis()
                val x = view.width / 2f; val y = view.height / 2f
                val palm = pointer(7, x+250f, y+250f)
                var undos = 0
                view.onUndo = { undos++;view.inputResetToken++;true }
                fun tap(time: Long) {
                    val first = pointer(11, x - 30f, y)
                    val second = pointer(3, x + 30f, y)
                    view.dispatchFingerEvent(start, time, pointerAction(MotionEvent.ACTION_POINTER_DOWN), palm, first)
                    view.dispatchFingerEvent(start, time + 10, MotionEvent.ACTION_POINTER_DOWN or
                        (2 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), palm, first, second)
                    // Reorder indexes while retaining identities.
                    view.dispatchFingerEvent(start, time + 40, MotionEvent.ACTION_POINTER_UP, second, palm, first)
                    view.dispatchFingerEvent(start, time + 50, pointerAction(MotionEvent.ACTION_POINTER_UP), palm, first)
                }
                val pan = view.viewportPanForTesting
                tap(100); tap(260); tap(420); tap(580)
                assertEquals(3, undos)
                assertEquals(1f, view.viewportScaleForTesting, 0f)
                assertEquals(pan, view.viewportPanForTesting)

                fun pair(time: Long, action: Int, halfSpan: Float, dy: Float = 0f) {
                    view.dispatchFingerEvent(start, time, action, palm,
                        pointer(11, x - halfSpan, y + dy), pointer(3, x + halfSpan, y + dy))
                }
                view.dispatchFingerEvent(start, 800, pointerAction(MotionEvent.ACTION_POINTER_DOWN), palm, pointer(11, x - 120, y))
                pair(810, MotionEvent.ACTION_POINTER_DOWN or (2 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), 120f)
                pair(830, MotionEvent.ACTION_MOVE, 180f)
                pair(850, MotionEvent.ACTION_MOVE, 240f)
                assertTrue(view.viewportScaleForTesting > 1f)
                pair(870, MotionEvent.ACTION_POINTER_UP or (2 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), 240f)
                view.dispatchFingerEvent(start, 880, pointerAction(MotionEvent.ACTION_POINTER_UP), palm, pointer(11, x - 240, y))

                val beforePan = view.viewportPanForTesting
                view.dispatchFingerEvent(start, 1000, pointerAction(MotionEvent.ACTION_POINTER_DOWN), palm, pointer(11, x - 120, y))
                pair(1010, MotionEvent.ACTION_POINTER_DOWN or (2 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), 120f)
                pair(1040, MotionEvent.ACTION_MOVE, 120f, 80f)
                pair(1070, MotionEvent.ACTION_MOVE, 120f, 160f)
                assertTrue(view.viewportPanForTesting.second > beforePan.second)
                assertEquals(3, undos)
                view.dispatchFingerEvent(start, 1100, MotionEvent.ACTION_CANCEL, palm,
                    pointer(11, x - 120, y + 160), pointer(3, x + 120, y + 160))
                assertEquals(beforePan, view.viewportPanForTesting)
            }
        }
    }

    @Test
    fun canceledGesturePointer_restoresViewportWithoutDocumentUndo() {
        ActivityScenario.launch(InkTestActivity::class.java).use { scenario ->
            awaitInkSurfaceLayout(scenario)
            scenario.onActivity { activity ->
                val view = activity.inkView
                view.setPage(blankPage())
                var undos = 0
                view.onUndo = { undos++; true }
                val start = SystemClock.uptimeMillis()
                val x = view.width / 2f; val y = view.height / 2f
                val pan = view.viewportPanForTesting
                view.dispatchFingerEvent(start, 0, MotionEvent.ACTION_DOWN, pointer(0, x - 120, y))
                view.dispatchFingerEvent(start, 10, pointerAction(MotionEvent.ACTION_POINTER_DOWN), pointer(0, x - 120, y), pointer(1, x + 120, y))
                view.dispatchFingerEvent(start, 30, MotionEvent.ACTION_MOVE, pointer(0, x - 180, y), pointer(1, x + 180, y))
                view.dispatchFingerEvent(start, 50, MotionEvent.ACTION_MOVE, pointer(0, x - 240, y), pointer(1, x + 240, y))
                assertTrue(view.viewportScaleForTesting > 1f)
                view.dispatchFingerEvent(start, 70, pointerAction(MotionEvent.ACTION_POINTER_UP),
                    pointer(0, x - 240, y), pointer(1, x + 240, y), flags = MotionEvent.FLAG_CANCELED)
                assertEquals(1f, view.viewportScaleForTesting, 0f)
                assertEquals(pan, view.viewportPanForTesting)
                assertEquals(0, undos)
                view.dispatchFingerEvent(start, 80, MotionEvent.ACTION_UP, pointer(0, x - 240, y))
            }
        }
    }

    @Test
    fun canceledPalm_doesNotCancelActiveEraser() {
        for (separateDevices in listOf(false,true)) {
            ActivityScenario.launch(InkTestActivity::class.java).use { scenario ->
                awaitInkSurfaceLayout(scenario)
                val erased = AtomicReference<Set<String>>()
                val done = CountDownLatch(1)
                scenario.onActivity { activity ->
                    val view=activity.inkView; val blank=blankPage()
                    view.setPage(blank)
                    val x=view.width/2f; val y=view.height/2f
                    val center=view.documentPointForTesting(x,y)
                    val stroke=testStrokeAt(center.first,center.second)
                    view.setPage(blank.copy(layers=listOf(blank.layers.single().copy(elements=listOf(stroke)))))
                    view.onStrokesErased={ erased.set(it); view.setPage(blank); done.countDown(); true }
                    val palm=pointer(if(separateDevices) 1 else 7,x+250,y+250)
                    val pen=pointer(1,x,y).copy(tool=MotionEvent.TOOL_TYPE_ERASER)
                    val start=SystemClock.uptimeMillis()
                    if(separateDevices) {
                        view.dispatchFingerEvent(start,0,MotionEvent.ACTION_DOWN,palm,deviceId=10)
                        view.dispatchFingerEvent(start,10,MotionEvent.ACTION_DOWN,pen,deviceId=20)
                        view.dispatchFingerEvent(start,20,MotionEvent.ACTION_CANCEL,palm,flags=MotionEvent.FLAG_CANCELED,deviceId=10)
                        assertEquals(null,erased.get())
                        view.dispatchFingerEvent(start,30,MotionEvent.ACTION_UP,pen,deviceId=20)
                    } else {
                        view.dispatchFingerEvent(start,0,MotionEvent.ACTION_DOWN,palm)
                        view.dispatchFingerEvent(start,10,pointerAction(MotionEvent.ACTION_POINTER_DOWN),palm,pen)
                        view.dispatchFingerEvent(start,20,MotionEvent.ACTION_POINTER_UP,palm,pen,flags=MotionEvent.FLAG_CANCELED)
                        assertEquals(null,erased.get())
                        view.dispatchFingerEvent(start,30,MotionEvent.ACTION_UP,pen)
                    }
                }
                assertTrue(done.await(5,TimeUnit.SECONDS))
                assertEquals(setOf("nearby-stroke"),erased.get())
            }
        }
    }

    @Test
    fun twoFingerDoubleTap_requestsOneUndo_withoutZoomOrPan() {
        ActivityScenario.launch(InkTestActivity::class.java).use { scenario ->
            awaitInkSurfaceLayout(scenario)
            scenario.onActivity { activity ->
                val view = activity.inkView
                view.setPage(blankPage())
                var undos = 0
                view.onUndo = { undos++; view.inputResetToken++; true }
                val beforeScale = view.viewportScaleForTesting
                val beforePan = view.viewportPanForTesting
                val x = view.width / 2f
                val y = view.height / 2f
                val base = SystemClock.uptimeMillis()
                fun tap(time: Long) {
                    view.dispatchFingerEvent(time, 0, MotionEvent.ACTION_DOWN, pointer(0, x, y))
                    view.dispatchFingerEvent(time, 10, pointerAction(MotionEvent.ACTION_POINTER_DOWN), pointer(0, x, y), pointer(1, x + 20, y))
                    view.dispatchFingerEvent(time, 50, pointerAction(MotionEvent.ACTION_POINTER_UP), pointer(0, x, y), pointer(1, x + 20, y))
                    view.dispatchFingerEvent(time, 60, MotionEvent.ACTION_UP, pointer(0, x, y))
                }
                tap(base)
                assertEquals(0, undos)
                tap(base + 160)
                assertEquals(1, undos)
                tap(base + 320); assertEquals(2, undos)
                tap(base + 480); assertEquals(3, undos)
                view.onUndo = { false }
                tap(base + 640)
                view.onUndo = { undos++; view.inputResetToken++; true }
                tap(base + 800); assertEquals(3, undos)
                tap(base + 960); assertEquals(4, undos)
                assertEquals(beforeScale, view.viewportScaleForTesting, 0f)
                assertEquals(beforePan, view.viewportPanForTesting)
            }
        }
    }

    @Test
    fun regularEraserSplitsSparseStrokeAndCancellationDoesNotCommit() {
        ActivityScenario.launch(InkTestActivity::class.java).use { scenario ->
            awaitInkSurfaceLayout(scenario)
            val done=CountDownLatch(1)
            scenario.onActivity { activity ->
                val view = activity.inkView
                val blank = blankPage()
                view.setPage(blank)
                val x = view.width / 2f; val y = view.height / 2f
                val center = view.documentPointForTesting(x, y)
                val source = testStrokeAt(center.first, center.second).copy(samples = listOf(
                    StrokeSample(center.first - 50f, center.second, 0, pressure = 0.5f),
                    StrokeSample(center.first + 50f, center.second, 100, pressure = 0.5f)))
                view.setPage(blank.copy(layers = listOf(blank.layers.single().copy(elements = listOf(source)))))
                view.tool = InkTool.REGULAR_ERASER
                view.regularEraserSize = EraserSize(0)
                var commits = 0
                view.onStrokePartsErased = { replacements ->
                    assertEquals(2, replacements.getValue(source.id).size)
                    commits++
                    view.setPage(blank)
                    done.countDown()
                    true
                }
                val down = event(MotionEvent.ACTION_DOWN, true, x, y)
                val cancel = event(MotionEvent.ACTION_CANCEL, true, x, y)
                try {
                    view.dispatchTouchEvent(down); view.dispatchTouchEvent(cancel)
                    assertEquals(0, commits)
                } finally { down.recycle(); cancel.recycle() }
                dispatchStylusTap(view, x, y, 0.5f)
            }
            assertTrue(done.await(5,TimeUnit.SECONDS))
        }
    }

    @Test
    fun penSizeEndpoints_captureHairlineAndGridSizedDotsAtMediumPressure() {
        val grid = PageBackground.SquareGrid()
        val taps = LinkedBlockingQueue<CapturedStroke>()
        ActivityScenario.launch(InkTestActivity::class.java).use { scenario ->
            awaitInkSurfaceLayout(scenario)
            scenario.onActivity { activity ->
                activity.inkView.setPage(blankPage().copy(background = grid))
                activity.inkView.onStrokeCompleted = { taps.add(it) }
            }

            fun dotDiameter(position: Int, pressure: Float): Float {
                scenario.onActivity { activity ->
                    val view = activity.inkView
                    view.penSize = PenSize(position)
                    dispatchStylusTap(view, view.width / 2f, view.height / 2f, pressure)
                }
                val tap = requireNotNull(taps.poll(5, TimeUnit.SECONDS)) { "Missing tap at $position" }
                assertEquals(PenSize(position).points, tap.brush.sizePoints, 0f)
                val stroke = DocumentElement.InkStroke("dot", tap.brush, tap.samples, 0)
                return requireNotNull(stroke.toSdkStroke().shape.computeBoundingBox()).width
            }

            val hairline = dotDiameter(0, 0.5f)
            assertTrue("Expected a hairline dot, got $hairline pt", hairline in 0.05f..0.11f)
            assertTrue(dotDiameter(0, 0.05f) > 0f)
            assertEquals(grid.spacingPoints, dotDiameter(100, 0.5f), 0.25f)
        }
    }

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
            var erasedIds = emptySet<String>()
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
                view.onStrokesErased = { ids ->
                    erasedIds = ids
                    true
                }

                view.eraserSize = EraserSize(0)
                dispatchStylusTap(view, viewCenterX, viewCenterY, pressure = 1f)
                assertTrue("High pressure must not enlarge the eraser.", erasedIds.isEmpty())

            }
            awaitEraserIdle(scenario)
            assertTrue("High pressure must not enlarge the eraser.",erasedIds.isEmpty())
            scenario.onActivity { activity ->
                val view=activity.inkView
                val viewCenterX=view.width/2f; val viewCenterY=view.height/2f
                view.onStrokesErased={ ids -> erasedIds=ids; view.setPage(blankPage()); true }
                view.eraserSize = EraserSize(100)
                dispatchStylusTap(view, viewCenterX, viewCenterY, pressure = 1f)
            }
            awaitEraserIdle(scenario)
            assertEquals(setOf("nearby-stroke"),erasedIds)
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
                activity.inkView.penColorArgb = 0xFF1565C0.toInt()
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
            assertEquals(0xFF1565C0.toInt(), captured.get().brush.colorArgb.toInt())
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

    @Test
    fun consecutiveErasersWaitForPublishedPageAndKeepGestureOrder() {
        ActivityScenario.launch(InkTestActivity::class.java).use { scenario ->
            awaitInkSurfaceLayout(scenario)
            val done=CountDownLatch(2)
            val commands=mutableListOf<Set<String>>()
            scenario.onActivity { activity ->
                val view=activity.inkView
                val blank=blankPage(); view.setPage(blank)
                val x=view.width/2f; val y=view.height/2f
                val a=view.documentPointForTesting(x-100,y)
                val b=view.documentPointForTesting(x+100,y)
                val first=testStrokeAt(a.first,a.second).copy(id="first")
                val second=testStrokeAt(b.first,b.second).copy(id="second")
                var page=blank.copy(layers=listOf(blank.layers.single().copy(elements=listOf(first,second))))
                view.setPage(page); view.tool=InkTool.STROKE_ERASER
                view.onStrokesErased={ ids ->
                    commands+=ids
                    page=page.copy(layers=listOf(page.layers.single().copy(elements=page.layers.single().elements.filterNot { it.id in ids })))
                    // Simulate Compose's asynchronous publication, rather than updating in the callback.
                    view.post { view.setPage(page); done.countDown() }
                    true
                }
                dispatchStylusTap(view,x-100,y,0.5f)
                dispatchStylusTap(view,x+100,y,0.5f)
            }
            assertTrue(done.await(5,TimeUnit.SECONDS))
            assertEquals(listOf(setOf("first"),setOf("second")),commands)
            awaitEraserIdle(scenario)
        }
    }

    @Test
    fun rejectedAndStaleRegularEraserWorkCannotCommitLater() {
        ActivityScenario.launch(InkTestActivity::class.java).use { scenario ->
            awaitInkSurfaceLayout(scenario)
            val rejected=CountDownLatch(1)
            var attempts=0
            scenario.onActivity { activity ->
                val view=activity.inkView; val blank=blankPage(); view.setPage(blank)
                val x=view.width/2f; val y=view.height/2f
                val center=view.documentPointForTesting(x,y)
                val source=testStrokeAt(center.first,center.second)
                view.setPage(blank.copy(layers=listOf(blank.layers.single().copy(elements=listOf(source)))))
                view.tool=InkTool.REGULAR_ERASER
                view.onStrokePartsErased={ attempts++; rejected.countDown(); false }
                dispatchStylusTap(view,x,y,0.5f)
            }
            assertTrue(rejected.await(5,TimeUnit.SECONDS))
            awaitEraserIdle(scenario)
            scenario.onActivity { activity ->
                val view=activity.inkView
                dispatchStylusTap(view,view.width/2f,view.height/2f,0.5f)
                // The completed worker must be invalidated before its queued callback can run.
                view.setPage(blankPage("different-page"))
            }
            androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().waitForIdleSync()
            SystemClock.sleep(100)
            scenario.onActivity { assertEquals(1,attempts) }
        }
    }

    @Test
    fun hardwareDrawingShowsPartialCutsWholeEraseAndRestoredInk() {
        ActivityScenario.launch(InkTestActivity::class.java).use { scenario ->
            awaitInkSurfaceLayout(scenario)
            var original=blankPage()
            var current=original
            var x=0f; var y=0f; var screenX=0; var screenY=0
            scenario.onActivity { activity ->
                val view=activity.inkView
                view.setPage(original)
                x=view.width/2f; y=view.height/2f
                val location=IntArray(2); view.getLocationOnScreen(location)
                screenX=location[0]+x.toInt(); screenY=location[1]+y.toInt()
                val center=view.documentPointForTesting(x,y)
                val source=testStrokeAt(center.first,center.second).copy(brush=testStroke(0.5f).brush.copy(sizePoints=8f),
                    samples=listOf(StrokeSample(center.first-80f,center.second,0,pressure=0.5f),
                        StrokeSample(center.first+80f,center.second,100,pressure=0.5f)))
                original=original.copy(layers=listOf(original.layers.single().copy(elements=listOf(source))))
                current=original; view.setPage(current)
                view.onStrokePartsErased={ replacements ->
                    current=current.copy(layers=listOf(current.layers.single().copy(elements=current.layers.single().elements.flatMap { element ->
                        replacements[element.id]?.mapIndexed { i,piece -> piece.copy(id="${element.id}-part-$i") } ?: listOf(element)
                    })))
                    view.setPage(current); true
                }
                view.onStrokesErased={ ids ->
                    current=current.copy(layers=listOf(current.layers.single().copy(elements=current.layers.single().elements.filterNot { it.id in ids })))
                    view.setPage(current); true
                }
            }
            fun assertInk(centerDark: Boolean,leftDark: Boolean,rightDark: Boolean) {
                val drawn=CountDownLatch(1)
                scenario.onActivity { activity -> activity.inkView.postOnAnimation { activity.inkView.postOnAnimation { drawn.countDown() } } }
                assertTrue(drawn.await(5,TimeUnit.SECONDS))
                val bitmap=requireNotNull(androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot())
                try {
                    for((dx,dark) in listOf(0 to centerDark,-50 to leftDark,50 to rightDark)) {
                        val red=android.graphics.Color.red(bitmap.getPixel(screenX+dx,screenY))
                        assertTrue("Unexpected rendered ink at $dx: red=$red", if(dark) red<80 else red>230)
                    }
                } finally { bitmap.recycle() }
            }
            assertInk(true,true,true)
            scenario.onActivity { activity ->
                activity.inkView.tool=InkTool.REGULAR_ERASER
                // A 0.1 pt cut can be subpixel at page fit. Use a visible gap for the pixel assertion.
                activity.inkView.regularEraserSize=EraserSize(40)
                dispatchStylusTap(activity.inkView,x,y,0.5f)
            }
            awaitEraserIdle(scenario)
            assertInk(false,true,true)
            scenario.onActivity { activity ->
                activity.inkView.tool=InkTool.STROKE_ERASER
                activity.inkView.eraserSize=EraserSize(0)
                dispatchStylusTap(activity.inkView,x-50,y,0.5f)
            }
            awaitEraserIdle(scenario)
            assertInk(false,false,true)
            scenario.onActivity { it.inkView.setPage(original) }
            assertInk(true,true,true)
            scenario.onActivity { activity ->
                val view=activity.inkView
                repeat(2) { n -> dispatchPinch(view,SystemClock.uptimeMillis()+n*500,
                    view.width/3f,view.height/6f) }
            }
            assertInk(false,false,false)
            scenario.onActivity { it.inkView.setPage(original.copy(id="restored-viewport")) }
            assertInk(true,true,true)
        }
    }

    @Test
    fun incrementalPagePublicationsKeepDrawingChunksCompact() {
        ActivityScenario.launch(InkTestActivity::class.java).use { scenario ->
            awaitInkSurfaceLayout(scenario)
            scenario.onActivity { activity ->
                val blank=blankPage()
                val strokes=mutableListOf<DocumentElement.InkStroke>()
                repeat(65) { n ->
                    strokes+=testStrokeAt(10f+n,100f).copy(id="chunk-$n",captureOrder=n.toLong())
                    activity.inkView.setPage(blank.copy(layers=listOf(blank.layers.single().copy(elements=strokes.toList()))))
                    assertEquals((n+32)/32,activity.inkView.committedChunkCountForTesting)
                }
            }
        }
    }

    @Test
    fun batchedHistoricalEraserSweepsAreNotSkipped() {
        for (regular in listOf(false,true)) {
            ActivityScenario.launch(InkTestActivity::class.java).use { scenario ->
                awaitInkSurfaceLayout(scenario)
                val done=CountDownLatch(1)
                val erased=AtomicReference<Set<String>>()
                scenario.onActivity { activity ->
                    val view=activity.inkView; val blank=blankPage(); view.setPage(blank)
                    val x=view.width/2f; val y=view.height/2f
                    val a=view.documentPointForTesting(x-50,y-50)
                    val b=view.documentPointForTesting(x+50,y-50)
                    val strokes=listOf(testStrokeAt(a.first,a.second).copy(id="history-a"),testStrokeAt(b.first,b.second).copy(id="history-b"))
                    view.setPage(blank.copy(layers=listOf(blank.layers.single().copy(elements=strokes))))
                    view.tool=if(regular) InkTool.REGULAR_ERASER else InkTool.STROKE_ERASER
                    view.eraserSize=EraserSize(0); view.regularEraserSize=EraserSize(0)
                    view.onStrokesErased={ ids -> erased.set(ids); view.setPage(blank); done.countDown(); true }
                    view.onStrokePartsErased={ cuts -> erased.set(cuts.keys); view.setPage(blank); done.countDown(); true }
                    val start=SystemClock.uptimeMillis()
                    val down=event(MotionEvent.ACTION_DOWN,true,x-100,y+50,start)
                    val move=event(MotionEvent.ACTION_MOVE,true,x-50,y-50,start,10)
                    move.addBatch(start+20,x+50,y-50,0.5f,0.1f,0)
                    move.addBatch(start+30,x+100,y+50,0.5f,0.1f,0)
                    val up=event(MotionEvent.ACTION_UP,true,x+100,y+50,start,40)
                    try { view.dispatchTouchEvent(down); view.dispatchTouchEvent(move); view.dispatchTouchEvent(up) }
                    finally { down.recycle(); move.recycle(); up.recycle() }
                }
                assertTrue(done.await(5,TimeUnit.SECONDS))
                assertEquals(setOf("history-a","history-b"),erased.get())
            }
        }
    }

    private fun awaitEraserIdle(scenario: ActivityScenario<InkTestActivity>) {
        val deadline=SystemClock.uptimeMillis()+5000
        var busy=true
        while(busy && SystemClock.uptimeMillis()<deadline) {
            scenario.onActivity { busy=it.inkView.eraserPendingForTesting }
            if(busy) SystemClock.sleep(5)
        }
        assertTrue("Eraser did not settle",!busy)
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
            epsilonPoints = 0.01f,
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
            epsilonPoints = 0.01f,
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
        flags: Int = 0,
        deviceId: Int = 0,
    ) {
        val properties = Array(pointers.size) { index ->
            MotionEvent.PointerProperties().apply {
                id = pointers[index].id
                toolType = pointers[index].tool
            }
        }
        val coordinates = Array(pointers.size) { index ->
            MotionEvent.PointerCoords().apply {
                x = pointers[index].x
                y = pointers[index].y
                pressure = 0.7f
                size = 0.1f
                touchMajor = 8f
                touchMinor = 8f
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
            deviceId,
            0,
            InputDevice.SOURCE_TOUCHSCREEN,
            flags,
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
        val tool: Int = MotionEvent.TOOL_TYPE_FINGER,
    )
}
