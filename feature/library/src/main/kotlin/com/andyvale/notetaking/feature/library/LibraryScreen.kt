package com.andyvale.notetaking.feature.library

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.andyvale.notetaking.core.document.DocumentSummary

@Composable
fun LibraryRoute(
    onOpenDocument: (String) -> Unit,
    onAbout: () -> Unit,
    viewModel: LibraryViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val currentOnOpenDocument by rememberUpdatedState(onOpenDocument)
    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            when (event) {
                is LibraryEvent.OpenDocument -> currentOnOpenDocument(event.documentId)
            }
        }
    }
    LibraryScreen(
        state = state,
        onCreateNote = viewModel::createNote,
        onOpenDocument = viewModel::openDocument,
        onRetry = viewModel::retryLoad,
        onAbout = onAbout,
    )
}

@Composable
fun LibraryScreen(
    state: LibraryUiState,
    onCreateNote: () -> Unit,
    onOpenDocument: (String) -> Unit,
    onRetry: () -> Unit,
    onAbout: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Scaffold(modifier = modifier.fillMaxSize()) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        stringResource(R.string.library_title),
                        style = MaterialTheme.typography.headlineMedium,
                    )
                    Text(
                        stringResource(R.string.library_private_label),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                TextButton(onClick = onAbout) {
                    Text(stringResource(R.string.library_about_action))
                }
                Spacer(Modifier.width(8.dp))
                Button(
                    onClick = onCreateNote,
                    enabled = !state.isCreating,
                    modifier = Modifier.testTag("new_note"),
                ) {
                    Text(
                        stringResource(
                            if (state.isCreating) {
                                R.string.library_creating_label
                            } else {
                                R.string.library_new_note_action
                            },
                        ),
                    )
                }
            }

            state.errorMessage?.let { message ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = message,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedButton(onClick = onRetry) {
                        Text(stringResource(R.string.library_retry_action))
                    }
                }
            }

            when {
                state.isLoading && state.documents.isEmpty() -> {
                    CircularProgressIndicator(
                        modifier = Modifier
                            .align(Alignment.CenterHorizontally)
                            .padding(32.dp),
                    )
                }
                state.documents.isEmpty() -> {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(32.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Text(
                            stringResource(R.string.library_empty_title),
                            style = MaterialTheme.typography.titleLarge,
                        )
                        Text(
                            stringResource(R.string.library_empty_body),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                else -> {
                    LazyColumn(
                        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        items(
                            items = state.documents,
                            key = { it.id },
                            contentType = { "note" },
                        ) { document ->
                            Card(
                                onClick = { onOpenDocument(document.id) },
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column(Modifier.padding(20.dp)) {
                                    Text(document.title, style = MaterialTheme.typography.titleMedium)
                                    Text(
                                        stringResource(
                                            R.string.library_saved_revision,
                                            document.durableRevision,
                                        ),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Preview(name = "Library phone", widthDp = 400, heightDp = 500, showBackground = true)
@Preview(name = "Library tablet", widthDp = 900, heightDp = 1000, showBackground = true)
@Composable
private fun LibraryScreenPreview() {
    MaterialTheme {
        LibraryScreen(
            state = LibraryUiState(
                isLoading = false,
                documents = listOf(
                    DocumentSummary(
                        id = "note",
                        title = "Untitled note",
                        durableRevision = 3,
                        updatedAtEpochMillis = 0,
                    ),
                ),
            ),
            onCreateNote = {},
            onOpenDocument = {},
            onRetry = {},
            onAbout = {},
        )
    }
}
