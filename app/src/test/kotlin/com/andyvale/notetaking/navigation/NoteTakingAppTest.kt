package com.andyvale.notetaking.navigation

import android.app.Application
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.andyvale.notetaking.ui.theme.NoteTakingTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35])
class NoteTakingAppTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun foundationScreen_disclosesThatEditingIsNotImplemented() {
        composeRule.setContent {
            NoteTakingTheme {
                NoteTakingApp()
            }
        }

        composeRule
            .onNodeWithText("This foundation build does not create or edit notes yet.")
            .assertIsDisplayed()
    }

    @Test
    fun aboutDestination_navigatesBackToLibrary() {
        composeRule.setContent {
            NoteTakingTheme {
                NoteTakingApp()
            }
        }

        composeRule.onNodeWithText("About this build").performClick()
        composeRule.onNodeWithText("Foundation build").assertIsDisplayed()

        composeRule.onNodeWithText("Back").performClick()
        composeRule.onNodeWithText("Your library will appear here").assertIsDisplayed()
    }
}
