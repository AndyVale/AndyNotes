package com.andyvale.notetaking.engine.ink

import android.content.Context
import android.hardware.input.InputManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import com.andyvale.notetaking.core.contracts.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Common channel identities deduplicate API 34 key reports and MotionEvent barrel buttons. */
internal fun penKeySignal(code:Int):String? = when(code) {
    308 -> "button:32"
    309 -> "button:64"
    310,311 -> "key:$code"
    else -> null
}

internal data class PenDeviceIdentity(val descriptor:String,val name:String)
internal class PenButtonInput(private val device:(Int)->PenDeviceIdentity? = { id -> InputDevice.getDevice(id)?.let { PenDeviceIdentity(it.descriptor,it.name) } },
    private val report:(PenButtonReport)->Unit) {
    private var runtimeDevice:Int?=null
    private var descriptor:String?=null
    private var name=""
    private var held=emptySet<String>()
    private val motionKnown=hashSetOf<String>()
    private val keyHeld=hashSetOf<String>()
    private var eraserAliased=false
    private var primaryObservedOutsideContact=false
    private fun identify(id:Int):Boolean {
        if(runtimeDevice==id && descriptor!=null)return true
        val d=device(id) ?: return false
        runtimeDevice=id
        if(d.descriptor!=descriptor) {
            descriptor?.let { report(PenButtonReport(it,name,emptySet(),canceled=true)) }
            descriptor=d.descriptor;name=d.name;held=emptySet();keyHeld.clear();motionKnown.clear();eraserAliased=false;primaryObservedOutsideContact=false
            report(PenButtonReport(d.descriptor,name,emptySet()))
        }
        return true
    }
    private fun emit(value:Set<String>) {
        if(value==held)return
        held=value
        descriptor?.let { report(PenButtonReport(it,name,value)) }
    }
    fun motion(event:MotionEvent) {
        if((0 until event.pointerCount).none { event.getToolType(it)==MotionEvent.TOOL_TYPE_STYLUS || event.getToolType(it)==MotionEvent.TOOL_TYPE_ERASER })return
        if(!identify(event.deviceId))return
        if(event.actionMasked==MotionEvent.ACTION_CANCEL || event.flags and MotionEvent.FLAG_CANCELED!=0) { reset();return }
        val eraser=(0 until event.pointerCount).any { event.getToolType(it)==MotionEvent.TOOL_TYPE_ERASER }
        if(!eraser)eraserAliased=false
        else if(event.buttonState!=0)eraserAliased=true
        if((event.actionMasked==MotionEvent.ACTION_BUTTON_PRESS || event.actionMasked==MotionEvent.ACTION_HOVER_ENTER || event.actionMasked==MotionEvent.ACTION_HOVER_MOVE) && event.buttonState and 1!=0)
            primaryObservedOutsideContact=true
        val signals=buildSet {
            var mask=event.buttonState
            while(mask!=0) { val bit=Integer.lowestOneBit(mask);if(bit!=1 || primaryObservedOutsideContact)add("button:$bit");mask=mask xor bit }
            if(eraser && !eraserAliased)add("tool:eraser")
        }
        motionKnown+=signals
        emit(signals+keyHeld.filterNot { it in motionKnown })
    }
    fun key(event:KeyEvent):Boolean {
        val signal=penKeySignal(event.keyCode) ?: return false
        if(Build.VERSION.SDK_INT<34 || !identify(event.deviceId))return false
        if(event.isCanceled) { reset();return true }
        if(event.repeatCount>0)return true
        if(event.action==KeyEvent.ACTION_DOWN) { keyHeld+=signal;emit(held+signal) }
        else if(event.action==KeyEvent.ACTION_UP) { keyHeld-=signal;emit(held-signal) }
        return true
    }
    fun reset(forgetDevice:Boolean=false) {
        if(held.isNotEmpty())descriptor?.let { report(PenButtonReport(it,name,held,canceled=true)) }
        keyHeld.clear()
        // Keep the last known mask until an actual release/zero state arrives. Clearing it
        // here would make a still-held button look like a fresh press after focus returns.
        if(forgetDevice) { held=emptySet();descriptor=null;runtimeDevice=null;motionKnown.clear() }
    }
}

/** App-scoped discovery; descriptors identify Android devices, not necessarily physical pens. */
class AndroidPenDeviceCatalog(context:Context):PenDeviceCatalog {
    private val input=context.applicationContext.getSystemService(InputManager::class.java)
    private val observed=linkedMapOf<String,DetectedPenDevice>()
    private val mutable=MutableStateFlow<List<DetectedPenDevice>>(emptyList())
    override val devices=mutable.asStateFlow()
    private var users=0
    private val listener=object:InputManager.InputDeviceListener {
        override fun onInputDeviceAdded(deviceId:Int)=refresh()
        override fun onInputDeviceChanged(deviceId:Int)=refresh()
        override fun onInputDeviceRemoved(deviceId:Int)=refresh()
    }
    override fun start() { if(users++==0)input.registerInputDeviceListener(listener,Handler(Looper.getMainLooper()));refresh() }
    override fun stop() { if(users>0 && --users==0)input.unregisterInputDeviceListener(listener) }
    private fun refresh() {
        mutable.value=input.inputDeviceIds.toList().mapNotNull { input.getInputDevice(it) }.filter { it.supportsSource(InputDevice.SOURCE_STYLUS) || it.descriptor in observed }.map { d ->
            val codes=if(Build.VERSION.SDK_INT>=34) { val supported=d.hasKeys(308,309,310,311);listOf(308,309,310,311).filterIndexed { i,_ -> supported[i] } } else emptyList()
            DetectedPenDevice(d.descriptor,d.name,codes.mapNotNull(::penKeySignal).toSet(),observed[d.descriptor]?.observedSignals.orEmpty())
        }.distinctBy { it.descriptor }
    }
    override fun observe(report:PenButtonReport) {
        val previous=observed[report.descriptor]
        val next=DetectedPenDevice(report.descriptor,report.name,observedSignals=previous?.observedSignals.orEmpty()+report.held)
        if(previous!=next) { observed[report.descriptor]=next;refresh() }
    }
}

/** No Ink surface, document, coordinates or samples are saved by this identification pad. */
class PenButtonProbeView(context:Context):View(context) {
    var onReport:(PenButtonReport)->Unit={}
    private val buttons=PenButtonInput { onReport(it) }
    private var touching=false
    init { isFocusableInTouchMode=true;setBackgroundColor(0xfffafafa.toInt());minimumHeight=(160*resources.displayMetrics.density).toInt() }
    override fun onTouchEvent(event:MotionEvent):Boolean {
        requestFocus();touching=event.actionMasked!=MotionEvent.ACTION_UP && event.actionMasked!=MotionEvent.ACTION_CANCEL
        buttons.motion(event);return true
    }
    override fun onHoverEvent(event:MotionEvent):Boolean { requestFocus();buttons.motion(event);if(event.actionMasked==MotionEvent.ACTION_HOVER_EXIT && !touching)buttons.reset();return true }
    override fun onGenericMotionEvent(event:MotionEvent):Boolean { buttons.motion(event);return true }
    override fun dispatchKeyEvent(event:KeyEvent):Boolean=buttons.key(event) || super.dispatchKeyEvent(event)
    override fun onWindowFocusChanged(hasWindowFocus:Boolean) { super.onWindowFocusChanged(hasWindowFocus);if(!hasWindowFocus)buttons.reset() }
    override fun onDetachedFromWindow() { buttons.reset();super.onDetachedFromWindow() }
}
