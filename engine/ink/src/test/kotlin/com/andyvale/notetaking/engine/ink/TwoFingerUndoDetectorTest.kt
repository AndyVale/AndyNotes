package com.andyvale.notetaking.engine.ink

import android.content.Context
import android.view.MotionEvent
import android.view.ViewConfiguration
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class TwoFingerUndoDetectorTest {
    private var undos = 0
    private var accepts = true
    private val detector = TwoFingerUndoDetector(
        ViewConfiguration.get(ApplicationProvider.getApplicationContext<Context>()),
        { x, y -> x in 0f..500f && y in 0f..500f }, { if(accepts) undos++; accepts },
    )

    @Test fun rollingChordsUndoAfterEveryTapFollowingTheFirst() {
        tap(0); assertEquals(0, undos)
        tap(160); assertEquals(1, undos)
        tap(320); assertEquals(2, undos)
        tap(480); assertEquals(3, undos)
    }

    @Test fun movementExtraFingerCancellationAndLongPressReject() {
        for (invalid in listOf("move", "four", "cancel", "hold", "outside", "stylus")) {
            detector.reset()
            tap(0, invalid)
            tap(700)
            assertEquals(invalid, 0, undos)
        }
    }

    @Test fun distantOrLateSecondTapAndExplicitResetDoNotUndo() {
        tap(0); tap(160, shift = 300f)
        assertEquals(0, undos)
        detector.reset()
        tap(0); tap(900)
        assertEquals(0, undos)
        detector.reset()
        tap(0); detector.reset(); tap(160)
        assertEquals(0, undos)
    }

    @Test fun naturallyStaggeredContactsAndTwoFingerFallbackUndo() {
        tap(0, slow = true); tap(600, slow = true)
        assertEquals(1, undos)
        detector.reset()
        tap(1200, count = 2); tap(1360, count = 2)
        assertEquals(2, undos)
        detector.reset()
        tap(1600, count = 2); tap(1760, count = 3)
        assertEquals(2, undos)
    }

    @Test fun blockedUndoBreaksTheSequenceAndMovementCannotWalkTheAnchor() {
        tap(0); accepts=false;tap(160);accepts=true
        tap(320);assertEquals(0,undos)
        tap(480);assertEquals(1,undos)
        val slop=ViewConfiguration.get(ApplicationProvider.getApplicationContext<Context>()).scaledDoubleTapSlop.toFloat()
        detector.reset();tap(800);tap(960,shift=slop*.6f)
        val accepted=undos
        // Near the preceding chord, but outside the original anchor's allowance.
        tap(1120,shift=slop*1.2f);assertEquals(accepted,undos)
    }

    private fun tap(base: Long, invalid: String = "", shift: Float = 0f, count: Int = 2, slow: Boolean = false) {
        fun send(time: Long, action: Int, count: Int, moved: Boolean = false) {
            val properties = Array(count) { i -> MotionEvent.PointerProperties().apply {
                id = i
                toolType = if (invalid == "stylus" && i == 1) MotionEvent.TOOL_TYPE_STYLUS else MotionEvent.TOOL_TYPE_FINGER
            } }
            val coords = Array(count) { i -> MotionEvent.PointerCoords().apply {
                x = (if (invalid == "outside") -100f else 100f) + i * 20 + shift + if (moved) 100 else 0
                y = 100f
            } }
            val e = MotionEvent.obtain(base, base + time, action, count, properties, coords,
                0, 0, 1f, 1f, 0, 0, 0, 0)
            try { detector.onTouchEvent(e) } finally { e.recycle() }
        }
        fun action(type: Int, index: Int) = type or (index shl MotionEvent.ACTION_POINTER_INDEX_SHIFT)
        send(0, MotionEvent.ACTION_DOWN, 1)
        send(if (slow) 120 else 10, action(MotionEvent.ACTION_POINTER_DOWN, 1), 2)
        if (count == 3) send(if (slow) 240 else 20, action(MotionEvent.ACTION_POINTER_DOWN, 2), 3)
        if (invalid == "cancel") { send(30, MotionEvent.ACTION_CANCEL, count); return }
        if (invalid == "move") send(30, MotionEvent.ACTION_MOVE, count, moved = true)
        if (invalid == "four") {
            send(25, action(MotionEvent.ACTION_POINTER_DOWN, 3), 4)
            send(30, action(MotionEvent.ACTION_POINTER_UP, 3), 4)
        }
        val delay = if (invalid == "hold") 600L else if (slow) 280L else 0L
        if (count == 3) send(40 + delay, action(MotionEvent.ACTION_POINTER_UP, 2), 3)
        send(50 + delay, action(MotionEvent.ACTION_POINTER_UP, 1), 2)
        send(60 + delay, MotionEvent.ACTION_UP, 1)
    }
}
