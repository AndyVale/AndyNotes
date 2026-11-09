package com.andyvale.notetaking.feature.editor

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.andyvale.notetaking.core.document.PenMode

@Composable
internal fun PenModeSelector(selected:PenMode,enabled:Boolean,onSelect:(PenMode)->Unit) {
    Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
        PenMode.entries.forEach { mode ->
            FilterChip(selected==mode,{ onSelect(mode) },enabled=enabled,
                label={ Text(stringResource(if(mode==PenMode.REGULAR)R.string.editor_pen_regular else R.string.editor_pen_magic)) },
                modifier=Modifier.weight(1f).heightIn(min=48.dp).testTag("pen_mode_${mode.name.lowercase()}"))
        }
    }
}
