package com.andyvale.notetaking.engine.ink

import com.andyvale.notetaking.core.document.StrokeTip
import android.view.MotionEvent
import androidx.ink.brush.Brush
import com.andyvale.notetaking.core.document.LassoSettings

internal data class PenInputConfiguration(val tool:InkTool,val lasso:LassoSettings,val brush:Brush?,
    val eraserRadius:Float,val nativeEraserRadius:Float,val shortcut:Boolean,val nativeEraser:Boolean, val pattern:com.andyvale.notetaking.core.document.StrokePattern = com.andyvale.notetaking.core.document.StrokePattern(), val penMode:com.andyvale.notetaking.core.document.PenMode = com.andyvale.notetaking.core.document.PenMode.REGULAR,
    val tip: StrokeTip = StrokeTip.PRESSURE)

/** Splits physical contacts at tool edges before ordered input buffering. Owns one latest sample. */
internal class PenContactRouter(private val configuration:()->PenInputConfiguration,
    private val dispatch:(MotionEvent,PenInputConfiguration,Boolean)->Boolean) {
    private var latest:MotionEvent?=null
    private var segment:PenInputConfiguration?=null
    private var untilLift=false
    private var observing=false
    val isInContact get()=latest!=null
    fun beginObservation() { observing=true }
    fun endObservation() { observing=false }
    fun changed(time:Long) {
        if(observing || untilLift)return
        val sample=latest ?: return
        val next=configuration()
        val previous=segment ?: return
        if(sameTool(previous,next))return
        split(sample,maxOf(time,sample.eventTime),previous,next)
    }
    private fun sameTool(a:PenInputConfiguration,b:PenInputConfiguration)=a.tool==b.tool &&
        (a.tool!=InkTool.LASSO || (a.lasso==b.lasso && a.shortcut==b.shortcut)) &&
        (latest?.getToolType(0)!=MotionEvent.TOOL_TYPE_ERASER || a.nativeEraser==b.nativeEraser)
    fun touch(event:MotionEvent):Boolean {
        val i=(0 until event.pointerCount).firstOrNull { event.getToolType(it)==MotionEvent.TOOL_TYPE_STYLUS || event.getToolType(it)==MotionEvent.TOOL_TYPE_ERASER }
        val action=event.actionMasked
        val down=(action==MotionEvent.ACTION_DOWN || action==MotionEvent.ACTION_POINTER_DOWN) && i==event.actionIndex
        if(down) { reset();latest=single(event,i!!,MotionEvent.ACTION_DOWN,event.eventTime);segment=configuration() }
        val sample=latest
        val own=i!=null && sample!=null && sample.deviceId==event.deviceId && sample.getPointerId(0)==event.getPointerId(i)
        if(!own) {
            val result=dispatch(event,configuration(),false)
            if(action==MotionEvent.ACTION_CANCEL && sample?.deviceId==event.deviceId)reset()
            return result
        }
        if(untilLift) { if(action==MotionEvent.ACTION_UP || action==MotionEvent.ACTION_CANCEL || (action==MotionEvent.ACTION_POINTER_UP && event.actionIndex==i))reset();return true }
        val previous=segment ?: configuration()
        val next=configuration()
        val ending=action==MotionEvent.ACTION_CANCEL || action==MotionEvent.ACTION_UP || (action==MotionEvent.ACTION_POINTER_UP && event.actionIndex==i)
        latest?.recycle();latest=single(event,requireNotNull(i),MotionEvent.ACTION_MOVE,event.eventTime)
        if(!ending && !down && !sameTool(previous,next)) {
            // Historical samples precede observation of the edge and belong to the old tool.
            if(action==MotionEvent.ACTION_MOVE)dispatch(event,previous,false)
            split(requireNotNull(latest),event.eventTime,previous,next)
            return true
        }
        val result=dispatch(event,previous,false)
        if(ending)reset()
        return result
    }
    private fun split(sample:MotionEvent,time:Long,previous:PenInputConfiguration,next:PenInputConfiguration) {
        if(previous.tool==InkTool.WRITING) {
            val cancel=single(sample,0,MotionEvent.ACTION_CANCEL,time)
            try { dispatch(cancel,previous,false) } finally { cancel.recycle() }
            segment=next;untilLift=true;return
        }
        val end=single(sample,0,MotionEvent.ACTION_UP,time)
        try { dispatch(end,previous,false) } finally { end.recycle() }
        segment=next
        if(previous.tool==InkTool.LASSO || previous.tool==InkTool.TEXT) { untilLift=true;return }
        val start=single(sample,0,MotionEvent.ACTION_DOWN,time)
        try { dispatch(start,next,true) } finally { start.recycle() }
    }
    fun reset() { latest?.recycle();latest=null;segment=null;untilLift=false }
    private fun single(source:MotionEvent,index:Int,action:Int,time:Long):MotionEvent {
        val props=arrayOf(MotionEvent.PointerProperties().also { source.getPointerProperties(index,it) })
        val coords=arrayOf(MotionEvent.PointerCoords().also { source.getPointerCoords(index,it) })
        return MotionEvent.obtain(if(action==MotionEvent.ACTION_DOWN)time else source.downTime,time,action,1,props,coords,
            source.metaState,source.buttonState,source.xPrecision,source.yPrecision,source.deviceId,source.edgeFlags,source.source,source.flags)
    }
}
