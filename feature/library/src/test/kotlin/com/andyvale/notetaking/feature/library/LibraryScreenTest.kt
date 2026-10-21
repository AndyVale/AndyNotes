package com.andyvale.notetaking.feature.library

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.andyvale.notetaking.core.document.DocumentSummary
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
                    state = LibraryUiState(
                        isLoading = false,
                        documents = listOf(
                            DocumentSummary("note-id", "Untitled note", 2, 10),
                        ),
                    ),
                    onCreateNote = { createCount += 1 },
                    onOpenDocument = { openedId = it },
                    onRetry = {},
                    onAbout = {},
                )
            }
        }

        composeRule.onNodeWithText("New note").assertIsDisplayed().performClick()
        composeRule.onNodeWithText("Untitled note").performClick()

        assertEquals(1, createCount)
        assertEquals("note-id", openedId)
    }
}
