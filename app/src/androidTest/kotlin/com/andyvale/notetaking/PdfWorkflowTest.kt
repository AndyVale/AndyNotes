package com.andyvale.notetaking

import android.content.ContentValues
import android.provider.MediaStore
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import com.andyvale.notetaking.core.contracts.*
import com.andyvale.notetaking.core.document.*
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import java.io.File
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/** Real private assets/repository + native workers, with invented app-owned Downloads only. */
@HiltAndroidTest
class PdfWorkflowTest {
    @get:Rule(order=0) val hilt=HiltAndroidRule(this)
    @get:Rule(order=1) val compose=createAndroidComposeRule<MainActivity>()
    @javax.inject.Inject lateinit var transfer:PdfTransfer
    @javax.inject.Inject lateinit var repository:DocumentRepository
    @javax.inject.Inject lateinit var assets:AssetStore
    private val instrumentation=InstrumentationRegistry.getInstrumentation()
    private val context get()=instrumentation.targetContext
    private val created=mutableListOf<android.net.Uri>()
    @Before fun inject() { hilt.inject() }
    private fun documentUri(label:String):android.net.Uri {
        val values=ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME,"NoteTaking-PDF-$label-${System.nanoTime()}.pdf")
            put(MediaStore.MediaColumns.MIME_TYPE,"application/pdf")
            put(MediaStore.MediaColumns.RELATIVE_PATH,"Download/NoteTaking PDF Tests")
        }
        return checkNotNull(context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI,values)).also { created+=it }
    }
    private fun fixture(name:String):android.net.Uri {
        val uri=documentUri(name.removeSuffix(".pdf"))
        instrumentation.context.assets.open(name).use { input -> context.contentResolver.openOutputStream(uri)!!.use { input.copyTo(it) } }
        return uri
    }
    private inline fun android.graphics.Bitmap.useBitmap(block:(android.graphics.Bitmap)->Unit) { try { block(this) } finally { recycle() } }
    private fun checkAccepted(result:CommandSubmission) { assertTrue(result.toString(),result is CommandSubmission.Accepted) }

    @Test fun importAnnotateEraseTransformExportReimportAndShowRealControls() {
        var importedId:String?=null;var reopenedId:String?=null
        try {
            runBlocking {
                withContext(Dispatchers.IO) {
                    val source=fixture("static.pdf")
                    val imported=transfer.importPdf(source.toString(),null) {} as PdfImportOutcome.Imported
                    importedId=imported.documentId
                    val session=(repository.openDocument(imported.documentId) as OpenDocumentOutcome.Opened).session
                    val original=session.state.value.document
                    assertEquals(5,original.pages.size)
                    val page=original.pages.first()
                    val pdf=page.background as PageBackground.Pdf
                    assertEquals(595.2756,pdf.geometry.widthPoints,0.0001)
                    val before=assets.openPdf(pdf.asset).use { java.security.MessageDigest.getInstance("SHA-256").digest(it.readBytes()) }
                    // External source access disappears; managed original remains usable.
                    context.contentResolver.delete(source,null,null);created.remove(source)
                    val stroke=DocumentElement.InkStroke("pdf-test-stroke",InkBrush(InkBrushFamily.PRESSURE_PEN,0x804B32BAL,9f,0.1f),
                        listOf(StrokeSample(70f,180f,0,0.1f),StrokeSample(120f,200f,20,0.7f),StrokeSample(170f,180f,40,1f)),0)
                    checkAccepted(session.submit(DocumentCommand.AddStroke("pdf-add",page.id,page.layers.first().id,stroke)))
                    checkAccepted(session.submit(DocumentCommand.EraseStrokes("pdf-erase",page.id,page.layers.first().id,setOf(stroke.id))))
                    checkAccepted(session.undo())
                    val moved=stroke.copy(samples=stroke.samples.map { it.copy(xPoints=it.xPoints+12f) })
                    checkAccepted(session.submit(DocumentCommand.EditStrokes("pdf-transform",page.id,mapOf(stroke.id to stroke),mapOf(stroke.id to moved))))
                    val paper=NotePage("pdf-paper",420f,595f,PageBackground.Ruled(),listOf(NoteLayer("pdf-paper-layer",emptyList())))
                    checkAccepted(session.submit(DocumentCommand.AddPage("pdf-plus",page.id,paper)))
                    checkAccepted(session.submit(DocumentCommand.AddStroke("pdf-paper-ink",paper.id,paper.layers.first().id,stroke.copy(id="paper-stroke"))))
                    checkAccepted(session.submit(DocumentCommand.DeletePage("pdf-delete",original.pages.last().id)))
                    checkAccepted(session.undo())
                    val destination=documentUri("round-trip")
                    assertEquals(PdfExportOutcome.Exported,transfer.exportPdf(original.id,destination.toString()) {})
                    val evidence=File(context.cacheDir,"pdf-workflow").apply { mkdirs() }
                    context.contentResolver.openInputStream(destination)!!.use { input -> File(evidence,"annotated-mixed.pdf").outputStream().use { input.copyTo(it) } }
                    val reopened=transfer.importPdf(destination.toString(),null) {} as PdfImportOutcome.Imported
                    reopenedId=reopened.documentId
                    val reimported=(repository.openDocument(reopened.documentId) as OpenDocumentOutcome.Opened).session.state.value.document
                    assertEquals(6,reimported.pages.size)
                    val text= (compose.activity.pdfPages).text(reimported.pages.first().background as PageBackground.Pdf)
                    val plain=buildString { text.glyphs.forEach { appendCodePoint(it.codePoint) } }
                    assertTrue(plain.contains("Selectable PDF text remains text."))
                    assertTrue(plain.contains("😀"))
                    assertEquals(420.0,(reimported.pages[1].background as PageBackground.Pdf).geometry.widthPoints,0.0)
                    val after=assets.openPdf(pdf.asset).use { java.security.MessageDigest.getInstance("SHA-256").digest(it.readBytes()) }
                    assertArrayEquals(before,after)
                    val layered=documentUri("with-annotations")
                    assertEquals(PdfExportOutcome.Exported,transfer.exportPdf(original.id,layered.toString(),PdfExportMode.WITH_ANNOTATIONS) {})
                    context.contentResolver.openInputStream(layered)!!.use { input -> File(evidence,"with-annotations.pdf").outputStream().use { input.copyTo(it) } }
                    val second=documentUri("repeat")
                    assertEquals(PdfExportOutcome.Exported,transfer.exportPdf(original.id,second.toString()) {})
                    context.contentResolver.openInputStream(second)!!.use { input -> File(evidence,"annotated-mixed-repeat.pdf").outputStream().use { input.copyTo(it) } }
                }
            }
            compose.waitUntil(10000) { compose.onAllNodesWithTag("library_grid").fetchSemanticsNodes().isNotEmpty() }
            val id=checkNotNull(importedId)
            val title=repository.libraryState.value.documents.first { it.summary.id==id }.summary.title
            val open=hasContentDescription("Open note $title")
            compose.onNodeWithTag("library_grid").performScrollToNode(open)
            compose.onNode(open).performClick()
            compose.waitUntil(10000) { compose.onAllNodesWithTag("text_tool").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithTag("text_tool").assertIsDisplayed().performClick()
            compose.onNodeWithTag("text_tool").assertIsSelected()
            instrumentation.uiAutomation.waitForIdle(500,5000)
            checkNotNull(instrumentation.uiAutomation.takeScreenshot()).useBitmap { bitmap ->
                File(context.cacheDir,"pdf-workflow/editor-window.png").outputStream().use { bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG,100,it) }
            }
            compose.onNodeWithTag("editor_overflow").performClick()
            compose.onNodeWithTag("export_pdf").assertIsDisplayed()
            compose.onNodeWithTag("export_pdf_annotations").assertIsDisplayed()
        } finally {
            runBlocking { withContext(Dispatchers.IO) {
                importedId?.let { repository.deleteDocument(it) };reopenedId?.let { repository.deleteDocument(it) }
                created.forEach { context.contentResolver.delete(it,null,null) }
            } }
        }
    }

    @Test fun canceledImportDoesNotPublishAndMissingAssetFailsExport(): Unit = runBlocking {
        var noteId:String?=null
        try {
            withContext(Dispatchers.IO) {
                val before=repository.libraryState.value.documents.map { it.summary.id }.toSet()
                val source=fixture("static.pdf")
                try {
                    transfer.importPdf(source.toString(),null) { progress ->
                        if(progress.message.startsWith("Checking")) throw CancellationException("Synthetic cancellation")
                    }
                    fail("Import cancellation was swallowed")
                } catch(_:CancellationException) { }
                assertEquals(before,repository.libraryState.value.documents.map { it.summary.id }.toSet())
                val imported=transfer.importPdf(source.toString(),null) {} as PdfImportOutcome.Imported
                noteId=imported.documentId
                val page=(repository.openDocument(imported.documentId) as OpenDocumentOutcome.Opened).session.state.value.document.pages.first()
                assets.deleteDocumentAssets(imported.documentId)
                assertTrue(transfer.exportPdf(imported.documentId,documentUri("missing-asset").toString()) {} is PdfExportOutcome.Failed)
                try {
                    compose.activity.pdfPages.render(page.background as PageBackground.Pdf)
                    fail("Missing PDF became a blank background")
                } catch(_:IllegalStateException) { }
            }
        } finally {
            withContext(Dispatchers.IO) { noteId?.let { repository.deleteDocument(it) };created.forEach { context.contentResolver.delete(it,null,null) } }
        }
    }

    @Test fun paperOnlyNoteExportsAndRejectedPdfDoesNotPublishANote(): Unit = runBlocking {
        var noteId:String?=null
        try {
            withContext(Dispatchers.IO) {
                val before=repository.libraryState.value.documents.size
                val bad=fixture("encrypted-empty-password.pdf")
                assertTrue(transfer.importPdf(bad.toString(),null) {} is PdfImportOutcome.Failed)
                assertEquals(before,repository.libraryState.value.documents.size)
                val createdNote=repository.createBlankDocument("PDF paper export test") as CreateDocumentOutcome.Created
                noteId=createdNote.documentId
                val destination=documentUri("paper-only")
                assertEquals(PdfExportOutcome.Exported,transfer.exportPdf(createdNote.documentId,destination.toString()) {})
                val evidence=File(context.cacheDir,"pdf-workflow").apply { mkdirs() }
                context.contentResolver.openInputStream(destination)!!.use { input -> File(evidence,"paper-only.pdf").outputStream().use { input.copyTo(it) } }
            }
        } finally {
            withContext(Dispatchers.IO) { noteId?.let { repository.deleteDocument(it) };created.forEach { context.contentResolver.delete(it,null,null) } }
        }
    }
}
