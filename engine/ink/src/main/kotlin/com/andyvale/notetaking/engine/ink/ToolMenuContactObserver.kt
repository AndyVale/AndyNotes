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
    private val taps = SingleFingerTapDetector(ViewConfiguration.get(context), onTap = { _, _ -> onDismiss() })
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

/** First movement outside tap slop, including samples batched before a hold or lift. */
internal fun MotionEvent.crossedSlop(
    index:Int, startX:Float, startY:Float, slop:Float, before:Long=Long.MAX_VALUE,
):Boolean {
    fun moved(x:Float,y:Float):Boolean {
        val dx=x-startX
        val dy=y-startY
        return dx*dx+dy*dy>slop*slop
    }
    for(h in 0 until historySize) {
        if(getHistoricalEventTime(h)>=before)return false
        if(moved(getHistoricalX(index,h),getHistoricalY(index,h)))return true
    }
    return eventTime<before && moved(getX(index),getY(index))
}

/** Common tap limits for deselection and menus. Check batched motion as well as lift. */
internal class TapRegion(configuration:ViewConfiguration) {
    private val slopSquared=configuration.scaledTouchSlop.toFloat().let { it*it }
    private var x=0f
    private var y=0f
    private var downTime=0L

    fun start(event:MotionEvent,index:Int) {
        x=event.getX(index)
        y=event.getY(index)
        downTime=event.eventTime
    }

    fun contains(event:MotionEvent,index:Int,inBounds:(Float,Float)->Boolean):Boolean {
        if(index<0 || event.eventTime-downTime !in 0L until ViewConfiguration.getLongPressTimeout().toLong())return false
        fun inside(px:Float,py:Float):Boolean {
            val dx=px-x
            val dy=py-y
            return dx*dx+dy*dy<=slopSquared && inBounds(px,py)
        }
        if(!inside(event.getX(index),event.getY(index)))return false
        for(h in 0 until event.historySize) {
            if(!inside(event.getHistoricalX(index,h),event.getHistoricalY(index,h)))return false
        }
        return true
    }
}

/** Recognizes a single eligible finger tap, waiting for UP so late palm rejection can win. */
internal class SingleFingerTapDetector(
    configuration: ViewConfiguration,
    private val isInBounds: (Float, Float) -> Boolean = { _, _ -> true },
    private val onTap: (Float, Float) -> Unit,
) {
    private val region = TapRegion(configuration)
    private var pointerId = MotionEvent.INVALID_POINTER_ID

    fun reset() { pointerId = MotionEvent.INVALID_POINTER_ID }

    fun onTouchEvent(event: MotionEvent) {
        if (event.actionMasked == MotionEvent.ACTION_CANCEL || event.flags and MotionEvent.FLAG_CANCELED != 0) {
            reset()
            return
        }
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            pointerId = event.getPointerId(0)
            region.start(event, 0)
        }
        if (pointerId == MotionEvent.INVALID_POINTER_ID) return
        if (event.pointerCount != 1 || event.getPointerId(0) != pointerId ||
            event.getToolType(0) != MotionEvent.TOOL_TYPE_FINGER || !region.contains(event, 0, isInBounds)) {
            reset()
            return
        }
        if (event.actionMasked == MotionEvent.ACTION_UP) {
            reset()
            onTap(event.x, event.y)
        }
    }
}
