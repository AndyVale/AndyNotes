package com.andyvale.notetaking.feature.editor

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.andyvale.notetaking.core.document.TextFont
import com.andyvale.notetaking.core.document.TextStyle

/** Formula mode is added only in its approved later milestone; no inactive placeholder. */
@Composable
internal fun WritingMenu(style:TextStyle,favorites:List<Int>,onStyle:(TextStyle)->Unit) {
    var custom by rememberSaveable { mutableStateOf(false) }
    var size by rememberSaveable(style.sizePoints) { mutableStateOf(style.sizePoints.toString()) }
    var editingSize by rememberSaveable { mutableStateOf(false) }
    Text(stringResource(R.string.editor_writing_tool),style=MaterialTheme.typography.labelLarge)
    Row(horizontalArrangement=Arrangement.spacedBy(6.dp)) {
        TextFont.entries.forEach { font -> FilterChip(style.font==font,{onStyle(style.copy(font=font))},
            label={Text(stringResource(when(font) {TextFont.SANS->R.string.editor_font_sans;TextFont.SERIF->R.string.editor_font_serif;TextFont.MONO->R.string.editor_font_mono}))},
            modifier=Modifier.testTag("writing_font_${font.name.lowercase()}")) }
    }
    Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
        FilterChip(style.bold,{onStyle(style.copy(bold=!style.bold))},label={Text(stringResource(R.string.editor_text_bold))},modifier=Modifier.testTag("writing_bold"))
        FilterChip(style.italic,{onStyle(style.copy(italic=!style.italic))},label={Text(stringResource(R.string.editor_text_italic))},modifier=Modifier.testTag("writing_italic"))
    }
    OutlinedButton(onClick={editingSize=true},modifier=Modifier.fillMaxWidth().testTag("writing_size")) {
        Text(stringResource(R.string.editor_text_size)+": "+style.sizePoints.toString())
    }
    if(editingSize)AlertDialog(onDismissRequest={editingSize=false},
        title={Text(stringResource(R.string.editor_text_size))},
        text={OutlinedTextField(size,{size=it},singleLine=true,
            keyboardOptions=androidx.compose.foundation.text.KeyboardOptions(keyboardType=androidx.compose.ui.text.input.KeyboardType.Decimal),
            modifier=Modifier.testTag("writing_size_input"))},
        confirmButton={
        val value=size.toFloatOrNull()?.takeIf { it.isFinite() && it in 1f..512f }
        TextButton(onClick={value?.let { onStyle(style.copy(sizePoints=it));editingSize=false }},enabled=value!=null,
            modifier=Modifier.testTag("writing_size_apply")) { Text(stringResource(R.string.editor_apply_text)) }
        },dismissButton={TextButton(onClick={editingSize=false}) { Text(stringResource(R.string.editor_cancel_action)) }})
    FlowRow(horizontalArrangement=Arrangement.spacedBy(4.dp)) {
        (favorites+listOf(0xff000000.toInt(),0xff2563eb.toInt(),0xffdc2626.toInt(),0xff16a34a.toInt())).distinct().forEach { color ->
            PenColorSwatch(color,style.colorArgb.toInt(),true,{onStyle(style.copy(colorArgb=it.toLong() and 0xffffffffL))},"writing_color_${hexColor(color)}")
        }
    }
    TextButton(onClick={custom=true}) { Text(stringResource(R.string.editor_custom_color)) }
    if(custom)CustomPenColorDialog(style.colorArgb.toInt(),{custom=false},{onStyle(style.copy(colorArgb=it.toLong() and 0xffffffffL));custom=false})
}

@Composable
internal fun TextDraftBar(state:EditorUiState,onDone:()->Unit,onCancel:()->Unit,onRetry:()->Unit,
    compact:Boolean=false,settingsOpen:Boolean=false,onOpenTool:(String?)->Unit={},onStyle:(TextStyle)->Unit={},onBack:()->Unit={}) {
    Row(Modifier.fillMaxWidth().testTag("text_draft_bar").padding(horizontal=12.dp),
        verticalAlignment=androidx.compose.ui.Alignment.CenterVertically) {
        TextButton(onClick=onBack) { Text(stringResource(R.string.editor_back_action)) }
        if(compact)ToolMenuButton("writing_tool",stringResource(R.string.editor_writing_tool),R.drawable.ic_writing,true,settingsOpen,
            {onOpenTool(null)},{onOpenTool("writing")}) {
            WritingMenu(state.textDraft?.style ?: state.writingStyle,state.penColors.colors.favorites,onStyle)
        }
        Column(Modifier.weight(1f)) {
            Text(state.document?.title.orEmpty(),maxLines=1,overflow=androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                style=MaterialTheme.typography.labelSmall)
            Text(stringResource(when { state.draftWrite.failed->R.string.editor_text_draft_failed;state.draftWrite.pending->R.string.editor_text_draft_saving;else->R.string.editor_text_draft_status }),
                maxLines=1,overflow=androidx.compose.ui.text.style.TextOverflow.Ellipsis,style=MaterialTheme.typography.labelSmall)
        }
        TextButton(onClick=onDone,enabled=!state.textCommitting && state.textDraft?.text?.isNotBlank()==true,modifier=Modifier.testTag("text_done")) { Text(stringResource(R.string.editor_text_done)) }
        TextButton(onClick=onCancel,enabled=!state.textCommitting,modifier=Modifier.testTag("text_cancel")) { Text(stringResource(R.string.editor_cancel_action)) }
        if(state.draftWrite.failed)TextButton(onClick=onRetry) { Text(stringResource(R.string.editor_retry_save_action)) }
    }
}
