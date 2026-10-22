package com.andyvale.notetaking.feature.library

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import com.andyvale.notetaking.core.contracts.FolderDeletionSummary
import com.andyvale.notetaking.core.document.DocumentSummary
import com.andyvale.notetaking.core.document.LibraryDocument
import com.andyvale.notetaking.core.document.LibraryFolder
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35])
class LibraryScreenTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun newNoteAndExistingNote_exposeTheirActions() {
        var createCount = 0
        var openedId: String? = null
        composeRule.setContent {
            MaterialTheme {
                LibraryScreen(
                    state = stateWithNote(),
                    onCreateNote = { createCount += 1 },
                    onCreateFolder = {},
                    onOpenFolder = {},
                    onNavigateUp = {},
                    onOpenDocument = { openedId = it },
                    onRenameDocument = { _, _ -> },
                    onMoveDocument = { _, _ -> },
                    onDeleteDocument = {},
                    onConfirmDocumentDeletion = {},
                    onDismissDocumentDeletion = {},
                    onDeleteFolder = {},
                    onConfirmFolderDeletion = {},
                    onDismissFolderDeletion = {},
                    onRetry = {},
                    onAbout = {},
                )
            }
        }

        composeRule.onNodeWithText("New note").assertIsDisplayed().performClick()
        composeRule.onNodeWithText("Open").performClick()

        assertEquals(1, createCount)
        assertEquals("note-id", openedId)
    }

    @Test
    fun createFolderDialog_submitsEnteredName() {
        var folderName: String? = null
        composeRule.setContent {
            MaterialTheme {
                LibraryScreen(
                    state = LibraryUiState(isLoading = false),
                    onCreateNote = {},
                    onCreateFolder = { folderName = it },
                    onOpenFolder = {},
                    onNavigateUp = {},
                    onOpenDocument = {},
                    onRenameDocument = { _, _ -> },
                    onMoveDocument = { _, _ -> },
                    onDeleteDocument = {},
                    onConfirmDocumentDeletion = {},
                    onDismissDocumentDeletion = {},
                    onDeleteFolder = {},
                    onConfirmFolderDeletion = {},
                    onDismissFolderDeletion = {},
                    onRetry = {},
                    onAbout = {},
                )
            }
        }

        composeRule.onNodeWithText("New folder").performClick()
        composeRule.onNode(hasSetTextAction()).performTextInput("Physics")
        composeRule.onNodeWithTag("confirm_create_folder").performClick()

        assertEquals("Physics", folderName)
    }

    @Test
    fun renameNoteDialog_submitsReplacementTitle() {
        var renamed: Pair<String, String>? = null
        composeRule.setContent {
            MaterialTheme {
                LibraryScreen(
                    state = stateWithNote(),
                    onCreateNote = {},
                    onCreateFolder = {},
                    onOpenFolder = {},
                    onNavigateUp = {},
                    onOpenDocument = {},
                    onRenameDocument = { id, title -> renamed = id to title },
                    onMoveDocument = { _, _ -> },
                    onDeleteDocument = {},
                    onConfirmDocumentDeletion = {},
                    onDismissDocumentDeletion = {},
                    onDeleteFolder = {},
                    onConfirmFolderDeletion = {},
                    onDismissFolderDeletion = {},
                    onRetry = {},
                    onAbout = {},
                )
            }
        }

        composeRule.onNodeWithText("Rename").performClick()
        composeRule.onNode(hasSetTextAction()).performTextReplacement("Physics notes")
        composeRule.onNodeWithTag("confirm_rename_note").performClick()

        assertEquals("note-id" to "Physics notes", renamed)
    }

    @Test
    fun moveNoteDialog_submitsNestedDestination() {
        val folders = listOf(
            LibraryFolder("courses", "Courses", null, 0),
            LibraryFolder("physics", "Physics", "courses", 0),
        )
        var moved: Pair<String, String?>? = null
        composeRule.setContent {
            MaterialTheme {
                LibraryScreen(
                    state = stateWithNote().copy(folders = folders),
                    onCreateNote = {},
                    onCreateFolder = {},
                    onOpenFolder = {},
                    onNavigateUp = {},
                    onOpenDocument = {},
                    onRenameDocument = { _, _ -> },
                    onMoveDocument = { id, folderId -> moved = id to folderId },
                    onDeleteDocument = {},
                    onConfirmDocumentDeletion = {},
                    onDismissDocumentDeletion = {},
                    onDeleteFolder = {},
                    onConfirmFolderDeletion = {},
                    onDismissFolderDeletion = {},
                    onRetry = {},
                    onAbout = {},
                )
            }
        }

        composeRule.onNodeWithText("Move").performClick()
        composeRule.onNodeWithText("Courses / Physics").performClick()

        assertEquals("note-id" to "physics", moved)
    }

    @Test
    fun deleteNote_requiresExplicitConfirmation() {
        val state = mutableStateOf(stateWithNote())
        var confirmations = 0
        composeRule.setContent {
            MaterialTheme {
                LibraryScreen(
                    state = state.value,
                    onCreateNote = {},
                    onCreateFolder = {},
                    onOpenFolder = {},
                    onNavigateUp = {},
                    onOpenDocument = {},
                    onRenameDocument = { _, _ -> },
                    onMoveDocument = { _, _ -> },
                    onDeleteDocument = { id ->
                        state.value = state.value.copy(
                            pendingNoteDeletion = NoteDeletionSummary(id, "Untitled note"),
                        )
                    },
                    onConfirmDocumentDeletion = { confirmations += 1 },
                    onDismissDocumentDeletion = {},
                    onDeleteFolder = {},
                    onConfirmFolderDeletion = {},
                    onDismissFolderDeletion = {},
                    onRetry = {},
                    onAbout = {},
                )
            }
        }

        composeRule.onNodeWithText("Delete").performClick()
        composeRule.onNodeWithText("Delete note?").assertIsDisplayed()
        composeRule.onNodeWithText(
            "Delete “Untitled note”? This cannot be undone.",
        ).assertIsDisplayed()
        composeRule.onNodeWithText("Delete note").performClick()

        assertEquals(1, confirmations)
    }

    @Test
    fun nonEmptyFolderDeletion_showsCountsAndRequiresExplicitAction() {
        var confirmations = 0
        composeRule.setContent {
            MaterialTheme {
                LibraryScreen(
                    state = LibraryUiState(
                        isLoading = false,
                        pendingDeletion = FolderDeletionSummary(
                            folderId = "courses",
                            folderName = "Courses",
                            noteCount = 3,
                            subfolderCount = 2,
                        ),
                    ),
                    onCreateNote = {},
                    onCreateFolder = {},
                    onOpenFolder = {},
                    onNavigateUp = {},
                    onOpenDocument = {},
                    onRenameDocument = { _, _ -> },
                    onMoveDocument = { _, _ -> },
                    onDeleteDocument = {},
                    onConfirmDocumentDeletion = {},
                    onDismissDocumentDeletion = {},
                    onDeleteFolder = {},
                    onConfirmFolderDeletion = { confirmations += 1 },
                    onDismissFolderDeletion = {},
                    onRetry = {},
                    onAbout = {},
                )
            }
        }

        composeRule.onNodeWithText("Delete non-empty folder?").assertIsDisplayed()
        composeRule.onNodeWithText(
            "Delete “Courses” and everything inside? It contains 3 notes and 2 subfolders. " +
                "This cannot be undone.",
        ).assertIsDisplayed()
        composeRule.onNodeWithText("Delete everything").performClick()

        assertEquals(1, confirmations)
    }

    @Test
    fun folderDestinations_includeReadableNestedPaths() {
        val folders = listOf(
            LibraryFolder("courses", "Courses", null, 0),
            LibraryFolder("physics", "Physics", "courses", 0),
        )

        assertEquals(
            listOf("Courses", "Courses / Physics"),
            folderDestinations(folders).map { it.second },
        )
    }

    private fun stateWithNote() = LibraryUiState(
        isLoading = false,
        documents = listOf(
            LibraryDocument(
                summary = DocumentSummary("note-id", "Untitled note", 2, 10),
                folderId = null,
            ),
        ),
    )
}
