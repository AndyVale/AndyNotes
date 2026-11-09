package com.andyvale.notetaking.feature.settings

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.andyvale.notetaking.core.contracts.*
import com.andyvale.notetaking.core.document.*
import com.andyvale.notetaking.engine.ink.PenButtonProbeView

@Composable
fun SettingsRoute(onBack:()->Unit,viewModel:SettingsViewModel=hiltViewModel()) {
    val preferences by viewModel.preferencesState.collectAsStateWithLifecycle()
    val visualization by viewModel.visualizationState.collectAsStateWithLifecycle()
    val devices by viewModel.devices.collectAsStateWithLifecycle()
    val identification by viewModel.identification.collectAsStateWithLifecycle()
    SettingsScreen(preferences,devices,identification,onBack,viewModel::identify,viewModel::update,
        viewModel::observe,viewModel::cancelIdentification,viewModel::oneButtonOnly,viewModel::saveIdentification,viewModel::retrySave,
        visualization,viewModel::selectVisualization,viewModel::retryVisualization)
}

@Composable
internal fun SettingsScreen(preferences:PenShortcutPreferences,devices:List<DetectedPenDevice>,identification:PenIdentification?,
    onBack:()->Unit,onIdentify:(String,String)->Unit,onUpdate:(PenDeviceProfile,PenButtonBinding)->Unit,
    onObserve:(PenButtonReport)->Unit,onCancel:()->Unit,onOneButton:()->Unit,onSave:()->Unit,onRetry:()->Unit,
    visualization:PageVisualizationState=PageVisualizationState(),
    onVisualization:(PageVisualizationMode)->Unit={},onRetryVisualization:()->Unit={}) {
    Scaffold { padding ->
        Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(20.dp)) {
            Row { TextButton(onBack) { Text(stringResource(R.string.settings_back)) };Text(stringResource(R.string.settings_title),style=MaterialTheme.typography.headlineMedium) }
            Text(stringResource(R.string.settings_page_visualization),style=MaterialTheme.typography.titleLarge)
            PageVisualizationMode.entries.forEach { mode ->
                Row(verticalAlignment=androidx.compose.ui.Alignment.CenterVertically,
                    modifier=Modifier.fillMaxWidth().testTag("visualization_${mode.name}")
                        .selectable(selected=mode==visualization.mode,enabled=!visualization.isLoading,role=androidx.compose.ui.semantics.Role.RadioButton) { onVisualization(mode) }) {
                    RadioButton(selected=mode==visualization.mode,onClick=null,enabled=!visualization.isLoading)
                    Text(stringResource(if(mode==PageVisualizationMode.SINGLE_PAGE)R.string.settings_single_page else R.string.settings_scroll_pages))
                }
            }
            if(visualization.isLoading)CircularProgressIndicator()
            if(visualization.saveFailed) {
                Text(stringResource(R.string.settings_visualization_save_failed),color=MaterialTheme.colorScheme.error)
                TextButton(onRetryVisualization) { Text(stringResource(R.string.settings_retry)) }
            }
            HorizontalDivider(Modifier.padding(vertical=12.dp))
            Text(stringResource(R.string.settings_pen_buttons),style=MaterialTheme.typography.titleLarge)
            Text(stringResource(R.string.settings_device_limit))
            if(preferences.isLoading)CircularProgressIndicator()
            if(preferences.saveFailed) { Text(stringResource(R.string.settings_save_failed),color=MaterialTheme.colorScheme.error);TextButton(onRetry) { Text(stringResource(R.string.settings_retry)) } }
            if(devices.isEmpty())Text(stringResource(R.string.settings_no_pen))
            val all=(devices.map { it.descriptor to it.name }+preferences.profiles.map { it.descriptor to it.name }).distinctBy { it.first }
            all.forEach { (descriptor,name) ->
                val device=devices.firstOrNull { it.descriptor==descriptor }
                val profile=preferences.profiles.firstOrNull { it.descriptor==descriptor }
                Card(Modifier.fillMaxWidth().padding(vertical=8.dp)) {
                    Column(Modifier.padding(16.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                        Text(name,style=MaterialTheme.typography.titleMedium)
                        if(device==null)Text(stringResource(R.string.settings_disconnected))
                        OutlinedButton({onIdentify(descriptor,name)},enabled=device!=null && !preferences.isLoading,
                            modifier=Modifier.testTag("identify_pen")) { Text(stringResource(R.string.settings_identify)) }
                        if(profile==null)Text(stringResource(R.string.settings_identify_first))
                        else {
                            val extra=device?.observedSignals.orEmpty()-profile.buttons.map { it.signal }.toSet()
                            val buttons=profile.buttons+extra.sorted().map { PenButtonBinding(it,"button") }
                            buttons.forEachIndexed { index,b ->
                                HorizontalDivider()
                                Text(if(b.label=="lower")stringResource(R.string.settings_lower) else if(b.label=="upper")stringResource(R.string.settings_upper)
                                    else stringResource(R.string.settings_button_number,index+1),style=MaterialTheme.typography.titleSmall)
                                Choice(stringResource(R.string.settings_action),b.action,PenButtonAction.entries,{onUpdate(profile,b.copy(action=it))})
                                Choice(stringResource(R.string.settings_activation),b.mode,PenButtonMode.entries,{onUpdate(profile,b.copy(mode=it))})
                                Choice(stringResource(R.string.settings_scope),b.scope,PenButtonScope.entries,{onUpdate(profile,b.copy(scope=it))})
                                if(b.action==PenButtonAction.LASSO) {
                                    Choice(stringResource(R.string.settings_shape),b.lasso.shape,LassoShape.entries,{onUpdate(profile,b.copy(lasso=b.lasso.copy(shape=it)))})
                                    Choice(stringResource(R.string.settings_inclusion),b.lasso.inclusion,LassoInclusion.entries,{onUpdate(profile,b.copy(lasso=b.lasso.copy(inclusion=it)))})
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    if(identification!=null) {
        AlertDialog(onDismissRequest=onCancel,modifier=Modifier.testTag("identify_dialog"),
            title={Text(stringResource(R.string.settings_identify))},
            text={Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(12.dp)) {
                Text(stringResource(if(identification.complete)R.string.settings_identified else if(identification.lower==null)R.string.settings_press_lower else R.string.settings_press_upper))
                Text(stringResource(if(identification.candidate==null)R.string.settings_await_press else R.string.settings_release_button))
                if(identification.wrongDevice)Text(stringResource(R.string.settings_wrong_device),color=MaterialTheme.colorScheme.error)
                AndroidView(factory={PenButtonProbeView(it)},update={it.onReport=onObserve},modifier=Modifier.fillMaxWidth().height(160.dp).testTag("pen_test_area"))
                Text(stringResource(R.string.settings_probe_help),style=MaterialTheme.typography.bodySmall)
                if(!identification.complete && identification.lower!=null) TextButton(onOneButton,enabled=identification.candidate==null) { Text(stringResource(R.string.settings_one_button)) }
            }},
            confirmButton={TextButton(onSave,enabled=identification.complete,modifier=Modifier.testTag("save_pen_buttons")) { Text(stringResource(R.string.settings_use_buttons)) }},
            dismissButton={TextButton(onCancel) { Text(stringResource(R.string.settings_cancel)) }})
    }
}

@Composable
private fun <T:Enum<T>> Choice(label:String,value:T,options:List<T>,onChoose:(T)->Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        OutlinedButton({expanded=true},modifier=Modifier.fillMaxWidth()) { Text("$label: ${choiceName(value)} ▾") }
        DropdownMenu(expanded,{expanded=false}) { options.forEach { item ->
            DropdownMenuItem(text={Text(choiceName(item))},onClick={expanded=false;onChoose(item)})
        } }
    }
}
@Composable
private fun choiceName(value:Enum<*>):String=stringResource(when(value) {
    PenButtonAction.NONE -> R.string.settings_none
    PenButtonAction.PEN -> R.string.settings_pen
    PenButtonAction.CURRENT_ERASER -> R.string.settings_current_eraser
    PenButtonAction.STROKE_ERASER -> R.string.settings_stroke_eraser
    PenButtonAction.REGULAR_ERASER -> R.string.settings_regular_eraser
    PenButtonAction.LASSO -> R.string.settings_lasso
    PenButtonAction.TEXT -> R.string.settings_text
    PenButtonMode.HOLD -> R.string.settings_hold
    PenButtonMode.TOGGLE -> R.string.settings_toggle
    PenButtonScope.PEN_ONLY -> R.string.settings_pen_only
    PenButtonScope.ALL_TOOLS -> R.string.settings_all_tools
    LassoShape.RECTANGLE -> R.string.settings_rectangle
    LassoShape.FREEHAND -> R.string.settings_freehand
    LassoInclusion.INCLUSIVE -> R.string.settings_inclusive
    LassoInclusion.EXCLUSIVE -> R.string.settings_exclusive
    else -> error("Unknown setting")
})
