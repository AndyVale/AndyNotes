package com.andyvale.notetaking.engine.ink

import android.os.SystemClock
import android.view.MotionEvent
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import com.andyvale.notetaking.core.document.*
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

/** All content is invented in the isolated Ink APK. No repository or production assets. */
class TypedTextDeviceTest {
    @Test fun draftBoundBeforeAttachmentShowsKeyboardOnceTheFieldIsReady() {
        ActivityScenario.launch(InkTestActivity::class.java).use { scenario ->
            await(scenario) { it.isLaidOut }
            scenario.onActivity { activity ->
                val replacement=InkEditorView(activity)
                replacement.setPage(DocumentFactory.blankA4("doc","page","layer",0).pages.single())
                replacement.textDraft=TextDraft("doc","page","text","",TextStyle(),80f,80f)
                activity.inkView=replacement
                activity.setContentView(replacement)
            }
            await(scenario) { view -> view.textEditorForTesting.hasFocus() &&
                androidx.core.view.ViewCompat.getRootWindowInsets(view)?.isVisible(androidx.core.view.WindowInsetsCompat.Type.ime())==true }
            scenario.onActivity {
                assertFalse(it.inkView.textEditorForTesting.isTextSelectable)
                assertTrue(it.inkView.textEditorForTesting.onCheckIsTextEditor())
                it.inkView.textDraft=null
            }
        }
    }
    @Test fun typedBoundsRespectLassoBoundaryAndRefreshAfterMovement() {
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        val worker=LassoWorker(context)
        try {
            val text=DocumentElement.TextElement("text","Bounds",TextStyle(),100f,100f,50f,20f)
            fun select(source:DocumentElement.TextElement, box:List<LassoPoint>, inclusion:LassoInclusion):Set<String> {
                val latch=java.util.concurrent.CountDownLatch(1)
                var selected:Set<String>?=null
                worker.select(listOf(SelectionStroke(source)),box,inclusion,false,
                    { selected=it;latch.countDown() },{ latch.countDown() })
                assertTrue(latch.await(5,java.util.concurrent.TimeUnit.SECONDS))
                return checkNotNull(selected)
            }
            val boundary=listOf(LassoPoint(100f,100f),LassoPoint(150f,100f),LassoPoint(150f,120f),LassoPoint(100f,120f))
            assertEquals(setOf("text"),select(text,boundary,LassoInclusion.INCLUSIVE))
            assertTrue(select(text,boundary,LassoInclusion.EXCLUSIVE).isEmpty())
            val surrounding=listOf(LassoPoint(90f,90f),LassoPoint(160f,90f),LassoPoint(160f,130f),LassoPoint(90f,130f))
            assertEquals(setOf("text"),select(text,surrounding,LassoInclusion.EXCLUSIVE))
            assertTrue(select(text.copy(xPoints=300f),surrounding,LassoInclusion.INCLUSIVE).isEmpty())
        } finally { worker.close() }
    }
    @Test fun shrinkingCanvasRetainsLiveInkSurfaceAndClipsItsViewport() {
        ActivityScenario.launch(InkTestActivity::class.java).use { s ->
            await(s) { it.isLaidOut }
            s.onActivity {
                val v=it.inkView;val width=v.width;val height=v.height
                val original=v.liveInkSizeForTesting
                repeat(12) { index ->
                    val smaller=(height-(index+1)*10).coerceAtLeast(1)
                    v.measure(android.view.View.MeasureSpec.makeMeasureSpec(width,android.view.View.MeasureSpec.EXACTLY),android.view.View.MeasureSpec.makeMeasureSpec(smaller,android.view.View.MeasureSpec.EXACTLY))
                    v.layout(0,0,width,smaller)
                    assertEquals(original,v.liveInkSizeForTesting)
                    assertEquals(smaller,v.height);assertTrue(v.clipChildren)
                }
                // Entering the focused toolbar can enlarge the available canvas.
                v.measure(android.view.View.MeasureSpec.makeMeasureSpec(width,android.view.View.MeasureSpec.EXACTLY),
                    android.view.View.MeasureSpec.makeMeasureSpec(original.second,android.view.View.MeasureSpec.EXACTLY))
                v.layout(0,0,width,original.second)
                assertEquals(original,v.liveInkSizeForTesting)
                v.requestLayout()
            }
        }
    }
    private fun send(v:InkEditorView,action:Int,x:Float,y:Float) {
        val now=SystemClock.uptimeMillis()
        val p=arrayOf(MotionEvent.PointerProperties().apply { id=1;toolType=MotionEvent.TOOL_TYPE_STYLUS })
        val c=arrayOf(MotionEvent.PointerCoords().apply { this.x=x;this.y=y;pressure=.6f })
        val e=MotionEvent.obtain(now,now,action,1,p,c,0,0,1f,1f,1,0,android.view.InputDevice.SOURCE_STYLUS,0)
        try { v.dispatchTouchEvent(e) } finally { e.recycle() }
    }
    private fun tap(v:InkEditorView,x:Float,y:Float) { send(v,0,x,y);send(v,1,x,y) }
    private fun await(s:ActivityScenario<InkTestActivity>,predicate:(InkEditorView)->Boolean) {
        val until=SystemClock.elapsedRealtime()+8000
        while(SystemClock.elapsedRealtime()<until) { var ready=false;s.onActivity { ready=predicate(it.inkView) };if(ready)return;SystemClock.sleep(20) }
        fail("Synthetic text interaction did not settle")
    }
    @Test fun writingRectangleCreatesOneRequestWithoutInkAndCancelDoesNotCreate() {
        ActivityScenario.launch(InkTestActivity::class.java).use { s ->
            await(s) { it.isLaidOut }
            s.onActivity {
                val v=it.inkView;v.setPage(DocumentFactory.blankA4("doc","page","layer",0).pages.single());v.tool=InkTool.WRITING
                var requests=0;var ink=0;v.onTextRectangleRequested={_,_,_,_->requests++};v.onStrokeCompleted={ink++;false}
                val x=v.width/2f;val y=v.height/2f
                tap(v,x,y);assertEquals(0,requests)
                send(v,0,x,y);send(v,2,x+100,y+100);send(v,1,x+100,y+100);assertEquals(1,requests)
                send(v,0,x,y);send(v,3,x,y);assertEquals(1,requests);assertEquals(0,ink)
            }
        }
    }
    @Test fun draftUpdatesPreserveEditableCompositionAndCursorAndNeverChangeThePage() {
        ActivityScenario.launch(InkTestActivity::class.java).use { s ->
            await(s) { it.isLaidOut }
            s.onActivity {
                val v=it.inkView;v.setPage(DocumentFactory.blankA4("doc","page","layer",0).pages.single());v.tool=InkTool.WRITING
                val draft=TextDraft("doc","page","text","abc",TextStyle(),80f,80f,selectionStart=1,selectionEnd=1)
                var latest=draft;var ink=0;v.onStrokeCompleted={ink++;false};v.onTextDraftChanged={value->latest=value}
                v.textDraft=draft
                val field=v.textEditorForTesting;field.requestFocus()
                val input=requireNotNull(field.onCreateInputConnection(EditorInfo()))
                input.setComposingText("é",1)
                val editable=field.text;val start=BaseInputConnection.getComposingSpanStart(editable)
                assertTrue(start>=0)
                assertEquals(start,latest.composingStart)
                v.textDraft=latest.copy(style=latest.style.copy(colorArgb=0xff123456))
                assertSame(editable,field.text)
                assertEquals(start,BaseInputConnection.getComposingSpanStart(field.text))
                assertEquals(latest.selectionStart,field.selectionStart);assertEquals(0,ink)
                val recovery=latest.copy(elementId="recovered",original=null)
                v.textDraft=null;v.textDraft=recovery
                assertEquals(recovery.composingStart,BaseInputConnection.getComposingSpanStart(field.text))
                assertEquals(recovery.composingEnd,BaseInputConnection.getComposingSpanEnd(field.text))
                input.finishComposingText();v.textDraft=null
            }
        }
    }
    @Test fun mixedSelectionDuplicatesRecolorsAndDeletesAtomicallyWithoutUnsupportedHandles() {
        ActivityScenario.launch(InkTestActivity::class.java).use { s ->
            await(s) { it.isLaidOut }
            val blank=DocumentFactory.blankA4("doc","page","layer",0)
            val text=DocumentElement.TextElement("text","Editable αβ",TextStyle(),240f,360f,85f,15f)
            val ink=DocumentElement.InkStroke("ink",InkBrush(InkBrushFamily.PRESSURE_PEN,0xff000000,2f,.1f),listOf(StrokeSample(260f,390f,0,.6f)),0)
            var document=blank.copy(pages=listOf(blank.pages.single().copy(layers=listOf(NoteLayer("layer",listOf(ink,text))))))
            lateinit var prepared:PreparedInkPage
            s.onActivity { activity -> runBlocking(Dispatchers.Default) { prepared=prepareInkPage(document.pages.single(),textTypesetter=activity.inkView.textTypesetter) } }
            var edits=0
            s.onActivity {
                val v=it.inkView;v.publishPreparedPage(document.pages.single(),prepared,setOf("ink","text"));v.tool=InkTool.LASSO
                v.onElementSelectionEdit={page,expected,replacements,insertions->
                    val result=document.applyCommand(DocumentCommand.EditElements("edit-${edits++}",page,expected,replacements,insertions),1)
                    if(result is CommandResult.Applied) { document=result.document;v.setPage(document.pages.single());true } else false
                }
                assertTrue(v.actionBoundsForTesting(SelectionAction.ROTATE).isEmpty)
                assertTrue(v.actionBoundsForTesting(SelectionAction.RESIZE_L).isEmpty)
                val duplicate=v.actionBoundsForTesting(SelectionAction.DUPLICATE);tap(v,duplicate.centerX(),duplicate.centerY())
            }
            await(s) { edits==1 && !it.selectionPendingForTesting }
            s.onActivity {
                val v=it.inkView;assertEquals(4,document.pages.single().layers.single().elements.size)
                assertEquals(2,v.selectedStrokeIdsForTesting.size)
                assertTrue(v.recolorSelection("page",v.selectedStrokeIdsForTesting,0xffdc2626.toInt()))
            }
            await(s) { edits==2 && !it.selectionPendingForTesting }
            s.onActivity {
                val v=it.inkView;val copies=document.pages.single().layers.single().elements.filter { element->element.id in v.selectedStrokeIdsForTesting }
                assertTrue(copies.all { element->element.colorArgb==0xffdc2626L })
                val delete=v.actionBoundsForTesting(SelectionAction.DELETE);tap(v,delete.centerX(),delete.centerY())
            }
            await(s) { edits==3 && !it.selectionPendingForTesting }
            assertEquals(listOf(ink,text),document.pages.single().layers.single().elements)
        }
    }
}
