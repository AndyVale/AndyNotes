package com.andyvale.notetaking.engine.ink

import android.graphics.RectF
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.ViewConfiguration
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import com.andyvale.notetaking.core.document.*
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

/** Immutable clipboard, command ordering, and native pen-hold checks on disposable pages. */
class LassoClipboardDeviceTest {
    @Before fun resetClipboard() { ApplicationStrokeClipboard.instance.clear() }

    @Test fun duplicateKeepsOriginalLayersAndSelectsOnlyIndependentCopies() = fixture { f ->
        val originals=f.document.pages.single().layers.flatMap { it.elements }.filterIsInstance<DocumentElement.InkStroke>()
        f.selectAll();f.action(SelectionAction.DUPLICATE);f.awaitEdits(1)
        f.scenario.onActivity { activity ->
            val page=f.document.pages.single()
            assertEquals(2,page.layers.size)
            assertEquals(originals[0],page.layers[0].elements[0])
            assertEquals(originals[1],page.layers[1].elements[0])
            val copies=page.layers.map { it.elements[1] as DocumentElement.InkStroke }
            assertEquals(copies.mapTo(HashSet()) { it.id },activity.inkView.selectedStrokeIdsForTesting)
            assertEquals(copies.mapTo(HashSet()) { it.id },f.ownerSelection)
            assertTrue(copies.none { c -> originals.any { it.id==c.id } })
            assertTrue(copies.all { it.captureOrder>1 })
            val density=activity.inkView.resources.displayMetrics.density
            val a=activity.inkView.documentPointForTesting(0f,0f)
            val b=activity.inkView.documentPointForTesting(12*density,12*density)
            assertEquals(b.first-a.first,copies[0].samples[0].xPoints-originals[0].samples[0].xPoints,0.01f)
            assertEquals(originals[0].samples[0].pressure,copies[0].samples[0].pressure)
            assertEquals(originals[0].samples[0].orientationRadians,copies[0].samples[0].orientationRadians)
            assertNull(ApplicationStrokeClipboard.instance.snapshot)
            f.undo(activity.inkView)
            assertEquals(originals,f.document.pages.single().layers.flatMap { it.elements })
            assertTrue(activity.inkView.selectedStrokeIdsForTesting.isEmpty())
        }
    }

    @Test fun copyAcrossNotesAndPagesPastesAtHeldPointWithoutInkOrExtraLayers() {
        lateinit var source:List<DocumentElement.InkStroke>
        fixture { f ->
            source=f.document.pages.single().layers.flatMap { it.elements }.filterIsInstance<DocumentElement.InkStroke>()
            f.selectAll();f.action(SelectionAction.COPY)
            assertEquals(0,f.edits)
            assertEquals(source,ApplicationStrokeClipboard.instance.snapshot?.strokes)
        }
        fixture(blank=true,note="destination") { f ->
            var point=0f to 0f
            f.scenario.onActivity { activity ->
                val v=activity.inkView;v.tool=InkTool.PEN
                point=v.documentPointForTesting(v.width/2f,v.height/2f)
            }
            f.holdAndPaste()
            f.awaitEdits(1)
            f.scenario.onActivity { activity ->
                val page=f.document.pages.single()
                assertEquals(1,page.layers.size)
                val copies=page.layers.single().elements.filterIsInstance<DocumentElement.InkStroke>()
                assertEquals(source.size,copies.size)
                assertEquals(source.map { it.brush },copies.map { it.brush })
                assertEquals(source.map { it.samples[0].pressure },copies.map { it.samples[0].pressure })
                val bounds=groupBounds(copies)
                assertEquals(point.first,bounds.centerX(),0.02f)
                assertEquals(point.second,bounds.centerY(),0.02f)
                assertEquals(copies.mapTo(HashSet()) { it.id },activity.inkView.selectedStrokeIdsForTesting)
                assertEquals(0,f.ink)
                assertEquals(1L,f.document.revision)
                assertEquals(1,f.history.size)
                f.undo(activity.inkView)
                assertTrue(f.document.pages.single().layers.single().elements.isEmpty())
                // A new destination page uses the same private clipboard.
                val next=DocumentFactory.blankA4("destination","next-page","next-layer",0).pages.single()
                f.document=f.document.copy(pages=listOf(next))
                activity.inkView.updatePageSelection(next,emptySet())
            }
            f.holdAndPaste();f.awaitEdits(2)
            assertEquals(2,f.document.pages.single().layers.single().elements.size)
        }
    }

    @Test fun cutPublishesClipboardOnlyAfterAcceptanceAndUndoRestoresOriginals() = fixture { f ->
        val old=f.document.pages.single().layers.flatMap { it.elements }.filterIsInstance<DocumentElement.InkStroke>().first()
        ApplicationStrokeClipboard.instance.copy(listOf(old),old.samples[0].xPoints,old.samples[0].yPoints)
        val before=ApplicationStrokeClipboard.instance.snapshot
        f.selectAll();f.reject=true;f.action(SelectionAction.CUT)
        assertSame(before,ApplicationStrokeClipboard.instance.snapshot)
        assertEquals(0,f.edits)
        f.reject=false;f.action(SelectionAction.CUT);f.awaitEdits(1)
        assertEquals(2,ApplicationStrokeClipboard.instance.snapshot?.strokes?.size)
        f.scenario.onActivity { activity ->
            assertTrue(f.document.pages.single().layers.all { it.elements.isEmpty() })
            f.undo(activity.inkView)
            assertEquals(2,f.document.pages.single().layers.flatMap { it.elements }.size)
        }
        f.holdAndPaste(x=8f,y=8f);f.awaitEdits(2)
        f.scenario.onActivity { activity ->
            val copies=f.document.pages.single().layers.flatMap { it.elements }.filterIsInstance<DocumentElement.InkStroke>()
                .filter { it.id in activity.inkView.selectedStrokeIdsForTesting }
            assertTrue(groupBounds(copies).centerX()<0)
            val bin=activity.inkView.selectionDeleteBoundsForTesting
            assertTrue(bin.left>=0 && bin.top>=0 && bin.right<=activity.inkView.width && bin.bottom<=activity.inkView.height)
            assertEquals(0,f.ink)
        }
    }

    @Test fun recolorKeepsIdentitiesMetadataAndOrderAndUndoRestoresMixedColors() = fixture { f ->
        f.selectAll()
        val before=f.document
        f.scenario.onActivity { activity ->
            assertTrue(activity.inkView.recolorSelection(before.pages.single().id,f.ownerSelection,0xFF445566.toInt()))
        }
        f.awaitEdits(1)
        f.scenario.onActivity { activity ->
            val after=f.document.pages.single().layers.flatMap { it.elements }.filterIsInstance<DocumentElement.InkStroke>()
            val originals=before.pages.single().layers.flatMap { it.elements }.filterIsInstance<DocumentElement.InkStroke>()
            assertEquals(originals.map { it.id },after.map { it.id })
            assertEquals(originals.map { it.samples },after.map { it.samples })
            assertEquals(originals.map { it.captureOrder },after.map { it.captureOrder })
            assertTrue(after.all { it.brush.colorArgb==0xFF445566 })
            assertEquals(setOf("a","b"),activity.inkView.selectedStrokeIdsForTesting)
            f.undo(activity.inkView)
            assertEquals(before.pages,f.document.pages)
            assertEquals(setOf("a","b"),activity.inkView.selectedStrokeIdsForTesting)
        }
    }

    @Test fun completedRecolorSurvivesWindowChangesAndBackpressuresSuccessiveColors() = fixture { f ->
        f.selectAll()
        f.scenario.onActivity { activity ->
            val v=activity.inkView
            assertTrue(v.recolorSelection(f.document.pages.single().id,f.ownerSelection,0xFF445566.toInt()))
            assertFalse(v.recolorSelection(f.document.pages.single().id,f.ownerSelection,0xFFABCDEF.toInt()))
            v.onWindowFocusChanged(false)
            v.layout(0,0,v.width,v.height-20)
            v.onWindowFocusChanged(true)
        }
        f.awaitEdits(1)
        f.scenario.onActivity { activity ->
            assertTrue(activity.inkView.recolorSelection(f.document.pages.single().id,f.ownerSelection,0xFFABCDEF.toInt()))
        }
        f.awaitEdits(2)
        assertTrue(f.document.pages.single().layers.flatMap { it.elements }.filterIsInstance<DocumentElement.InkStroke>()
            .all { it.brush.colorArgb==0xFFABCDEF })
        assertEquals(2,f.history.size)
    }

    @Test fun canceledOrMovingPenAndErasersDoNotOfferPaste() = fixture { f ->
        f.selectAll();f.action(SelectionAction.COPY)
        f.scenario.onActivity { activity ->
            val v=activity.inkView;v.setSelectedStrokeIds(emptySet());v.tool=InkTool.PEN
            val x=v.width/2f;val y=v.height/2f;val t=SystemClock.uptimeMillis()
            send(v,MotionEvent.ACTION_DOWN,t,x,y)
            send(v,MotionEvent.ACTION_MOVE,t,x+100,y)
            send(v,MotionEvent.ACTION_CANCEL,t,x+100,y)
        }
        SystemClock.sleep(ViewConfiguration.getLongPressTimeout().toLong()+80)
        f.scenario.onActivity { assertTrue(it.inkView.pasteBoundsForTesting.isEmpty) }
        for(tool in listOf(InkTool.STROKE_ERASER,InkTool.REGULAR_ERASER)) {
            var time=0L
            f.scenario.onActivity { activity ->
                val v=activity.inkView;v.tool=tool;time=SystemClock.uptimeMillis()
                send(v,MotionEvent.ACTION_DOWN,time,v.width/2f,v.height/2f)
            }
            SystemClock.sleep(ViewConfiguration.getLongPressTimeout().toLong()+80)
            f.scenario.onActivity { activity ->
                val v=activity.inkView;assertTrue(v.pasteBoundsForTesting.isEmpty)
                send(v,MotionEvent.ACTION_CANCEL,time,v.width/2f,v.height/2f)
            }
        }
        f.scenario.onActivity { activity ->
            val v=activity.inkView;v.tool=InkTool.PEN
            send(v,MotionEvent.ACTION_DOWN,SystemClock.uptimeMillis(),v.width/2f,v.height/2f)
        }
        SystemClock.sleep(ViewConfiguration.getLongPressTimeout().toLong()+80)
        f.await { !it.pasteBoundsForTesting.isEmpty }
        f.scenario.onActivity { activity ->
            val v=activity.inkView
            send(v,MotionEvent.ACTION_CANCEL,SystemClock.uptimeMillis(),v.width/2f,v.height/2f)
            assertTrue(v.pasteBoundsForTesting.isEmpty)
        }
        assertEquals(0,f.ink);assertEquals(0,f.edits)
    }

    private fun fixture(blank:Boolean=false,note:String="source",test:(Fixture)->Unit) {
        ActivityScenario.launch(InkTestActivity::class.java).use { scenario ->
            val f=Fixture(scenario,blank,note)
            f.await { it.width>0 && it.height>0 }
            scenario.onActivity { activity ->
                val v=activity.inkView
                v.onSelectionChanged={ f.ownerSelection=it }
                v.onStrokeCompleted={ f.ink++;false }
                v.onSelectionEdit={ pageId,expected,replacements,insertions ->
                    if(f.reject) false else {
                        val result=f.document.applyCommand(DocumentCommand.EditStrokes("edit-${f.edits}",pageId,expected,replacements,insertions),1)
                        assertTrue(result is CommandResult.Applied)
                        f.history.add(f.document);f.document=(result as CommandResult.Applied).document;f.edits++
                        val priorOwner=f.ownerSelection
                        v.updatePageSelection(f.document.pages.single(),priorOwner)
                        true
                    }
                }
                v.setPage(f.document.pages.single());v.tool=InkTool.LASSO
            }
            test(f)
        }
    }
    private class Fixture(val scenario:ActivityScenario<InkTestActivity>,blank:Boolean,note:String) {
        var document=DocumentFactory.blankA4(note,"$note-page","layer",0).let { doc -> if(blank) doc else
            doc.copy(pages=listOf(doc.pages.single().copy(layers=listOf(
                NoteLayer("lower",listOf(stroke("a",290f,400f,0,0xFF0000FF))),
                NoteLayer("upper",listOf(stroke("b",310f,420f,1,0xFFFF0000)))
            )))) }
        val history=ArrayList<NoteDocument>()
        var edits=0;var ink=0;var reject=false;var ownerSelection=emptySet<String>()
        fun selectAll() { scenario.onActivity { it.inkView.setSelectedStrokeIds(document.pages.single().layers.flatMap { it.elements }.mapTo(HashSet()) { it.id }) } }
        fun action(action:SelectionAction) { scenario.onActivity { activity ->
            val rect=activity.inkView.actionBoundsForTesting(action)
            assertFalse("Action $action must be visible",rect.isEmpty)
            tap(activity.inkView,rect.centerX(),rect.centerY())
        } }
        fun holdAndPaste(x:Float?=null,y:Float?=null) {
            var px=0f;var py=0f;var time=0L
            scenario.onActivity { activity ->
                val v=activity.inkView
                // A hold outside selection clears it before offering Paste.
                v.setSelectedStrokeIds(emptySet())
                px=x ?: v.width/2f;py=y ?: v.height/2f;time=SystemClock.uptimeMillis()
                send(v,MotionEvent.ACTION_DOWN,time,px,py)
            }
            SystemClock.sleep(ViewConfiguration.getLongPressTimeout().toLong()+80)
            await { !it.pasteBoundsForTesting.isEmpty }
            scenario.onActivity { send(it.inkView,MotionEvent.ACTION_UP,time,px,py) }
            action(SelectionAction.PASTE)
        }
        fun undo(view:InkEditorView) {
            document=history.removeAt(history.lastIndex).copy(revision=document.revision+1)
            view.updatePageSelection(document.pages.single(),ownerSelection)
        }
        fun awaitEdits(count:Int)=await { edits==count && !it.selectionPendingForTesting }
        fun await(condition:(InkEditorView)->Boolean) {
            val deadline=SystemClock.uptimeMillis()+15000
            while(SystemClock.uptimeMillis()<deadline) {
                var done=false;scenario.onActivity { done=condition(it.inkView) }
                if(done) return
                SystemClock.sleep(10)
            }
            fail("Clipboard operation did not reach expected state")
        }
    }
    companion object {
        private fun stroke(id:String,x:Float,y:Float,order:Long,color:Long)=DocumentElement.InkStroke(id,
            InkBrush(InkBrushFamily.PRESSURE_PEN,color,5f,0.1f),listOf(StrokeSample(x,y,0,0.7f,0.2f,0.4f,true)),order)
        private fun groupBounds(strokes:List<DocumentElement.InkStroke>):RectF {
            val boxes=strokes.map { s->requireNotNull(s.toSdkStroke().shape.computeBoundingBox()).let { RectF(it.xMin,it.yMin,it.xMax,it.yMax) } }
            return RectF(boxes.first()).apply { boxes.drop(1).forEach { union(it) } }
        }
        private fun tap(v:InkEditorView,x:Float,y:Float) { val t=SystemClock.uptimeMillis();send(v,MotionEvent.ACTION_DOWN,t,x,y);send(v,MotionEvent.ACTION_UP,t,x,y) }
        private fun send(v:InkEditorView,action:Int,t:Long,x:Float,y:Float) {
            val props=arrayOf(MotionEvent.PointerProperties().apply { id=3;toolType=MotionEvent.TOOL_TYPE_STYLUS })
            val coords=arrayOf(MotionEvent.PointerCoords().apply { this.x=x;this.y=y;pressure=0.7f })
            val event=MotionEvent.obtain(t,SystemClock.uptimeMillis(),action,1,props,coords,0,0,1f,1f,0,0,InputDevice.SOURCE_STYLUS,0)
            try { v.dispatchTouchEvent(event) } finally { event.recycle() }
        }
    }
}
