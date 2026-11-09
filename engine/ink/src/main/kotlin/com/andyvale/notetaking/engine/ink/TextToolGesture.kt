package com.andyvale.notetaking.engine.ink

import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import kotlin.math.hypot

/** Derived-text targets are independent of the PDF provider that supplies their glyphs. */
internal interface DerivedTextTargets {
    fun wordAt(x:Float,y:Float):Int?
    fun ownsControls(x:Float,y:Float):Boolean
}

/** Holds arbitrate with rectangle capture/navigation; no source text leaves this input path. */
internal class TextToolGesture(
    private val host:View,
    private val targets:DerivedTextTargets,
    private val begin:(MotionEvent,Int)->Unit,
    private val selectionEvent:(MotionEvent,Boolean)->Boolean,
    private val beforeSelection:((()->Unit)->Unit),
    private val claimed:()->Unit,
    private val blankHold:(Float,Float)->Unit,
) {
    private var down:MotionEvent?=null
    private var latest:MotionEvent?=null
    private var pen=false
    private var active=false
    private var pending=false
    private var released=false
    private var generation=0L
    private val slop=ViewConfiguration.get(host.context).scaledTouchSlop
    val penActive get()=pen && down!=null && !released
    private val hold=Runnable {
        val source=down ?: return@Runnable
        active=true;claimed()
        val word=targets.wordAt(source.x,source.y)
        if(word==null)blankHold(source.x,source.y) else {
            pending=true
            val token=generation
            beforeSelection {
                if(token==generation && down!=null) {
                    pending=false;begin(requireNotNull(down),word)
                    latest?.let { selectionEvent(it,pen) }
                    if(latest?.actionMasked==MotionEvent.ACTION_UP)release()
                }
            }
        }
    }
    private fun release() {
        host.removeCallbacks(hold);down?.recycle();latest?.recycle();down=null;latest=null;active=false;pending=false
    }
    fun cancel(onlyFinger:Boolean=false) {
        if(onlyFinger && pen)return
        generation++;release()
    }
    fun handle(event:MotionEvent,isPen:Boolean,allowHold:Boolean=true):Boolean {
        if(event.actionMasked==MotionEvent.ACTION_DOWN) {
            cancel();pen=isPen;released=false
            if(!allowHold)return false
            down=MotionEvent.obtain(event)
            if(targets.ownsControls(event.x,event.y)) { active=true;return selectionEvent(event,isPen) }
            host.postDelayed(hold,ViewConfiguration.getLongPressTimeout().toLong())
        }
        val source=down ?: return false
        if(event.deviceId!=source.deviceId)return false
        if(event.pointerCount>1 || event.actionMasked==MotionEvent.ACTION_CANCEL || event.flags and MotionEvent.FLAG_CANCELED!=0) {
            val consumed=active
            if(active && !pending)selectionEvent(event,isPen)
            cancel();return consumed
        }
        if(!active && (hypot(event.x-source.x,event.y-source.y)>slop ||
            (0 until event.historySize).any { hypot(event.getHistoricalX(it)-source.x,event.getHistoricalY(it)-source.y)>slop })) {
            cancel();return false
        }
        if(event.actionMasked==MotionEvent.ACTION_UP)released=true
        val consumed=active
        if(active) {
            if(pending) { latest?.recycle();latest=MotionEvent.obtain(event) }
            else selectionEvent(event,isPen)
        }
        if(event.actionMasked==MotionEvent.ACTION_UP && !pending)release()
        return consumed
    }
}
