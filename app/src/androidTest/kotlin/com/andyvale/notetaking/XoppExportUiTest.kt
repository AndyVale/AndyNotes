package com.andyvale.notetaking

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import com.andyvale.notetaking.core.contracts.*
import com.andyvale.notetaking.core.document.*
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/** Real destination warning and system picker cancellation; isolated export proof data only. */
@HiltAndroidTest
class XoppExportUiTest {
    @get:Rule(order=0) val hilt=HiltAndroidRule(this)
    @get:Rule(order=1) val compose=createAndroidComposeRule<MainActivity>()
    @javax.inject.Inject lateinit var repository:DocumentRepository
    @Before fun inject() {
        check(InstrumentationRegistry.getInstrumentation().targetContext.packageName.endsWith(".xoppexportproof"))
        hilt.inject()
    }
    @Test fun standaloneWarningPrecedesPickerAndCanceledDirectoryPickerReturnsToEditor() {
        val id=java.util.UUID.randomUUID().toString();val title="Export UI "+id.take(8)
        val document=DocumentFactory.blankA4(id,"page","layer",0).copy(title=title)
        runBlocking { assertTrue(repository.importDocument(document,null) is CreateDocumentOutcome.Created) }
        val open=hasContentDescription("Open note $title")
        compose.waitUntil(10000) { compose.onAllNodesWithTag("library_grid").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("library_grid").performScrollToNode(open)
        compose.onNode(open).performClick()
        compose.onNodeWithTag("editor_overflow").performClick()
        compose.onNodeWithTag("export_xopp").performClick()
        compose.waitUntil(20000) { compose.onAllNodesWithTag("xopp_standalone").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("xopp_standalone").performClick()
        compose.onNodeWithTag("confirm_xopp_standalone").assertIsDisplayed()
        androidx.test.espresso.Espresso.pressBack()
        compose.onNodeWithTag("xopp_directory").assertIsDisplayed().performClick()
        // DocumentsUI is a separate activity. Cancel through Android's back dispatch.
        val automation=InstrumentationRegistry.getInstrumentation().uiAutomation
        val deadline=android.os.SystemClock.uptimeMillis()+10000
        while(automation.rootInActiveWindow?.packageName?.toString()?.contains("documentsui")!=true) {
            check(android.os.SystemClock.uptimeMillis()<deadline) { "System directory picker did not open" }
            Thread.sleep(100)
        }
        assertTrue(automation.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK))
        compose.waitUntil(10000) { compose.onAllNodesWithTag("editor_overflow").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("editor_overflow").assertIsDisplayed()
        compose.onNodeWithTag("xopp_directory").assertDoesNotExist()
    }
}
