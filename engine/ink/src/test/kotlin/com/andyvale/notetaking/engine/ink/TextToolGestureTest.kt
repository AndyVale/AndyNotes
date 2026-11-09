package com.andyvale.notetaking.engine.ink

import android.app.Activity
import android.os.Looper
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.widget.Button
import com.andyvale.notetaking.core.contracts.PdfGlyph
import com.andyvale.notetaking.core.contracts.PdfTextPage
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35])
@org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
class TextToolGestureTest {
    private val activity=Robolectric.buildActivity(Activity::class.java).setup().get()
    private val selection=PdfTextSelection(activity).also {
        activity.setContentView(it.overlay);it.overlay.layout(0,0,600,600)
        it.setPage(600f,600f);it.enabled=true
        it.setText(PdfTextPage("Hello world".mapIndexed { i,c -> PdfGlyph(c.code,100f+i*12,200f,111f+i*12,220f) }))
    }
    private var hints=0;private var claims=0;private var accepts=0
    private var deferred:(()->Unit)?=null
    private var delayAccept=false
    private val gesture=TextToolGesture(selection.overlay,selection,selection::beginWord,selection::handle,
        { action -> accepts++;if(delayAccept)deferred=action else action() },{claims++},{_,_->hints++})
    private fun send(action:Int,x:Float=105f,y:Float=210f,pen:Boolean=true,flags:Int=0):Boolean {
        val e=MotionEvent.obtain(100,110,action,1,
            arrayOf(MotionEvent.PointerProperties().apply { id=7;toolType=if(pen)2 else 1 }),
            arrayOf(MotionEvent.PointerCoords().apply { this.x=x;this.y=y;pressure=.5f }),0,0,1f,1f,1,0,0,flags)
        return try { gesture.handle(e,pen) } finally { e.recycle() }
    }
    private fun hold()=shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ViewConfiguration.getLongPressTimeout().toLong()+1))
    private fun copied():String {
        (selection.overlay.getChildAt(1) as Button).performClick()
        return (activity.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager).primaryClip!!.getItemAt(0).text.toString()
    }
    @Test fun tapAndEarlyDragStaySilentAndNeverSelect() {
        assertFalse(send(0));assertFalse(send(1));hold()
        assertFalse(send(0));assertFalse(send(2,250f));hold();assertFalse(send(1,250f))
        assertEquals(0,claims);assertEquals(0,hints);assertEquals(0,accepts)
    }
    @Test fun penHoldSelectsWholeWordThenExtendsAndCopies() {
        send(0);hold();assertEquals(1,accepts)
        assertEquals("Hello",copied());assertTrue(send(2,225f));assertTrue(send(1,225f))
        assertEquals("Hello world",copied());assertEquals(0,hints)
    }
    @Test fun eligibleFingerHoldSelectsAndCanceledDragRestoresRange() {
        send(0,pen=false);hold();send(1,pen=false);assertEquals("Hello",copied())
        selection.clear();send(0,pen=false);hold();send(2,225f,pen=false);send(3,225f,pen=false)
        assertEquals(android.view.View.GONE,selection.overlay.getChildAt(1).visibility)
    }
    @Test fun onlyBlankHoldShowsHintAndCanceledHoldDoesNothing() {
        send(0,350f,350f,false);send(1,350f,350f,false);hold();assertEquals(0,hints)
        send(0,350f,350f,false);send(3,350f,350f,false);hold();assertEquals(0,hints)
        send(0,350f,350f,false);hold();assertEquals(1,hints);send(1,350f,350f,false)
        assertEquals(0,accepts)
    }
    @Test fun failedApplyDoesNotPublishSelectionAndStaleAcceptanceCannotStartIt() {
        delayAccept=true;send(0);hold();assertNotNull(deferred)
        assertEquals(android.view.View.GONE,selection.overlay.getChildAt(1).visibility)
        send(3);deferred!!.invoke()
        assertEquals(android.view.View.GONE,selection.overlay.getChildAt(1).visibility)
    }
    @Test fun acceptanceAfterReleaseRetainsRequestedWord() {
        delayAccept=true;send(0);hold();send(1);assertFalse("A failed apply must not keep palm rejection latched after pen release",gesture.penActive);deferred!!.invoke()
        assertEquals("Hello",copied());assertFalse(gesture.penActive)
    }
    @Test fun ignoredPalmCancellationDoesNotCancelPendingPenHold() {
        send(0);gesture.cancel(onlyFinger=true);hold();send(1)
        assertEquals("Hello",copied())
    }
}
