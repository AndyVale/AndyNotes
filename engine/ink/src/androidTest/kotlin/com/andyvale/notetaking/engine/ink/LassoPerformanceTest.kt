package com.andyvale.notetaking.engine.ink

import android.os.Bundle
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import com.andyvale.notetaking.core.document.*
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Test

/** The eraser's 128-sample crowded fixture, with a fixed document-space selection region. */
class LassoPerformanceTest {
    @Test fun crowdedPageSelectionAndMovement() = benchmark(false)
    @Test fun thousandStrokeGroup() = benchmark(true)

    @Test fun freehandAcrossDensePage() = benchmark(true, freehand = true)

    private fun benchmark(large:Boolean, freehand:Boolean = false) {
        val instrumentation=InstrumentationRegistry.getInstrumentation()
        ActivityScenario.launch(InkTestActivity::class.java).use { scenario ->
            instrumentation.waitForIdleSync()
            for(count in if(large) listOf(1000) else listOf(1000,5000,1)) {
                var page=DocumentFactory.blankA4("perf","page-$count","layer",0).pages.single()
                val strokes=List(count) { i ->
                    val x=20f+(i%40)*14f; val y=20f+(i/40)*6f
                    DocumentElement.InkStroke("stroke-$i",InkBrush(InkBrushFamily.PRESSURE_PEN,0xFF000000,1f,0.1f),
                        List(if(count==1) 16000 else 128) { j->StrokeSample(x+j*0.075f,y+if(j%2==0) 0.1f else 0f,j.toLong(),pressure=0.5f) },i.toLong())
                }
                page=page.copy(layers=listOf(page.layers.single().copy(elements=strokes)))
                scenario.onActivity { activity ->
                    activity.inkView.setPage(page);activity.inkView.tool=InkTool.LASSO
                    if (freehand) activity.inkView.lassoSettings = LassoSettings(shape = LassoShape.FREEHAND)
                    activity.inkView.onSelectionEdit={ _,expected,replacements,_ ->
                        val doc=DocumentFactory.blankA4("perf",page.id,"layer",0).copy(pages=listOf(page))
                        val result=doc.applyCommand(DocumentCommand.EditStrokes("move",page.id,expected,replacements),1) as CommandResult.Applied
                        page=result.document.pages.single()
                        activity.inkView.setPage(page)
                        true
                    }
                }
                instrumentation.waitForIdleSync()
                val selection=ArrayList<Double>(); val dispatch=ArrayList<Double>(); val movement=ArrayList<Double>(); val preview=ArrayList<Double>()
                var selectedCount=0
                repeat(if(large) 5 else 12) {
                    val frame=CountDownLatch(1)
                    var began=0L
                    scenario.onActivity { activity ->
                        val v=activity.inkView
                        v.setSelectedStrokeIds(emptySet())
                        v.onSelectionChanged={ ids -> if(ids.isNotEmpty()) {
                            selectedCount=ids.size
                            v.viewTreeObserver.registerFrameCommitCallback { selection+=(System.nanoTime()-began)/1e6;frame.countDown() }
                            v.invalidate()
                        } }
                        val p0=v.documentPointForTesting(0f,0f);val p1=v.documentPointForTesting(100f,100f)
                        val scale=100f/(p1.first-p0.first)
                        fun sx(x:Float)=(x-p0.first)*scale
                        fun sy(y:Float)=(y-p0.second)*scale
                        val start=SystemClock.uptimeMillis()
                        val endX = if (freehand) 560f else if (large) 580f else 85f
                        val endY = if (freehand) 92f else if (large) 180f else 45f
                        if (freehand) {
                            for (step in 0 until 320) {
                                val angle = step * Math.PI / 160
                                send(v, if (step == 0) MotionEvent.ACTION_DOWN else MotionEvent.ACTION_MOVE,
                                    sx(300f + 260f * kotlin.math.cos(angle).toFloat()),
                                    sy(92f + 69f * kotlin.math.sin(angle).toFloat()), start)
                            }
                        } else {
                            send(v,MotionEvent.ACTION_DOWN,sx(15f),sy(15f),start)
                            send(v,MotionEvent.ACTION_MOVE,sx(endX),sy(endY),start)
                        }
                        began=System.nanoTime()
                        val input=System.nanoTime()
                        send(v,MotionEvent.ACTION_UP,sx(endX),sy(endY),start)
                        dispatch+=(System.nanoTime()-input)/1e6
                    }
                    assertTrue("No selection frame",frame.await(30,TimeUnit.SECONDS))
                }
                repeat(if(large) 5 else 12) { iteration ->
                    val frame=CountDownLatch(1)
                    val previewFrame=CountDownLatch(1)
                    var began=0L
                    var endX=0f;var endY=0f;var start=0L
                    scenario.onActivity { activity ->
                        val v=activity.inkView
                        val box=v.selectionBoundsForTesting
                        val x=box.centerX();val y=box.centerY()
                        val dx=(if(iteration%2==0) 1 else -1)*v.resources.displayMetrics.density*24
                        endX=x+dx;endY=y
                        val source=v.onSelectionEdit
                        v.onSelectionEdit={ p,e,r,i ->
                            val accepted=source(p,e,r,i)
                            v.onSelectionEdit=source
                            v.viewTreeObserver.registerFrameCommitCallback { movement+=(System.nanoTime()-began)/1e6;frame.countDown() }
                            v.invalidate();accepted
                        }
                        start=SystemClock.uptimeMillis()
                        send(v,MotionEvent.ACTION_DOWN,x,y,start)
                        val input=System.nanoTime()
                        v.viewTreeObserver.registerFrameCommitCallback { preview+=(System.nanoTime()-input)/1e6;previewFrame.countDown() }
                        send(v,MotionEvent.ACTION_MOVE,endX,endY,start)
                        dispatch+=(System.nanoTime()-input)/1e6
                    }
                    assertTrue("No provisional move frame",previewFrame.await(30,TimeUnit.SECONDS))
                    scenario.onActivity { activity ->
                        began=System.nanoTime()
                        send(activity.inkView,MotionEvent.ACTION_UP,endX,endY,start)
                    }
                    assertTrue("Move was not published",frame.await(30,TimeUnit.SECONDS))
                }
                if(freehand) assertTrue(selectedCount in 600..850) else if(large)assertEquals(count,selectedCount)
                val message="LASSO count=$count selected=$selectedCount firstSelectionMs=${selection.first()} warmSelectionP95Ms=${p95(selection.drop(1))} movePreviewP95Ms=${p95(preview)} moveCommitP95Ms=${p95(movement)} dispatchP95Ms=${p95(dispatch)} dispatchMaxMs=${dispatch.max()}"
                instrumentation.sendStatus(0,Bundle().apply { putString("stream",message+"\n") })
            }
        }
    }
    private fun p95(values:List<Double>)=values.sorted()[((values.size-1)*0.95).toInt()]
    private fun send(v:InkEditorView,action:Int,x:Float,y:Float,start:Long) {
        val props=arrayOf(MotionEvent.PointerProperties().apply { id=1;toolType=MotionEvent.TOOL_TYPE_STYLUS })
        val coords=arrayOf(MotionEvent.PointerCoords().apply { this.x=x;this.y=y;pressure=0.6f })
        val event=MotionEvent.obtain(start,SystemClock.uptimeMillis(),action,1,props,coords,0,0,1f,1f,0,0,InputDevice.SOURCE_STYLUS,0)
        try { v.dispatchTouchEvent(event) } finally { event.recycle() }
    }
}
