package com.andyvale.notetaking.engine.ink

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import kotlin.math.hypot

/** Preview-only rectangle capture; a canceled gesture never publishes geometry. */
internal class TextRectangleGesture(context:Context,
    private val allowed:(Float,Float)->Boolean,
    private val began:()->Unit,
    private val rectangle:(RectF)->Unit,
    private val tapped:(Float,Float)->Unit,
) : View(context) {
    private val slop=ViewConfiguration.get(context).scaledTouchSlop
    private val paint=Paint(Paint.ANTI_ALIAS_FLAG).apply { color=0xff245fbd.toInt();style=Paint.Style.STROKE;strokeWidth=2*resources.displayMetrics.density }
    private var pointer=-1;private var device=-1;private var pen=false;private var moved=false
    private var canCreate=false
    private var x=0f;private var y=0f;private var endX=0f;private var endY=0f
    val active get()=pointer>=0
    val isActive get()=active
    init { importantForAccessibility=IMPORTANT_FOR_ACCESSIBILITY_NO;isAutoHandwritingEnabled=false }
    fun cancel() { pointer=-1;moved=false;invalidate() }
    fun handle(event:MotionEvent) {
        if(event.actionMasked==MotionEvent.ACTION_CANCEL || event.pointerCount>1) { cancel();return }
        if(event.actionMasked==MotionEvent.ACTION_DOWN) {
            canCreate=allowed(event.x,event.y)
            pointer=event.getPointerId(0);device=event.deviceId;pen=event.getToolType(0)==MotionEvent.TOOL_TYPE_STYLUS
            x=event.x;y=event.y;endX=x;endY=y;moved=false
        }
        val i=event.findPointerIndex(pointer)
        if(i<0 || event.deviceId!=device)return
        endX=event.getX(i);endY=event.getY(i)
        if(!moved && hypot(endX-x,endY-y)>slop) { moved=true;if(pen && canCreate)began() }
        invalidate()
        if(event.actionMasked==MotionEvent.ACTION_UP) {
            if(event.flags and MotionEvent.FLAG_CANCELED==0) {
                if(pen && canCreate && moved && kotlin.math.abs(endX-x)>slop && kotlin.math.abs(endY-y)>slop)
                    rectangle(RectF(minOf(x,endX),minOf(y,endY),maxOf(x,endX),maxOf(y,endY)))
                else if(!moved)tapped(endX,endY)
            }
            cancel()
        }
    }
    override fun onDraw(canvas:Canvas) { if(active && pen && canCreate && moved)canvas.drawRect(minOf(x,endX),minOf(y,endY),maxOf(x,endX),maxOf(y,endY),paint) }
}
