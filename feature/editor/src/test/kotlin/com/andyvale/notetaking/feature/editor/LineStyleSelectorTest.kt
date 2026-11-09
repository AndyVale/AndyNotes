package com.andyvale.notetaking.feature.editor

import android.app.Application
import androidx.compose.runtime.mutableStateOf
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import com.andyvale.notetaking.core.document.LineStyle
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application=Application::class,sdk=[35])
class LineStyleSelectorTest {
    @get:Rule val compose=createComposeRule()
    @Test fun regularMagicSelectorIsIndependentFromLineStyle() {
        val mode=mutableStateOf(com.andyvale.notetaking.core.document.PenMode.REGULAR)
        val style=mutableStateOf(LineStyle.DASHED)
        compose.setContent { MaterialTheme { androidx.compose.foundation.layout.Column {
            PenModeSelector(mode.value,true) { mode.value=it }
            PenLineStyleSelector(style.value,true) { style.value=it }
        } } }
        compose.onNodeWithText("Regular").assertIsSelected()
        compose.onNodeWithText("Magic").performClick().assertIsSelected()
        compose.onNodeWithContentDescription("Dashed line").assertIsSelected()
        compose.onNodeWithContentDescription("Dotted line").performClick().assertIsSelected()
        compose.onNodeWithText("Magic").assertIsSelected().assertHeightIsAtLeast(androidx.compose.ui.unit.Dp(48f))
    }
    @Test fun threeNamedPreviewIconsHaveIndependentSelectedStateAndTouchTargets() {
        val selected=mutableStateOf(LineStyle.CONTINUOUS)
        compose.setContent { MaterialTheme { PenLineStyleSelector(selected.value,true) { selected.value=it } } }
        compose.onNodeWithContentDescription("Continuous line").assertIsSelected()
        compose.onNodeWithContentDescription("Dashed line").performClick().assertIsSelected()
        compose.onNodeWithContentDescription("Continuous line").assertIsNotSelected()
        compose.onNodeWithContentDescription("Dotted line").performClick().assertIsSelected()
        compose.onNodeWithContentDescription("Dotted line").assertHeightIsAtLeast(androidx.compose.ui.unit.Dp(48f))
    }
}
