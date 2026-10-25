package com.andyvale.notetaking.feature.editor

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.andyvale.notetaking.core.contracts.PenColorState

/** Only the swatches scroll: surrounding tool groups retain ordinary wrapping behavior. */
@Composable
internal fun PinnedColorStrip(state: PenColorState, visibleSlots: Int, selectedColor: Int?,
    selectionActive: Boolean, onSelect: (Int) -> Unit) {
    val colors = state.colors.favorites
    if (colors.isEmpty()) return
    Row(Modifier.width((minOf(colors.size, visibleSlots) * 48).dp)
        .horizontalScroll(rememberScrollState()).selectableGroup().testTag("pinned_color_strip")) {
        colors.forEach { argb ->
            PenColorSwatch(argb, selectedColor, !state.isLoading, onSelect,
                "pinned_color_${hexColor(argb)}", stringResource(
                    if (selectionActive) R.string.editor_recolor_pinned_description else R.string.editor_pinned_color_description,
                    hexColor(argb)))
        }
    }
}
