package com.andyvale.notetaking.engine.ink

import android.content.Context
import android.view.MotionEvent
import android.view.ViewConfiguration

/**
 * Non-consuming outside-contact observer for UI outside the Ink surface. Uses the same
 * device profiles and pointer cancellation policy as canvas navigation. Call [reset] when
 * its event owner is disposed. UI controls mark their consumed/out-of-bounds events ineligible.
 */
class ToolMenuContactObserver(context: Context, private val onDismiss: () -> Unit) {
    private val taps = SingleFingerTapDetector(ViewConfiguration.get(context), onTap = onDismiss)
    private val profiles = PalmSizeProfiles(context)
    private val filter = FingerContactFilter(
        onEvent = { event, eligible -> if (eligible) taps.onTouchEvent(event) else taps.reset() },
        onCancel = { _, _ -> taps.reset() },
        profileForDevice = profiles::forDevice,
    )

    /** Observes input without owning, retaining, modifying, or consuming the supplied event. */
    fun onTouchEvent(event: MotionEvent, eligible: Boolean) {
        if (!eligible) taps.reset()
        val down = event.actionMasked == MotionEvent.ACTION_DOWN || event.actionMasked == MotionEvent.ACTION_POINTER_DOWN
        val tool = event.getToolType(event.actionIndex)
        if (eligible && down && (tool == MotionEvent.TOOL_TYPE_STYLUS || tool == MotionEvent.TOOL_TYPE_ERASER)) onDismiss()
        filter.onTouchEvent(event, penActive = false)
        // A consumed DOWN must not start a fresh candidate in the filtered callback.
        if (!eligible) taps.reset()
    }

    fun reset() {
        taps.reset()
        filter.reset()
    }
}

/** Recognizes a single eligible finger tap, waiting for UP so late palm rejection can win. */
internal class SingleFingerTapDetector(
    configuration: ViewConfiguration,
    private val isInBounds: (Float, Float) -> Boolean = { _, _ -> true },
    private val onTap: () -> Unit,
) {
    private val slopSquared = configuration.scaledTouchSlop.toFloat().let { it * it }
    private var pointerId = MotionEvent.INVALID_POINTER_ID
    private var downTime = 0L
    private var startX = 0f
    private var startY = 0f

    fun reset() { pointerId = MotionEvent.INVALID_POINTER_ID }

    fun onTouchEvent(event: MotionEvent) {
        if (event.actionMasked == MotionEvent.ACTION_CANCEL || event.flags and MotionEvent.FLAG_CANCELED != 0) {
            reset()
            return
        }
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            pointerId = event.getPointerId(0)
            downTime = event.eventTime
            startX = event.x
            startY = event.y
        }
        if (pointerId == MotionEvent.INVALID_POINTER_ID) return
        if (event.pointerCount != 1 || event.getPointerId(0) != pointerId ||
            event.getToolType(0) != MotionEvent.TOOL_TYPE_FINGER ||
            event.eventTime - downTime !in 0L until ViewConfiguration.getLongPressTimeout().toLong()) {
            reset()
            return
        }
        fun check(x: Float, y: Float): Boolean {
            val dx = x - startX
            val dy = y - startY
            return dx * dx + dy * dy <= slopSquared && isInBounds(x, y)
        }
        if (!check(event.x, event.y)) { reset(); return }
        for (h in 0 until event.historySize) {
            if (!check(event.getHistoricalX(0, h), event.getHistoricalY(0, h))) { reset(); return }
        }
        if (event.actionMasked == MotionEvent.ACTION_UP) {
            reset()
            onTap()
        }
    }
}
