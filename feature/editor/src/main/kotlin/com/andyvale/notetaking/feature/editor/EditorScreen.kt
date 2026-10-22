package com.andyvale.notetaking.feature.editor

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.andyvale.notetaking.core.contracts.SaveStatus
import com.andyvale.notetaking.core.document.DocumentFactory
import com.andyvale.notetaking.core.document.PageBackground
import com.andyvale.notetaking.engine.ink.CapturedStroke
import com.andyvale.notetaking.engine.ink.EraserSize
import com.andyvale.notetaking.engine.ink.InkEditorView
import com.andyvale.notetaking.engine.ink.InkTool
import com.andyvale.notetaking.engine.ink.PenSize

@Composable
fun EditorRoute(
    documentId: String,
    onBack: () -> Unit,
) {
    val viewModel = hiltViewModel<EditorViewModel, EditorViewModel.Factory>(
        creationCallback = { factory -> factory.create(documentId) },
    )
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    EditorScreen(
        state = state,
        onBack = onBack,
        onSelectTool = viewModel::selectTool,
        onSelectPenSize = viewModel::selectPenSize,
        onSelectEraserSize = viewModel::selectEraserSize,
        onStrokeCompleted = viewModel::addStroke,
        onStrokesErased = viewModel::eraseStrokes,
        onPreviousPage = viewModel::showPreviousPage,
        onNextPage = viewModel::showNextPage,
        onAddPage = viewModel::addPage,
        onDeletePage = viewModel::requestPageDeletion,
        onConfirmPageDeletion = viewModel::confirmPageDeletion,
        onDismissPageDeletion = viewModel::dismissPageDeletion,
        onChangeBackground = viewModel::changePageBackground,
        onUndo = viewModel::undo,
        onRetrySave = viewModel::retrySave,
    )
}

@Composable
fun EditorScreen(
    state: EditorUiState,
    onBack: () -> Unit,
    onSelectTool: (InkTool) -> Unit,
    onSelectPenSize: (PenSize) -> Unit,
    onSelectEraserSize: (EraserSize) -> Unit,
    onStrokeCompleted: (CapturedStroke) -> Boolean,
    onStrokesErased: (Set<String>) -> Boolean,
    onPreviousPage: () -> Unit,
    onNextPage: () -> Unit,
    onAddPage: () -> Unit,
    onDeletePage: () -> Unit,
    onConfirmPageDeletion: () -> Unit,
    onDismissPageDeletion: () -> Unit,
    onChangeBackground: (PageBackground) -> Unit,
    onUndo: () -> Unit,
    onRetrySave: () -> Unit,
    modifier: Modifier = Modifier,
    showInkSurface: Boolean = true,
) {
    Scaffold(modifier = modifier.fillMaxSize()) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            EditorToolbar(
                title = state.document?.title ?: stringResource(R.string.editor_default_title),
                selectedTool = state.selectedTool,
                penSize = state.penSize,
                eraserSize = state.eraserSize,
                saveStatus = state.saveStatus,
                durableRevision = state.durableRevision,
                onBack = onBack,
                onSelectTool = onSelectTool,
                onSelectPenSize = onSelectPenSize,
                onSelectEraserSize = onSelectEraserSize,
            )
            state.message?.let { message ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.errorContainer)
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = message,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.weight(1f),
                    )
                    if (state.saveStatus == SaveStatus.FAILED) {
                        OutlinedButton(onClick = onRetrySave) {
                            Text(stringResource(R.string.editor_retry_save_action))
                        }
                    }
                }
            }
            val document = state.document
            val currentPageIndex = document?.pages
                ?.indexOfFirst { it.id == state.currentPageId }
                ?.takeIf { it >= 0 }
                ?: 0
            if (document != null) {
                PageControls(
                    pageNumber = currentPageIndex + 1,
                    pageCount = document.pages.size,
                    background = document.pages[currentPageIndex].background,
                    canUndo = state.canUndo,
                    onPreviousPage = onPreviousPage,
                    onNextPage = onNextPage,
                    onAddPage = onAddPage,
                    onDeletePage = onDeletePage,
                    onChangeBackground = onChangeBackground,
                    onUndo = onUndo,
                )
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .background(Color(0xFFE8E8E8)),
                contentAlignment = Alignment.Center,
            ) {
                val page = document?.pages?.getOrNull(currentPageIndex)
                when {
                    state.isLoading -> CircularProgressIndicator()
                    page == null -> Text(stringResource(R.string.editor_unavailable))
                    showInkSurface -> AndroidView(
                        factory = { context -> InkEditorView(context) },
                        modifier = Modifier
                            .fillMaxSize()
                            .testTag("ink_surface"),
                        update = { view ->
                            view.tool = state.selectedTool
                            view.penSize = state.penSize
                            view.eraserSize = state.eraserSize
                            view.onStrokeCompleted = onStrokeCompleted
                            view.onStrokesErased = onStrokesErased
                            view.setPage(page)
                        },
                    )
                    else -> Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(24.dp)
                            .background(Color.White),
                    )
                }
            }
        }
    }

    state.pendingPageDeletion?.let { deletion ->
        AlertDialog(
            onDismissRequest = onDismissPageDeletion,
            title = { Text(stringResource(R.string.editor_delete_page_title)) },
            text = {
                Text(stringResource(R.string.editor_delete_page_message, deletion.pageNumber))
            },
            confirmButton = {
                Button(onClick = onConfirmPageDeletion) {
                    Text(stringResource(R.string.editor_delete_page_confirm))
                }
            },
            dismissButton = {
                TextButton(onClick = onDismissPageDeletion) {
                    Text(stringResource(R.string.editor_cancel_action))
                }
            },
        )
    }
}

@Composable
private fun PageControls(
    pageNumber: Int,
    pageCount: Int,
    background: PageBackground,
    canUndo: Boolean,
    onPreviousPage: () -> Unit,
    onNextPage: () -> Unit,
    onAddPage: () -> Unit,
    onDeletePage: () -> Unit,
    onChangeBackground: (PageBackground) -> Unit,
    onUndo: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(onClick = onPreviousPage, enabled = pageNumber > 1) {
                Text(stringResource(R.string.editor_previous_page_action))
            }
            Text(
                stringResource(R.string.editor_page_status, pageNumber, pageCount),
                modifier = Modifier.testTag("page_status"),
            )
            TextButton(onClick = onNextPage, enabled = pageNumber < pageCount) {
                Text(stringResource(R.string.editor_next_page_action))
            }
            Button(
                onClick = onAddPage,
                modifier = Modifier.testTag("add_page"),
            ) {
                Text(stringResource(R.string.editor_add_page_action))
            }
            OutlinedButton(
                onClick = onUndo,
                enabled = canUndo,
                modifier = Modifier.testTag("undo"),
            ) {
                Text(stringResource(R.string.editor_undo_action))
            }
            TextButton(
                onClick = onDeletePage,
                enabled = pageCount > 1,
                modifier = Modifier.testTag("delete_page"),
            ) {
                Text(stringResource(R.string.editor_delete_page_action))
            }
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(stringResource(R.string.editor_background_label))
            FilterChip(
                selected = background == PageBackground.Blank,
                onClick = { onChangeBackground(PageBackground.Blank) },
                label = { Text(stringResource(R.string.editor_background_blank)) },
            )
            FilterChip(
                selected = background is PageBackground.Ruled,
                onClick = { onChangeBackground(PageBackground.Ruled()) },
                label = { Text(stringResource(R.string.editor_background_ruled)) },
            )
            FilterChip(
                selected = background is PageBackground.SquareGrid,
                onClick = { onChangeBackground(PageBackground.SquareGrid()) },
                label = { Text(stringResource(R.string.editor_background_grid)) },
            )
        }
    }
}

@Composable
private fun EditorToolbar(
    title: String,
    selectedTool: InkTool,
    penSize: PenSize,
    eraserSize: EraserSize,
    saveStatus: SaveStatus,
    durableRevision: Long,
    onBack: () -> Unit,
    onSelectTool: (InkTool) -> Unit,
    onSelectPenSize: (PenSize) -> Unit,
    onSelectEraserSize: (EraserSize) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(onClick = onBack) { Text(stringResource(R.string.editor_back_action)) }
            Column {
                Text(title, style = MaterialTheme.typography.titleMedium)
                Text(
                    text = when (saveStatus) {
                        SaveStatus.SAVED -> stringResource(
                            R.string.editor_saved_status,
                            durableRevision,
                        )
                        SaveStatus.SAVING -> stringResource(R.string.editor_saving_status)
                        SaveStatus.FAILED -> stringResource(R.string.editor_failed_status)
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = when (saveStatus) {
                        SaveStatus.FAILED -> MaterialTheme.colorScheme.error
                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    modifier = Modifier.testTag("save_status"),
                )
            }
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            ToolSizeSelector(
                toolName = stringResource(R.string.editor_pen_tool),
                toolSelected = selectedTool == InkTool.PEN,
                selectedSize = penSize,
                sizes = PenSize.entries,
                onSelectTool = { onSelectTool(InkTool.PEN) },
                onSelectSize = onSelectPenSize,
                toolTag = "pen_tool",
                sizeTagPrefix = "pen_size",
            )
            ToolSizeSelector(
                toolName = stringResource(R.string.editor_stroke_eraser_tool),
                toolSelected = selectedTool == InkTool.STROKE_ERASER,
                selectedSize = eraserSize,
                sizes = EraserSize.entries,
                onSelectTool = { onSelectTool(InkTool.STROKE_ERASER) },
                onSelectSize = onSelectEraserSize,
                toolTag = "eraser_tool",
                sizeTagPrefix = "eraser_size",
            )
        }
    }
}

@Composable
private fun <T : Enum<T>> ToolSizeSelector(
    toolName: String,
    toolSelected: Boolean,
    selectedSize: T,
    sizes: List<T>,
    onSelectTool: () -> Unit,
    onSelectSize: (T) -> Unit,
    toolTag: String,
    sizeTagPrefix: String,
) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        FilterChip(
            selected = toolSelected,
            onClick = onSelectTool,
            label = { Text(toolName) },
            modifier = Modifier.testTag(toolTag),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            sizes.forEach { size ->
                FilterChip(
                    selected = selectedSize == size,
                    onClick = { onSelectSize(size) },
                    label = { Text(size.displayLabel()) },
                    modifier = Modifier.testTag("${sizeTagPrefix}_${size.name.lowercase()}"),
                )
            }
        }
    }
}

@Composable
private fun Enum<*>.displayLabel(): String = when (name) {
    "SMALL" -> stringResource(R.string.editor_size_small)
    "MEDIUM" -> stringResource(R.string.editor_size_medium)
    "LARGE" -> stringResource(R.string.editor_size_large)
    else -> name
}

@Preview(name = "Editor phone", widthDp = 400, heightDp = 500, showBackground = true)
@Preview(name = "Editor tablet", widthDp = 900, heightDp = 1000, showBackground = true)
@Composable
private fun EditorScreenPreview() {
    val document = DocumentFactory.blankA4(
        documentId = "document",
        pageId = "page",
        layerId = "layer",
        createdAtEpochMillis = 0,
    )
    MaterialTheme {
        EditorScreen(
            state = EditorUiState(isLoading = false, document = document),
            onBack = {},
            onSelectTool = {},
            onSelectPenSize = {},
            onSelectEraserSize = {},
            onStrokeCompleted = { false },
            onStrokesErased = { false },
            onPreviousPage = {},
            onNextPage = {},
            onAddPage = {},
            onDeletePage = {},
            onConfirmPageDeletion = {},
            onDismissPageDeletion = {},
            onChangeBackground = {},
            onUndo = {},
            onRetrySave = {},
            showInkSurface = false,
        )
    }
}
