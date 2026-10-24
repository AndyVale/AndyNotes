package com.andyvale.notetaking.engine.ink

import android.content.ClipboardManager
import android.content.Context
import android.graphics.Matrix
import android.view.MotionEvent
import android.widget.Button
import com.andyvale.notetaking.core.contracts.PdfGlyph
import com.andyvale.notetaking.core.contracts.PdfTextPage
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35])
@org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
class PdfTextSelectionTest {
    private val activity=org.robolectric.Robolectric.buildActivity(android.app.Activity::class.java).setup().get()
    private val messages=mutableListOf<String>()
    private val selection=PdfTextSelection(activity,messages::add).also {
        activity.setContentView(it.overlay)
        it.overlay.layout(0,0,600,600)
        it.setPage(600f,600f);it.enabled=true;it.setTransform(Matrix())
        it.setText(PdfTextPage("Hello world".mapIndexed { i,c -> PdfGlyph(c.code,100f+i*12,200f,111f+i*12,220f) }))
    }
    private fun send(action:Int,x:Float=105f,y:Float=210f,pen:Boolean=true,flags:Int=0) {
        val p=MotionEvent.PointerProperties().apply { id=7;toolType=if(pen) MotionEvent.TOOL_TYPE_STYLUS else MotionEvent.TOOL_TYPE_FINGER }
        val c=MotionEvent.PointerCoords().apply { this.x=x;this.y=y;pressure=1f }
        MotionEvent.obtain(100,110,action,1,arrayOf(p),arrayOf(c),0,0,1f,1f,1,0,0,flags).useEvent { selection.handle(it,pen) }
    }
    private fun copy():String {
        (selection.overlay.getChildAt(1) as Button).performClick()
        return (activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).primaryClip!!.getItemAt(0).text.toString()
    }
    @Test fun tapCopiesWholeWordAndCanceledDragRestoresPreviousRange() {
        send(MotionEvent.ACTION_DOWN);send(MotionEvent.ACTION_UP)
        assertEquals("Hello",copy())
        send(MotionEvent.ACTION_DOWN,220f);send(MotionEvent.ACTION_MOVE,160f)
        send(MotionEvent.ACTION_CANCEL,160f)
        assertEquals("Hello",copy())
    }
    @Test fun eligibleFingerDragCopiesRangeAndToolChangeClearsIt() {
        send(MotionEvent.ACTION_DOWN,105f,pen=false)
        send(MotionEvent.ACTION_MOVE,225f,pen=false)
        send(MotionEvent.ACTION_UP,225f,pen=false)
        assertEquals("Hello world",copy())
        selection.enabled=false
        assertEquals(android.view.View.GONE,selection.overlay.getChildAt(1).visibility)
    }
    @Test fun highlightsUseTheSameDocumentTransformAsHandlesAndInk() {
        selection.setTransform(Matrix().apply { setTranslate(100f,100f) })
        send(MotionEvent.ACTION_DOWN,205f,310f);send(MotionEvent.ACTION_UP,205f,310f)
        val bitmap=android.graphics.Bitmap.createBitmap(600,600,android.graphics.Bitmap.Config.ARGB_8888)
        selection.overlay.getChildAt(0).draw(android.graphics.Canvas(bitmap))
        assertTrue(android.graphics.Color.alpha(bitmap.getPixel(205,305))>0)
        assertEquals(0,android.graphics.Color.alpha(bitmap.getPixel(105,205)))
    }
    private fun contacts(action:Int,ids:IntArray,tools:IntArray,xs:FloatArray,pen:Boolean,flags:Int=0):Boolean {
        val properties=Array(ids.size) { i -> MotionEvent.PointerProperties().apply { id=ids[i];toolType=tools[i] } }
        val coords=Array(ids.size) { i -> MotionEvent.PointerCoords().apply { x=xs[i];y=210f;pressure=1f } }
        val event=MotionEvent.obtain(100,110,action,ids.size,properties,coords,0,0,1f,1f,1,0,0,flags)
        return try { selection.handle(event,pen) } finally { event.recycle() }
    }
    @Test fun palmCancellationAndPointerReorderingDoNotCancelPenSelection() {
        val finger=MotionEvent.TOOL_TYPE_FINGER;val pen=MotionEvent.TOOL_TYPE_STYLUS
        contacts(MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
            intArrayOf(9,7),intArrayOf(finger,pen),floatArrayOf(400f,105f),true)
        assertTrue(selection.penActive)
        contacts(MotionEvent.ACTION_MOVE,intArrayOf(7,9),intArrayOf(pen,finger),floatArrayOf(225f,400f),true)
        contacts(MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
            intArrayOf(7,9),intArrayOf(pen,finger),floatArrayOf(225f,400f),true,MotionEvent.FLAG_CANCELED)
        assertTrue(selection.penActive)
        send(MotionEvent.ACTION_UP,225f)
        assertFalse(selection.penActive)
        assertEquals("Hello world",copy())
    }
    @Test fun secondFingerHandsTheEntireRemainingStreamToNavigation() {
        send(MotionEvent.ACTION_DOWN,105f,pen=false)
        assertFalse(contacts(MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
            intArrayOf(7,9),intArrayOf(1,1),floatArrayOf(105f,300f),false))
        assertFalse(contacts(MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
            intArrayOf(7,9),intArrayOf(1,1),floatArrayOf(105f,300f),false))
        assertFalse(contacts(MotionEvent.ACTION_UP,intArrayOf(7),intArrayOf(1),floatArrayOf(105f),false))
        send(MotionEvent.ACTION_DOWN,105f,pen=false);send(MotionEvent.ACTION_UP,105f,pen=false)
        assertEquals("Hello",copy())
    }
    @Test fun wordCopyKeepsCombiningMarksAndSupplementaryScalars() {
        val scalars=intArrayOf('c'.code,'a'.code,'f'.code,'e'.code,0x301,' '.code,0x1F600)
        selection.setText(PdfTextPage(scalars.mapIndexed { i,c -> PdfGlyph(c,100f+i*12,200f,111f+i*12,220f) }))
        send(MotionEvent.ACTION_DOWN);send(MotionEvent.ACTION_UP)
        assertEquals("cafe\u0301",copy())
        selection.clear()
        send(MotionEvent.ACTION_DOWN,177f);send(MotionEvent.ACTION_UP,177f)
        assertEquals("\uD83D\uDE00",copy())
    }
    @Test fun emptyPageReportsNoSelectableText() {
        selection.setText(PdfTextPage(emptyList()))
        send(MotionEvent.ACTION_DOWN);send(MotionEvent.ACTION_UP)
        assertTrue(messages.last().startsWith("No selectable text"))
    }
    private inline fun MotionEvent.useEvent(block:(MotionEvent)->Unit) { try { block(this) } finally { recycle() } }
}
