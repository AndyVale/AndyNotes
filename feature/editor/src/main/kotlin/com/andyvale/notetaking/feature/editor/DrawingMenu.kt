package com.andyvale.notetaking.feature.editor

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.andyvale.notetaking.core.contracts.DrawingColorTarget
import com.andyvale.notetaking.core.contracts.WritingOptions
import com.andyvale.notetaking.core.document.*
import com.andyvale.notetaking.engine.ink.PenSize

private val highlighterColors = listOf(
    0x7FFFF000 to R.string.highlight_yellow,
    0x7F57ED89 to R.string.highlight_green,
    0x7F55CFFF to R.string.highlight_blue,
    0x7FFF74BA to R.string.highlight_pink,
    0x7FFFA033 to R.string.highlight_orange,
)

@Composable
internal fun DrawingMenu(
    state: EditorUiState, highlight: Boolean, selection: Boolean, selectionColor: Int?,
    selectColor: (Int) -> Unit, toggleFavorite: (Int) -> Unit, retry: () -> Unit,
    update: (WritingOptions) -> Unit, selectMode: (PenMode) -> Unit,
    selectStyle: (LineStyle) -> Unit, selectSize: (PenSize) -> Unit,
) {
    val palette = state.penColors
    val options = palette.writing
    val mode = if (highlight) options.highlighterMode else palette.penMode
    val fixed = if (highlight) options.highlighterFixed else options.fixedWidth
    val style = if (highlight) LineStyle.CONTINUOUS else palette.lineStyle
    val size = if (highlight) options.highlighterSize else state.penSize.value
    val color = palette.swatch(if (highlight) DrawingColorTarget.HIGHLIGHTER else DrawingColorTarget.PEN)
    val selected = if (selection) selectionColor else color
    var expanded by remember { mutableStateOf(false) }
    PenColorMenu(palette, selectColor, toggleFavorite, retry, selection, selectionColor,
        !highlight && state.toolSizes.saveFailed, color,
        stringResource(if (highlight) R.string.editor_highlighter else R.string.editor_pen_tool)) {
        StrokeSamplePreview(selected ?: color, size, mode, fixed, style, highlight)
        if (highlight) {
            MenuLabel(R.string.highlighter_presets)
            FlowRow {
                for ((argb, label) in highlighterColors) {
                    val rgb = argb or 0xFF000000.toInt()
                    PenColorSwatch(rgb, selected, !palette.isLoading, selectColor,
                        "highlight_${hexColor(rgb)}", stringResource(label))
                }
            }
        }
    }
    Spacer(Modifier.height(12.dp))
    ToolSizeSlider(size, stringResource(if (highlight) R.string.editor_highlighter_size else R.string.editor_pen_size_value, size),
        if (highlight) "highlighter_size_slider" else "pen_size_slider") {
        if (highlight) update(options.copy(highlighterSize = it)) else selectSize(PenSize(it))
    }
    HorizontalDivider(Modifier.padding(vertical = 8.dp))
    TextButton({ expanded = !expanded }, Modifier.fillMaxWidth().testTag("stroke_settings")) {
        Text(stringResource(R.string.stroke_settings), Modifier.weight(1f))
        Text(if (expanded) "⌃" else "⌄")
    }
    if (expanded) {
        MenuLabel(R.string.editor_pen_mode)
        PenModeSelector(mode, !palette.isLoading) {
            if (highlight) update(options.copy(highlighterMode = it)) else selectMode(it)
        }
        if (!highlight) {
            MenuLabel(R.string.stroke_line_style)
            PenLineStyleSelector(style, !palette.isLoading, selectStyle)
        }
        MenuLabel(R.string.stroke_width_behavior)
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            for (constant in listOf(false, true)) {
                FilterChip(
                    selected = fixed == constant,
                    onClick = {
                        update(if (highlight) options.copy(highlighterFixed = constant)
                            else options.copy(fixedWidth = constant))
                    },
                    enabled = !palette.isLoading,
                    label = { Text(stringResource(if (constant) R.string.editor_fixed_width else R.string.editor_pressure)) },
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                )
            }
        }
    }
}

@Composable
private fun MenuLabel(label: Int) {
    Text(stringResource(label), Modifier.padding(top = 12.dp, bottom = 4.dp),
        style = MaterialTheme.typography.labelMedium)
}

// Use one centerline for all settings. Fill once so overlapping samples keep the same opacity.
@Composable
private fun StrokeSamplePreview(argb: Int, position: Int, mode: PenMode, fixed: Boolean, style: LineStyle, highlight: Boolean) {
    val outline = remember(position, fixed, style) {
        val center = android.graphics.Path().apply {
            moveTo(28f,54f)
            cubicTo(85f,-13f,102f,82f,160f,42f)
            cubicTo(218f,2f,208f,20f,272f,40f)
        }
        val measure = android.graphics.PathMeasure(center, false)
        val point = FloatArray(2)
        // Enlarge hairlines for readability in the sample.
        val radius = 0.8f + PenSize(position).points * .45f
        val step = if (style == LineStyle.DOTTED) 8f + radius * 3 else .4f
        android.graphics.Path().apply {
            var d = 0f
            while (d <= measure.length) {
                if (style != LineStyle.DASHED || d % (24f + radius * 3) < 15f) {
                    measure.getPosTan(d, point, null)
                    val pressure = kotlin.math.sin(Math.PI * d / measure.length).toFloat()
                    val r = if (fixed) radius else pressurePenWidth(radius, pressure * pressure)
                    addCircle(point[0], point[1], r, android.graphics.Path.Direction.CW)
                }
                d += step
            }
        }
    }
    val paint = remember(argb, highlight) {
        android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            color = argb
            if (highlight) alpha = 127
        }
    }
    Box(Modifier.fillMaxWidth().padding(vertical = 8.dp).background(Color.White, RoundedCornerShape(14.dp))) {
        Canvas(Modifier.fillMaxWidth().aspectRatio(300f / 84f).testTag("stroke_preview")) {
            for (i in 1..3) drawLine(Color(0xFFEAF0F2),
                androidx.compose.ui.geometry.Offset(0f,size.height*i/4),
                androidx.compose.ui.geometry.Offset(size.width,size.height*i/4), 1.dp.toPx())
            val canvas = drawContext.canvas.nativeCanvas
            canvas.save()
            canvas.scale(size.width / 300f, size.height / 84f)
            canvas.drawPath(outline, paint)
            canvas.restore()
        }
        if (mode == PenMode.MAGIC) Icon(
            androidx.compose.ui.res.painterResource(R.drawable.ic_magic_wand),
            stringResource(R.string.editor_pen_magic),
            Modifier.align(Alignment.TopEnd).padding(8.dp).size(20.dp).testTag("magic_indicator"),
            tint = Color(0xFF24635D)
        )
    }
}
