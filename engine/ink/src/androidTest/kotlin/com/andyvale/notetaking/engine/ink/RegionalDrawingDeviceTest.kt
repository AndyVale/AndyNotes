package com.andyvale.notetaking.engine.ink

import androidx.test.core.app.ActivityScenario
import com.andyvale.notetaking.core.document.*
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Test

class RegionalDrawingDeviceTest {
    @Test fun panReusesCompleteChunksAndRecordsNewlyVisibleInk() {
        val blank=DocumentFactory.blankA4("region","page","layer",0).pages.single()
        val strokes=List(64) { i ->
            val y=if(i<32) 120f+i else 3000f+i
            DocumentElement.InkStroke("s$i",InkBrush(InkBrushFamily.PRESSURE_PEN,0xff193c90,2f,.1f),
                listOf(StrokeSample(100f,y,0,.7f),StrokeSample(160f,y,25,.7f)),i.toLong())
        }
        val page=blank.copy(heightPoints=3200f,layers=listOf(NoteLayer("layer",strokes)))
        ActivityScenario.launch(InkTestActivity::class.java).use { scenario ->
            fun frame(change:(InkEditorView)->Unit):Int {
                val done=CountDownLatch(1)
                scenario.onActivity {
                    val view=it.inkView
                    change(view)
                    view.viewTreeObserver.registerFrameCommitCallback { done.countDown() }
                    view.invalidate()
                }
                assertTrue(done.await(10,TimeUnit.SECONDS))
                var count=0
                scenario.onActivity { count=it.inkView.chunkRecordingsForTesting }
                return count
            }
            fun assertInkAt(y:Float) {
                val copied=CountDownLatch(1)
                val image=android.graphics.Bitmap.createBitmap(24,24,android.graphics.Bitmap.Config.ARGB_8888)
                var result=-1
                scenario.onActivity { activity ->
                    val view=activity.inkView
                    val bounds=checkNotNull(view.pageViewportBounds(page.id))
                    val location=IntArray(2)
                    view.getLocationInWindow(location)
                    val xPixel=location[0]+(bounds.left+130*bounds.width()/page.widthPoints).toInt()
                    val yPixel=location[1]+(bounds.top+y*bounds.height()/page.heightPoints).toInt()
                    val area=android.graphics.Rect(xPixel-12,yPixel-12,xPixel+12,yPixel+12)
                    android.view.PixelCopy.request(activity.window,area,image,{ code ->
                        result=code
                        copied.countDown()
                    },view.handler)
                }
                assertTrue(copied.await(5,TimeUnit.SECONDS))
                assertEquals(android.view.PixelCopy.SUCCESS,result)
                val pixels=IntArray(576)
                image.getPixels(pixels,0,24,0,0,24,24)
                image.recycle()
                assertTrue("Missing ink at $y",pixels.any { android.graphics.Color.blue(it)>android.graphics.Color.red(it)+30 })
            }
            val initial=frame {
                it.configurePages(listOf(page),true,page.id,0)
                it.setPage(page)
            }
            assertEquals(1,initial)
            assertInkAt(135f)
            val translated=frame { it.scrollToFraction(.01f) }
            assertEquals(initial,translated)
            assertInkAt(135f)
            val next=frame { it.scrollToFraction(1f) }
            assertTrue(next>translated)
            assertInkAt(3048f)
            assertTrue(frame { it.scrollToFraction(0f) }>next)
        }
    }
}
