package com.andyvale.notetaking.engine.ink

import com.andyvale.notetaking.core.contracts.*
import com.andyvale.notetaking.core.document.LassoSettings

internal data class ShortcutTool(val tool:InkTool,val lasso:LassoSettings?=null)

/** Main-thread edge state. Never changes the manually selected tool or its settings. */
internal class PenShortcutRouter {
    var profiles:List<PenDeviceProfile> = emptyList()
    var baseTool=InkTool.PEN
    var currentEraser=InkTool.STROKE_ERASER
    private var descriptor:String?=null
    private var held=emptySet<String>()
    private var ignored=emptySet<String>()
    private var sequence=0L
    private val holds=linkedMapOf<String,Pair<Long,PenButtonBinding>>()
    private var toggle:Pair<Long,PenButtonBinding>?=null
    val latch:PenButtonLatch? get()=toggle?.let { entry -> descriptor?.let { PenButtonLatch(it,entry.second.signal) } }
    fun restoreLatch(value:PenButtonLatch?) {
        if(latch==value)return
        toggle=null
        if(value!=null) {
            val binding=profiles.firstOrNull { it.descriptor==value.descriptor }?.buttons?.firstOrNull { it.signal==value.signal && it.mode==PenButtonMode.TOGGLE && it.action!=PenButtonAction.NONE }
            if(binding!=null && (binding.scope==PenButtonScope.ALL_TOOLS || baseTool==InkTool.PEN)) { descriptor=value.descriptor;toggle=++sequence to binding }
        }
    }
    val effective:ShortcutTool? get() {
        val binding=(holds.values.toList()+listOfNotNull(toggle)).maxByOrNull { it.first }?.second ?: return null
        val tool=when(binding.action) {
            PenButtonAction.NONE -> return null
            PenButtonAction.PEN -> InkTool.PEN
            PenButtonAction.CURRENT_ERASER -> currentEraser
            PenButtonAction.STROKE_ERASER -> InkTool.STROKE_ERASER
            PenButtonAction.REGULAR_ERASER -> InkTool.REGULAR_ERASER
            PenButtonAction.LASSO -> InkTool.LASSO
            PenButtonAction.TEXT -> InkTool.WRITING
        }
        return ShortcutTool(tool,binding.lasso.takeIf { tool==InkTool.LASSO })
    }
    val configuredHeldSignal get()=profiles.firstOrNull { it.descriptor==descriptor }?.buttons?.any { it.signal in held }==true
    val eraserSignalConfigured get()=profiles.firstOrNull { it.descriptor==descriptor }?.buttons?.any { it.signal=="tool:eraser" }==true
    fun buttons(report:PenButtonReport) {
        if(descriptor!=report.descriptor) { reset();held=emptySet();ignored=emptySet();descriptor=report.descriptor }
        if(report.canceled) { releaseHolds();ignored=ignored+held+report.held;held=report.held;return }
        ignored=ignored.intersect(report.held)
        val released=held-report.held
        released.forEach(holds::remove)
        val profile=profiles.firstOrNull { it.descriptor==descriptor }
        (report.held-held-ignored).sorted().forEach { signal ->
            val binding=profile?.buttons?.firstOrNull { it.signal==signal } ?: return@forEach
            if(binding.action==PenButtonAction.NONE || (binding.scope==PenButtonScope.PEN_ONLY && baseTool!=InkTool.PEN))return@forEach
            if(binding.mode==PenButtonMode.HOLD)holds[signal]=++sequence to binding
            else toggle=if(toggle?.second?.signal==signal)null else ++sequence to binding
        }
        held=report.held
    }
    fun disconnected(connected:Set<String>):Boolean {
        if(descriptor==null || descriptor in connected)return false
        reset();descriptor=null;held=emptySet();ignored=emptySet();return true
    }
    fun reset() { ignored=held;holds.clear();toggle=null }
    fun releaseHolds() { ignored=held;holds.clear() }
}
