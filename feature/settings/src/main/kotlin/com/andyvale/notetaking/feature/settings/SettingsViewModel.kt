package com.andyvale.notetaking.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.andyvale.notetaking.core.contracts.*
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.*

data class PenIdentification(val descriptor:String,val name:String,val lower:String?=null,val upper:String?=null,
    val candidate:String?=null,val complete:Boolean=false,val wrongDevice:Boolean=false)

@HiltViewModel
class SettingsViewModel @Inject constructor(private val preferences:PenShortcutPreferencesRepository,
    private val catalog:PenDeviceCatalog,
    private val visualization:PageVisualizationPreferences?=null):ViewModel() {
    val visualizationState=visualization?.state ?: MutableStateFlow(PageVisualizationState())
    fun selectVisualization(mode:PageVisualizationMode) { visualization?.select(mode) }
    fun retryVisualization() { visualization?.retrySave() }
    val preferencesState=preferences.state
    val devices=catalog.devices
    private val mutableIdentification=MutableStateFlow<PenIdentification?>(null)
    val identification=mutableIdentification.asStateFlow()
    init { catalog.start() }
    override fun onCleared() { catalog.stop() }
    fun identify(descriptor:String,name:String) { mutableIdentification.value=PenIdentification(descriptor,name) }
    fun cancelIdentification() { mutableIdentification.value=null }
    fun observe(report:PenButtonReport) {
        catalog.observe(report)
        val current=mutableIdentification.value ?: return
        if(current.descriptor!=report.descriptor) {
            mutableIdentification.value=current.copy(wrongDevice=true);return
        }
        if(report.canceled) { mutableIdentification.value=current.copy(candidate=null);return }
        if(current.complete)return
        // Prefer explicit button bits to a simultaneous eraser-tool alias.
        val candidates=report.held.filter { it!="tool:eraser" }.ifEmpty { report.held.toList() }
        if(candidates.size==1 && current.candidate==null) {
            val signal=candidates.single()
            if(signal!=current.lower)mutableIdentification.value=current.copy(candidate=signal,wrongDevice=false)
        } else if(current.candidate!=null && report.held.isEmpty()) {
            mutableIdentification.value=if(current.lower==null)current.copy(lower=current.candidate,candidate=null)
                else current.copy(upper=current.candidate,candidate=null,complete=true)
        }
    }
    fun oneButtonOnly() { mutableIdentification.value=mutableIdentification.value?.takeIf { it.lower!=null && it.candidate==null }?.copy(complete=true) }
    fun saveIdentification() {
        val identified=mutableIdentification.value?.takeIf { it.complete } ?: return
        val existing=preferences.state.value.profiles.firstOrNull { it.descriptor==identified.descriptor }
        val buttons=existing?.buttons.orEmpty().filterNot { it.signal==identified.lower || it.signal==identified.upper }
            .map { if(it.label in setOf("lower","upper"))it.copy(label="button") else it }.toMutableList()
        fun add(signal:String?,label:String,action:PenButtonAction) { if(signal!=null)buttons+=existing?.buttons?.firstOrNull { it.signal==signal }?.copy(label=label) ?: PenButtonBinding(signal,label,action) }
        add(identified.lower,"lower",PenButtonAction.CURRENT_ERASER)
        add(identified.upper,"upper",PenButtonAction.LASSO)
        preferences.save(PenDeviceProfile(identified.descriptor,identified.name,buttons))
        mutableIdentification.value=null
    }
    fun update(profile:PenDeviceProfile,binding:PenButtonBinding) {
        preferences.save(profile.copy(buttons=if(profile.buttons.any { it.signal==binding.signal }) profile.buttons.map { if(it.signal==binding.signal)binding else it } else profile.buttons+binding))
    }
    fun retrySave()=preferences.retrySave()
}
