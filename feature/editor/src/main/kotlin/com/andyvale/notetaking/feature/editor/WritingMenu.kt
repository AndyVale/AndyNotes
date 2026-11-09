package com.andyvale.notetaking.feature.editor

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.andyvale.notetaking.core.document.*
import com.andyvale.notetaking.core.document.TextFont
import com.andyvale.notetaking.core.document.TextStyle
import com.andyvale.notetaking.core.document.stepFont

/** Settings change source metadata; rendering remains outside Compose. */
@Composable
internal fun WritingMenu(style:TextStyle,onStyle:(TextStyle)->Unit,
    type:TextContentType=TextContentType.PLAIN,onType:(TextContentType)->Unit={},
    preferences:com.andyvale.notetaking.core.contracts.TextPreferencesState=com.andyvale.notetaking.core.contracts.TextPreferencesState(),
    onRetry:()->Unit={},onSize:(Float?,Boolean)->Unit={ value,increase -> onStyle(if(value!=null)style.copy(sizePoints=value) else style.stepFont(false,increase)) },displaySize:Float=style.sizePoints) {
    var size by rememberSaveable { mutableStateOf(displaySize.toString()) }
    var editingSize by remember { mutableStateOf(false) }
    SideEffect { if(!editingSize && size.toFloatOrNull()!=displaySize)size=displaySize.toString() }
    Text(stringResource(R.string.editor_writing_tool),style=MaterialTheme.typography.labelLarge)
    Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
        TextContentType.entries.forEach { kind -> FilterChip(type==kind,{onType(kind)},enabled=!preferences.loading,
            label={Text(stringResource(if(kind==TextContentType.PLAIN)R.string.editor_text_plain else R.string.editor_text_markdown))},
            modifier=Modifier.testTag("writing_type_${kind.name.lowercase()}")) }
    }
    if(preferences.saveFailed)TextButton(onClick=onRetry) { Text(stringResource(R.string.editor_text_preferences_retry)) }
    FlowRow(horizontalArrangement=Arrangement.spacedBy(6.dp)) {
        TextFont.entries.forEach { font -> FilterChip(style.font==font,{onStyle(style.copy(font=font))},
            label={Text(stringResource(when(font) {TextFont.SANS->R.string.editor_font_sans;TextFont.SERIF->R.string.editor_font_serif;TextFont.MONO->R.string.editor_font_mono}))},
            modifier=Modifier.testTag("writing_font_${font.name.lowercase()}")) }
    }
    Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
        FilterChip(style.bold,{onStyle(style.copy(bold=!style.bold))},label={Text(stringResource(R.string.editor_text_bold))},modifier=Modifier.testTag("writing_bold"))
        FilterChip(style.italic,{onStyle(style.copy(italic=!style.italic))},label={Text(stringResource(R.string.editor_text_italic))},modifier=Modifier.testTag("writing_italic"))
    }
    val decrease=stringResource(R.string.editor_text_size_decrease)
    val increase=stringResource(R.string.editor_text_size_increase)
    Row(verticalAlignment=androidx.compose.ui.Alignment.CenterVertically) {
        TextButton(onClick={val next=style.copy(sizePoints=displaySize).stepFont(false,false);size=next.sizePoints.toString();onSize(null,false)},modifier=Modifier.semantics { contentDescription=decrease }.testTag("writing_size_minus")) { Text("−") }
        OutlinedTextField(size,{ value ->
            size=value
            value.toFloatOrNull()?.takeIf { it.isFinite() && it in 1f..512f }?.let { onSize(it,true) }
        },label={Text(stringResource(R.string.editor_text_size))},singleLine=true,isError=size.toFloatOrNull()?.let { it.isFinite() && it in 1f..512f }!=true,
            keyboardOptions=androidx.compose.foundation.text.KeyboardOptions(keyboardType=androidx.compose.ui.text.input.KeyboardType.Decimal),
            modifier=Modifier.weight(1f).onFocusChanged { editingSize=it.isFocused }.testTag("writing_size_input"))
        TextButton(onClick={val next=style.copy(sizePoints=displaySize).stepFont(false,true);size=next.sizePoints.toString();onSize(null,true)},modifier=Modifier.semantics { contentDescription=increase }.testTag("writing_size_plus")) { Text("+") }
    }

}

@Composable
internal fun textDraftStatus(state:EditorUiState):String = stringResource(when {
    state.draftWrite.failed->R.string.editor_text_draft_failed
    state.draftWrite.pending->R.string.editor_text_draft_saving
    else->R.string.editor_text_draft_status
})
