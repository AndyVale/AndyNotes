package com.andyvale.notetaking.engine.ink

import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.andyvale.notetaking.core.document.DocumentElement
import com.andyvale.notetaking.core.document.DocumentFactory
import com.andyvale.notetaking.core.document.intersectsEraser
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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

                assertFalse(activity.inkView.dispatchTouchEvent(event(MotionEvent.ACTION_DOWN, false)))
                assertFalse(activity.inkView.dispatchTouchEvent(event(MotionEvent.ACTION_UP, false)))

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

    private fun blankPage() = DocumentFactory.blankA4(
        documentId = "document",
        pageId = "page",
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
}
