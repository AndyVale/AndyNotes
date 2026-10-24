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

/** Release-library fixture: identical crowded arrangement, 25 selected 128-sample strokes. */
class TransformPerformanceTest {
    @Test fun crowdedAnchoredScaleSideStretchRotateAndMirror() {
        val instrumentation=InstrumentationRegistry.getInstrumentation()
        ActivityScenario.launch(InkTestActivity::class.java).use { scenario ->
            for(count in listOf(1000,5000)) {
                var document=DocumentFactory.blankA4("perf","page-$count","layer",0)
                val strokes=List(count) { i ->
                    val x=20f+(i%40)*14f;val y=20f+(i/40)*6f
                    DocumentElement.InkStroke("stroke-$i",InkBrush(InkBrushFamily.PRESSURE_PEN,0xFF000000,1f,0.1f),
                        List(128) { j->StrokeSample(x+j*0.075f,y+if(j%2==0) 0.1f else 0f,j.toLong(),pressure=0.5f) },i.toLong())
                }
                document=document.copy(pages=listOf(document.pages.single().copy(layers=listOf(NoteLayer("layer",strokes)))))
                val selected=strokes.take(25).mapTo(HashSet()) { it.id }
                var frame=CountDownLatch(1);var began=0L
                val completion=ArrayList<Double>();val preview=ArrayList<Double>();val dispatch=ArrayList<Double>();val sidePreview=ArrayList<Double>()
                scenario.onActivity { activity ->
                    val v=activity.inkView
                    v.onSelectionEdit={ pageId,expected,replacements,insertions ->
                        val result=document.applyCommand(DocumentCommand.EditStrokes("edit",pageId,expected,replacements,insertions),1)
                        assertTrue(result is CommandResult.Applied)
                        document=(result as CommandResult.Applied).document
                        v.updatePageSelection(document.pages.single(),selected)
                        v.viewTreeObserver.registerFrameCommitCallback { completion+=(System.nanoTime()-began)/1e6;frame.countDown() }
                        v.invalidate();true
                    }
                    v.setPage(document.pages.single());v.tool=InkTool.LASSO;v.setSelectedStrokeIds(selected)
                }
                instrumentation.waitForIdleSync()
                repeat(10) { iteration ->
                    for(action in listOf(SelectionAction.SCALE_TR,SelectionAction.ROTATE,SelectionAction.MIRROR_H,SelectionAction.RESIZE_R,SelectionAction.RESIZE_B)) {
                        var endX=0f;var endY=0f;var time=0L
                        if(action!=SelectionAction.MIRROR_H) {
                            val previewFrame=CountDownLatch(1)
                            scenario.onActivity { activity ->
                                val v=activity.inkView;val h=v.actionBoundsForTesting(action)
                                val b=if(action==SelectionAction.ROTATE) v.selectionBoundsForTesting else v.selectionFrameForTesting
                                time=SystemClock.uptimeMillis()
                                send(v,MotionEvent.ACTION_DOWN,time,h.centerX(),h.centerY())
                                if(action==SelectionAction.ROTATE) {
                                    val angle=0.35f;val x=h.centerX()-b.centerX();val y=h.centerY()-b.centerY()
                                    endX=b.centerX()+x*kotlin.math.cos(angle)-y*kotlin.math.sin(angle)
                                    endY=b.centerY()+x*kotlin.math.sin(angle)+y*kotlin.math.cos(angle)
                                } else {
                                    val ratio=if(iteration%2==0) 1.2f else 1f/1.2f
                                    endX=if(action==SelectionAction.RESIZE_B) h.centerX() else b.left+(h.centerX()-b.left)*ratio
                                    endY=when(action) {
                                        SelectionAction.RESIZE_R->h.centerY()
                                        SelectionAction.RESIZE_B->b.top+(h.centerY()-b.top)*ratio
                                        else->b.bottom+(h.centerY()-b.bottom)*ratio
                                    }
                                }
                                val start=System.nanoTime()
                                if(action.name.startsWith("RESIZE_")) {
                                    v.onSelectionMeshPreviewReadyForTesting={
                                        v.onSelectionMeshPreviewReadyForTesting=null
                                        v.viewTreeObserver.registerFrameCommitCallback { sidePreview+=(System.nanoTime()-start)/1e6;previewFrame.countDown() }
                                    }
                                } else v.viewTreeObserver.registerFrameCommitCallback { preview+=(System.nanoTime()-start)/1e6;previewFrame.countDown() }
                                send(v,MotionEvent.ACTION_MOVE,time,endX,endY);dispatch+=(System.nanoTime()-start)/1e6
                            }
                            assertTrue("No preview frame",previewFrame.await(15,TimeUnit.SECONDS))
                        }
                        frame=CountDownLatch(1)
                        scenario.onActivity { activity ->
                            val v=activity.inkView;began=System.nanoTime()
                            if(action==SelectionAction.MIRROR_H) {
                                val h=v.actionBoundsForTesting(action);time=SystemClock.uptimeMillis()
                                send(v,MotionEvent.ACTION_DOWN,time,h.centerX(),h.centerY());send(v,MotionEvent.ACTION_UP,time,h.centerX(),h.centerY())
                            } else send(v,MotionEvent.ACTION_UP,time,endX,endY)
                            dispatch+=(System.nanoTime()-began)/1e6
                        }
                        assertTrue("No completed transform frame",frame.await(30,TimeUnit.SECONDS))
                    }
                }
                instrumentation.sendStatus(0,Bundle().apply { putString("stream",
                    "ANCHORED_TRANSFORM count=$count selected=25 cachedPreviewFrameP95Ms=${p95(preview)} sideInkPreviewFrameP95Ms=${p95(sidePreview)} completedFrameP95Ms=${p95(completion)} dispatchP95Ms=${p95(dispatch)} dispatchMaxMs=${dispatch.max()}\n") })
            }
        }
    }
    private fun p95(values:List<Double>)=values.sorted()[((values.size-1)*0.95).toInt()]
    private fun send(view:InkEditorView,action:Int,time:Long,x:Float,y:Float) {
        val props=arrayOf(MotionEvent.PointerProperties().apply { id=1;toolType=MotionEvent.TOOL_TYPE_STYLUS })
        val coords=arrayOf(MotionEvent.PointerCoords().apply { this.x=x;this.y=y;pressure=0.5f })
        val event=MotionEvent.obtain(time,SystemClock.uptimeMillis(),action,1,props,coords,0,0,1f,1f,0,0,InputDevice.SOURCE_STYLUS,0)
        try { view.dispatchTouchEvent(event) } finally { event.recycle() }
    }
}
