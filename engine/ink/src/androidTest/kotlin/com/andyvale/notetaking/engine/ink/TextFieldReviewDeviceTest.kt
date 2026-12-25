package com.andyvale.notetaking.engine.ink

import android.graphics.RectF
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import androidx.test.core.app.ActivityScenario
import com.andyvale.notetaking.core.contracts.*
import com.andyvale.notetaking.core.document.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

/** Synthetic-only direct-field and temporary-lasso regressions. */
class TextFieldReviewDeviceTest {
    private fun send(v:InkEditorView,action:Int,x:Float,y:Float,tool:Int=2,buttons:Int=0) {
        val now=SystemClock.uptimeMillis()
        val e=MotionEvent.obtain(now,now,action,1,arrayOf(MotionEvent.PointerProperties().apply { id=7;toolType=tool }),
            arrayOf(MotionEvent.PointerCoords().apply { this.x=x;this.y=y;pressure=.6f }),0,buttons,1f,1f,0,0,if(tool==2)InputDevice.SOURCE_STYLUS else InputDevice.SOURCE_TOUCHSCREEN,0)
        try { v.dispatchTouchEvent(e) } finally { e.recycle() }
    }
    private fun await(s:ActivityScenario<InkTestActivity>,test:(InkEditorView)->Boolean) {
        val until=SystemClock.elapsedRealtime()+8000
        while(SystemClock.elapsedRealtime()<until) { var ready=false;s.onActivity { ready=test(it.inkView) };if(ready)return;SystemClock.sleep(20) }
        fail("Text interaction did not settle")
    }
    private val text=DocumentElement.TextElement("text","Move this field",TextStyle(),150f,250f,160f,72f,2,72f)
    private fun document()=DocumentFactory.blankA4("doc","page","layer",0).let { it.copy(pages=listOf(it.pages.single().copy(layers=listOf(NoteLayer("layer",listOf(text)))))) }
    private fun prepare(v:InkEditorView,page:NotePage)=runBlocking(Dispatchers.Default) { prepareInkPage(page,textTypesetter=v.textTypesetter) }
    private fun point(v:InkEditorView,x:Float,y:Float):Pair<Float,Float> {
        val origin=v.documentPointForTesting(0f,0f);val step=v.documentPointForTesting(100f,100f)
        return (x-origin.first)*100f/(step.first-origin.first) to (y-origin.second)*100f/(step.second-origin.second)
    }
    private fun body(v:InkEditorView):RectF=v.textEditorForTesting.let { RectF(it.translationX,it.translationY,it.translationX+it.width*it.scaleX,it.translationY+it.height*it.scaleY) }
    private fun shortcut(v:InkEditorView) {
        v.penDeviceIdentityForTesting=PenDeviceIdentity("review","Review pen")
        v.shortcutProfiles=listOf(PenDeviceProfile("review","Review pen",listOf(PenButtonBinding("button:64","lasso",PenButtonAction.LASSO,scope=PenButtonScope.ALL_TOOLS))))
    }
    @Test fun fingerDragCanFirstCrossSlopAtLift() = checkFingerDrag(batched=false)
    @Test fun batchedFingerMovementBeforeHoldClaimsTheFrame() = checkFingerDrag(batched=true)

    private fun checkFingerDrag(batched:Boolean) {
        ActivityScenario.launch(InkTestActivity::class.java).use { s ->
            await(s) { it.isLaidOut }
            var latest=TextDraft("doc","page","text",text.text,text.style,150f,250f,widthPoints=160f,minimumHeightPoints=72f,heightPoints=72f)
            s.onActivity {
                val v=it.inkView
                v.setPage(DocumentFactory.blankA4("doc","page","layer",0).pages.single())
                v.tool=InkTool.WRITING
                v.onTextDraftChanged={ latest=it;v.textDraft=it }
                v.textDraft=latest
            }
            await(s) { it.textEditorForTesting.hasFocus() && it.textEditorForTesting.layout!=null }
            s.onActivity {
                val v=it.inkView
                val field=v.textEditorForTesting
                val before=body(v)
                val x=field.translationX+field.layout.getPrimaryHorizontal(4)*field.scaleX
                val y=field.translationY+field.layout.getLineBottom(0)*field.scaleY/2
                val hold=android.view.ViewConfiguration.getLongPressTimeout().toLong()
                val down=SystemClock.uptimeMillis()
                fun finger(action:Int,time:Long,dx:Float) {
                    val event=MotionEvent.obtain(down,down+time,action,1,
                        arrayOf(MotionEvent.PointerProperties().apply { id=7;toolType=MotionEvent.TOOL_TYPE_FINGER }),
                        arrayOf(MotionEvent.PointerCoords().apply { this.x=x+dx;this.y=y;pressure=.6f }),
                        0,0,1f,1f,0,0,InputDevice.SOURCE_TOUCHSCREEN,0)
                    if(action==MotionEvent.ACTION_MOVE)event.addBatch(down+hold+10,x+70,y,1f,1f,0)
                    try { v.dispatchTouchEvent(event) } finally { event.recycle() }
                }
                field.setSelection(0)
                finger(MotionEvent.ACTION_DOWN,0,0f)
                if(batched)finger(MotionEvent.ACTION_MOVE,20,50f)
                finger(MotionEvent.ACTION_UP,if(batched)hold+30 else 40,90f)
                assertEquals(before.left+90,body(v).left,1f)
                assertEquals(0,field.selectionStart)
                assertEquals(text.text,latest.text)
                v.textDraft=null
            }
        }
    }

    @Test fun activeFieldQuickBodyDragsMoveWithEitherPointerAndCanceledDragRestoresGeometry() {
        ActivityScenario.launch(InkTestActivity::class.java).use { s ->
            await(s) { it.isLaidOut }
            var latest=TextDraft("doc","page","new",text.text,text.style,150f,250f,widthPoints=160f,minimumHeightPoints=72f,heightPoints=72f)
            lateinit var editable:android.text.Editable
            s.onActivity {
                val v=it.inkView;v.setPage(DocumentFactory.blankA4("doc","page","layer",0).pages.single());v.tool=InkTool.WRITING
                v.onTextDraftChanged={latest=it;v.textDraft=it};v.textDraft=latest;editable=v.textEditorForTesting.text
            }
            await(s) { it.textEditorForTesting.hasFocus() && it.textEditorForTesting.width>0 }
            for(tool in listOf(2,1)) {
                val previous=latest.xPoints
                s.onActivity {
                    val v=it.inkView;val b=body(v)
                    send(v,0,b.centerX(),b.centerY(),tool);send(v,2,b.centerX()+90,b.centerY()+50,tool);send(v,1,b.centerX()+90,b.centerY()+50,tool)
                }
                await(s) { latest.xPoints>previous }
                s.onActivity { assertSame(editable,it.inkView.textEditorForTesting.text);assertEquals(160f,latest.widthPoints!!,0f) }
                val accepted=latest
                s.onActivity {
                    val v=it.inkView;val b=body(v)
                    send(v,0,b.centerX(),b.centerY(),tool);send(v,2,b.centerX()+70,b.centerY(),tool);send(v,3,b.centerX()+70,b.centerY(),tool)
                    val after=body(v);assertEquals(b.left,after.left,.1f);assertEquals(accepted.xPoints,latest.xPoints,0f)
                }
            }
            s.onActivity { it.inkView.textDraft=null }
        }
    }
    @Test fun imeRebindingDuringBodyDragRetainsPreviewLatestTextAndExplicitCompositionCompletion() {
        ActivityScenario.launch(InkTestActivity::class.java).use { s ->
            await(s) { it.isLaidOut }
            var latest=TextDraft("doc","page","text",text.text,text.style,150f,250f,widthPoints=160f,minimumHeightPoints=72f,heightPoints=72f)
            s.onActivity {
                val v=it.inkView;v.setPage(DocumentFactory.blankA4("doc","page","layer",0).pages.single());v.tool=InkTool.WRITING
                v.onTextDraftChanged={latest=it;v.textDraft=it};v.textDraft=latest
            }
            await(s) { it.textEditorForTesting.hasFocus() && it.textEditorForTesting.width>0 }
            s.onActivity {
                val v=it.inkView;val field=v.textEditorForTesting;val editable=field.text
                val input=checkNotNull(field.onCreateInputConnection(android.view.inputmethod.EditorInfo()))
                input.setComposingRegion(0,4)
                val b=body(v);send(v,0,b.centerX(),b.centerY());send(v,2,b.centerX()+90,b.centerY()+50)
                val preview=body(v)
                input.finishComposingText();input.commitText("!",1)
                val bodyAfterIme=field.text.toString();val cursor=field.selectionStart
                assertEquals("Geometry must stay unpublished until release",150f,latest.xPoints,0f)
                assertEquals(preview.left,body(v).left,.1f);assertSame(editable,field.text)
                send(v,1,b.centerX()+90,b.centerY()+50)
                assertEquals(bodyAfterIme,latest.text);assertEquals(cursor,latest.selectionStart)
                assertEquals(-1,latest.composingStart);assertEquals(-1,android.view.inputmethod.BaseInputConnection.getComposingSpanStart(field.text))
                assertTrue(latest.xPoints>150f);assertSame(editable,field.text)
                val acceptedX=latest.xPoints;val next=body(v)
                send(v,0,next.centerX(),next.centerY());send(v,2,next.centerX()+70,next.centerY())
                input.commitText("?",1);val bodyBeforeCancel=field.text.toString()
                send(v,3,next.centerX()+70,next.centerY())
                assertEquals(bodyBeforeCancel,field.text.toString());assertEquals(bodyBeforeCancel,latest.text)
                assertEquals(acceptedX,latest.xPoints,0f);assertEquals(next.left,body(v).left,.1f)
                v.textDraft=null
            }
        }
    }
    @Test fun nativeLongHoldKeepsTextSelectionInsteadOfMovingTheActiveBody() {
        ActivityScenario.launch(InkTestActivity::class.java).use { s ->
            await(s) { it.isLaidOut }
            s.onActivity {
                val v=it.inkView;v.setPage(DocumentFactory.blankA4("doc","page","layer",0).pages.single());v.tool=InkTool.WRITING
                v.textDraft=TextDraft("doc","page","text",text.text,text.style,150f,250f,widthPoints=160f,minimumHeightPoints=72f,heightPoints=72f)
            }
            await(s) { it.textEditorForTesting.hasFocus() && it.textEditorForTesting.width>0 }
            var before=RectF();var hx=0f;var hy=0f
            s.onActivity {
                val v=it.inkView;before=body(v);val field=v.textEditorForTesting
                hx=field.translationX+field.layout.getPrimaryHorizontal(2)*field.scaleX
                hy=field.translationY+field.layout.getLineBottom(0)*field.scaleY/2
                send(v,0,hx,hy,1)
            }
            SystemClock.sleep(android.view.ViewConfiguration.getLongPressTimeout().toLong()+80)
            s.onActivity {
                val v=it.inkView;assertTrue("Native long hold must select text",v.textEditorForTesting.hasSelection())
                send(v,2,hx+80,hy,1);send(v,1,hx+80,hy,1)
                assertEquals(before.left,body(v).left,.1f);assertEquals(before.top,body(v).top,.1f)
                assertSame(android.view.textclassifier.TextClassifier.NO_OP,v.textEditorForTesting.textClassifier)
                // Closing immediately after selection must not leave late classification UI.
                v.textDraft=null
            }
            val instrumentation=androidx.test.platform.app.InstrumentationRegistry.getInstrumentation()
            instrumentation.waitForIdleSync()
            instrumentation.uiAutomation.waitForIdle(100,3000)
        }
    }
    @Test fun rejectedLassoHandoffRetainsDraftAndAllowsTheNextFingerGesture() {
        ActivityScenario.launch(InkTestActivity::class.java).use { s ->
            await(s) { it.isLaidOut }
            lateinit var obsolete:()->Unit
            var latest=TextDraft("doc","page","text",text.text,text.style,150f,250f,widthPoints=160f,minimumHeightPoints=72f,heightPoints=72f)
            var requests=0
            s.onActivity {
                val v=it.inkView;v.setPage(DocumentFactory.blankA4("doc","page","layer",0).pages.single());v.tool=InkTool.WRITING;shortcut(v)
                v.onTextDraftChanged={ latest=it;v.textDraft=it };v.textDraft=latest
                v.onSelectPageTextRequested={ requests++;obsolete=it } // Simulate validation/save rejection: no acceptance.
            }
            await(s) { it.textEditorForTesting.hasFocus() }
            s.onActivity {
                val v=it.inkView;val a=point(v,120f,220f);val b=point(v,340f,350f)
                send(v,0,a.first,a.second,buttons=64);send(v,2,b.first,a.second,buttons=64)
                send(v,2,b.first,b.second,buttons=64);send(v,2,a.first,b.second,buttons=64);send(v,1,a.first,a.second)
            }
            await(s) { requests==1 }
            s.onActivity {
                val v=it.inkView;assertNotNull(v.textDraft);val b=body(v)
                send(v,0,b.centerX(),b.centerY(),1);send(v,2,b.centerX()+90,b.centerY(),1);send(v,1,b.centerX()+90,b.centerY(),1)
            }
            await(s) { latest.xPoints>150f }
            s.onActivity {
                val v=it.inkView;val doc=document();v.publishPreparedPage(doc.pages.single(),prepare(v,doc.pages.single()),emptySet());v.textDraft=null
                obsolete()
            }
            SystemClock.sleep(100)
            s.onActivity { assertTrue(it.inkView.selectedStrokeIdsForTesting.isEmpty()) }
        }
    }
    @Test fun committedBodyDragUsesAtomicTransformWhileTapRequestsEditingAndCancelDoesNeither() {
        ActivityScenario.launch(InkTestActivity::class.java).use { s ->
            await(s) { it.isLaidOut }
            var doc=document();var edits=0;var opens=0;var rectangles=0
            s.onActivity {
                val v=it.inkView;v.publishPreparedPage(doc.pages.single(),prepare(v,doc.pages.single()),emptySet());v.tool=InkTool.WRITING
                v.onEditTextRequested={opens++};v.onTextRectangleRequested={_,_,_,_->rectangles++}
                v.onElementSelectionEdit={page,expected,replacements,insertions ->
                    val result=doc.applyCommand(DocumentCommand.EditElements("move-${edits++}",page,expected,replacements,insertions),1)
                    if(result is CommandResult.Applied) { doc=result.document;v.post { v.setPage(doc.pages.single()) };true } else false
                }
            }
            for(tool in listOf(2,1)) {
                s.onActivity {
                    val v=it.inkView;val t=doc.pages.single().layers.single().elements.single() as DocumentElement.TextElement
                    val (x,y)=point(v,t.xPoints+80,t.yPoints+36)
                    send(v,0,x,y,tool);send(v,2,x+90,y+50,tool);send(v,1,x+90,y+50,tool)
                }
                val target=if(tool==2)1 else 2
                await(s) { edits==target && !it.selectionPendingForTesting }
                s.onActivity { assertEquals(0,opens);assertEquals(0,rectangles) }
            }
            s.onActivity {
                val v=it.inkView;val t=doc.pages.single().layers.single().elements.single() as DocumentElement.TextElement
                val (x,y)=point(v,t.xPoints+80,t.yPoints+36)
                send(v,0,x,y);send(v,3,x,y);assertEquals(0,opens)
                send(v,0,x,y);send(v,1,x,y);assertEquals(1,opens);assertEquals(2,edits)
            }
        }
    }
    @Test fun shortcutLassoSelectionKeepsTransformControlsAfterReturningToWriting() {
        ActivityScenario.launch(InkTestActivity::class.java).use { s ->
            await(s) { it.isLaidOut }
            var doc=document();var edits=0;var rectangles=0
            s.onActivity {
                val v=it.inkView;v.publishPreparedPage(doc.pages.single(),prepare(v,doc.pages.single()),emptySet());v.tool=InkTool.WRITING;shortcut(v)
                v.onTextRectangleRequested={_,_,_,_->rectangles++}
                v.onElementSelectionEdit={page,expected,replacements,insertions ->
                    val result=doc.applyCommand(DocumentCommand.EditElements("scale-${edits++}",page,expected,replacements,insertions),1)
                    if(result is CommandResult.Applied) { doc=result.document;v.post { v.setPage(doc.pages.single()) };true } else false
                }
                val a=point(v,120f,220f);val b=point(v,340f,350f)
                send(v,0,a.first,a.second,buttons=64);send(v,2,b.first,a.second,buttons=64);send(v,2,b.first,b.second,buttons=64)
                send(v,2,a.first,b.second,buttons=64);send(v,1,a.first,a.second)
            }
            await(s) { it.selectedStrokeIdsForTesting==setOf("text") }
            s.onActivity {
                val v=it.inkView;val handle=v.actionBoundsForTesting(SelectionAction.SCALE_BR)
                assertFalse(handle.isEmpty)
                send(v,0,handle.centerX(),handle.centerY());send(v,2,handle.centerX()+90,handle.centerY()+70);send(v,1,handle.centerX()+90,handle.centerY()+70)
            }
            await(s) { edits==1 && !it.selectionPendingForTesting }
            s.onActivity { assertEquals(0,rectangles);assertTrue((doc.pages.single().layers.single().elements.single() as DocumentElement.TextElement).style.sizePoints>text.style.sizePoints) }
        }
    }
    @Test fun activeDraftIsAppliedBeforeTheQueuedShortcutLassoRuns() {
        ActivityScenario.launch(InkTestActivity::class.java).use { s ->
            await(s) { it.isLaidOut }
            lateinit var apply:()->Unit
            var requests=0;var rectangles=0
            s.onActivity {
                val v=it.inkView;val doc=document();val prepared=prepare(v,doc.pages.single())
                v.setPage(DocumentFactory.blankA4("doc","page","layer",0).pages.single());v.tool=InkTool.WRITING;shortcut(v)
                v.textDraft=TextDraft("doc","page","text",text.text,text.style,text.xPoints,text.yPoints,widthPoints=160f,minimumHeightPoints=72f,heightPoints=72f)
                v.onTextRectangleRequested={_,_,_,_->rectangles++}
                v.onSelectPageTextRequested={ continuation -> requests++;apply={ v.publishPreparedPage(doc.pages.single(),prepared,emptySet());v.textDraft=null;continuation() } }
            }
            await(s) { it.textEditorForTesting.hasFocus() }
            s.onActivity {
                val v=it.inkView;val a=point(v,120f,220f);val b=point(v,340f,350f)
                send(v,0,a.first,a.second,buttons=64);send(v,2,b.first,a.second,buttons=64);send(v,2,b.first,b.second,buttons=64)
                send(v,2,a.first,b.second,buttons=64);send(v,1,a.first,a.second)
                assertNotNull(v.textDraft);assertTrue(v.selectedStrokeIdsForTesting.isEmpty())
            }
            await(s) { requests==1 }
            s.onActivity { apply() }
            await(s) { it.selectedStrokeIdsForTesting==setOf("text") }
            s.onActivity { assertNull(it.inkView.textDraft);assertEquals(0,rectangles) }
        }
    }
}
