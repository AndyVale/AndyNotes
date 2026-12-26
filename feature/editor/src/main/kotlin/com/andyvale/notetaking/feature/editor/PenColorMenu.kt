package com.andyvale.notetaking.feature.editor

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.IconButton
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.andyvale.notetaking.core.contracts.PenColorState
import com.andyvale.notetaking.core.contracts.PenColorPreferences
import java.util.Locale

@Composable
internal fun PenColorMenu(state: PenColorState, onSelect: (Int) -> Unit,
    onToggleFavorite: (Int) -> Unit, onRetry: () -> Unit,
    selectionActive:Boolean=false,selectionColor:Int?=null,sizeSaveFailed:Boolean=false,
    toolColor: Int = state.colors.selectedArgb,
    title: String = stringResource(R.string.editor_pen_tool),
    preview: @Composable () -> Unit = {}) {
    var custom by rememberSaveable { mutableStateOf(false) }
    val colors = state.colors
    val activeColor=if(selectionActive) selectionColor else toolColor
    val pinned = toolColor in colors.favorites
    val full = colors.favorites.size >= PenColorPreferences.MAX_FAVORITE_COLORS
    val pinLabel = stringResource(if (pinned) R.string.editor_unpin_color else R.string.editor_pin_color)
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(title, style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
        if (activeColor != null) {
            Box(Modifier.size(20.dp).background(Color(activeColor), CircleShape).border(1.dp, MaterialTheme.colorScheme.outline, CircleShape))
            Text("#" + hexColor(activeColor), Modifier.padding(horizontal = 8.dp), style = MaterialTheme.typography.labelMedium)
        }
        if (!selectionActive) {
            IconButton(onClick = { onToggleFavorite(toolColor) },
                enabled = !state.isLoading && (pinned || !full),
                modifier = Modifier.testTag("toggle_favorite_color")) {
                Text(if (pinned) "★" else "☆", style = MaterialTheme.typography.headlineMedium,
                    modifier = Modifier.semantics { contentDescription = pinLabel })
            }
        }
    }
    preview()
    if (full && !selectionActive) Text(stringResource(R.string.editor_favorite_limit, PenColorPreferences.MAX_FAVORITE_COLORS),
        style = MaterialTheme.typography.labelSmall)
    if(selectionActive) {
        Text(stringResource(if(selectionColor==null) R.string.editor_selection_mixed_colors else R.string.editor_selection_color),
            style=MaterialTheme.typography.labelLarge,modifier=Modifier.testTag("selection_color_indicator"))
        if(selectionColor!=null) Box(Modifier.size(24.dp).background(Color(selectionColor),CircleShape))
    }
    if (state.isLoading) Text(stringResource(R.string.editor_colors_loading))
    if (state.saveFailed || sizeSaveFailed) {
        Text(stringResource(R.string.editor_colors_save_failed), color = MaterialTheme.colorScheme.error)
        TextButton(onRetry) { Text(stringResource(R.string.editor_retry_save_action)) }
    }
    if (colors.favorites.isNotEmpty()) {
        Text(stringResource(R.string.editor_favorite_colors), style = MaterialTheme.typography.labelMedium)
        ColorSwatches(colors.favorites, activeColor, !state.isLoading, onSelect, "favorite_colors")
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(R.string.editor_recent_colors), Modifier.weight(1f), style = MaterialTheme.typography.labelMedium)
        TextButton(onClick = { custom = true }, enabled = !state.isLoading, modifier = Modifier.testTag("custom_color")) {
            Text(stringResource(R.string.editor_custom_color))
        }
    }
    ColorSwatches(colors.recent, activeColor, !state.isLoading, onSelect, "recent_colors")
    if (custom) CustomPenColorDialog(activeColor ?: colors.selectedArgb, onDismiss = { custom = false }, onApply = {
        custom = false
        onSelect(it)
    })
}

@Composable
private fun ColorSwatches(colors: List<Int>, selected: Int?, enabled: Boolean, onSelect: (Int) -> Unit, tag: String) {
    FlowRow(Modifier.fillMaxWidth().testTag(tag), horizontalArrangement = Arrangement.spacedBy(0.dp)) {
        colors.forEach { argb ->
            PenColorSwatch(argb, selected, enabled, onSelect, "color_${hexColor(argb)}")
        }
    }
}

/** Shared 48 dp target and selected ring for menu and direct-access colors. */
@Composable
internal fun PenColorSwatch(argb: Int, selected: Int?, enabled: Boolean, onSelect: (Int) -> Unit,
    tag: String, description: String = stringResource(R.string.editor_color_description, hexColor(argb))) {
    Box(Modifier.size(48.dp).selectable(selected == argb, enabled = enabled,
        role = Role.RadioButton, onClick = { onSelect(argb) })
        .semantics { contentDescription = description }.testTag(tag), contentAlignment = Alignment.Center) {
        Box(Modifier.size(32.dp).border(if (argb == selected) 3.dp else 1.dp,
            if (argb == selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
            CircleShape).padding(4.dp).background(Color(argb), CircleShape))
    }
}

@Composable
internal fun CustomPenColorDialog(initial: Int, onDismiss: () -> Unit, onApply: (Int) -> Unit) {
    val hsv = FloatArray(3).also { android.graphics.Color.colorToHSV(initial, it) }
    var hue by rememberSaveable { mutableFloatStateOf(hsv[0]) }
    var saturation by rememberSaveable { mutableFloatStateOf(hsv[1]) }
    var brightness by rememberSaveable { mutableFloatStateOf(hsv[2]) }
    var hex by rememberSaveable { mutableStateOf(hexColor(initial)) }
    val valid = hex.length == 6 && hex.all { it.digitToIntOrNull(16) != null }
    fun updateHex() { hex = hexColor(android.graphics.Color.HSVToColor(floatArrayOf(hue, saturation, brightness))) }
    AlertDialog(onDismissRequest = onDismiss, title = { Text(stringResource(R.string.editor_custom_color)) },
        text = { Column(Modifier.verticalScroll(rememberScrollState())) {
            Box(Modifier.fillMaxWidth().height(32.dp).background(Color(android.graphics.Color.HSVToColor(floatArrayOf(hue, saturation, brightness)))))
            Text(stringResource(R.string.editor_color_hue))
            Slider(hue, { hue = it; updateHex() }, valueRange = 0f..360f, modifier = Modifier.testTag("color_hue"))
            Text(stringResource(R.string.editor_color_saturation))
            Slider(saturation, { saturation = it; updateHex() }, modifier = Modifier.testTag("color_saturation"))
            Text(stringResource(R.string.editor_color_brightness))
            Slider(brightness, { brightness = it; updateHex() }, modifier = Modifier.testTag("color_brightness"))
            OutlinedTextField(hex, onValueChange = { value ->
                hex = value.removePrefix("#").take(6).uppercase(Locale.ROOT)
                if (hex.length == 6 && hex.all { it.digitToIntOrNull(16) != null }) {
                    val parsed = (hex.toLong(16) or 0xFF000000).toInt()
                    android.graphics.Color.colorToHSV(parsed, hsv)
                    hue = hsv[0]; saturation = hsv[1]; brightness = hsv[2]
                }
            }, singleLine = true, isError = !valid,
                label = { Text(stringResource(R.string.editor_color_hex)) }, modifier = Modifier.testTag("color_hex"))
        } },
        confirmButton = { TextButton(enabled = valid, onClick = { onApply((hex.toLong(16) or 0xFF000000).toInt()) },
            modifier = Modifier.testTag("apply_custom_color")) { Text(stringResource(R.string.editor_apply_action)) } },
        dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.editor_cancel_action)) } })
}

internal fun hexColor(argb: Int): String = String.format(Locale.ROOT, "%06X", argb and 0xFFFFFF)
