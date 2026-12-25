package com.andyvale.notetaking.engine.ink

import android.os.SystemClock
import android.view.MotionEvent
import android.view.InputDevice
import androidx.test.core.app.ActivityScenario
import com.andyvale.notetaking.core.contracts.*
import com.andyvale.notetaking.core.document.*
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.*
import org.junit.Test

/** All edits are synthetic in the isolated Ink test APK; never opens the user's library. */
class PenShortcutsDeviceTest {
    private fun await(s:ActivityScenario<InkTestActivity>,predicate:(InkEditorView)->Boolean) {
        val end=SystemClock.elapsedRealtime()+8000
        while(SystemClock.elapsedRealtime()<end) { var done=false;s.onActivity { done=predicate(it.inkView) };if(done)return;SystemClock.sleep(20) }
        fail("Synthetic pen shortcut did not settle")
    }
    private fun setup(view:InkEditorView) {
        view.setPage(DocumentFactory.blankA4("test","page","layer",0).pages.single())
        view.penDeviceIdentityForTesting=PenDeviceIdentity("synthetic","Synthetic pen")
        view.shortcutProfiles=listOf(PenDeviceProfile("synthetic","Synthetic pen",listOf(
            PenButtonBinding("button:32","lower",PenButtonAction.CURRENT_ERASER),
            PenButtonBinding("button:64","upper",PenButtonAction.LASSO))))
    }
    private fun send(view:InkEditorView,action:Int,x:Float,y:Float,buttons:Int=0) {
        val now=SystemClock.uptimeMillis()
        val p=arrayOf(MotionEvent.PointerProperties().apply { id=7;toolType=MotionEvent.TOOL_TYPE_STYLUS })
        val c=arrayOf(MotionEvent.PointerCoords().apply { this.x=x;this.y=y;pressure=.7f })
        val e=MotionEvent.obtain(now,now,action,1,p,c,0,buttons,1f,1f,0,0,InputDevice.SOURCE_STYLUS,0)
        try { assertTrue(view.dispatchTouchEvent(e)) } finally { e.recycle() }
    }
    @Test fun continuousPenEraserPenWaitsForPublicationAndCommitsInOrder() {
        ActivityScenario.launch(InkTestActivity::class.java).use { s ->
            await(s) { it.isLaidOut }
            val captures=AtomicInteger();val erases=AtomicInteger()
            lateinit var page:NotePage
            s.onActivity { activity ->
                val v=activity.inkView;setup(v)
                val center=v.documentPointForTesting(v.width/2f,v.height/2f)
                val target=DocumentElement.InkStroke("target",InkBrush(InkBrushFamily.PRESSURE_PEN,0xff000000,2f,.1f),
                    listOf(StrokeSample(center.first-8,center.second,0,.7f),StrokeSample(center.first+8,center.second,20,.7f)),0)
                page=DocumentFactory.blankA4("test","page","layer",0).pages.single().let { it.copy(layers=listOf(it.layers.single().copy(elements=listOf(target)))) }
                v.setPage(page)
                v.onStrokeCompleted={ capture ->
                    val n=captures.incrementAndGet()
                    val stroke=DocumentElement.InkStroke("written-$n",capture.brush,capture.samples,n.toLong())
                    page=page.copy(layers=listOf(page.layers.single().copy(elements=page.layers.single().elements+stroke)))
                    // Post publication to exercise the async document/Compose boundary.
                    v.post { v.setPage(page) };true
                }
                v.onStrokesErased={ ids ->
                    erases.incrementAndGet();page=page.copy(layers=listOf(page.layers.single().copy(elements=page.layers.single().elements.filterNot { it.id in ids })))
                    v.post { v.setPage(page) };true
                }
                val x=v.width/2f;val y=v.height/2f
                send(v,0,x-150,y-100);send(v,2,x-120,y-100)
                send(v,2,x,y,32);send(v,2,x+10,y,32)
                send(v,2,x+140,y+100,0);send(v,2,x+160,y+100);send(v,1,x+170,y+100)
            }
            await(s) { captures.get()==2 && erases.get()==1 && !it.eraserPendingForTesting }
            s.onActivity { assertFalse(page.layers.single().elements.any { it.id=="target" });assertEquals(listOf("written-2"),page.layers.single().elements.map { stroke -> stroke.id }) }
        }
    }
    @Test fun leavingHoverAfterLiftDoesNotDiscardTheCompletedQueuedEraser() {
        ActivityScenario.launch(InkTestActivity::class.java).use { s ->
            await(s) { it.isLaidOut };val erased=AtomicInteger()
            s.onActivity { activity ->
                val v=activity.inkView;setup(v)
                var page=DocumentFactory.blankA4("test","page","layer",0).pages.single()
                v.onStrokeCompleted={ c ->
                    page=page.copy(layers=listOf(page.layers.single().copy(elements=listOf(DocumentElement.InkStroke("written",c.brush,c.samples,0)))))
                    v.post { v.setPage(page) };true
                }
                v.onStrokesErased={ ids ->
                    assertTrue("written" in ids);erased.incrementAndGet()
                    page=page.copy(layers=listOf(page.layers.single().copy(elements=emptyList())))
                    v.post { v.setPage(page) };true
                }
                val x=v.width/2f;val y=v.height/2f
                send(v,0,x-30,y);send(v,2,x,y)
                send(v,2,x+10,y,32);send(v,1,x+10,y,32)
                val p=arrayOf(MotionEvent.PointerProperties().apply { id=7;toolType=MotionEvent.TOOL_TYPE_STYLUS })
                val c=arrayOf(MotionEvent.PointerCoords().apply { this.x=x+10;this.y=y })
                val now=SystemClock.uptimeMillis()
                val e=MotionEvent.obtain(now,now,MotionEvent.ACTION_HOVER_EXIT,1,p,c,0,32,1f,1f,0,0,InputDevice.SOURCE_STYLUS,0)
                try { v.dispatchHoverEventForTesting(e) } finally { e.recycle() }
            }
            await(s) { erased.get()==1 && !it.eraserPendingForTesting }
        }
    }

    @Test fun pressingUpperDuringWritingStartsLassoAfterTheInkPublication() {
        ActivityScenario.launch(InkTestActivity::class.java).use { s ->
            await(s) { it.isLaidOut }
            val captures=AtomicInteger()
            s.onActivity { activity ->
                val v=activity.inkView;setup(v)
                val x=v.width/2f;val y=v.height/2f;val p=v.documentPointForTesting(x,y)
                val dot=DocumentElement.InkStroke("dot",InkBrush(InkBrushFamily.PRESSURE_PEN,0xff000000,2f,.1f),listOf(StrokeSample(p.first,p.second,0,.7f)),0)
                var page=DocumentFactory.blankA4("test","page","layer",0).pages.single()
                page=page.copy(layers=listOf(page.layers.single().copy(elements=listOf(dot))))
                v.setPage(page)
                v.onStrokeCompleted={ c ->
                    val n=captures.incrementAndGet()
                    page=page.copy(layers=listOf(page.layers.single().copy(elements=page.layers.single().elements+
                        DocumentElement.InkStroke("written-$n",c.brush,c.samples,n.toLong()))))
                    v.post { v.setPage(page) };true
                }
                var effective:InkTool?=null
                v.onEffectiveToolChanged={ effective=it }
                send(v,0,x-150,y-80);send(v,2,x-80,y-80)
                val props=arrayOf(MotionEvent.PointerProperties().apply { id=7;toolType=MotionEvent.TOOL_TYPE_STYLUS })
                val coords=arrayOf(MotionEvent.PointerCoords().apply { this.x=x-80;this.y=y-80;pressure=.7f })
                val now=SystemClock.uptimeMillis()
                val press=MotionEvent.obtain(now,now,MotionEvent.ACTION_BUTTON_PRESS,1,props,coords,0,64,1f,1f,0,0,InputDevice.SOURCE_STYLUS,0)
                try { assertTrue(v.dispatchGenericMotionEvent(press)) } finally { press.recycle() }
                assertEquals(InkTool.LASSO,effective)
                send(v,2,x+80,y-80,64)
                send(v,2,x+80,y+80,64);send(v,2,x-80,y+80,64)
                send(v,2,x-80,y-80,0);send(v,1,x-80,y-80)
            }
            await(s) { "dot" in it.selectedStrokeIdsForTesting }
            assertEquals(1,captures.get())
        }
    }

    @Test fun upperButtonCompletesFreehandSelectionWithoutDrawingAfterRelease() {
        ActivityScenario.launch(InkTestActivity::class.java).use { s ->
            await(s) { it.isLaidOut }
            val captures=AtomicInteger()
            s.onActivity { activity ->
                val v=activity.inkView;setup(v);v.onStrokeCompleted={captures.incrementAndGet();false}
                val x=v.width/2f;val y=v.height/2f;val p=v.documentPointForTesting(x,y)
                val dot=DocumentElement.InkStroke("dot",InkBrush(InkBrushFamily.PRESSURE_PEN,0xff000000,2f,.1f),listOf(StrokeSample(p.first,p.second,0,.7f)),0)
                val page=DocumentFactory.blankA4("test","page","layer",0).pages.single()
                v.setPage(page.copy(layers=listOf(page.layers.single().copy(elements=listOf(dot)))))
                send(v,0,x-80,y-80,64);send(v,2,x+80,y-80,64);send(v,2,x+80,y+80,64);send(v,2,x-80,y+80,64)
                send(v,2,x-80,y-80,0);send(v,2,x+150,y+150,0);send(v,1,x+150,y+150)
            }
            await(s) { it.selectedStrokeIdsForTesting==setOf("dot") }
            s.onActivity { activity ->
                val v=activity.inkView
                val x=v.width/2f
                val y=(v.selectionBoundsForTesting.top-80*v.resources.displayMetrics.density).coerceAtLeast(24f)
                // A tap after releasing the shortcut dismisses, including on
                // the synchronous Magic path. With no selection a dot is ink.
                for(mode in listOf(PenMode.REGULAR,PenMode.MAGIC)) {
                    v.penMode=mode
                    v.setSelectedStrokeIds(setOf("dot"))
                    send(v,0,x,y);send(v,1,x+1,y)
                    assertTrue(v.selectedStrokeIdsForTesting.isEmpty())
                    assertEquals(0,captures.get())
                }
                send(v,0,x,y);send(v,1,x,y)
                assertEquals(1,captures.get())
                v.setSelectedStrokeIds(setOf("dot"))
                val start=v.documentPointForTesting(x,y)
                v.onStrokeCompleted={ capture ->
                    assertEquals(start.first,capture.samples.first().xPoints,.01f)
                    assertEquals(start.second,capture.samples.first().yPoints,.01f)
                    captures.incrementAndGet();false
                }
                send(v,0,x,y);send(v,2,x+100,y);send(v,1,x,y)
            }
            await(s) { captures.get()==2 }
        }
    }
}
