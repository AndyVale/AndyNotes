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

    @Test fun cornerUsesFixedOppositeAnchorAndRotationUsesInkCenterWithSingleUndo() = fixture { f ->
        f.selectAll()
        val before=f.document
        val originals=before.pages.single().layers.flatMap { it.elements }.filterIsInstance<DocumentElement.InkStroke>()
        var expectedCorner=StrokeTransform()
        f.scenario.onActivity { activity ->
            val v=activity.inkView;val box=v.selectionFrameForTesting
            val anchor=v.documentPointForTesting(box.left,box.bottom)
            expectedCorner=StrokeTransform(anchor.first,anchor.second,1.5f)
            val handle=v.actionBoundsForTesting(SelectionAction.SCALE_TR)
            val x=handle.centerX();val y=handle.centerY();val t=SystemClock.uptimeMillis()
            send(v,MotionEvent.ACTION_DOWN,t,x,y)
            send(v,MotionEvent.ACTION_MOVE,t,box.left+(x-box.left)*1.5f,box.bottom+(y-box.bottom)*1.5f)
            send(v,MotionEvent.ACTION_UP,t,box.left+(x-box.left)*1.5f,box.bottom+(y-box.bottom)*1.5f)
        }
        f.awaitEdits(1)
        val scaled=f.document.pages.single().layers.flatMap { it.elements }.filterIsInstance<DocumentElement.InkStroke>()
        originals.zip(scaled).forEach { (a,b) -> assertStrokeNear(expectedCorner.apply(a),b) }
        f.scenario.onActivity { activity ->
            val v=activity.inkView;val box=v.selectionBoundsForTesting
            val handle=v.actionBoundsForTesting(SelectionAction.ROTATE)
            val x=handle.centerX();val y=handle.centerY();val t=SystemClock.uptimeMillis()
            send(v,MotionEvent.ACTION_DOWN,t,x,y)
            val endX=box.centerX()-(y-box.centerY());val endY=box.centerY()+(x-box.centerX())
            send(v,MotionEvent.ACTION_MOVE,t,endX,endY);send(v,MotionEvent.ACTION_UP,t,endX,endY)
        }
        f.awaitEdits(2)
        val rotated=f.document.pages.single().layers.flatMap { it.elements }.filterIsInstance<DocumentElement.InkStroke>()
        val scaledPivot=groupBounds(scaled)
        scaled.zip(rotated).forEach { (a,b) -> assertStrokeNear(StrokeTransform(scaledPivot.centerX(),scaledPivot.centerY(),radians=(Math.PI/2).toFloat()).apply(a),b) }
        assertEquals(2,f.history.size)
        f.scenario.onActivity { activity -> f.undo(activity.inkView);f.undo(activity.inkView);assertEquals(before.pages,f.document.pages) }
    }

    @Test fun mirrorControlsReverseSeparatelyAndCanceledScaleRestoresOriginals() = fixture { f ->
        f.selectAll()
        val before=f.document.pages
        for(action in listOf(SelectionAction.MIRROR_H,SelectionAction.MIRROR_V)) {
            val sources=f.document.pages.single().layers.flatMap { it.elements }.filterIsInstance<DocumentElement.InkStroke>()
            val pivot=groupBounds(sources)
            val next=f.edits+1;f.action(action);f.awaitEdits(next)
            // Await the worker even when the previous edit was synchronously published.
            f.await { !it.selectionPendingForTesting }
            val after=f.document.pages.single().layers.flatMap { it.elements }.filterIsInstance<DocumentElement.InkStroke>()
            sources.zip(after).forEach { (a,b) -> assertStrokeNear(StrokeTransform(pivot.centerX(),pivot.centerY(),mirrorX=action==SelectionAction.MIRROR_H,mirrorY=action==SelectionAction.MIRROR_V).apply(a),b) }
        }
        val count=f.edits;val original=f.document
        f.scenario.onActivity { activity ->
            val v=activity.inkView;val h=v.actionBoundsForTesting(SelectionAction.SCALE_BR);val t=SystemClock.uptimeMillis()
            send(v,MotionEvent.ACTION_DOWN,t,h.centerX(),h.centerY())
            send(v,MotionEvent.ACTION_MOVE,t,h.centerX()+100,h.centerY()+100)
            send(v,MotionEvent.ACTION_CANCEL,t,h.centerX()+100,h.centerY()+100)
            assertFalse(v.selectionPendingForTesting)
            assertEquals(original,f.document);assertEquals(count,f.edits)
            f.undo(v);f.undo(v);assertEquals(before,f.document.pages)
        }
    }

    @Test fun allControlsFitTinyAndOffPageSelectionsWithoutOverlappingCentralGrab() = fixture { f ->
        f.selectAll()
        f.scenario.onActivity { activity ->
            val v=activity.inkView;val box=v.selectionBoundsForTesting
            val hidden=setOf(SelectionAction.PASTE,SelectionAction.EDIT,SelectionAction.CONVERT_FORMULA)
            hidden.forEach { assertTrue(v.actionBoundsForTesting(it).isEmpty) }
            val controls=SelectionAction.entries.filterNot { it in hidden }.map { v.actionBoundsForTesting(it) }
            val target=48*v.resources.displayMetrics.density
            controls.forEach { rect ->
                assertEquals(target,rect.width(),1f);assertEquals(target,rect.height(),1f)
                assertTrue(rect.left>=0 && rect.top>=0 && rect.right<=v.width+1 && rect.bottom<=v.height+1)
                assertFalse(rect.contains(box.centerX(),box.centerY()))
            }
            controls.forEachIndexed { i,a -> controls.drop(i+1).forEach { b -> assertFalse("Control targets overlap",RectF.intersects(a,b)) } }
        }
    }

    private fun assertStrokeNear(expected:DocumentElement.InkStroke,actual:DocumentElement.InkStroke) {
        assertEquals(expected.id,actual.id);assertEquals(expected.captureOrder,actual.captureOrder)
        assertEquals(expected.brush.sizePoints,actual.brush.sizePoints,0.001f)
        assertEquals(expected.brush.epsilonPoints,actual.brush.epsilonPoints,0.001f)
        expected.samples.zip(actual.samples).forEach { (a,b) ->
            assertEquals(a.xPoints,b.xPoints,0.01f);assertEquals(a.yPoints,b.yPoints,0.01f)
            assertEquals(a,b.copy(xPoints=a.xPoints,yPoints=a.yPoints))
        }
    }

    @Test fun preparedTransformsMatchCachedMeshPreviewForLongPressureStroke() {
        val source=DocumentElement.InkStroke("long",InkBrush(InkBrushFamily.PRESSURE_PEN,0xFF123456,8f,0.1f),
            List(2000) { i -> StrokeSample(100f+i*0.1f,200f+kotlin.math.sin(i*0.01f)*20f,i.toLong(),
                pressure=0.1f+(i%80)/100f,tiltRadians=0.2f,orientationRadians=0.4f,isInterpolated=i%3==0) },0)
        val rendered=source.toSdkStroke()
        val outline=ArrayList<LassoPoint>();val p=androidx.ink.geometry.MutableVec()
        for(g in 0 until rendered.shape.getRenderGroupCount()) for(o in 0 until rendered.shape.getOutlineCount(g)) {
            for(i in 0 until rendered.shape.getOutlineVertexCount(g,o)) {
                rendered.shape.populateOutlinePosition(g,o,i,p);outline+=LassoPoint(p.x,p.y)
            }
        }
        LassoWorker(androidx.test.core.app.ApplicationProvider.getApplicationContext()).use { worker ->
            for(transform in listOf(StrokeTransform(200f,200f,0.25f),StrokeTransform(200f,200f,3f),
                StrokeTransform(200f,200f,radians=1.2f),StrokeTransform(200f,200f,mirrorX=true),StrokeTransform(200f,200f,mirrorY=true))) {
                val latch=java.util.concurrent.CountDownLatch(1)
                var edit:SelectionEdit?=null
                worker.transform("page",listOf(SelectionStroke(source,rendered)),transform,
                    complete={ edit=it;latch.countDown() },failed={ latch.countDown() })
                assertTrue(latch.await(10,java.util.concurrent.TimeUnit.SECONDS))
                val completed=requireNotNull(edit)
                assertStrokeNear(transform.apply(source),requireNotNull(completed.replacements[source.id]) as DocumentElement.InkStroke)
                val preview=outline.map { point -> floatArrayOf(point.x,point.y).also { transform.toMatrix().mapPoints(it) } }
                val actual=requireNotNull(completed.meshes[source.id]?.shape?.computeBoundingBox())
                // Ink may tessellate rotations/reflections differently, within brush epsilon.
                val tolerance=0.3f*transform.scale
                assertEquals(preview.minOf { it[0] },actual.xMin,tolerance)
                assertEquals(preview.maxOf { it[0] },actual.xMax,tolerance)
                assertEquals(preview.minOf { it[1] },actual.yMin,tolerance)
                assertEquals(preview.maxOf { it[1] },actual.yMax,tolerance)
            }
        }
    }

    @Test fun continuousRotationCrossesAngleBoundaryAndRejectedMirrorRestoresOriginals() = fixture { f ->
        f.selectAll()
        val sources=f.document.pages.single().layers.flatMap { it.elements }.filterIsInstance<DocumentElement.InkStroke>()
        val pivot=groupBounds(sources)
        f.scenario.onActivity { activity ->
            val v=activity.inkView;val box=v.selectionBoundsForTesting;val h=v.actionBoundsForTesting(SelectionAction.ROTATE)
            val x=h.centerX()-box.centerX();val y=h.centerY()-box.centerY();val time=SystemClock.uptimeMillis()
            send(v,MotionEvent.ACTION_DOWN,time,h.centerX(),h.centerY())
            for(step in 1..5) {
                val a=(step*Math.PI/2).toFloat()
                send(v,MotionEvent.ACTION_MOVE,time,box.centerX()+x*kotlin.math.cos(a)-y*kotlin.math.sin(a),box.centerY()+x*kotlin.math.sin(a)+y*kotlin.math.cos(a))
            }
            val a=(5*Math.PI/2).toFloat()
            send(v,MotionEvent.ACTION_UP,time,box.centerX()+x*kotlin.math.cos(a)-y*kotlin.math.sin(a),box.centerY()+x*kotlin.math.sin(a)+y*kotlin.math.cos(a))
        }
        f.awaitEdits(1)
        val after=f.document.pages.single().layers.flatMap { it.elements }.filterIsInstance<DocumentElement.InkStroke>()
        sources.zip(after).forEach { (a,b) -> assertStrokeNear(StrokeTransform(pivot.centerX(),pivot.centerY(),radians=(5*Math.PI/2).toFloat()).apply(a),b) }
        f.reject=true;val before=f.document;f.action(SelectionAction.MIRROR_H)
        f.await { !it.selectionPendingForTesting }
        assertEquals(before,f.document);assertEquals(1,f.edits)
    }

    @Test fun sideCrossingFlipsOnlyWidthKeepsThicknessAndLiveBoxThenUndoRestores() = fixture { f ->
        f.selectAll()
        val before=f.document
        val sources=before.pages.single().layers.flatMap { it.elements }.filterIsInstance<DocumentElement.InkStroke>()
        var expected=StrokeTransform();var t=0L;var endX=0f;var endY=0f
        var originalFrame=RectF()
        f.scenario.onActivity { activity ->
            val v=activity.inkView;val box=v.selectionFrameForTesting;originalFrame=RectF(box)
            val h=v.actionBoundsForTesting(SelectionAction.RESIZE_R)
            val anchor=v.documentPointForTesting(box.left,box.centerY())
            expected=StrokeTransform(anchor.first,anchor.second,stretchX=-0.5f)
            t=SystemClock.uptimeMillis();endX=box.left-box.width()*0.5f;endY=h.centerY()+30f
            send(v,MotionEvent.ACTION_DOWN,t,h.centerX(),h.centerY())
            send(v,MotionEvent.ACTION_MOVE,t,endX,endY)
            val live=v.selectionOutlineForTesting
            assertEquals(box.left,live.right,1f)
            assertEquals(box.width()*0.5f,live.width(),1f)
            assertEquals(box.height(),live.height(),1f)
            assertEquals(before,f.document)
        }
        f.await { it.selectionMeshPreviewForTesting.isNotEmpty() }
        f.scenario.onActivity { activity ->
            val v=activity.inkView
            val meshes=v.selectionMeshPreviewForTesting
            sources.forEach { source ->
                assertEquals(source.brush.sizePoints,meshes.getValue(source.id).brush.size,0.001f)
                assertEquals(expected.apply(source).samples[0].xPoints,meshes.getValue(source.id).inputs[0].x,0.01f)
            }
            send(v,MotionEvent.ACTION_UP,t,endX,endY)
        }
        f.awaitEdits(1)
        f.scenario.onActivity { activity ->
            val v=activity.inkView
            val after=f.document.pages.single().layers.flatMap { it.elements }.filterIsInstance<DocumentElement.InkStroke>()
            sources.zip(after).forEach { (a,b) -> assertStrokeNear(expected.apply(a),b);assertEquals(a.brush,b.brush) }
            assertEquals(originalFrame.width()*0.5f,v.selectionOutlineForTesting.width(),1f)
            assertEquals(1,f.history.size)
            f.undo(v);assertEquals(before.pages,f.document.pages)
            assertTrue(v.selectionMeshPreviewForTesting.isEmpty())
        }
    }

    @Test fun cornerCrossingKeepsOppositeCornerAndLiveFrameInsteadOfMinimumClamping() = fixture { f ->
        f.selectAll()
        val sources=f.document.pages.single().layers.flatMap { it.elements }.filterIsInstance<DocumentElement.InkStroke>()
        var expected=StrokeTransform();var expectedWidth=0f
        f.scenario.onActivity { activity ->
            val v=activity.inkView;val frame=v.selectionFrameForTesting
            val anchor=v.documentPointForTesting(frame.left,frame.top)
            expected=StrokeTransform(anchor.first,anchor.second,0.5f,mirrorX=true,mirrorY=true)
            val h=v.actionBoundsForTesting(SelectionAction.SCALE_BR);val time=SystemClock.uptimeMillis()
            val x=frame.left-frame.width()*0.5f;val y=frame.top-frame.height()*0.5f
            expectedWidth=frame.width()*0.5f
            send(v,MotionEvent.ACTION_DOWN,time,h.centerX(),h.centerY())
            send(v,MotionEvent.ACTION_MOVE,time,x,y)
            assertEquals(expectedWidth,v.selectionOutlineForTesting.width(),1f)
            assertEquals(frame.left,v.selectionOutlineForTesting.right,1f)
            send(v,MotionEvent.ACTION_UP,time,x,y)
        }
        f.awaitEdits(1)
        val after=f.document.pages.single().layers.flatMap { it.elements }.filterIsInstance<DocumentElement.InkStroke>()
        sources.zip(after).forEach { (a,b) -> assertStrokeNear(expected.apply(a),b) }
        f.scenario.onActivity { assertEquals(expectedWidth,it.inkView.selectionOutlineForTesting.width(),1f) }
    }

    @Test fun canceledSidePreviewAndPageChangeRestoreInkAndDiscardWorkerResults() = fixture { f ->
        f.selectAll()
        val before=f.document
        var time=0L;var x=0f;var y=0f
        fun begin() { f.scenario.onActivity { activity ->
            val v=activity.inkView;val h=v.actionBoundsForTesting(SelectionAction.RESIZE_B)
            time=SystemClock.uptimeMillis();x=h.centerX();y=h.centerY()+80f
            send(v,MotionEvent.ACTION_DOWN,time,h.centerX(),h.centerY());send(v,MotionEvent.ACTION_MOVE,time,x,y)
        } }
        begin();f.await { it.selectionMeshPreviewForTesting.isNotEmpty() }
        f.scenario.onActivity { activity ->
            val v=activity.inkView;send(v,MotionEvent.ACTION_CANCEL,time,x,y)
            assertEquals(before,f.document);assertEquals(0,f.edits)
            assertTrue(v.selectionMeshPreviewForTesting.isEmpty())
        }
        begin()
        f.scenario.onActivity { it.inkView.setPage(before.pages.single().copy(id="other-page")) }
        SystemClock.sleep(150)
        f.scenario.onActivity {
            assertTrue(it.inkView.selectionMeshPreviewForTesting.isEmpty())
            assertTrue(it.inkView.selectedStrokeIdsForTesting.isEmpty())
            assertEquals(0,f.edits)
        }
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
