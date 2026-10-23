package com.andyvale.notetaking.feature.editor

import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

/** Top placement is independent of the IME's changing height; one inset owner avoids recentering. */
@Composable
internal fun RenameNoteDialog(initialName: String,onDismiss: () -> Unit,onConfirm: (String) -> Unit) {
    var name by rememberSaveable(stateSaver=TextFieldValue.Saver) { mutableStateOf(TextFieldValue(initialName)) }
    Dialog(onDismissRequest=onDismiss,
        properties=DialogProperties(usePlatformDefaultWidth=false,decorFitsSystemWindows=false)) {
        Box(Modifier.fillMaxSize()) {
            Box(Modifier.matchParentSize().testTag("rename_note_backdrop").pointerInput(onDismiss) {
                detectTapGestures(onTap={ onDismiss() })
            })
            Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).padding(16.dp),
                contentAlignment=Alignment.TopCenter) {
                Surface(shape=MaterialTheme.shapes.extraLarge,
                    modifier=Modifier.widthIn(max=560.dp).fillMaxWidth().testTag("rename_note_dialog")
                        .pointerInput(Unit) { detectTapGestures(onTap={}) }) {
                    Column(Modifier.verticalScroll(rememberScrollState()).padding(20.dp),
                        verticalArrangement=Arrangement.spacedBy(12.dp)) {
                        Text(stringResource(R.string.editor_rename_title),style=MaterialTheme.typography.titleLarge)
                        OutlinedTextField(value=name,onValueChange={ if(it.text.length<=200) name=it },
                            singleLine=true,label={ Text(stringResource(R.string.editor_name_label)) },
                            modifier=Modifier.fillMaxWidth().heightIn(min=64.dp).testTag("rename_note_field"))
                        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.End) {
                            TextButton(onDismiss) { Text(stringResource(R.string.editor_cancel_action)) }
                            TextButton(onClick={ onConfirm(name.text) },enabled=name.text.trim().isNotEmpty(),
                                modifier=Modifier.testTag("confirm_rename_note")) {
                                Text(stringResource(R.string.editor_rename_action))
                            }
                        }
                    }
                }
            }
        }
    }
}
