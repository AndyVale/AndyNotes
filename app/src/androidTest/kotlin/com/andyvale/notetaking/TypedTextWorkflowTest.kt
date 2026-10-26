package com.andyvale.notetaking

import android.content.pm.ActivityInfo
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import com.andyvale.notetaking.core.contracts.*
import com.andyvale.notetaking.core.document.*
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

/** Real editor + keyboard; only the uniquely named synthetic note is removed. */
@HiltAndroidTest
class TypedTextWorkflowTest {
    @get:Rule(order=0) val hilt=HiltAndroidRule(this)
    @get:Rule(order=1) val compose=createAndroidComposeRule<MainActivity>()
    @javax.inject.Inject lateinit var repository:DocumentRepository
    private val instrumentation=InstrumentationRegistry.getInstrumentation()
    private var previousRotation:String?=null
    private fun shell(command:String):String = android.os.ParcelFileDescriptor.AutoCloseInputStream(
        instrumentation.uiAutomation.executeShellCommand(command)).bufferedReader().use { it.readText().trim() }
    private fun orient(orientation:Int) {
        if(android.os.Build.VERSION.SDK_INT>=36 && compose.activity.resources.configuration.smallestScreenWidthDp>=600) {
            // Android 16 large screens intentionally ignore Activity orientation requests.
            if(previousRotation==null)previousRotation=shell("wm user-rotation").also { check(it.matches(Regex("(free|lock)( [0-3])?"))) }
            shell("wm user-rotation lock ${if(orientation==ActivityInfo.SCREEN_ORIENTATION_PORTRAIT)0 else 1}")
        } else instrumentation.runOnMainSync { compose.activity.requestedOrientation=orientation }
    }
    @org.junit.After fun restoreDisplayRotation() { previousRotation?.let { shell("wm user-rotation $it") } }
    private fun View.field():EditText? = when(this) {
        is EditText -> takeIf { isShown && contentDescription=="Write text" }
        is ViewGroup -> (0 until childCount).firstNotNullOfOrNull { getChildAt(it).field() }
        else -> null
    }
    private fun field():EditText = checkNotNull(compose.activity.window.decorView.field())
    private fun capture(name:String) {
        instrumentation.uiAutomation.waitForIdle(500,5000)
        val image=checkNotNull(instrumentation.uiAutomation.takeScreenshot())
        try {
            val directory=java.io.File(instrumentation.targetContext.cacheDir,"typed-ui").apply { mkdirs() }
            java.io.File(directory,"$name.png").outputStream().use { image.compress(android.graphics.Bitmap.CompressFormat.PNG,100,it) }
        } finally { image.recycle() }
    }
    @Test fun cleanupAbortedTypingFixtures():Unit = runBlocking(Dispatchers.IO) {
        hilt.inject();repository.refresh()
        val fixtures=repository.libraryState.value.documents.filter {
            it.summary.title.matches(Regex("Synthetic typed text [0-9]{10,}"))
        }
        for(entry in fixtures) {
            val opened=repository.openDocument(entry.summary.id) as? OpenDocumentOutcome.Opened ?: continue
            val page=opened.session.state.value.document.pages.singleOrNull() ?: continue
            if(page.background!=PageBackground.Blank || page.layers.size!=1)continue
            val elements=page.layers.single().elements
            // Never remove ink, PDF assets or non-fixture text, even with a matching title.
            if(elements.all { it is DocumentElement.TextElement && it.text=="Multiline café αβ\nSecond line" })
                repository.deleteDocument(entry.summary.id)
        }
    }
    @Test fun onPageTypingRotationDoneUndoAndCancel():Unit = runBlocking {
        hilt.inject()
        orient(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT)
        compose.waitUntil(10000) { compose.activity.resources.configuration.orientation==android.content.res.Configuration.ORIENTATION_PORTRAIT }
        val title="Synthetic typed text ${System.nanoTime()}"
        val created=repository.createBlankDocument(title) as CreateDocumentOutcome.Created
        val session=(repository.openDocument(created.documentId) as OpenDocumentOutcome.Opened).session
        try {
            compose.waitUntil(10000) { compose.onAllNodesWithTag("library_grid").fetchSemanticsNodes().isNotEmpty() }
            val open=hasContentDescription("Open note $title")
            compose.onNodeWithTag("library_grid").performScrollToNode(open)
            compose.onNode(open).performClick()
            compose.waitUntil(10000) { compose.onAllNodesWithTag("writing_tool").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithTag("text_tool").assertExists()
            compose.onNodeWithTag("writing_tool").performTouchInput { longClick() }
            compose.onNodeWithTag("writing_font_mono").performClick()
            compose.onNodeWithTag("writing_bold").performClick()
            compose.onNodeWithTag("writing_size").performClick()
            compose.onNodeWithTag("writing_size_input").performTextReplacement("18.5")
            compose.onNodeWithTag("writing_size_apply").performClick()
            compose.onNodeWithTag("writing_tool").performClick()
            compose.onNodeWithTag("ink_surface").performTouchInput { click(center) }
            compose.waitUntil(5000) { compose.onAllNodesWithTag("text_draft_bar").fetchSemanticsNodes().isNotEmpty() }
            val before=session.state.value.document.revision
            instrumentation.runOnMainSync {
                val edit=field();assertTrue(edit.hasFocus())
                checkNotNull(edit.onCreateInputConnection(EditorInfo())).commitText("Multiline café αβ\nSecond line",1)
                edit.setSelection(5)
                checkNotNull(edit.onCreateInputConnection(EditorInfo())).setComposingRegion(0,5)
            }
            compose.waitForIdle()
            assertEquals(before,session.state.value.document.revision)
            capture("portrait-keyboard")
            orient(ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE)
            compose.waitUntil(10000) { compose.activity.resources.configuration.orientation==android.content.res.Configuration.ORIENTATION_LANDSCAPE &&
                compose.activity.window.decorView.field()?.text?.toString()=="Multiline café αβ\nSecond line" }
            instrumentation.runOnMainSync {
                assertEquals(5,field().selectionStart)
                val start=android.view.inputmethod.BaseInputConnection.getComposingSpanStart(field().text)
                val end=android.view.inputmethod.BaseInputConnection.getComposingSpanEnd(field().text)
                // A keyboard may explicitly finish composition on Activity recreation.
                assertTrue((start==0 && end==5) || (start == -1 && end == -1))
            }
            compose.waitUntil(10000) { compose.onNodeWithTag("editor_canvas").fetchSemanticsNode().boundsInRoot.height>80f }
            capture("landscape-keyboard")
            compose.onNodeWithTag("text_done").assertIsDisplayed().performClick()
            try {
                compose.waitUntil(10000) { session.state.value.document.pages.single().layers.single().elements.any { it is DocumentElement.TextElement } }
            } catch(error:androidx.compose.ui.test.ComposeTimeoutException) {
                capture("apply-failed")
                val errors=compose.onAllNodesWithTag("text_error").fetchSemanticsNodes().map { it.config[androidx.compose.ui.semantics.SemanticsProperties.Text] }
                throw AssertionError("Typed-text apply failed: $errors",error)
            }
            val text=session.state.value.document.pages.single().layers.single().elements.single() as DocumentElement.TextElement
            assertEquals("Multiline café αβ\nSecond line",text.text)
            assertEquals(TextFont.MONO,text.style.font);assertTrue(text.style.bold);assertEquals(18.5f,text.style.sizePoints,0f)
            compose.onNodeWithTag("undo").performClick()
            compose.waitUntil(5000) { session.state.value.document.pages.single().layers.single().elements.isEmpty() }
            compose.onNodeWithTag("redo").performClick()
            compose.waitUntil(5000) { session.state.value.document.pages.single().layers.single().elements.size==1 }
            compose.onNodeWithTag("writing_tool").performClick()
            compose.onNodeWithTag("ink_surface").performTouchInput { click(center+androidx.compose.ui.geometry.Offset(20f,8f)) }
            compose.waitUntil(5000) { compose.onAllNodesWithTag("text_cancel").fetchSemanticsNodes().isNotEmpty() }
            instrumentation.runOnMainSync { checkNotNull(field().onCreateInputConnection(EditorInfo())).commitText("Discard this",1) }
            compose.onNodeWithTag("text_cancel").performClick()
            assertEquals(listOf(text),session.state.value.document.pages.single().layers.single().elements)
            compose.waitUntil(10000) { session.state.value.durableRevision==session.state.value.document.revision }
        } finally {
            instrumentation.runOnMainSync { compose.activity.requestedOrientation=ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED }
            repository.deleteDocument(created.documentId)
        }
    }
}
