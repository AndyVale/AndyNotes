package com.andyvale.notetaking.feature.editor

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.material3.Icon
import androidx.compose.ui.res.painterResource
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.andyvale.notetaking.core.document.NotePage
import com.andyvale.notetaking.core.document.PageBackground
import com.andyvale.notetaking.core.document.PaperSettings
import com.andyvale.notetaking.core.document.PaperSettingsTarget
import java.util.Locale
import kotlin.math.abs

internal enum class PaperPreset(val label: Int, val widthMm: Double, val heightMm: Double) {
    A3(R.string.editor_paper_a3, 297.0, 420.0), A4(R.string.editor_paper_a4, 210.0, 297.0),
    A5(R.string.editor_paper_a5, 148.0, 210.0), A6(R.string.editor_paper_a6, 105.0, 148.0),
    LETTER(R.string.editor_paper_letter, 215.9, 279.4), LEGAL(R.string.editor_paper_legal, 215.9, 355.6),
    CUSTOM(R.string.editor_paper_custom, 0.0, 0.0),
}

private fun millimeters(points: Float) = points.toDouble() * 25.4 / 72.0
private fun dimensionText(mm: Double) = String.format(Locale.ROOT, "%.2f", mm).trimEnd('0').trimEnd('.')

/** Draft values live only in this dialog; applying one target produces one document operation. */
@Composable
internal fun PaperSettingsDialog(page: NotePage, future: PaperSettings?, onDismiss: () -> Unit,
    mixedPdf:Boolean=false, onApply: (PaperSettings, PaperSettingsTarget) -> Unit) {
    val initialWidth = millimeters(if(page.background is PageBackground.Pdf) com.andyvale.notetaking.core.document.PaperSizes.A4_WIDTH_POINTS else page.widthPoints)
    val initialHeight = millimeters(if(page.background is PageBackground.Pdf) com.andyvale.notetaking.core.document.PaperSizes.A4_HEIGHT_POINTS else page.heightPoints)
    val initialPreset = PaperPreset.entries.firstOrNull { it != PaperPreset.CUSTOM &&
        abs(minOf(initialWidth, initialHeight) - it.widthMm) < 0.1 &&
        abs(maxOf(initialWidth, initialHeight) - it.heightMm) < 0.1 } ?: PaperPreset.CUSTOM
    var preset by rememberSaveable { mutableStateOf(initialPreset) }
    var width by rememberSaveable { mutableStateOf(dimensionText(initialWidth)) }
    var height by rememberSaveable { mutableStateOf(dimensionText(initialHeight)) }
    var formatMenu by rememberSaveable { mutableStateOf(false) }
    var background by rememberSaveable { mutableStateOf(when (page.background) {
        is PageBackground.XoppPaper -> -1
        is PageBackground.Pdf -> 0; PageBackground.Blank -> 0; is PageBackground.Ruled -> 1; is PageBackground.SquareGrid -> 2
    }) }
    val widthMm = width.replace(',', '.').toDoubleOrNull()
    val heightMm = height.replace(',', '.').toDoubleOrNull()
    // Bounds apply to newly entered custom sizes, not imported or existing document geometry.
    val dimensionsValid = widthMm != null && heightMm != null && widthMm.isFinite() && heightMm.isFinite() &&
        (widthMm in 1.0..2000.0 || width == dimensionText(initialWidth)) &&
        (heightMm in 1.0..2000.0 || height == dimensionText(initialHeight))
    val landscape = (widthMm ?: initialWidth) > (heightMm ?: initialHeight)
    val maxHeight = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.height.toDp() - 48.dp }.coerceAtLeast(180.dp)
    fun apply(target: PaperSettingsTarget) {
        if (!dimensionsValid) return
        val paper = when (background) {
            -1 -> page.background
            1 -> page.background as? PageBackground.Ruled ?: PageBackground.Ruled()
            2 -> page.background as? PageBackground.SquareGrid ?: PageBackground.SquareGrid()
            else -> PageBackground.Blank
        }
        val w = if (width == dimensionText(initialWidth)) page.widthPoints else ((widthMm ?: return) * 72.0 / 25.4).toFloat()
        val h = if (height == dimensionText(initialHeight)) page.heightPoints else ((heightMm ?: return) * 72.0 / 25.4).toFloat()
        onApply(PaperSettings(w, h, paper), target)
    }
    Dialog(onDismissRequest = onDismiss) {
        Surface(shape = MaterialTheme.shapes.extraLarge, modifier = Modifier.widthIn(max = 560.dp)
            .heightIn(max = maxHeight).testTag("paper_settings_dialog")) {
            Column(Modifier.padding(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.editor_paper_settings), style = MaterialTheme.typography.titleLarge,
                        modifier = Modifier.weight(1f))
                    TextButton(onDismiss) { Text(stringResource(R.string.editor_cancel_action)) }
                }
                Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.editor_background_label), style = MaterialTheme.typography.labelLarge)
                    if(background==-1)Text(stringResource(R.string.editor_background_imported),modifier=Modifier.testTag("paper_style_imported"))
                    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                        listOf(R.string.editor_background_blank,R.string.editor_background_ruled,R.string.editor_background_grid)
                            .forEachIndexed { index,label ->
                                Surface(shape=MaterialTheme.shapes.medium,
                                    color=if(background==index) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainer,
                                    modifier=Modifier.weight(1f).testTag("paper_style_$index")
                                        .selectable(selected=background==index,role=Role.RadioButton,onClick={ background=index })) {
                                    Column(Modifier.padding(8.dp),horizontalAlignment=Alignment.CenterHorizontally) {
                                        Text(stringResource(label),style=MaterialTheme.typography.labelLarge)
                                        val style=when(index) { 1->PageBackground.Ruled(); 2->PageBackground.SquareGrid(); else->PageBackground.Blank }
                                        PaperPreview(PaperSettings(210f,297f,style),Modifier.size(48.dp,64.dp))
                                    }
                                }
                            }
                    }
                    Box(Modifier.fillMaxWidth()) {
                        val sizeLabel=stringResource(R.string.editor_page_size_label)
                        val expanded=stringResource(if(formatMenu) R.string.editor_expanded else R.string.editor_collapsed)
                        OutlinedButton(onClick = { formatMenu = true }, modifier = Modifier.fillMaxWidth()
                            .testTag("paper_format").semantics { stateDescription=expanded }) {
                            Text("$sizeLabel: ${stringResource(preset.label)}",modifier=Modifier.weight(1f))
                            Icon(painterResource(R.drawable.ic_expand_more),contentDescription=null,modifier=Modifier.size(24.dp))
                        }
                        DropdownMenu(formatMenu, { formatMenu = false }) {
                            PaperPreset.entries.forEach { option ->
                                DropdownMenuItem(text = { Text(stringResource(option.label)) },
                                    modifier = Modifier.testTag("paper_format_${option.name}"), onClick = {
                                        if (option != PaperPreset.CUSTOM) {
                                            width = dimensionText(if (landscape) option.heightMm else option.widthMm)
                                            height = dimensionText(if (landscape) option.widthMm else option.heightMm)
                                        }
                                        preset = option; formatMenu = false
                                    })
                            }
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(!landscape, { if (landscape) { val old = width; width = height; height = old } },
                            label = { Text(stringResource(R.string.editor_portrait)) }, modifier = Modifier.testTag("paper_portrait"))
                        FilterChip(landscape, { if (!landscape) { val old = width; width = height; height = old } },
                            label = { Text(stringResource(R.string.editor_landscape)) }, modifier = Modifier.testTag("paper_landscape"))
                    }
                    if (preset == PaperPreset.CUSTOM) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(width, { width = it.take(16) }, label = { Text(stringResource(R.string.editor_page_width_mm)) },
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true,
                                isError = !dimensionsValid, modifier = Modifier.weight(1f).testTag("paper_width_mm"))
                            OutlinedTextField(height, { height = it.take(16) }, label = { Text(stringResource(R.string.editor_page_height_mm)) },
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true,
                                isError = !dimensionsValid, modifier = Modifier.weight(1f).testTag("paper_height_mm"))
                        }
                        Text(stringResource(R.string.editor_custom_size_limits), style = MaterialTheme.typography.labelSmall)
                    } else Text(stringResource(R.string.editor_page_dimensions_mm, width, height))
                    if (!dimensionsValid) Text(stringResource(R.string.editor_invalid_page_size), color = MaterialTheme.colorScheme.error)
                    Text(if (future == null) stringResource(R.string.editor_future_inherits)
                        else stringResource(R.string.editor_future_preset, dimensionText(millimeters(future.widthPoints)),
                            dimensionText(millimeters(future.heightPoints))), style = MaterialTheme.typography.labelSmall)
                }
                Row(Modifier.fillMaxWidth()) {
                    listOf(PaperSettingsTarget.CURRENT_PAGE to R.string.editor_apply_current_page,
                        PaperSettingsTarget.FUTURE_PAGES to R.string.editor_apply_future_pages,
                        PaperSettingsTarget.ALL_PAGES to R.string.editor_apply_all_pages).forEach { (target, label) ->
                        TextButton(onClick = { apply(target) }, enabled = dimensionsValid && !(target==PaperSettingsTarget.CURRENT_PAGE && page.background is PageBackground.Pdf),
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("apply_paper_${target.name}")) {
                            Text(stringResource(if(target==PaperSettingsTarget.ALL_PAGES && mixedPdf) R.string.editor_all_paper_future else label))
                        }
                    }
                }
            }
        }
    }
}
