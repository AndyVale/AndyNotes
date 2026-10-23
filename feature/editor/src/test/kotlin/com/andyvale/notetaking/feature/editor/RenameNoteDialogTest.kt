package com.andyvale.notetaking.feature.editor

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.text.TextRange
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application=Application::class,sdk=[35])
class RenameNoteDialogTest {
    @get:Rule val rule=createComposeRule()
    @Test fun draftPreservesCursorAndDialogPositionAndRequiresVisibleName() {
        var confirmed=""
        rule.setContent { MaterialTheme { RenameNoteDialog("Original",{}, { confirmed=it }) } }
        val top=rule.onNodeWithTag("rename_note_dialog").fetchSemanticsNode().boundsInRoot.top
        rule.onNodeWithTag("rename_note_field").performTextReplacement("Draft")
        rule.onNodeWithTag("rename_note_field").performTextInputSelection(TextRange(0))
        rule.onNodeWithTag("rename_note_field").performTextInput("My ")
        rule.onNodeWithTag("rename_note_field").assertTextContains("My Draft")
        assertEquals(top,rule.onNodeWithTag("rename_note_dialog").fetchSemanticsNode().boundsInRoot.top)
        rule.onNodeWithTag("confirm_rename_note").performClick()
        assertEquals("My Draft",confirmed)
        rule.onNodeWithTag("rename_note_field").performTextReplacement("   ")
        rule.onNodeWithTag("confirm_rename_note").assertIsNotEnabled()
    }
    @Test fun tappingOutsideDismissesButBlankSpaceInsideDoesNot() {
        var dismissed=0
        rule.setContent { MaterialTheme { RenameNoteDialog("Draft",{ dismissed++ },{}) } }
        rule.onNodeWithTag("rename_note_dialog").performTouchInput { click(topLeft+androidx.compose.ui.geometry.Offset(4f,4f)) }
        assertEquals(0,dismissed)
        rule.onNodeWithTag("rename_note_backdrop").performTouchInput { click(bottomCenter) }
        assertEquals(1,dismissed)
    }

}
