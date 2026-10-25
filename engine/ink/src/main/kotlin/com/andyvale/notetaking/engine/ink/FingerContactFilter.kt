package com.andyvale.notetaking.engine.ink

import android.view.MotionEvent

/**
 * Projects raw contacts onto one consistent finger stream for every viewport gesture.
 * Pointer IDs survive projection; indexes and DOWN/UP boundaries belong to the projected stream.
 * Contacts suppressed during pen use stay suppressed until their physical UP.
 */
internal class FingerContactFilter(
    private val onEvent: (MotionEvent, allowUndo: Boolean) -> Unit,
    private val onCancel: (MotionEvent, rollbackViewport: Boolean) -> Unit,
    private val profileForDevice: (Int) -> PalmSizeProfile? = { null },
) {
    val hasEligibleContacts:Boolean get() = accepted != 0
    private var accepted = 0
    private var ignored = 0
    private var streamDownTime = 0L
    private var suppressUndo = false
    private var profile: PalmSizeProfile? = null
    private var fingerDeviceId: Int? = null
    private val buffers = mutableMapOf<Int, PointerBuffer>()

    /** Reset gesture state without admitting contacts that are still resting on the surface. */
    fun reset() {
        ignored = ignored or accepted
        accepted = 0
        suppressUndo = false
    }

    fun onTouchEvent(event: MotionEvent, penActive: Boolean) {
        var fingers = 0
        var stylusPresent = false
        for (i in 0 until event.pointerCount) {
            when (event.getToolType(i)) {
                MotionEvent.TOOL_TYPE_FINGER -> fingers = fingers or bit(event.getPointerId(i))
                MotionEvent.TOOL_TYPE_STYLUS, MotionEvent.TOOL_TYPE_ERASER -> stylusPresent = true
                else -> Unit
            }
        }
        // Many tablets expose pen and touch as different input devices. Pen-only events must
        // not release suppressed fingers just because those fingers are absent from this event.
        if (stylusPresent && fingers == 0) {
            ignored = ignored or accepted
            cancel(event, rollback = false)
            return
        }
        if (fingers == 0 && event.actionMasked != MotionEvent.ACTION_CANCEL) return
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            // A new physical stream also recovers from a missing UP (focus/window transitions).
            cancel(event, rollback = true)
            ignored = 0
            fingerDeviceId = event.deviceId
            profile = profileForDevice(event.deviceId)
        }
        if (event.actionMasked == MotionEvent.ACTION_CANCEL) {
            if (fingerDeviceId != null && fingerDeviceId != event.deviceId) return
            if (accepted != 0) cancel(event, rollback = true)
            else onCancel(event, true) // Also discard a pending first tap between chords.
            ignored = 0
            return
        }

        ignored = ignored and fingers
        if (stylusPresent || penActive) {
            ignored = ignored or accepted or fingers
            cancel(event, rollback = false)
            forgetReleased(event)
            return
        }

        val actionBit = bit(event.getPointerId(event.actionIndex))
        val isDown = event.actionMasked == MotionEvent.ACTION_DOWN ||
            event.actionMasked == MotionEvent.ACTION_POINTER_DOWN
        val isUp = event.actionMasked == MotionEvent.ACTION_UP ||
            event.actionMasked == MotionEvent.ACTION_POINTER_UP
        // After lifecycle resets, existing contacts must not become new fingers halfway through.
        val newFinger = if (isDown) actionBit and fingers else 0
        ignored = ignored or (fingers and (accepted or ignored or newFinger).inv())

        var rejected = 0
        for (i in 0 until event.pointerCount) {
            if (event.getToolType(i) == MotionEvent.TOOL_TYPE_FINGER && profile?.rejects(event, i) == true) {
                rejected = rejected or bit(event.getPointerId(i))
            }
        }
        if (isUp && event.flags and MotionEvent.FLAG_CANCELED != 0) rejected = rejected or actionBit
        ignored = ignored or rejected

        val invalidated = accepted and rejected
        if (invalidated != 0) {
            val survivors = accepted and rejected.inv() and fingers
            cancel(event, rollback = true)
            // Navigation may resume from a fresh baseline. A canceled chord cannot count as a tap.
            suppressUndo = true
            restart(event, survivors)
        }

        if (newFinger and ignored.inv() != 0) {
            val previous = accepted
            accepted = accepted or newFinger
            if (previous == 0) streamDownTime = event.eventTime
            emit(event, accepted, if (previous == 0) MotionEvent.ACTION_DOWN else MotionEvent.ACTION_POINTER_DOWN,
                event.getPointerId(event.actionIndex))
        } else if (isUp && accepted and actionBit != 0) {
            emit(event, accepted, if (Integer.bitCount(accepted) == 1) MotionEvent.ACTION_UP else MotionEvent.ACTION_POINTER_UP,
                event.getPointerId(event.actionIndex))
            accepted = accepted and actionBit.inv()
        } else if (accepted != 0) {
            emit(event, accepted, MotionEvent.ACTION_MOVE)
        }
        forgetReleased(event)
        if (accepted == 0) suppressUndo = false
    }

    private fun restart(event: MotionEvent, mask: Int) {
        streamDownTime = event.eventTime
        for (i in 0 until event.pointerCount) {
            val id = event.getPointerId(i)
            if (mask and bit(id) == 0) continue
            val first = accepted == 0
            accepted = accepted or bit(id)
            emit(event, accepted, if (first) MotionEvent.ACTION_DOWN else MotionEvent.ACTION_POINTER_DOWN, id)
        }
    }

    private fun cancel(event: MotionEvent, rollback: Boolean) {
        if (accepted != 0) {
            // Normally all accepted contacts are present, but a new DOWN may follow a missing UP.
            var present = 0
            for (i in 0 until event.pointerCount) present = present or bit(event.getPointerId(i))
            val mask = accepted and present
            if (mask != 0) emit(event, mask, MotionEvent.ACTION_CANCEL, rollback = rollback)
            else emit(event, bit(event.getPointerId(0)), MotionEvent.ACTION_CANCEL, rollback = rollback)
        }
        accepted = 0
        suppressUndo = false
    }

    private fun forgetReleased(event: MotionEvent) {
        if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_POINTER_UP) {
            if (event.getToolType(event.actionIndex) == MotionEvent.TOOL_TYPE_FINGER) {
                ignored = ignored and bit(event.getPointerId(event.actionIndex)).inv()
            }
        }
    }

    private fun emit(event: MotionEvent, mask: Int, action: Int, actionId: Int = -1, rollback: Boolean = false) {
        val count = Integer.bitCount(mask)
        val buffer = buffers.getOrPut(count) { PointerBuffer(count) }
        var target = 0
        var actionIndex = 0
        for (i in 0 until event.pointerCount) {
            if (mask and bit(event.getPointerId(i)) == 0) continue
            buffer.indexes[target] = i
            event.getPointerProperties(i, buffer.properties[target])
            if (event.getPointerId(i) == actionId) actionIndex = target
            target++
        }
        val history = if (action == MotionEvent.ACTION_MOVE) event.historySize else 0
        fun readCoords(h: Int) {
            for (i in 0 until count) {
                if (h < history) event.getHistoricalPointerCoords(buffer.indexes[i], h, buffer.coords[i])
                else event.getPointerCoords(buffer.indexes[i], buffer.coords[i])
            }
        }
        readCoords(0)
        val projected = MotionEvent.obtain(
            streamDownTime, if (history > 0) event.getHistoricalEventTime(0) else event.eventTime,
            action or (actionIndex shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), count,
            buffer.properties, buffer.coords, event.metaState, event.buttonState, event.xPrecision,
            event.yPrecision, event.deviceId, event.edgeFlags, event.source,
            event.flags and MotionEvent.FLAG_CANCELED.inv(),
        )
        try {
            for (h in 1..history) {
                readCoords(h)
                projected.addBatch(if (h < history) event.getHistoricalEventTime(h) else event.eventTime,
                    buffer.coords, event.metaState)
            }
            if (action == MotionEvent.ACTION_CANCEL) onCancel(projected, rollback)
            else onEvent(projected, !suppressUndo)
        } finally {
            projected.recycle()
        }
    }

    private class PointerBuffer(count: Int) {
        val indexes = IntArray(count)
        val properties = Array(count) { MotionEvent.PointerProperties() }
        val coords = Array(count) { MotionEvent.PointerCoords() }
    }

    private fun bit(id: Int) = 1 shl id
}
