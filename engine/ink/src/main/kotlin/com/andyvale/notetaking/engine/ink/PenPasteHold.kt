package com.andyvale.notetaking.engine.ink

import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import kotlin.math.hypot

/** Pen-only hold arbitration. Suppressed contacts never finish provisional ink or document Undo. */
internal class PenPasteHold(
    private val view:View,
    private val canStart:(Float,Float)->Boolean,
    private val activated:(Float,Float)->Unit,
    private val canceled:()->Unit,
) {
    private val slop=ViewConfiguration.get(view.context).scaledTouchSlop.toFloat()
    private var pointer=MotionEvent.INVALID_POINTER_ID
    private var device:Int?=null
    private var x=0f
    private var y=0f
    private var candidate=false
    var isActive=false;private set
    private val hold=Runnable {
        if(candidate) { candidate=false;isActive=true;activated(x,y) }
    }
    fun cancel() {
        view.removeCallbacks(hold)
        pointer=MotionEvent.INVALID_POINTER_ID;device=null;candidate=false
        if(isActive) canceled()
        isActive=false
    }
    /** True consumes the remainder of a hold that has already become Paste. */
    fun onEvent(event:MotionEvent,enabled:Boolean):Boolean {
        if(event.deviceId==device && pointer!=MotionEvent.INVALID_POINTER_ID) {
            val i=event.findPointerIndex(pointer)
            if(event.actionMasked==MotionEvent.ACTION_CANCEL ||
                ((event.actionMasked==MotionEvent.ACTION_UP || event.actionMasked==MotionEvent.ACTION_POINTER_UP) &&
                    event.getPointerId(event.actionIndex)==pointer && event.flags and MotionEvent.FLAG_CANCELED!=0)) {
                val consumed=isActive;cancel();return consumed
            }
            if(i>=0 && (event.actionMasked==MotionEvent.ACTION_MOVE || event.actionMasked==MotionEvent.ACTION_UP || event.actionMasked==MotionEvent.ACTION_POINTER_UP)) {
                val moved=hypot(event.getX(i)-x,event.getY(i)-y)>slop || (0 until event.historySize).any { h ->
                    hypot(event.getHistoricalX(i,h)-x,event.getHistoricalY(i,h)-y)>slop
                }
                if(candidate && moved) { view.removeCallbacks(hold);candidate=false }
            }
            if((event.actionMasked==MotionEvent.ACTION_UP || event.actionMasked==MotionEvent.ACTION_POINTER_UP) &&
                event.getPointerId(event.actionIndex)==pointer) {
                val consumed=isActive
                view.removeCallbacks(hold);pointer=MotionEvent.INVALID_POINTER_ID;device=null;candidate=false;isActive=false
                return consumed
            }
            if(isActive) return true
        }
        if(enabled && (event.actionMasked==MotionEvent.ACTION_DOWN || event.actionMasked==MotionEvent.ACTION_POINTER_DOWN) &&
            event.getToolType(event.actionIndex)==MotionEvent.TOOL_TYPE_STYLUS && !isActive &&
            canStart(event.getX(event.actionIndex),event.getY(event.actionIndex))) {
            cancel()
            pointer=event.getPointerId(event.actionIndex);device=event.deviceId
            x=event.getX(event.actionIndex);y=event.getY(event.actionIndex);candidate=true
            view.postDelayed(hold,ViewConfiguration.getLongPressTimeout().toLong())
        }
        return false
    }
}
