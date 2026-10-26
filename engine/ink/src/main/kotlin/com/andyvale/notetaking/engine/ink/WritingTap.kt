package com.andyvale.notetaking.engine.ink

import android.view.MotionEvent
import android.view.ViewConfiguration
import kotlin.math.hypot

/** A creation gesture is a short released contact, not a DOWN or a resting palm. */
internal class WritingTap(private val configuration:ViewConfiguration,private val pen:Boolean,
    private val tapped:(Float,Float)->Unit) {
    private var pointer=-1
    private var device=-1
    private var x=0f;private var y=0f;private var at=0L
    val isActive:Boolean get()=pointer>=0
    fun cancel() { pointer=-1 }
    fun handle(event:MotionEvent) {
        val action=event.actionMasked
        if(action==MotionEvent.ACTION_CANCEL || (!pen && event.pointerCount>1)) { cancel();return }
        val i=event.actionIndex
        val stylus=event.getToolType(i)==MotionEvent.TOOL_TYPE_STYLUS
        if((action==MotionEvent.ACTION_DOWN || action==MotionEvent.ACTION_POINTER_DOWN) && (stylus==pen)) {
            if(pointer>=0)return
            pointer=event.getPointerId(i);device=event.deviceId;x=event.getX(i);y=event.getY(i);at=event.eventTime
        }
        val index=event.findPointerIndex(pointer)
        if(index<0 || event.deviceId!=device)return
        if(hypot(event.getX(index)-x,event.getY(index)-y)>configuration.scaledTouchSlop ||
            (0 until event.historySize).any { hypot(event.getHistoricalX(index,it)-x,event.getHistoricalY(index,it)-y)>configuration.scaledTouchSlop }) { cancel();return }
        if((action==MotionEvent.ACTION_UP || action==MotionEvent.ACTION_POINTER_UP) && event.getPointerId(i)==pointer) {
            cancel()
            if(event.flags and MotionEvent.FLAG_CANCELED==0 && event.eventTime-at<=ViewConfiguration.getLongPressTimeout())tapped(event.getX(index),event.getY(index))
        }
    }
}
