package com.andyvale.notetaking.feature.editor

import com.andyvale.notetaking.core.contracts.WritingOptions
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import com.andyvale.notetaking.core.document.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalConfiguration
import com.andyvale.notetaking.engine.ink.ToolMenuContactObserver
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import com.andyvale.notetaking.core.contracts.PdfExportMode
import com.andyvale.notetaking.core.contracts.SaveStatus
import com.andyvale.notetaking.core.document.PageBackground
import com.andyvale.notetaking.engine.ink.EraserSize
import com.andyvale.notetaking.engine.ink.InkTool
import com.andyvale.notetaking.engine.ink.PenSize
import kotlin.math.roundToInt

private val highlighterColors = listOf(
    0x7FFFF000 to R.string.highlight_yellow,
    0x7F57ED89 to R.string.highlight_green,
    0x7F55CFFF to R.string.highlight_blue,
    0x7FFF74BA to R.string.highlight_pink,
    0x7FFFA033 to R.string.highlight_orange,
)

/** Tools supply their own popup content; page actions do not reserve permanent settings rows. */
@Composable
internal fun CompactEditorToolbar(
    state: EditorUiState, pageIndex: Int, openTool: String?, onOpenTool: (String?) -> Unit,
    onBack: () -> Unit, onRename: () -> Unit, onSelectTool: (InkTool) -> Unit,
    onSelectPenSize: (PenSize) -> Unit, onSelectEraserSize: (EraserSize) -> Unit,
    onSelectPenColor: (Int) -> Unit, onToggleFavoriteColor: (Int) -> Unit,
    onRetryColors: () -> Unit, onPreviousPage: () -> Unit, onNextPage: () -> Unit,
    onAddPage: () -> Unit, onDeletePage: () -> Unit, onPaper: () -> Unit, onUndo: () -> Unit,
    onLassoSettings: (LassoSettings) -> Unit,
    onWritingOptions: (WritingOptions) -> Unit = {},
    onSelectPenMode: (com.andyvale.notetaking.core.document.PenMode)->Unit = {},
    onSelectLineStyle: (com.andyvale.notetaking.core.document.LineStyle)->Unit = {},
    onExportPdf: (PdfExportMode)->Unit = {},
    onExportXopp:()->Unit = {},
    onRedo: () -> Unit = {},

    onWritingStyle:(com.andyvale.notetaking.core.document.TextStyle)->Unit = {},
    onWritingAnchorPlaced:(LayoutCoordinates)->Unit = {},
    onCommitText:()->Unit = {}, onCancelText:()->Unit = {}, onRetryTextDraft:()->Unit = {},
) {
    val effectiveTool=state.buttonTool ?: state.selectedTool
    val effectiveEraser=state.buttonTool?.takeIf { it==InkTool.STROKE_ERASER || it==InkTool.REGULAR_ERASER } ?: state.eraserTool
    val windowWidth = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.width.toDp() }
    val pinnedSlots = if (windowWidth >= 600.dp) 4 else 3
    val configuration=LocalConfiguration.current
    val singleToolRow=configuration.orientation==android.content.res.Configuration.ORIENTATION_LANDSCAPE &&
        configuration.screenHeightDp<500
    val selectedPage = state.document?.pages?.firstOrNull { it.id == state.currentPageId }
    val selectedColors = remember(selectedPage?.layers, state.selectedStrokeIds) {
        if (state.selectedStrokeIds.isEmpty()) emptySet() else selectedPage?.layers
            ?.flatMap { it.elements }?.filter { it !is DocumentElement.NativeGraphic }
            ?.filter { it.id in state.selectedStrokeIds }?.map { it.colorArgb.toInt() }?.toSet().orEmpty()
    }
    Column(Modifier.fillMaxWidth().testTag("editor_toolbar")) {
        Row(Modifier.fillMaxWidth().height(56.dp*LocalDensity.current.fontScale.coerceAtLeast(1f))
            .dismissOnFilteredContact { onOpenTool(null) }
            .then(if(state.textDraft!=null)Modifier.testTag("text_draft_bar") else Modifier), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onBack) { Text(stringResource(R.string.editor_back_action)) }
            TextButton(onClick = onRename, modifier = Modifier.weight(1f).testTag("editor_title"),
                contentPadding=androidx.compose.foundation.layout.PaddingValues(horizontal=12.dp)) {
                Column(Modifier.fillMaxWidth()) {
                Text(state.document?.title ?: stringResource(R.string.editor_default_title), modifier = Modifier.fillMaxWidth(),
                    maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
                Text(if(state.textDraft!=null)textDraftStatus(state) else when(state.saveStatus) {
                    SaveStatus.SAVED -> stringResource(R.string.editor_saved_status,state.durableRevision)
                    SaveStatus.SAVING -> stringResource(R.string.editor_saving_status)
                    SaveStatus.FAILED -> stringResource(R.string.editor_failed_status)
                },maxLines=1,overflow=TextOverflow.Ellipsis,style=MaterialTheme.typography.labelSmall,
                    modifier=Modifier.testTag(if(state.textDraft!=null)"text_draft_status" else "save_status"))
                }
            }
            if(state.draftWrite.failed)TextButton(onClick=onRetryTextDraft) { Text(stringResource(R.string.editor_retry_save_action)) }
            var overflow by rememberSaveable { mutableStateOf(false) }
            Box {
                IconButton(onClick={ overflow=true },modifier=Modifier.testTag("editor_overflow")) {
                    Icon(painterResource(R.drawable.ic_more),stringResource(R.string.editor_more_actions))
                }
                androidx.compose.material3.DropdownMenu(expanded=overflow,onDismissRequest={overflow=false}) {
                    androidx.compose.material3.DropdownMenuItem(text={Text(stringResource(R.string.editor_export_xopp))},
                        onClick={overflow=false;onExportXopp()},enabled=state.document!=null && state.pdfProgress==null,
                        modifier=Modifier.testTag("export_xopp"))
                    androidx.compose.material3.DropdownMenuItem(
                        text={ Column {
                            Text(stringResource(R.string.editor_export_pdf_print))
                            Text(stringResource(R.string.editor_export_pdf_print_detail),style=MaterialTheme.typography.bodySmall)
                        } },
                        onClick={overflow=false;onExportPdf(PdfExportMode.VIEWING_PRINTING)},enabled=state.document!=null,
                        modifier=Modifier.testTag("export_pdf"))
                    androidx.compose.material3.DropdownMenuItem(
                        text={ Column {
                            Text(stringResource(R.string.editor_export_pdf_annotations))
                            Text(stringResource(R.string.editor_export_pdf_annotations_detail),style=MaterialTheme.typography.bodySmall)
                        } },
                        onClick={overflow=false;onExportPdf(PdfExportMode.WITH_ANNOTATIONS)},enabled=state.document!=null,
                        modifier=Modifier.testTag("export_pdf_annotations"))
                }
            }

        }
        EditorToolRow(singleToolRow,Modifier.fillMaxWidth().padding(horizontal = 24.dp)
            .dismissOnFilteredContact { onOpenTool(null) }) {
            val writing = state.penColors.writing
            ToolMenuButton("pen_tool", stringResource(R.string.editor_pen_tool), R.drawable.ic_pen,
                selected = effectiveTool == InkTool.PEN, expanded = openTool == "pen",
                onClick = { onSelectTool(InkTool.PEN); onOpenTool(null) },
                onLongClick = { if(state.textDraft==null && effectiveTool!=InkTool.WRITING)onSelectTool(InkTool.PEN); onOpenTool("pen") }) {
                Text(stringResource(R.string.editor_pen_mode), style = MaterialTheme.typography.labelMedium)
                PenModeSelector(state.penColors.penMode,!state.penColors.isLoading,onSelectPenMode)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (fixed in listOf(false, true)) {
                        FilterChip(
                            selected = writing.fixedWidth == fixed,
                            onClick = { onWritingOptions(writing.copy(fixedWidth = fixed)) },
                            enabled = !state.penColors.isLoading,
                            label = { Text(stringResource(if (fixed) R.string.editor_fixed_width else R.string.editor_pressure)) },
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                        )
                    }
                }
                PenLineStyleSelector(state.penColors.lineStyle,!state.penColors.isLoading,onSelectLineStyle)
                ToolSizeSlider(state.penSize.value, stringResource(R.string.editor_pen_size_value, state.penSize.value),
                    "pen_size_slider") { onSelectPenSize(PenSize(it)) }
                PenColorMenu(state.penColors, onSelectPenColor, onToggleFavoriteColor, onRetryColors,
                    sizeSaveFailed=state.toolSizes.saveFailed,
                    selectionActive=state.selectedStrokeIds.isNotEmpty() || state.textDraft!=null || effectiveTool==InkTool.WRITING,
                    selectionColor=if(state.textDraft!=null || effectiveTool==InkTool.WRITING)(state.textDraft?.style ?: state.writingStyle).colorArgb.toInt() else selectedColors.singleOrNull())
            }
            if (state.penColors.colors.favorites.isNotEmpty()) {
                PinnedColorStrip(state.penColors, pinnedSlots,
                    selectedColor = if(state.textDraft!=null || effectiveTool==InkTool.WRITING)(state.textDraft?.style ?: state.writingStyle).colorArgb.toInt()
                        else if (state.selectedStrokeIds.isNotEmpty()) selectedColors.singleOrNull() else state.penColors.colors.selectedArgb,
                    selectionActive = state.selectedStrokeIds.isNotEmpty() || state.textDraft!=null || effectiveTool==InkTool.WRITING,
                    onSelect = { onOpenTool(null); onSelectPenColor(it) })
            }
            ToolMenuButton("eraser_tool", stringResource(if (effectiveEraser == InkTool.REGULAR_ERASER)
                R.string.editor_regular_eraser_tool else R.string.editor_stroke_eraser_tool),
                R.drawable.ic_eraser, selected = effectiveTool == InkTool.STROKE_ERASER ||
                    effectiveTool == InkTool.REGULAR_ERASER, expanded = openTool == "eraser",
                onClick = { onSelectTool(state.eraserTool); onOpenTool(null) },
                onLongClick = { onSelectTool(state.eraserTool); onOpenTool("eraser") }) {
                Text(stringResource(R.string.editor_eraser_mode), style = MaterialTheme.typography.labelMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(state.eraserTool == InkTool.STROKE_ERASER,
                        { onSelectTool(InkTool.STROKE_ERASER) },
                        label = { Text(stringResource(R.string.editor_eraser_mode_stroke)) },
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("stroke_eraser_mode"))
                    FilterChip(state.eraserTool == InkTool.REGULAR_ERASER,
                        { onSelectTool(InkTool.REGULAR_ERASER) },
                        label = { Text(stringResource(R.string.editor_eraser_mode_regular)) },
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("regular_eraser_mode"))
                }
                val size = if (state.eraserTool == InkTool.REGULAR_ERASER) state.regularEraserSize else state.eraserSize
                ToolSizeSlider(size.value, stringResource(R.string.editor_eraser_size_value, size.value),
                    "eraser_size_slider") { onSelectEraserSize(EraserSize(it)) }
                if (state.toolSizes.saveFailed || state.penColors.saveFailed) {
                    Text(stringResource(R.string.editor_colors_save_failed), color = MaterialTheme.colorScheme.error)
                    TextButton(onRetryColors) { Text(stringResource(R.string.editor_retry_save_action)) }
                }
            }
            ToolMenuButton("highlighter_tool", stringResource(R.string.editor_highlighter), R.drawable.ic_highlighter,
                selected = effectiveTool == InkTool.HIGHLIGHTER, expanded = openTool == "highlighter",
                onClick = { onSelectTool(InkTool.HIGHLIGHTER); onOpenTool(null) },
                onLongClick = { onSelectTool(InkTool.HIGHLIGHTER); onOpenTool("highlighter") }) {
                ToolSizeSlider(writing.highlighterSize, stringResource(R.string.editor_highlighter_size, writing.highlighterSize),
                    "highlighter_size_slider") { onWritingOptions(writing.copy(highlighterSize = it)) }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for ((argb, label) in highlighterColors) {
                        FilterChip(
                            selected = writing.highlighterArgb == argb,
                            onClick = { onWritingOptions(writing.copy(highlighterArgb = argb)) },
                            enabled = !state.penColors.isLoading,
                            leadingIcon = { Surface(Modifier.size(18.dp), shape = CircleShape, color = Color(argb)) {} },
                            label = { Text(stringResource(label)) },
                            modifier = Modifier.heightIn(min = 48.dp)
                        )
                    }
                }
                if (state.penColors.saveFailed) {
                    Text(stringResource(R.string.editor_colors_save_failed), color = MaterialTheme.colorScheme.error)
                    TextButton(onRetryColors) { Text(stringResource(R.string.editor_retry_save_action)) }
                }
            }
            ToolMenuButton("lasso_tool", stringResource(R.string.editor_lasso_tool), R.drawable.ic_lasso,
                selected = effectiveTool == InkTool.LASSO, expanded = openTool == "lasso",
                onClick = { onSelectTool(InkTool.LASSO); onOpenTool(null) },
                onLongClick = { onSelectTool(InkTool.LASSO); onOpenTool("lasso") }) {
                Text(stringResource(R.string.editor_lasso_shape), style = MaterialTheme.typography.labelMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    LassoShape.entries.forEach { shape ->
                        FilterChip(state.lassoSettings.shape == shape,
                            { onLassoSettings(state.lassoSettings.copy(shape = shape)) },
                            label = { Text(stringResource(if(shape == LassoShape.RECTANGLE) R.string.editor_lasso_rectangle else R.string.editor_lasso_freehand)) },
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("lasso_" + shape.name.lowercase()))
                    }
                }
                Text(stringResource(R.string.editor_lasso_inclusion), style = MaterialTheme.typography.labelMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    LassoInclusion.entries.forEach { inclusion ->
                        FilterChip(state.lassoSettings.inclusion == inclusion,
                            { onLassoSettings(state.lassoSettings.copy(inclusion = inclusion)) },
                            label = { Text(stringResource(if(inclusion == LassoInclusion.INCLUSIVE) R.string.editor_lasso_inclusive else R.string.editor_lasso_exclusive)) },
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("lasso_" + inclusion.name.lowercase()))
                    }
                }
            }
            ToolMenuButton("writing_tool",stringResource(R.string.editor_text_tool),R.drawable.ic_text,
                selected=effectiveTool==InkTool.WRITING || effectiveTool==InkTool.TEXT,expanded=false,
                onClick={onSelectTool(InkTool.WRITING);onOpenTool(null)},
                onLongClick={onSelectTool(InkTool.WRITING);onOpenTool("writing")},onAnchorPlaced=onWritingAnchorPlaced) {}
            Row {
                ToolbarIcon(R.drawable.ic_undo, R.string.editor_undo_action, "undo", state.canUndo && state.textDraft==null, onUndo)
                ToolbarIcon(R.drawable.ic_redo, R.string.editor_redo_action, "redo", state.canRedo && state.textDraft==null, onRedo)
            }
            val count = state.document?.pages?.size ?: 0
            Row(verticalAlignment = Alignment.CenterVertically) {
                ToolbarIcon(R.drawable.ic_page_previous, R.string.editor_previous_page_action,
                    "previous_page", pageIndex > 0, onPreviousPage)
                Text(stringResource(R.string.editor_page_status, if (count == 0) 0 else pageIndex + 1, count),
                    style = MaterialTheme.typography.labelLarge, modifier = Modifier.testTag("page_status"))
                ToolbarIcon(R.drawable.ic_page_next, R.string.editor_next_page_action,
                    "next_page", pageIndex + 1 < count, onNextPage)
            }
            Row {
                ToolbarIcon(R.drawable.ic_page_add, R.string.editor_add_page_action, "add_page", count > 0, onAddPage, false)
                val current=state.document?.pages?.getOrNull(pageIndex)
                val nextPaper=state.document?.newPagePreset ?: current?.paperSettings()
                NextPageButton(nextPaper,onPaper)
                ToolbarIcon(R.drawable.ic_page_delete, R.string.editor_delete_page_action, "delete_page", count > 1, onDeletePage, false)
            }
        }
    }
}

/** Short landscape windows keep every tool available in one scrollable row. */
@Composable
private fun EditorToolRow(singleLine:Boolean,modifier:Modifier,content:@Composable ()->Unit) {
    if(singleLine)Row(modifier.horizontalScroll(rememberScrollState()).testTag("editor_tools_scroll"),
        horizontalArrangement=Arrangement.spacedBy(8.dp),verticalAlignment=Alignment.CenterVertically) { content() }
    else FlowRow(modifier,horizontalArrangement=Arrangement.spacedBy(8.dp),
        itemVerticalAlignment=Alignment.CenterVertically) { content() }
}

@Composable
internal fun Modifier.dismissOnFilteredContact(onDismiss: () -> Unit): Modifier {
    val currentDismiss by rememberUpdatedState(onDismiss)
    val context = LocalContext.current
    val observer = remember(context) { ToolMenuContactObserver(context) { currentDismiss() } }
    return pointerInput(observer) {
        try {
            awaitPointerEventScope {
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Final)
                    event.motionEvent?.let { motion ->
                        observer.onTouchEvent(motion, eligible = event.changes.none {
                            it.isConsumed || it.position.x < 0f || it.position.y < 0f ||
                                it.position.x >= size.width || it.position.y >= size.height
                        })
                    }
                }
            }
        } finally { observer.reset() }
    }
}

@Composable
private fun ToolbarIcon(icon: Int, label: Int, tag: String, enabled: Boolean, onClick: () -> Unit, tint: Boolean = true) {
    IconButton(onClick, enabled = enabled, modifier = Modifier.size(48.dp).testTag(tag)) {
        Icon(painterResource(icon), stringResource(label), modifier = Modifier.size(24.dp).alpha(if (!enabled && !tint) 0.38f else 1f),
            tint = if (tint) androidx.compose.material3.LocalContentColor.current else Color.Unspecified)
    }
}

@Composable
internal fun ToolMenuButton(tag: String, name: String, icon: Int, selected: Boolean, expanded: Boolean,
    onClick: () -> Unit, onLongClick: () -> Unit, onAnchorPlaced:(LayoutCoordinates)->Unit = {},content: @Composable () -> Unit) {
    Box {
        Surface(shape=CircleShape,
            color=if(selected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent,
            contentColor=if(selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier=Modifier.size(48.dp).testTag(tag).onPlaced(onAnchorPlaced)
                .combinedClickable(role=Role.Button,onClick=onClick,onLongClick=onLongClick,
                    onLongClickLabel=stringResource(R.string.editor_open_tool_settings))
                .semantics { this.selected=selected; contentDescription=name }) {
            Box(contentAlignment=Alignment.Center) {
                Icon(painterResource(icon),contentDescription=null,modifier=Modifier.size(24.dp))
            }
        }
        if (expanded) {
            val density = LocalDensity.current
            val window = LocalWindowInfo.current.containerSize
            val margin = with(density) { 24.dp.roundToPx() }
            val maxHeight = with(density) { window.height.toDp() - 120.dp }.coerceAtLeast(96.dp)
            Popup(popupPositionProvider = ToolPopupPosition(margin), onDismissRequest = {},
                properties = PopupProperties(focusable = false, dismissOnClickOutside = false)) {
                Surface(modifier = Modifier.width(with(density) { (window.width - margin * 2).toDp() }.coerceAtMost(320.dp))
                    .heightIn(max = maxHeight).testTag("tool_menu"),
                    shape = MaterialTheme.shapes.medium, tonalElevation = 4.dp, shadowElevation = 6.dp) {
                    Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp)) { content() }
                }
            }
        }
    }
}

internal class ToolPopupPosition(private val margin: Int) : PopupPositionProvider {
    override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize,
        layoutDirection: LayoutDirection, popupContentSize: IntSize): IntOffset {
        val preferredX = if (layoutDirection == LayoutDirection.Ltr) anchorBounds.left
            else anchorBounds.right - popupContentSize.width
        return IntOffset(preferredX.coerceIn(margin, maxOf(margin, windowSize.width - popupContentSize.width - margin)),
            anchorBounds.bottom.coerceIn(margin, maxOf(margin, windowSize.height - popupContentSize.height - margin)))
    }
}

@Composable
private fun ToolSizeSlider(value: Int, label: String, tag: String, onChange: (Int) -> Unit) {
    Text(label, style = MaterialTheme.typography.labelMedium)
    Slider(value.toFloat(), { onChange(it.roundToInt()) }, valueRange = 0f..100f, steps = 99,
        modifier = Modifier.fillMaxWidth().testTag(tag))
}

