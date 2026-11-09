package com.andyvale.notetaking.feature.editor

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.andyvale.notetaking.core.document.LineStyle

@Composable
internal fun PenLineStyleSelector(
    selected: LineStyle,
    enabled: Boolean,
    onSelect: (LineStyle) -> Unit,
) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        LineStyle.entries.forEach { style ->
            val icon = when (style) {
                LineStyle.CONTINUOUS -> R.drawable.ic_line_continuous
                LineStyle.DASHED -> R.drawable.ic_line_dashed
                LineStyle.DOTTED -> R.drawable.ic_line_dotted
            }
            val label = when (style) {
                LineStyle.CONTINUOUS -> R.string.editor_line_continuous
                LineStyle.DASHED -> R.string.editor_line_dashed
                LineStyle.DOTTED -> R.string.editor_line_dotted
            }
            FilterChip(
                selected = selected == style,
                onClick = { onSelect(style) },
                enabled = enabled,
                modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                label = {
                    Icon(painterResource(icon), stringResource(label), Modifier.size(32.dp))
                },
            )
        }
    }
}
