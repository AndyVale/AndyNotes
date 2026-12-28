package com.andyvale.notetaking.engine.ink

import android.os.SystemClock
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.view.ViewGroup
import androidx.test.core.app.ActivityScenario
import com.andyvale.notetaking.core.document.*
import org.junit.Assert.*
import org.junit.Test

/** Navigation parity and held controls on invented content in the isolated Ink test package. */
class TextToolConsistencyDeviceTest {
    private fun await(s:ActivityScenario<InkTestActivity>,predicate:(InkEditorView)->Boolean) {
        val deadline=SystemClock.elapsedRealtime()+10000
        while(SystemClock.elapsedRealtime()<deadline) { var done=false;s.onActivity { done=predicate(it.inkView) };if(done)return;SystemClock.sleep(20) }
        fail("Text consistency fixture did not settle")
    }
    private fun event(v:InkEditorView,action:Int,points:List<Pair<Float,Float>>,tool:Int=MotionEvent.TOOL_TYPE_FINGER,time:Long=SystemClock.uptimeMillis()) {
        val e=MotionEvent.obtain(time,time,action,points.size,
            Array(points.size) { MotionEvent.PointerProperties().apply { id=it;toolType=tool } },
            Array(points.size) { i -> MotionEvent.PointerCoords().apply { x=points[i].first;y=points[i].second;pressure=.5f } },
            0,0,1f,1f,0,0,android.view.InputDevice.SOURCE_TOUCHSCREEN,0)
        try { v.dispatchTouchEvent(e) } finally { e.recycle() }
    }
    private fun single(v:InkEditorView,action:Int,x:Float,y:Float,tool:Int=MotionEvent.TOOL_TYPE_FINGER)=event(v,action,listOf(x to y),tool)
    private fun button(v:InkEditorView,increase:Boolean):android.view.View {
        val owner=v.textEditorForTesting.parent as ViewGroup
        val label=if(increase)"Increase text size by five percent" else "Decrease text size by five percent"
        return (0 until owner.childCount).map(owner::getChildAt).single { it.contentDescription?.toString()==label }
    }
    private fun center(view:android.view.View)=view.translationX+view.width/2f to view.translationY+view.height/2f
    @Test fun pageNavigationRequiresTwoFingersForEveryToolAndNeverRestartsFromTheSurvivor() {
        ActivityScenario.launch(InkTestActivity::class.java).use { s ->
            await(s) { it.isLaidOut }
            s.onActivity {
                val v=it.inkView
                var referencePan:Pair<Float,Float>?=null
                for(tool in listOf(InkTool.PEN,InkTool.STROKE_ERASER,InkTool.REGULAR_ERASER,InkTool.LASSO,InkTool.WRITING)) {
                    v.setPage(DocumentFactory.blankA4("doc","page_${tool.name}","layer",0).pages.single());v.tool=tool
                    val x=v.width*.4f;val y=v.height*.5f
                    // A fully fitted page can correctly clamp panning on a tablet; zoom first.
                    single(v,0,x-80,y)
                    event(v,MotionEvent.ACTION_POINTER_DOWN or (1 shl 8),listOf(x-80 to y,x+80 to y))
                    for(span in listOf(160f,240f,320f,400f))event(v,2,listOf(x-span to y,x+span to y))
                    event(v,MotionEvent.ACTION_POINTER_UP or (1 shl 8),listOf(x-400 to y,x+400 to y));single(v,1,x-400,y)
                    assertTrue("Pinch with $tool",v.viewportScaleForTesting>1f)
                    val before=v.viewportPanForTesting;val scale=v.viewportScaleForTesting
                    single(v,0,x,y);single(v,2,x+90,y+70);single(v,1,x+90,y+70)
                    assertEquals("Single-finger drag with $tool",before,v.viewportPanForTesting)
                    assertEquals(scale,v.viewportScaleForTesting,0f)
                    single(v,0,x-80,y)
                    event(v,MotionEvent.ACTION_POINTER_DOWN or (1 shl 8),listOf(x-80 to y,x+80 to y))
                    event(v,2,listOf(x-80 to y-100,x+80 to y-100));event(v,2,listOf(x-80 to y-160,x+80 to y-160))
                    assertNotEquals("Two-finger pan with $tool",before,v.viewportPanForTesting)
                    if(referencePan==null)referencePan=v.viewportPanForTesting else assertEquals("Page pan bounds with $tool",referencePan,v.viewportPanForTesting)
                    event(v,MotionEvent.ACTION_POINTER_UP or (1 shl 8),listOf(x-80 to y-160,x+80 to y-160))
                    val released=v.viewportPanForTesting
                    single(v,2,x+50,y-220);single(v,1,x+50,y-220)
                    assertEquals("Remaining finger with $tool",released,v.viewportPanForTesting)
                    single(v,0,x-80,y)
                    event(v,MotionEvent.ACTION_POINTER_DOWN or (1 shl 8),listOf(x-80 to y,x+80 to y))
                    event(v,2,listOf(x-80 to y+80,x+80 to y+80));event(v,2,listOf(x-80 to y+120,x+80 to y+120))
                    event(v,MotionEvent.ACTION_POINTER_DOWN or (2 shl 8),listOf(x-80 to y+120,x+80 to y+120,x+160 to y))
                    assertEquals("Third contact rolls back navigation with $tool",released,v.viewportPanForTesting)
                    event(v,3,listOf(x-80 to y+120,x+80 to y+120,x+160 to y))
                    var undos=0;v.onUndo={undos++;true}
                    val time=SystemClock.uptimeMillis()
                    for(offset in listOf(0L,120L)) {
                        event(v,0,listOf(x-30 to y),time=time+offset)
                        event(v,MotionEvent.ACTION_POINTER_DOWN or (1 shl 8),listOf(x-30 to y,x+30 to y),time=time+offset+10)
                        event(v,MotionEvent.ACTION_POINTER_UP or (1 shl 8),listOf(x-30 to y,x+30 to y),time=time+offset+30)
                        event(v,1,listOf(x-30 to y),time=time+offset+40)
                    }
                    assertEquals("Two-finger Undo with $tool",1,undos)
                }
            }
        }
    }
    @Test fun firstDoubleTapOverLassoSelectionUndoesOnceAndDoesNotMoveInk() {
        ActivityScenario.launch(InkTestActivity::class.java).use { scenario ->
            await(scenario) { it.isLaidOut }
            scenario.onActivity {
                val v=it.inkView
                val blank=DocumentFactory.blankA4("doc","page","layer",0).pages.single()
                v.setPage(blank)
                val center=v.documentPointForTesting(v.width*.5f,v.height*.5f)
                val stroke=DocumentElement.InkStroke("selected",InkBrush(InkBrushFamily.PRESSURE_PEN,0xff123456,2f,.1f),
                    listOf(StrokeSample(center.first-20,center.second,0,.5f),StrokeSample(center.first+20,center.second,20,.5f)),0)
                v.setPage(blank.copy(layers=listOf(NoteLayer("layer",listOf(stroke)))))
                v.tool=InkTool.LASSO
                v.setSelectedStrokeIds(setOf(stroke.id))
                val box=android.graphics.RectF(v.selectionBoundsForTesting)
                assertFalse(box.isEmpty)
                var undos=0
                var edits=0
                v.onUndo={ undos++;true }
                v.onSelectionEdit={ _,_,_,_ -> edits++;false }
                val time=SystemClock.uptimeMillis()
                val x=box.centerX()
                val y=box.centerY()
                fun tap(t:Long,dx:Float=0f) {
                    val one=listOf(x to y)
                    val pair=listOf(x+dx to y,x+60 to y)
                    event(v,MotionEvent.ACTION_DOWN,one,time=t)
                    if(dx!=0f)event(v,MotionEvent.ACTION_MOVE,pair.take(1),time=t+10)
                    event(v,MotionEvent.ACTION_POINTER_DOWN or (1 shl 8),pair,time=t+25)
                    event(v,MotionEvent.ACTION_POINTER_UP or (1 shl 8),pair,time=t+55)
                    event(v,MotionEvent.ACTION_UP,one,time=t+70)
                }
                tap(time)
                assertEquals(0,undos)
                tap(time+150)
                assertEquals(1,undos)
                tap(time+300)
                assertEquals(2,undos)
                tap(time+450,90f)
                tap(time+600)
                assertEquals("Moving the first finger must break the sequence",2,undos)
                assertEquals(0,edits)
                assertEquals(box,v.selectionBoundsForTesting)
            }
        }
    }

    @Test fun penOnCanvasMarginDismissesLassoAndFinishesTextInBothModes() {
        for (scroll in listOf(false, true)) {
            ActivityScenario.launch(InkTestActivity::class.java).use { scenario ->
                await(scenario) { it.isLaidOut }
                var finished = 0
                fun margin(v: InkEditorView) {
                    val y = v.height * .8f
                    assertTrue(v.documentPointForTesting(1f, y).first < 0f)
                    single(v, MotionEvent.ACTION_DOWN, 1f, y, MotionEvent.TOOL_TYPE_STYLUS)
                    single(v, MotionEvent.ACTION_UP, 1f, y, MotionEvent.TOOL_TYPE_STYLUS)
                }
                scenario.onActivity {
                    val v = it.inkView
                    val dot = DocumentElement.InkStroke("dot", InkBrush(InkBrushFamily.PRESSURE_PEN, 0xff000000, 2f, .1f),
                        listOf(StrokeSample(100f, 100f, 0)), 0)
                    val page = DocumentFactory.blankA4("doc","page","layer",0).pages.single()
                        .copy(layers = listOf(NoteLayer("layer", listOf(dot))))
                    v.configurePages(listOf(page), scroll, page.id, 0)
                    v.setPage(page)
                    v.tool = InkTool.LASSO
                    v.setSelectedStrokeIds(setOf(dot.id))
                    assertEquals(setOf(dot.id), v.selectedStrokeIdsForTesting)
                    margin(v)
                    assertTrue(v.selectedStrokeIdsForTesting.isEmpty())
                    v.tool = InkTool.WRITING
                    v.textDraft = TextDraft("doc","page","draft","Keep source",TextStyle(),100f,100f,
                        widthPoints=140f,minimumHeightPoints=70f,heightPoints=70f)
                    v.onFinishTextRequested = { finished++ }
                }
                await(scenario) { it.textEditorForTesting.hasFocus() }
                scenario.onActivity { margin(it.inkView) }
                await(scenario) { finished == 1 }
            }
        }
    }

    @Test fun outsideSingleFingerDragsKeepTheDraftAndViewportUnchanged() {
        ActivityScenario.launch(InkTestActivity::class.java).use { s ->
            await(s) { it.isLaidOut }
            var finished=0
            s.onActivity {
                val v=it.inkView;v.setPage(DocumentFactory.blankA4("doc","page","layer",0).pages.single());v.tool=InkTool.WRITING
                v.textDraft=TextDraft("doc","page","draft","Keep source",TextStyle(),100f,100f,widthPoints=140f,minimumHeightPoints=70f,heightPoints=70f)
                v.onFinishTextRequested={finished++}
            }
            await(s) { it.textEditorForTesting.hasFocus() }
            s.onActivity {
                val v=it.inkView;val editor=v.textEditorForTesting;val editable=editor.text
                val before=v.viewportPanForTesting;val scale=v.viewportScaleForTesting
                single(v,0,5f,v.height*.8f);single(v,2,90f,v.height*.8f-90f);single(v,1,90f,v.height*.8f-90f)
                assertEquals(before,v.viewportPanForTesting);assertEquals(scale,v.viewportScaleForTesting,0f)
                assertSame(editable,editor.text);assertNotNull(v.textDraft);assertEquals(0,finished)
                v.textDraft=null
            }
        }
    }
    @Test fun heldSizeControlsRepeatForPenAndFingerAndStopOnReleaseOrCancel() {
        for(type in TextContentType.entries)for(pointer in listOf(MotionEvent.TOOL_TYPE_FINGER,MotionEvent.TOOL_TYPE_STYLUS)) {
            ActivityScenario.launch(InkTestActivity::class.java).use { s ->
                await(s) { it.isLaidOut }
                val source=if(type==TextContentType.MARKDOWN)"A \$x+1\$ Z" else "abc def"
                val left=if(type==TextContentType.MARKDOWN)3 else 0
                val right=if(type==TextContentType.MARKDOWN)4 else 3
                var latest=TextDraft("doc","page","draft",source,TextStyle(sizePoints=20f),100f,180f,
                    widthPoints=190f,minimumHeightPoints=70f,heightPoints=70f,contentType=type,selectionStart=left,selectionEnd=right)
                lateinit var editable:android.text.Editable
                var point=0f to 0f
                s.onActivity {
                    val v=it.inkView;v.setPage(DocumentFactory.blankA4("doc","page","layer",0).pages.single());v.tool=InkTool.WRITING
                    v.onTextDraftChanged={latest=it;v.textDraft=it};v.textDraft=latest;editable=v.textEditorForTesting.text
                }
                await(s) { it.textEditorForTesting.hasFocus() && it.textEditorForTesting.isLaidOut }
                s.onActivity { point=center(button(it.inkView,true));single(it.inkView,0,point.first,point.second,pointer) }
                SystemClock.sleep((ViewConfiguration.getLongPressTimeout()/2).toLong())
                assertTrue("No size change before long press",latest.fontSizes.isEmpty())
                await(s) { (latest.fontSizes.firstOrNull()?.sizePoints ?: 20f)>22.05f }
                var settled=false
                s.onActivity { single(it.inkView,1,point.first,point.second,pointer);it.inkView.afterPendingTextEdits { settled=true } }
                await(s) { settled }
                val grown=latest.fontSizes
                SystemClock.sleep(250)
                assertEquals("No repeat after release",grown,latest.fontSizes)
                s.onActivity {
                    val v=it.inkView;assertSame(editable,v.textEditorForTesting.text)
                    assertEquals(left,v.textEditorForTesting.selectionStart);assertEquals(right,v.textEditorForTesting.selectionEnd)
                    assertEquals(20f,latest.style.sizePoints,0f)
                    if(type==TextContentType.MARKDOWN) { assertEquals(2,grown.single().start);assertEquals(7,grown.single().end) }
                    point=center(button(v,false));single(v,0,point.first,point.second,pointer)
                }
                await(s) { latest.fontSizes.single().sizePoints<grown.single().sizePoints*.94f }
                settled=false
                s.onActivity { single(it.inkView,3,point.first,point.second,pointer);it.inkView.afterPendingTextEdits { settled=true } }
                await(s) { settled }
                val reduced=latest.fontSizes
                SystemClock.sleep(250)
                assertEquals("No repeat after cancellation",reduced,latest.fontSizes)
                assertEquals(source,latest.text)
                s.onActivity { assertSame(editable,it.inkView.textEditorForTesting.text);it.inkView.textDraft=null }
            }
        }
    }
    @Test fun heldSizeControlStopsWhenThePointerMovesOutsideIt() {
        ActivityScenario.launch(InkTestActivity::class.java).use { s ->
            await(s) { it.isLaidOut }
            var latest=TextDraft("doc","page","draft","Body",TextStyle(sizePoints=20f),100f,180f,widthPoints=190f,minimumHeightPoints=70f,heightPoints=70f)
            var point=0f to 0f
            s.onActivity {
                val v=it.inkView;v.setPage(DocumentFactory.blankA4("doc","page","layer",0).pages.single());v.tool=InkTool.WRITING
                v.onTextDraftChanged={latest=it;v.textDraft=it};v.textDraft=latest
            }
            await(s) { it.textEditorForTesting.hasFocus() }
            s.onActivity { point=center(button(it.inkView,true));single(it.inkView,0,point.first,point.second,MotionEvent.TOOL_TYPE_STYLUS) }
            await(s) { latest.style.sizePoints>22f }
            var settled=false
            s.onActivity {
                single(it.inkView,2,point.first-400,point.second,MotionEvent.TOOL_TYPE_STYLUS)
                it.inkView.afterPendingTextEdits { settled=true }
            }
            await(s) { settled };val size=latest.style.sizePoints
            SystemClock.sleep(250)
            s.onActivity {
                assertEquals(size,latest.style.sizePoints,0f)
                single(it.inkView,1,point.first-400,point.second,MotionEvent.TOOL_TYPE_STYLUS);it.inkView.textDraft=null
            }
        }
    }
}
