package com.andyvale.notetaking

import android.content.ContentValues
import android.provider.MediaStore
import android.view.View
import android.view.ViewGroup
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import com.andyvale.notetaking.core.contracts.*
import com.andyvale.notetaking.core.document.*
import com.andyvale.notetaking.engine.ink.InkEditorView
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/** Real confirmation/draft/auto-apply flow, confined to the separately installed proof application. */
@HiltAndroidTest
class XoppUiTest {
    @get:Rule(order=0) val hilt=HiltAndroidRule(this)
    @get:Rule(order=1) val compose=createAndroidComposeRule<MainActivity>()
    @javax.inject.Inject lateinit var importer:FileImport
    @javax.inject.Inject lateinit var repository:DocumentRepository
    private val instrumentation=InstrumentationRegistry.getInstrumentation()
    private val context get()=instrumentation.targetContext
    @Before fun inject() { assertTrue(context.packageName.endsWith(".xoppproof"));hilt.inject() }
    private fun View.ink():InkEditorView? = when(this) {
        is InkEditorView -> this
        is ViewGroup -> (0 until childCount).firstNotNullOfOrNull { getChildAt(it).ink() }
        else -> null
    }
    private fun ink()=checkNotNull(compose.activity.window.decorView.ink())
    @Test fun nativeFormulaRequiresConfirmationKeepsOriginalUntilApplyAndSupportsUndo() {
        var id:String?=null;var uri:android.net.Uri?=null
        try {
            val values=ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME,"formula-authored.xopp")
                put(MediaStore.MediaColumns.MIME_TYPE,"application/octet-stream")
                put(MediaStore.MediaColumns.RELATIVE_PATH,"Download/NoteTaking XOPP UI/${java.util.UUID.randomUUID()}")
            }
            uri=checkNotNull(context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI,values))
            instrumentation.context.assets.open("formula-authored.xopp").use { input -> context.contentResolver.openOutputStream(uri)!!.use { input.copyTo(it) } }
            val imported=runBlocking(Dispatchers.IO) { importer.importFiles(listOf(uri.toString()),null) {} }
            assertTrue(imported.toString(),imported is PdfImportOutcome.Imported)
            id=(imported as PdfImportOutcome.Imported).documentId
            val session=runBlocking { (repository.openDocument(id) as OpenDocumentOutcome.Opened).session }
            val original=session.state.value.document.pages.single().layers.single().elements.single() as DocumentElement.NativeGraphic
            compose.waitUntil(10000) { compose.onAllNodesWithText("formula-authored").fetchSemanticsNodes().isNotEmpty() }
            val open=hasContentDescription("Open note formula-authored")
            compose.onNodeWithTag("library_grid").performScrollToNode(open)
            compose.onNode(open).performClick()
            compose.waitUntil(20000) { compose.activity.window.decorView.ink()!=null }
            compose.runOnIdle { ink().onConvertFormulaRequested(original) }
            compose.onNodeWithTag("confirm_formula_conversion").assertIsDisplayed().performClick()
            compose.waitUntil(20000) { compose.activity.window.decorView.ink()?.textDraft?.formulaConversion!=null }
            assertEquals(original,session.state.value.document.pages.single().layers.single().elements.single())
            val changed="\$\$\n\\frac{1}{3}+x^2\n\$\$"
            compose.runOnIdle { val view=ink();view.onTextDraftChanged(checkNotNull(view.textDraft).copy(text=changed,selectionStart=4,selectionEnd=4)) }
            compose.waitUntil(20000) { compose.activity.window.decorView.ink()?.textDraft?.text==changed }
            compose.runOnIdle { ink().afterPendingTextEdits { ink().onFinishTextRequested() } }
            compose.waitUntil(20000) { session.state.value.document.pages.single().layers.single().elements.singleOrNull() is DocumentElement.TextElement }
            val converted=session.state.value.document.pages.single().layers.single().elements.single() as DocumentElement.TextElement
            assertEquals(changed,converted.text);assertEquals(TextContentType.MARKDOWN,converted.contentType)
            assertEquals(original.xPoints,converted.xPoints,0f);assertEquals(original.yPoints,converted.yPoints,0f)
            compose.runOnIdle { assertTrue(session.undo() is CommandSubmission.Accepted) }
            compose.waitUntil(20000) { session.state.value.document.pages.single().layers.single().elements.singleOrNull() is DocumentElement.NativeGraphic }
            assertEquals(original,session.state.value.document.pages.single().layers.single().elements.single())
        } finally {
            id?.let { note -> runBlocking { repository.deleteDocument(note) } }
            uri?.let { context.contentResolver.delete(it,null,null) }
        }
    }
}
