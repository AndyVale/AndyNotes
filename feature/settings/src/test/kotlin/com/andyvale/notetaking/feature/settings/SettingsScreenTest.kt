package com.andyvale.notetaking.feature.settings

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import com.andyvale.notetaking.core.contracts.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class) @Config(application=Application::class,sdk=[35])
class SettingsScreenTest {
    @get:Rule val compose=createComposeRule()
    @Test fun visualizationOffersAccessibleExclusiveChoicesAlongsidePenSettings() {
        val state=mutableStateOf(PageVisualizationState())
        compose.setContent { MaterialTheme {
            SettingsScreen(PenShortcutPreferences(isLoading=false),emptyList(),null,{}, {_,_->}, {_,_->}, {}, {}, {}, {}, {},
                visualization=state.value,onVisualization={state.value=state.value.copy(mode=it)})
        } }
        compose.onNodeWithTag("visualization_SINGLE_PAGE").assertIsSelected()
        compose.onNodeWithTag("visualization_SCROLL_PAGES").performClick().assertIsSelected()
        compose.onNodeWithTag("visualization_SINGLE_PAGE").assertIsNotSelected()
        compose.onNodeWithText("Pen buttons").assertIsDisplayed()
    }
    @Test fun identifyDialogHasAnIsolatedPadAndCancelDoesNotSave() {
        val identification=mutableStateOf<PenIdentification?>(null)
        var saves=0
        compose.setContent { MaterialTheme {
            SettingsScreen(PenShortcutPreferences(isLoading=false),listOf(DetectedPenDevice("device","Pen")),identification.value,
                {},{d,n -> identification.value=PenIdentification(d,n)},{_,_->}, {}, {identification.value=null}, {}, {saves++}, {})
        } }
        compose.onNodeWithText("Identify the buttons before enabling shortcuts.").assertIsDisplayed()
        compose.onNodeWithTag("identify_pen").performClick()
        compose.onNodeWithTag("pen_test_area").assertIsDisplayed()
        compose.onNodeWithTag("save_pen_buttons").assertIsNotEnabled()
        compose.onNodeWithText("Cancel").performClick()
        compose.onNodeWithTag("identify_dialog").assertDoesNotExist()
        assertEquals(0,saves)
    }
    @Test fun bindingsExposeIndependentModeAndScopeChoices() {
        val profile=PenDeviceProfile("device","Pen",listOf(PenButtonBinding("button:32","lower",PenButtonAction.CURRENT_ERASER)))
        val state=mutableStateOf(PenShortcutPreferences(listOf(profile),false))
        compose.setContent { MaterialTheme {
            SettingsScreen(state.value,listOf(DetectedPenDevice("device","Pen")),null,{}, {_,_->},
                {p,b -> state.value=state.value.copy(profiles=listOf(p.copy(buttons=listOf(b))))}, {}, {}, {}, {}, {})
        } }
        compose.onNodeWithText("Activation: While held ▾").performScrollTo().performClick()
        compose.onNodeWithText("Toggle; press again to return").performClick()
        assertEquals(PenButtonMode.TOGGLE,state.value.profiles.single().buttons.single().mode)
        compose.onNodeWithText("Available with: Pen only ▾").performScrollTo().performClick()
        compose.onNodeWithText("All tools").performClick()
        assertEquals(PenButtonScope.ALL_TOOLS,state.value.profiles.single().buttons.single().scope)
    }
}
