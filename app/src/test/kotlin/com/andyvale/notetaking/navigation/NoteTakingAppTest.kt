package com.andyvale.notetaking.navigation

import android.app.Application
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import com.andyvale.notetaking.ui.AboutBuildScreen
import com.andyvale.notetaking.ui.theme.NoteTakingTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35])
class AboutBuildScreenTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun aboutScreen_describesImplementedNoteBoundary() {
        composeRule.setContent {
            NoteTakingTheme {
                AboutBuildScreen(onBack = {})
            }
        }

        composeRule
            .onNodeWithText(
                "creates private blank A4 notes",
                substring = true,
            )
            .assertIsDisplayed()
    }
}
