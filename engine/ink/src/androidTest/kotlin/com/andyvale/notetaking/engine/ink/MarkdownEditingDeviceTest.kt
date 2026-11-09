package com.andyvale.notetaking.engine.ink

import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import androidx.test.core.app.ActivityScenario
import com.andyvale.notetaking.core.document.*
import com.andyvale.notetaking.engine.text.SourceSizeSpans
import org.junit.Assert.*
import org.junit.Test

/** Disposable native-editor visits only; no production library access. */
class MarkdownEditingDeviceTest {
    private fun await(s:ActivityScenario<InkTestActivity>,predicate:(InkEditorView)->Boolean) {
        val until=SystemClock.elapsedRealtime()+12000
        while(SystemClock.elapsedRealtime()<until) { var ready=false;s.onActivity { ready=predicate(it.inkView) };if(ready)return;SystemClock.sleep(20) }
        fail("Markdown editing state did not settle")
    }
    private fun descendants(view:View):Sequence<View> = sequence {
        yield(view)
        if(view is ViewGroup)for(i in 0 until view.childCount)yieldAll(descendants(view.getChildAt(i)))
    }
    private fun action(v:InkEditorView,label:String)=descendants(v).first { it.contentDescription?.toString()==label && it.visibility==View.VISIBLE }
    private fun ime(v:InkEditorView)=androidx.core.view.ViewCompat.getRootWindowInsets(v)?.isVisible(androidx.core.view.WindowInsetsCompat.Type.ime())==true
    @Test fun sourcePreviewReturnPreservesEditableCaretScrollAndKeyboardState() {
        ActivityScenario.launch(InkTestActivity::class.java).use { s ->
            await(s) { it.isLaidOut }
            lateinit var editable:android.text.Editable
            var latest=TextDraft("doc","page","markdown",("# Heading\n\nSource **bold** with \$x^2+1\$ and a wrapped paragraph.\n\n[label](https://example.invalid/"+"a".repeat(2000)+")"),TextStyle(),90f,120f,
                widthPoints=190f,minimumHeightPoints=60f,heightPoints=60f,contentType=TextContentType.MARKDOWN)
            s.onActivity {
                val v=it.inkView;v.setPage(DocumentFactory.blankA4("doc","page","layer",0).pages.single());v.tool=InkTool.WRITING
                v.onTextDraftChanged={value -> latest=value;v.textDraft=value };v.textDraft=latest
                editable=v.textEditorForTesting.text
            }
            await(s) { ime(it) && it.textEditorForTesting.hasFocus() }
            var start=0;var end=0;var scroll=0
            s.onActivity {
                val v=it.inkView;val field=v.textEditorForTesting
                field.setSelection(field.length())
            }
            await(s) { it.textEditorForTesting.scrollY>0 }
            s.onActivity {
                val v=it.inkView;val field=v.textEditorForTesting
                start=field.selectionStart;end=field.selectionEnd;scroll=field.scrollY
                action(v,"Show formatted Markdown preview").performClick()
            }
            await(s) { !ime(it) && it.textEditorForTesting.visibility==View.INVISIBLE }
            s.onActivity {
                val v=it.inkView;assertSame(editable,v.textEditorForTesting.text)
                assertEquals(start,v.textEditorForTesting.selectionStart);assertEquals(end,v.textEditorForTesting.selectionEnd)
                action(v,"Edit Markdown source").performClick()
            }
            await(s) { ime(it) && it.textEditorForTesting.visibility==View.VISIBLE && it.textEditorForTesting.hasFocus() }
            s.onActivity {
                val field=it.inkView.textEditorForTesting
                assertSame(editable,field.text);assertEquals(start,field.selectionStart);assertEquals(end,field.selectionEnd)
                assertEquals(scroll,field.scrollY);assertEquals(latest.text,field.text.toString());it.inkView.textDraft=null
            }
        }
    }
    @Test fun queuedFrameSizeStepsApplyTheWholeFormulaBeforeAnImmediateOutsideTap() {
        ActivityScenario.launch(InkTestActivity::class.java).use { s ->
            await(s) { it.isLaidOut }
            var latest=TextDraft("doc","page","formula","A \$x^2+1\$ Z",TextStyle(sizePoints=20f),80f,100f,
                widthPoints=190f,minimumHeightPoints=70f,heightPoints=70f,contentType=TextContentType.MARKDOWN,selectionStart=3,selectionEnd=5)
            var finished=0
            s.onActivity {
                val v=it.inkView;v.setPage(DocumentFactory.blankA4("doc","page","layer",0).pages.single());v.tool=InkTool.WRITING
                v.onTextDraftChanged={value -> latest=value;v.textDraft=value };v.textDraft=latest
                v.onFinishTextRequested={finished++;v.textDraft=null}
            }
            await(s) { ime(it) && it.textEditorForTesting.hasFocus() }
            s.onActivity {
                val v=it.inkView;v.textEditorForTesting.setSelection(3,5)
                repeat(2) { action(v,"Increase text size by five percent").performClick() }
                val origin=v.documentPointForTesting(0f,0f);val step=v.documentPointForTesting(100f,100f)
                val x=(400f-origin.first)*100f/(step.first-origin.first);val y=(500f-origin.second)*100f/(step.second-origin.second)
                val now=SystemClock.uptimeMillis()
                for(code in listOf(android.view.MotionEvent.ACTION_DOWN,android.view.MotionEvent.ACTION_UP)) {
                    val e=android.view.MotionEvent.obtain(now,now,code,1,
                        arrayOf(android.view.MotionEvent.PointerProperties().apply { id=1;toolType=android.view.MotionEvent.TOOL_TYPE_STYLUS }),
                        arrayOf(android.view.MotionEvent.PointerCoords().apply { this.x=x;this.y=y;pressure=.5f }),0,0,1f,1f,0,0,android.view.InputDevice.SOURCE_STYLUS,0)
                    try { v.dispatchTouchEvent(e) } finally { e.recycle() }
                }
            }
            await(s) { finished==1 }
            assertEquals(listOf(TextSizeRange(2,9,22.05f)),latest.fontSizes)
            assertEquals("A \$x^2+1\$ Z",latest.text)
        }
    }
    @Test fun selectedSizingAndImeEditsRetainRangesAndCompositionOnOneEditable() {
        ActivityScenario.launch(InkTestActivity::class.java).use { s ->
            await(s) { it.isLaidOut }
            var latest=TextDraft("doc","page","plain","abc def",TextStyle(sizePoints=12.5f),80f,100f,
                widthPoints=150f,minimumHeightPoints=60f,heightPoints=60f,selectionStart=0,selectionEnd=3)
            s.onActivity {
                val v=it.inkView;v.setPage(DocumentFactory.blankA4("doc","page","layer",0).pages.single());v.tool=InkTool.WRITING
                v.onTextDraftChanged={value->latest=value;v.textDraft=value};v.textDraft=latest
            }
            await(s) { ime(it) && it.textEditorForTesting.hasFocus() }
            s.onActivity {
                val v=it.inkView;val field=v.textEditorForTesting;val editable=field.text
                field.setSelection(0,3);v.textDraft=latest.changeFontSize(absolute=22.25f)
                assertSame(editable,field.text);assertEquals(listOf(TextSizeRange(0,3,22.25f)),SourceSizeSpans.read(field.text,12.5f))
                field.setSelection(1)
                val input=requireNotNull(field.onCreateInputConnection(EditorInfo()))
                input.setComposingText("XY",1)
                assertSame(editable,field.text);assertTrue(latest.composingStart>=0)
                val composing=latest.composingStart
                v.textDraft=latest.copy(style=latest.style.copy(colorArgb=0xff123456))
                assertEquals(composing,latest.composingStart);assertSame(editable,field.text)
                assertEquals(listOf(TextSizeRange(0,5,22.25f)),latest.fontSizes)
                input.finishComposingText();assertEquals(-1,latest.composingStart)
                v.textDraft=latest.copy(xPoints=120f);assertEquals(-1,latest.composingStart);assertSame(editable,field.text)
                v.textDraft=null
            }
        }
    }
}
