package com.andyvale.notetaking.engine.ink

import android.view.MotionEvent
import android.view.ViewConfiguration

/** Recognizes rolling stationary two-finger chords, firing only after all fingers lift. */
internal class TwoFingerUndoDetector(
    configuration: ViewConfiguration,
    private val isOnCanvas: (Float, Float) -> Boolean,
    private val onUndo: () -> Boolean,
) {
    private val touchSlopSquared = configuration.scaledTouchSlop.toFloat().let { it * it }
    private val doubleTapSlopSquared = configuration.scaledDoubleTapSlop.toFloat().let { it * it }
    private val starts = mutableMapOf<Int, Pair<Float, Float>>()
    private var valid = false
    private var claimed = false
    private var lifted = false
    private var peakContacts = 0
    private var firstContacts = 0
    private var downTime = 0L
    private var firstUpTime: Long? = null
    private var firstCenterX = 0f
    private var firstCenterY = 0f

    fun reset() {
        valid = false
        claimed = false
        starts.clear()
        firstUpTime = null
    }

    /** Returns true when excess contacts must suppress navigation until all lift. */
    fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_CANCEL || event.flags and MotionEvent.FLAG_CANCELED != 0) {
            val consumed = claimed
            reset()
            return consumed
        }
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            starts.clear()
            valid = true
            claimed = false
            lifted = false
            peakContacts = 0
            downTime = event.eventTime
            firstUpTime?.let {
                if (downTime - it !in 0L..ViewConfiguration.getDoubleTapTimeout().toLong()) firstUpTime = null
            }
        }
        if (event.actionMasked == MotionEvent.ACTION_DOWN || event.actionMasked == MotionEvent.ACTION_POINTER_DOWN) {
            val i = event.actionIndex
            if (lifted || event.eventTime - downTime > ViewConfiguration.getLongPressTimeout()) valid = false
            starts[event.getPointerId(i)] = event.getX(i) to event.getY(i)
            if (starts.size >= 2) peakContacts = starts.size
            if (starts.size >= 3) claimed = true
            if (starts.size > 2) valid = false
        }
        if (event.eventTime - downTime > ViewConfiguration.getLongPressTimeout()) valid = false
        // Include historical movement: returning to the start must not turn a drag into a tap.
        for (i in 0 until event.pointerCount) {
            val start = starts[event.getPointerId(i)]
            if (start == null || event.getToolType(i) != MotionEvent.TOOL_TYPE_FINGER) {
                valid = false
                continue
            }
            fun checkPosition(x: Float, y: Float) {
                val dx = x - start.first
                val dy = y - start.second
                if (dx * dx + dy * dy > touchSlopSquared || !isOnCanvas(x, y)) valid = false
            }
            checkPosition(event.getX(i), event.getY(i))
            for (h in 0 until event.historySize) checkPosition(event.getHistoricalX(i, h), event.getHistoricalY(i, h))
        }
        if (event.actionMasked == MotionEvent.ACTION_POINTER_UP) lifted = true
        val consumed = claimed
        if (event.actionMasked == MotionEvent.ACTION_UP) {
            if (valid && peakContacts == 2) {
                val x = starts.values.sumOf { it.first.toDouble() }.toFloat() / peakContacts
                val y = starts.values.sumOf { it.second.toDouble() }.toFloat() / peakContacts
                val dx = x - firstCenterX
                val dy = y - firstCenterY
                if (firstUpTime != null && firstContacts == peakContacts && dx * dx + dy * dy <= doubleTapSlopSquared) {
                    // Anchor proximity to the first chord; time rolls from the previous one.
                    firstUpTime = if (onUndo()) event.eventTime else null
                } else {
                    firstContacts = peakContacts
                    firstUpTime = event.eventTime
                    firstCenterX = x
                    firstCenterY = y
                }
            } else firstUpTime = null
            valid = false
            claimed = false
            starts.clear()
        }
        return consumed
    }
}
