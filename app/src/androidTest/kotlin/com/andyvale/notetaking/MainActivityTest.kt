package com.andyvale.notetaking

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.espresso.Espresso.pressBack
import androidx.test.ext.junit.runners.AndroidJUnit4
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@HiltAndroidTest
@RunWith(AndroidJUnit4::class)
class MainActivityTest {
    @get:Rule(order = 0)
    val hiltRule = HiltAndroidRule(this)

    @get:Rule(order = 1)
    val composeRule = createAndroidComposeRule<MainActivity>()

    @Before
    fun setUp() {
        hiltRule.inject()
    }

    @Test
    fun appLaunchesWithPrivateLibrary() {
        composeRule
            .onNodeWithText("Notes")
            .assertIsDisplayed()
    }

    @Test
    fun navigationStateSurvivesActivityRecreation() {
        composeRule.onNodeWithText("About").performClick()
        composeRule.onNodeWithText("About this build").assertIsDisplayed()

        composeRule.activityRule.scenario.recreate()

        composeRule.onNodeWithText("About this build").assertIsDisplayed()
    }

    @Test
    fun createBlankNote_closeAndReopen() {
        composeRule.onNodeWithText("New note").performClick()
        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithText("Pen").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Saved · revision 0").assertIsDisplayed()

        composeRule.onNodeWithText("Back").performClick()
        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithText("Untitled note").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onAllNodesWithText("Open")[0].performClick()

        composeRule.onNodeWithText("Pen").assertIsDisplayed()
        composeRule.onNodeWithText("Saved · revision 0").assertIsDisplayed()
    }

    @Test
    fun createFolder_openAndNavigateBack() {
        val folderName = "Device folder ${System.nanoTime()}"
        composeRule.onNodeWithText("New folder").performClick()
        composeRule.onNode(hasSetTextAction()).performTextInput(folderName)
        composeRule.onNodeWithText("Create").performClick()
        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithText(folderName).fetchSemanticsNodes().isNotEmpty()
        }

        composeRule.onNodeWithText(folderName).performClick()
        composeRule.onNodeWithText("Up").assertIsDisplayed()

        pressBack()

        composeRule.onNodeWithText("Notes").assertIsDisplayed()
    }

    @Test
    fun createNote_deleteWithConfirmation() {
        val initialNoteCount = composeRule.onAllNodesWithTag("delete_note")
            .fetchSemanticsNodes().size
        composeRule.onNodeWithText("New note").performClick()
        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithText("Pen").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Back").performClick()
        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithTag("delete_note").fetchSemanticsNodes().size ==
                initialNoteCount + 1
        }

        composeRule.onAllNodesWithTag("delete_note")[0].performClick()
        composeRule.onNodeWithText("Delete note?").assertIsDisplayed()
        composeRule.onNodeWithText("Delete note").performClick()

        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithTag("delete_note").fetchSemanticsNodes().size ==
                initialNoteCount
        }
    }

    @Test
    fun addPage_changePaper_deleteUndoAndReopen() {
        composeRule.onNodeWithText("New note").performClick()
        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithText("Page 1 of 1").fetchSemanticsNodes().isNotEmpty()
        }

        composeRule.onNodeWithTag("add_page").performClick()
        composeRule.onNodeWithText("Page 2 of 2").assertIsDisplayed()
        composeRule.onNodeWithText("Squares").performClick()
        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithText("Saved · revision 2").fetchSemanticsNodes().isNotEmpty()
        }

        composeRule.onNodeWithTag("delete_page").performClick()
        composeRule.onNodeWithText("Page 1 of 1").assertIsDisplayed()
        composeRule.onNodeWithTag("undo").performClick()
        composeRule.onNodeWithText("Page 2 of 2").assertIsDisplayed()
        composeRule.onNodeWithText("Squares").assertIsSelected()
        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithText("Saved · revision 4").fetchSemanticsNodes().isNotEmpty()
        }

        composeRule.onNodeWithText("Back").performClick()
        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithText("Open").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onAllNodesWithText("Open")[0].performClick()
        composeRule.onNodeWithText("Page 1 of 2").assertIsDisplayed()
        composeRule.onNodeWithText("Next").performClick()
        composeRule.onNodeWithText("Squares").assertIsSelected()
    }
}
