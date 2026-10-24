package com.andyvale.notetaking.engine.ink

import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.os.Looper
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35])
class PenPasteHoldTest {
    private val activity=org.robolectric.Robolectric.buildActivity(android.app.Activity::class.java).setup().get()
    private val view=View(activity).also { activity.setContentView(it) }
    private var activated=0;private var canceled=0
    private val hold=PenPasteHold(view,{ _,_->true },{ _,_->activated++ },{ canceled++ })
    @Test fun holdActivatesOnceAndConsumesReleaseWithoutCancelingPasteAction() {
        send(MotionEvent.ACTION_DOWN)
        waitForHold()
        assertEquals(1,activated)
        assertTrue(hold.isActive)
        assertTrue(send(MotionEvent.ACTION_UP))
        assertFalse(hold.isActive)
        assertEquals(0,canceled)
        waitForHold();assertEquals(1,activated)
    }
    @Test fun canceledHoldDismissesPasteAndMovementOrFingerDoesNotOfferIt() {
        send(MotionEvent.ACTION_DOWN);waitForHold()
        assertTrue(send(MotionEvent.ACTION_CANCEL));assertEquals(1,canceled)
        send(MotionEvent.ACTION_DOWN)
        send(MotionEvent.ACTION_MOVE,200f)
        waitForHold();assertEquals(1,activated)
        send(MotionEvent.ACTION_UP,200f)
        send(MotionEvent.ACTION_DOWN,tool=MotionEvent.TOOL_TYPE_FINGER)
        waitForHold();assertEquals(1,activated)
        hold.cancel()
    }
    @Test fun disabledToolsAndShortTapsKeepNormalPenInput() {
        assertFalse(send(MotionEvent.ACTION_DOWN,enabled=false))
        waitForHold();assertEquals(0,activated)
        send(MotionEvent.ACTION_DOWN)
        assertFalse(send(MotionEvent.ACTION_UP))
        waitForHold();assertEquals(0,activated)
    }
    private fun waitForHold()=shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ViewConfiguration.getLongPressTimeout().toLong()+1))
    private fun send(action:Int,x:Float=20f,tool:Int=MotionEvent.TOOL_TYPE_STYLUS,enabled:Boolean=true):Boolean {
        val props=arrayOf(MotionEvent.PointerProperties().apply { id=3;toolType=tool })
        val coords=arrayOf(MotionEvent.PointerCoords().apply { this.x=x;y=20f;pressure=0.5f })
        val event=MotionEvent.obtain(0,0,action,1,props,coords,0,0,1f,1f,7,0,0,0)
        return try { hold.onEvent(event,enabled) } finally { event.recycle() }
    }
}
