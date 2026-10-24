package com.andyvale.notetaking.feature.editor

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.click
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import com.andyvale.notetaking.core.document.DocumentFactory
import com.andyvale.notetaking.core.document.PaperSettings
import com.andyvale.notetaking.core.document.PaperSettingsTarget
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35])
class PaperSettingsDialogTest {
    @get:Rule val composeRule = createComposeRule()

    @Test fun standardAndCustomSizesValidateAndApplyOnlyToChosenTarget() {
        val applied = mutableListOf<Pair<PaperSettings, PaperSettingsTarget>>()
        val page = DocumentFactory.blankA4("doc", "page", "layer", 1).pages.single()
        composeRule.setContent { MaterialTheme {
            PaperSettingsDialog(page, null, onDismiss = {}, onApply = { settings, target -> applied += settings to target })
        } }
        composeRule.onNodeWithTag("paper_format").performClick()
        composeRule.onNodeWithTag("paper_format_A5").performClick()
        composeRule.onNodeWithTag("paper_landscape").performScrollTo().performClick()
        composeRule.onNodeWithTag("paper_landscape").assertIsSelected()
        assertEquals(0, applied.size)
        composeRule.onNodeWithTag("apply_paper_CURRENT_PAGE").performClick()
        assertEquals(210f, applied.last().first.widthPoints * 25.4f / 72f, 0.01f)
        assertEquals(148f, applied.last().first.heightPoints * 25.4f / 72f, 0.01f)
        composeRule.onNodeWithTag("paper_format").performScrollTo().performClick()
        composeRule.onNodeWithTag("paper_format_CUSTOM").performScrollTo().performClick()
        composeRule.onNodeWithTag("paper_width_mm").performScrollTo().performTextReplacement("0")
        composeRule.onNodeWithTag("apply_paper_FUTURE_PAGES").assertIsNotEnabled()
        composeRule.onNodeWithTag("paper_width_mm").performScrollTo().performTextReplacement("123.5")
        composeRule.onNodeWithTag("paper_height_mm").performScrollTo().performTextReplacement("234.5")
        composeRule.onNodeWithTag("apply_paper_FUTURE_PAGES").performClick()
        composeRule.onNodeWithTag("apply_paper_ALL_PAGES").performClick()
        assertEquals(listOf(PaperSettingsTarget.CURRENT_PAGE, PaperSettingsTarget.FUTURE_PAGES, PaperSettingsTarget.ALL_PAGES),
            applied.map { it.second })
        assertEquals(123.5f, applied.last().first.widthPoints * 25.4f / 72f, 0.01f)
        assertEquals(234.5f, applied.last().first.heightPoints * 25.4f / 72f, 0.01f)
    }
    @Test fun entirePaperTilesSelectPatternAndFormatControlReportsExpansion() {
        val applied=mutableListOf<PaperSettings>()
        val page=DocumentFactory.blankA4("doc","page","layer",1).pages.single()
        composeRule.setContent { MaterialTheme { PaperSettingsDialog(page,null,{}, onApply={ settings,_ -> applied+=settings }) } }
        composeRule.onNodeWithTag("paper_style_0").assertIsSelected()
        // Tap near the bottom of each tile, on its sheet rather than its label.
        composeRule.onNodeWithTag("paper_style_1").performTouchInput { click(bottomCenter-androidx.compose.ui.geometry.Offset(0f,5f)) }
        composeRule.onNodeWithTag("paper_style_1").assertIsSelected()
        composeRule.onNodeWithTag("apply_paper_CURRENT_PAGE").performClick()
        org.junit.Assert.assertTrue(applied.last().background is com.andyvale.notetaking.core.document.PageBackground.Ruled)
        composeRule.onNodeWithTag("paper_style_2").performClick()
        composeRule.onNodeWithTag("paper_style_2").assertIsSelected()
        composeRule.onNodeWithTag("apply_paper_FUTURE_PAGES").performClick()
        org.junit.Assert.assertTrue(applied.last().background is com.andyvale.notetaking.core.document.PageBackground.SquareGrid)
        composeRule.onNodeWithTag("paper_format").assert(androidx.compose.ui.test.SemanticsMatcher.expectValue(
            androidx.compose.ui.semantics.SemanticsProperties.StateDescription,"Collapsed"))
        composeRule.onNodeWithTag("paper_format").performClick()
        composeRule.onNodeWithTag("paper_format").assert(androidx.compose.ui.test.SemanticsMatcher.expectValue(
            androidx.compose.ui.semantics.SemanticsProperties.StateDescription,"Expanded"))
    }

}
