package com.andyvale.notetaking.engine.ink

import android.graphics.RectF
import android.os.SystemClock
import android.view.MotionEvent
import android.view.ViewGroup
import android.widget.ImageButton
import androidx.test.core.app.ActivityScenario
import com.andyvale.notetaking.core.document.*
import org.junit.Assert.*
import org.junit.Test

/** Isolated synthetic fixtures; never opens private notes, drafts or managed PDFs. */
class RectangularTextDeviceTest {
    private fun send(v:InkEditorView,action:Int,x:Float,y:Float,tool:Int=MotionEvent.TOOL_TYPE_STYLUS,device:Int=0) {
        val now=SystemClock.uptimeMillis()
        val e=MotionEvent.obtain(now,now,action,1,
            arrayOf(MotionEvent.PointerProperties().apply { id=1;toolType=tool }),
            arrayOf(MotionEvent.PointerCoords().apply { this.x=x;this.y=y;pressure=.6f }),0,0,1f,1f,device,0,android.view.InputDevice.SOURCE_TOUCHSCREEN,0)
        try { v.dispatchTouchEvent(e) } finally { e.recycle() }
    }
    private fun await(s:ActivityScenario<InkTestActivity>,condition:(InkEditorView)->Boolean) {
        val end=SystemClock.elapsedRealtime()+8000
        while(SystemClock.elapsedRealtime()<end) { var ready=false;s.onActivity { ready=condition(it.inkView) };if(ready)return;SystemClock.sleep(20) }
        fail("Rectangular text fixture did not settle")
    }
    private fun bounds(v:InkEditorView)=v.textEditorForTesting.let { RectF(it.translationX,it.translationY,it.translationX+it.width*it.scaleX,it.translationY+it.height*it.scaleY) }
    @Test fun combinedToolNavigatesBeforeCreationAndOnlyBlankHoldShowsHint() {
        ActivityScenario.launch(InkTestActivity::class.java).use { s ->
            await(s) { it.isLaidOut }
            var hints=0;var rectangles=0;var dismissed=0
            s.onActivity {
                val v=it.inkView;v.setPage(DocumentFactory.blankA4("doc","page","layer",0).pages.single());v.tool=InkTool.TEXT
                assertEquals(InkTool.WRITING,v.tool)
                v.onPdfFeedback={hints++};v.onTextRectangleRequested={_,_,_,_->rectangles++};v.onMenuDismissRequested={dismissed++}
                val x=v.width*.4f;val y=v.height*.4f
                send(v,0,x,y,1);send(v,1,x,y,1);assertEquals(0,hints)
                val before=v.viewportPanForTesting
                send(v,0,x,y,1);send(v,2,x+90,y+80,1);send(v,1,x+90,y+80,1)
                assertEquals(before,v.viewportPanForTesting);assertEquals(0,hints)
                send(v,0,x,y,1)
            }
            SystemClock.sleep(android.view.ViewConfiguration.getLongPressTimeout().toLong()+80)
            s.onActivity {
                val v=it.inkView;assertEquals(1,hints);send(v,1,v.width*.4f,v.height*.4f,1)
                assertEquals(0,rectangles)
                send(v,0,v.width*.4f,v.height*.4f);send(v,3,v.width*.4f,v.height*.4f)
            }
            SystemClock.sleep(android.view.ViewConfiguration.getLongPressTimeout().toLong()+80)
            s.onActivity { assertEquals(1,hints) }
        }
    }
    @Test fun penAndEligibleFingerHoldSelectPdfWordsWhileEarlyPenDragCreatesAField() {
        ActivityScenario.launch(InkTestActivity::class.java).use { s ->
            await(s) { it.isLaidOut }
            var rectangles=0;var hints=0
            var sx=0f;var sy=0f;var ex=0f
            s.onActivity {
                val v=it.inkView;v.setPage(DocumentFactory.blankA4("doc","page","layer",0).pages.single());v.tool=InkTool.WRITING
                v.setPdfText("page",com.andyvale.notetaking.core.contracts.PdfTextPage("Hello world".mapIndexed { i,c ->
                    com.andyvale.notetaking.core.contracts.PdfGlyph(c.code,100f+i*12,200f,111f+i*12,220f) }))
                v.onTextRectangleRequested={_,_,_,_->rectangles++};v.onPdfFeedback={hints++}
                val origin=v.documentPointForTesting(0f,0f);val step=v.documentPointForTesting(100f,100f)
                val scale=100f/(step.first-origin.first)
                sx=(105f-origin.first)*scale;sy=(210f-origin.second)*scale;ex=(225f-origin.first)*scale
                send(v,0,sx,sy);send(v,2,sx+100,sy+100);send(v,1,sx+100,sy+100)
                assertEquals(1,rectangles)
            }
            for(tool in listOf(MotionEvent.TOOL_TYPE_STYLUS,MotionEvent.TOOL_TYPE_FINGER)) {
                s.onActivity { send(it.inkView,0,sx,sy,tool) }
                SystemClock.sleep(android.view.ViewConfiguration.getLongPressTimeout().toLong()+80)
                s.onActivity {
                    val v=it.inkView;send(v,2,ex,sy,tool);send(v,1,ex,sy,tool)
                    fun find(view:android.view.View):android.view.View? {
                        if(view.contentDescription?.toString()=="Copy" && view.isShown)return view
                        if(view is ViewGroup)for(i in 0 until view.childCount)find(view.getChildAt(i))?.let { return it }
                        return null
                    }
                    val copy=checkNotNull(find(v));assertEquals(android.view.View.VISIBLE,copy.visibility);copy.performClick()
                    val text=(v.context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager).primaryClip!!.getItemAt(0).text.toString()
                    assertEquals("Hello world",text);assertEquals(0,hints);assertEquals(1,rectangles)
                    // Clear the temporary selection before the next input modality.
                    v.tool=InkTool.PEN;v.tool=InkTool.WRITING
                }
            }
        }
    }
    @Test fun rectangleNeedsAReleasedPenDragAndCanceledPreviewCreatesNothing() {
        ActivityScenario.launch(InkTestActivity::class.java).use { s ->
            await(s) { it.isLaidOut }
            s.onActivity {
                val v=it.inkView;v.setPage(DocumentFactory.blankA4("doc","page","layer",0).pages.single());v.tool=InkTool.WRITING
                var rectangles=0;var ink=0
                v.onTextRectangleRequested={_,_,w,h -> assertTrue(w>0 && h>0);rectangles++ }
                v.onStrokeCompleted={ink++;false}
                val x=v.width*.4f;val y=v.height*.3f
                send(v,0,x,y);send(v,1,x,y);assertEquals(0,rectangles)
                send(v,0,x,y);send(v,2,x+150,y+100);send(v,3,x+150,y+100);assertEquals(0,rectangles)
                send(v,0,x,y);send(v,2,x+150,y+100);assertEquals(0,rectangles)
                send(v,1,x+150,y+100);assertEquals(1,rectangles);assertEquals(0,ink)
            }
        }
    }
    @Test fun outsideTapFinishesEmptyOrNonemptyFieldWithoutRelocatingOrReplacingEditable() {
        ActivityScenario.launch(InkTestActivity::class.java).use { s ->
            await(s) { it.isLaidOut }
            var latest=TextDraft("doc","page","text","",TextStyle(),100f,100f,widthPoints=120f,minimumHeightPoints=60f,heightPoints=60f)
            var finished=0
            lateinit var editable:android.text.Editable
            s.onActivity {
                val v=it.inkView;v.setPage(DocumentFactory.blankA4("doc","page","layer",0).pages.single());v.tool=InkTool.WRITING
                v.onTextDraftChanged={ latest=it;v.textDraft=it };v.onFinishTextRequested={finished++};v.textDraft=latest
                editable=v.textEditorForTesting.text
            }
            await(s) { it.textEditorForTesting.hasFocus() && it.textEditorForTesting.isLaidOut }
            val beforeX=latest.xPoints
            s.onActivity {
                val v=it.inkView;val box=bounds(v);val x=box.right+60*v.resources.displayMetrics.density;val y=box.centerY()
                send(v,0,x,y);send(v,1,x,y)
                assertSame(editable,v.textEditorForTesting.text);assertEquals(120f,latest.widthPoints!!,0f)
                assertEquals(60f,latest.minimumHeightPoints!!,0f);assertEquals(beforeX,latest.xPoints,0f)
            }
            await(s) { finished==1 }
            s.onActivity {
                val v=it.inkView;latest=latest.copy(text="Text",selectionStart=4,selectionEnd=4);v.textDraft=latest
                val box=bounds(v);val x=box.left-60*v.resources.displayMetrics.density;val y=box.centerY()
                send(v,0,x,y);send(v,3,x,y);assertEquals(1,finished)
                send(v,0,x,y);send(v,1,x,y)
            }
            await(s) { finished==2 }
            s.onActivity { it.inkView.textDraft=null }
        }
    }
    @Test fun windowDispatchedPenResizeMustReachTheFrameWithoutHandwritingCancellation() {
        ActivityScenario.launch(InkTestActivity::class.java).use { s ->
            await(s) { it.isLaidOut }
            var latest=TextDraft("doc","page","text","Resize with the pen",TextStyle(),100f,100f,widthPoints=160f,minimumHeightPoints=72f,heightPoints=72f)
            s.onActivity {
                val v=it.inkView;v.setPage(DocumentFactory.blankA4("doc","page","layer",0).pages.single());v.tool=InkTool.WRITING
                v.onTextDraftChanged={latest=it;v.textDraft=it};v.textDraft=latest
            }
            await(s) { it.textEditorForTesting.hasFocus() && it.textEditorForTesting.width>10 }
            var x=0f;var y=0f;var delta=0f
            s.onActivity {
                val v=it.inkView;val box=bounds(v);val origin=IntArray(2);v.getLocationOnScreen(origin)
                x=box.right-2*v.resources.displayMetrics.density+origin[0];y=box.centerY()+origin[1]
                delta=60*v.resources.displayMetrics.density
            }
            val automation=androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().uiAutomation
            val time=SystemClock.uptimeMillis()
            for((action,offset) in listOf(MotionEvent.ACTION_DOWN to 0f,MotionEvent.ACTION_MOVE to delta,MotionEvent.ACTION_UP to delta)) {
                val e=MotionEvent.obtain(time,SystemClock.uptimeMillis(),action,1,
                    arrayOf(MotionEvent.PointerProperties().apply { id=0;toolType=MotionEvent.TOOL_TYPE_STYLUS }),
                    arrayOf(MotionEvent.PointerCoords().apply { this.x=x+offset;this.y=y;pressure=.6f }),0,0,1f,1f,
                    android.view.InputDevice.getDeviceIds().firstOrNull { android.view.InputDevice.getDevice(it)?.supportsSource(android.view.InputDevice.SOURCE_STYLUS)==true } ?: 0,
                    0,android.view.InputDevice.SOURCE_TOUCHSCREEN,0)
                try { assertTrue(automation.injectInputEvent(e,true)) } finally { e.recycle() }
                SystemClock.sleep(30)
            }
            await(s) { latest.widthPoints!!>160f }
            s.onActivity { it.inkView.textDraft=null }
        }
    }
    @Test fun markdownTopDotBeatsTheBottomOfTheToolbar() = resizeFromDot(markdown=true)
    @Test fun plainTextTopDotBeatsTheBottomOfTheToolbar() = resizeFromDot(markdown=false)
    private fun resizeFromDot(markdown:Boolean) {
        ActivityScenario.launch(InkTestActivity::class.java).use { scenario ->
            await(scenario) { it.isLaidOut }
            var latest=TextDraft("doc","page","text","Resize",TextStyle(),100f,120f,
                widthPoints=160f,minimumHeightPoints=72f,heightPoints=72f,
                contentType=if(markdown)TextContentType.MARKDOWN else TextContentType.PLAIN)
            scenario.onActivity {
                val v=it.inkView
                v.setPage(DocumentFactory.blankA4("doc","page","layer",0).pages.single())
                v.tool=InkTool.WRITING
                v.onTextDraftChanged={ draft -> latest=draft;v.textDraft=draft }
                v.textDraft=latest
            }
            await(scenario) { it.textEditorForTesting.hasFocus() && it.textEditorForTesting.width>10 }
            scenario.onActivity {
                val v=it.inkView
                val box=bounds(v)
                val dp=v.resources.displayMetrics.density
                // The top half of this dot overlaps the toolbar.
                val x=if(markdown)box.right-dp else box.centerX()
                val y=box.top-dp
                send(v,MotionEvent.ACTION_DOWN,x,y)
                send(v,MotionEvent.ACTION_MOVE,x+30*dp,y-20*dp)
                send(v,MotionEvent.ACTION_UP,x+30*dp,y-20*dp)
            }
            await(scenario) { latest.yPoints<120f }
            if(markdown)assertTrue(checkNotNull(latest.widthPoints)>160f) else assertEquals(160f,checkNotNull(latest.widthPoints),.01f)
            assertEquals(100f,latest.xPoints,.01f)
            assertEquals(192f,latest.yPoints+checkNotNull(latest.heightPoints),.1f)
            scenario.onActivity { it.inkView.textDraft=null }
        }
    }
    @Test fun rightDotOnAShortFieldChangesOnlyWidth() {
        ActivityScenario.launch(InkTestActivity::class.java).use { scenario ->
            await(scenario) { it.isLaidOut }
            var latest=TextDraft("doc","page","text","A",TextStyle(),100f,120f,
                widthPoints=160f,minimumHeightPoints=22f,heightPoints=22f)
            scenario.onActivity {
                val v=it.inkView
                v.setPage(DocumentFactory.blankA4("doc","page","layer",0).pages.single())
                v.tool=InkTool.WRITING
                v.onTextDraftChanged={ draft -> latest=draft;v.textDraft=draft }
                v.textDraft=latest
            }
            await(scenario) { it.textEditorForTesting.hasFocus() && it.textEditorForTesting.width>10 }
            scenario.onActivity {
                val v=it.inkView
                val box=bounds(v)
                val dp=v.resources.displayMetrics.density
                send(v,MotionEvent.ACTION_DOWN,box.right,box.centerY())
                send(v,MotionEvent.ACTION_MOVE,box.right+30*dp,box.centerY()-20*dp)
                send(v,MotionEvent.ACTION_UP,box.right+30*dp,box.centerY()-20*dp)
            }
            await(scenario) { checkNotNull(latest.widthPoints)>160f }
            assertEquals(120f,latest.yPoints,.01f)
            scenario.onActivity { it.inkView.textDraft=null }
        }
    }
    @Test fun ignoredPalmCancellationDoesNotCancelThePenResize() {
        ActivityScenario.launch(InkTestActivity::class.java).use { s ->
            await(s) { it.isLaidOut }
            var latest=TextDraft("doc","page","text","Palm-safe resize",TextStyle(),100f,100f,widthPoints=160f,minimumHeightPoints=72f,heightPoints=72f)
            s.onActivity {
                val v=it.inkView;v.setPage(DocumentFactory.blankA4("doc","page","layer",0).pages.single());v.tool=InkTool.WRITING
                v.onTextDraftChanged={latest=it;v.textDraft=it};v.textDraft=latest
            }
            await(s) { it.textEditorForTesting.hasFocus() && it.textEditorForTesting.width>10 }
            s.onActivity {
                val v=it.inkView;val box=bounds(v)
                send(v,0,box.right,box.centerY())
                send(v,0,box.left+20,box.bottom+40,MotionEvent.TOOL_TYPE_FINGER,2)
                send(v,3,box.left+20,box.bottom+40,MotionEvent.TOOL_TYPE_FINGER,2)
                send(v,2,box.right+100,box.centerY());send(v,1,box.right+100,box.centerY())
            }
            await(s) { latest.widthPoints!!>160f }
            s.onActivity { assertNotNull(it.inkView.textDraft);it.inkView.textDraft=null }
        }
    }
    @Test fun eligibleFingersResizeAndNavigateWithoutDeselectingAndOnlyAnOutsideTapFinishes() {
        ActivityScenario.launch(InkTestActivity::class.java).use { s ->
            await(s) { it.isLaidOut }
            var latest=TextDraft("doc","page","text","Finger gestures",TextStyle(),100f,100f,widthPoints=160f,minimumHeightPoints=72f,heightPoints=72f)
            var finished=0
            s.onActivity {
                val v=it.inkView;v.setPage(DocumentFactory.blankA4("doc","page","layer",0).pages.single());v.tool=InkTool.WRITING
                v.onTextDraftChanged={latest=it;v.textDraft=it};v.onFinishTextRequested={finished++};v.textDraft=latest
            }
            await(s) { it.textEditorForTesting.hasFocus() && it.textEditorForTesting.width>10 }
            s.onActivity {
                val v=it.inkView;val box=bounds(v)
                send(v,0,box.right,box.centerY(),MotionEvent.TOOL_TYPE_FINGER)
                send(v,2,box.right+80,box.centerY(),MotionEvent.TOOL_TYPE_FINGER)
                send(v,1,box.right+80,box.centerY(),MotionEvent.TOOL_TYPE_FINGER)
            }
            await(s) { latest.widthPoints!!>160f }
            s.onActivity {
                val v=it.inkView;val box=bounds(v);val y=box.centerY();val center=box.centerX()
                val time=SystemClock.uptimeMillis()
                fun fingers(action:Int,a:Pair<Float,Float>,b:Pair<Float,Float>?=null) {
                    val coords=listOfNotNull(a,b)
                    val e=MotionEvent.obtain(time,SystemClock.uptimeMillis(),action,coords.size,
                        Array(coords.size) { MotionEvent.PointerProperties().apply { id=it+10;toolType=MotionEvent.TOOL_TYPE_FINGER } },
                        Array(coords.size) { i -> MotionEvent.PointerCoords().apply { x=coords[i].first;this.y=coords[i].second;pressure=.5f } },
                        0,0,1f,1f,0,0,android.view.InputDevice.SOURCE_TOUCHSCREEN,0)
                    try { v.dispatchTouchEvent(e) } finally { e.recycle() }
                }
                val before=v.viewportPanForTesting
                fingers(0,center-40 to y)
                fingers(MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),center-40 to y,center+40 to y)
                fingers(2,center-40 to y+120,center+40 to y+120)
                fingers(2,center-40 to y+170,center+40 to y+170)
                assertTrue("Two-finger pan must move the viewport",v.viewportPanForTesting!=before)
                val scale=v.viewportScaleForTesting
                fingers(2,center-160 to y+170,center+160 to y+170)
                fingers(2,center-240 to y+170,center+240 to y+170)
                // High-density phone emulators cross their minimum span later than tablets.
                fingers(2,center-320 to y+170,center+320 to y+170)
                assertTrue("Pinch must receive the initial DOWN",v.viewportScaleForTesting>scale)
                fingers(MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),center-320 to y+170,center+320 to y+170)
                fingers(1,center-320 to y+170)
                assertEquals(0,finished);assertNotNull(v.textDraft)
                // A drag/cancel outside is not a deselection tap.
                val active=bounds(v);val x=active.left-60*v.resources.displayMetrics.density
                send(v,0,x,active.centerY(),MotionEvent.TOOL_TYPE_FINGER)
                send(v,2,x+90,active.centerY(),MotionEvent.TOOL_TYPE_FINGER)
                send(v,3,x+90,active.centerY(),MotionEvent.TOOL_TYPE_FINGER)
                assertEquals(0,finished)
                send(v,0,4f,4f,MotionEvent.TOOL_TYPE_FINGER);send(v,1,4f,4f,MotionEvent.TOOL_TYPE_FINGER)
            }
            await(s) { finished==1 }
            s.onActivity { it.inkView.textDraft=null }
        }
    }
    @Test fun editingRetainsScaleEditableAndCompositionWhileFrameAndFontControlsChange() {
        ActivityScenario.launch(InkTestActivity::class.java).use { s ->
            await(s) { it.isLaidOut }
            lateinit var initial:android.text.Editable
            var latest=TextDraft("doc","page","text","A wrapped text field with enough words to resize safely.",TextStyle(),80f,80f,
                widthPoints=160f,minimumHeightPoints=72f,heightPoints=72f)
            s.onActivity {
                val v=it.inkView;v.setPage(DocumentFactory.blankA4("doc","page","layer",0).pages.single());v.tool=InkTool.WRITING
                v.onTextDraftChanged={latest=it;v.textDraft=it};v.textDraft=latest
                initial=v.textEditorForTesting.text
            }
            await(s) { it.textEditorForTesting.hasFocus() && it.textEditorForTesting.width>10 }
            s.onActivity {
                val v=it.inkView;val edit=v.textEditorForTesting
                assertEquals(android.view.Gravity.TOP,edit.gravity and android.view.Gravity.VERTICAL_GRAVITY_MASK)
                val before=edit.scaleX;val width=v.width;val height=v.height
                v.measure(android.view.View.MeasureSpec.makeMeasureSpec(width,android.view.View.MeasureSpec.EXACTLY),android.view.View.MeasureSpec.makeMeasureSpec(height-100,android.view.View.MeasureSpec.EXACTLY))
                v.layout(0,0,width,height-100)
                assertEquals(before,edit.scaleX,0f);assertSame(initial,edit.text)
                val input=checkNotNull(edit.onCreateInputConnection(android.view.inputmethod.EditorInfo()))
                input.setComposingRegion(2,5)
                v.textDraft=latest.copy(backgroundArgb=0xffffff00)
                assertSame(initial,edit.text);assertEquals(2,android.view.inputmethod.BaseInputConnection.getComposingSpanStart(edit.text))
                assertEquals(5,android.view.inputmethod.BaseInputConnection.getComposingSpanEnd(edit.text))
                input.finishComposingText()
                val parent=edit.parent as ViewGroup
                val plus=(0 until parent.childCount).map(parent::getChildAt).filterIsInstance<ImageButton>().single { it.contentDescription==it.context.getString(R.string.ink_text_font_increase) }
                plus.performClick()
                v.requestLayout()
            }
            await(s) { it.textDraft?.style?.sizePoints==12.6f }
            val beforeWidth=latest.widthPoints!!;val beforeFont=latest.style.sizePoints
            s.onActivity {
                val v=it.inkView;val box=bounds(v)
                send(v,0,box.right,box.centerY());send(v,2,box.right+120,box.centerY());send(v,1,box.right+120,box.centerY())
            }
            await(s) { latest.widthPoints!!>beforeWidth }
            assertEquals(beforeFont,latest.style.sizePoints,0f)
            s.onActivity { assertSame(initial,it.inkView.textEditorForTesting.text);it.inkView.textDraft=null }
        }
    }
}
