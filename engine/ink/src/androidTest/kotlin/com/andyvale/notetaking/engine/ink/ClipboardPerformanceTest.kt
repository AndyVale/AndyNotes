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

/** Release-library measurements on the existing crowded-page arrangement. No note contents logged. */
class ClipboardPerformanceTest {
    @Test fun crowdedCopyDuplicateAndRecolor() {
        val instrumentation=InstrumentationRegistry.getInstrumentation()
        ActivityScenario.launch(InkTestActivity::class.java).use { scenario ->
            instrumentation.waitForIdleSync()
            for(count in listOf(1000,5000)) {
                var document=DocumentFactory.blankA4("perf","page-$count","layer",0)
                val strokes=List(count) { i ->
                    val x=20f+(i%40)*14f;val y=20f+(i/40)*6f
                    DocumentElement.InkStroke("stroke-$i",InkBrush(InkBrushFamily.PRESSURE_PEN,0xFF000000,1f,0.1f),
                        List(128) { j->StrokeSample(x+j*0.075f,y+if(j%2==0) 0.1f else 0f,j.toLong(),pressure=0.5f) },i.toLong())
                }
                document=document.copy(pages=listOf(document.pages.single().copy(layers=listOf(NoteLayer("layer",strokes)))))
                val selected=strokes.take(25).mapTo(HashSet()) { it.id }
                var owner=emptySet<String>()
                var frame=CountDownLatch(1)
                var began=0L
                var samples=ArrayList<Double>()
                val copy=ArrayList<Double>();val duplicate=ArrayList<Double>();val recolor=ArrayList<Double>();val dispatch=ArrayList<Double>()
                scenario.onActivity { activity ->
                    val v=activity.inkView
                    v.onSelectionChanged={ owner=it }
                    v.onSelectionEdit={ pageId,expected,replacements,insertions ->
                        val result=document.applyCommand(DocumentCommand.EditStrokes("edit",pageId,expected,replacements,insertions),1)
                        assertTrue(result is CommandResult.Applied)
                        document=(result as CommandResult.Applied).document
                        val previous=owner
                        v.updatePageSelection(document.pages.single(),previous)
                        v.viewTreeObserver.registerFrameCommitCallback { samples+=(System.nanoTime()-began)/1e6;frame.countDown() }
                        v.invalidate();true
                    }
                    v.setPage(document.pages.single());v.tool=InkTool.LASSO
                }
                instrumentation.waitForIdleSync()
                repeat(10) { iteration ->
                    scenario.onActivity { activity ->
                        val v=activity.inkView;v.setSelectedStrokeIds(selected)
                        val start=System.nanoTime();action(v,SelectionAction.COPY);copy+=(System.nanoTime()-start)/1e6
                    }
                    for(mode in listOf("duplicate","recolor","cut")) {
                        frame=CountDownLatch(1)
                        samples=when(mode) { "duplicate"->duplicate;"recolor"->recolor;else->ArrayList() }
                        scenario.onActivity { activity ->
                            val v=activity.inkView
                            began=System.nanoTime()
                            when(mode) {
                                "duplicate"->action(v,SelectionAction.DUPLICATE)
                                "recolor"->assertTrue(v.recolorSelection(document.pages.single().id,owner,
                                    if(iteration%2==0) 0xFF445566.toInt() else 0xFF778899.toInt()))
                                else->action(v,SelectionAction.CUT)
                            }
                            dispatch+=(System.nanoTime()-began)/1e6
                        }
                        assertTrue("No $mode frame",frame.await(30,TimeUnit.SECONDS))
                    }
                }
                val message="CLIPBOARD count=$count selected=25 copyDispatchP95Ms=${p95(copy)} duplicateFrameP95Ms=${p95(duplicate)} recolorFrameP95Ms=${p95(recolor)} actionDispatchP95Ms=${p95(dispatch)} actionDispatchMaxMs=${dispatch.max()}"
                instrumentation.sendStatus(0,Bundle().apply { putString("stream",message+"\n") })
            }
        }
    }
    private fun p95(values:List<Double>)=values.sorted()[((values.size-1)*0.95).toInt()]
    private fun action(view:InkEditorView,action:SelectionAction) {
        val bounds=view.actionBoundsForTesting(action)
        val t=SystemClock.uptimeMillis()
        val props=arrayOf(MotionEvent.PointerProperties().apply { id=1;toolType=MotionEvent.TOOL_TYPE_STYLUS })
        val coords=arrayOf(MotionEvent.PointerCoords().apply { x=bounds.centerX();y=bounds.centerY();pressure=0.5f })
        for(kind in listOf(MotionEvent.ACTION_DOWN,MotionEvent.ACTION_UP)) {
            val event=MotionEvent.obtain(t,SystemClock.uptimeMillis(),kind,1,props,coords,0,0,1f,1f,0,0,InputDevice.SOURCE_STYLUS,0)
            try { view.dispatchTouchEvent(event) } finally { event.recycle() }
        }
    }
}
