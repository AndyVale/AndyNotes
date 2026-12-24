package com.andyvale.notetaking

import android.content.ContentValues
import android.provider.MediaStore
import androidx.test.platform.app.InstrumentationRegistry
import com.andyvale.notetaking.core.contracts.*
import com.andyvale.notetaking.core.document.*
import com.andyvale.notetaking.engine.ink.*
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/** Run only with -PxoppProof=true. Every provider file and note is synthetic. */
@HiltAndroidTest
class XoppWorkflowTest {
    @get:Rule val hilt=HiltAndroidRule(this)
    @javax.inject.Inject lateinit var importer:FileImport
    @javax.inject.Inject lateinit var repository:DocumentRepository
    @javax.inject.Inject lateinit var assets:AssetStore
    @javax.inject.Inject lateinit var pdf:PdfTransfer
    private val instrumentation=InstrumentationRegistry.getInstrumentation()
    private val context get()=instrumentation.targetContext
    private val created=ArrayList<android.net.Uri>()
    private val path="Download/NoteTaking XOPP Proof/${java.util.UUID.randomUUID()}"
    @Before fun inject() { assertTrue("Use the separate proof application",context.packageName.endsWith(".xoppproof"));hilt.inject() }
    private fun destination(name:String):android.net.Uri {
        val values=ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME,name);put(MediaStore.MediaColumns.MIME_TYPE,if(name.endsWith(".pdf"))"application/pdf" else "application/octet-stream")
            put(MediaStore.MediaColumns.RELATIVE_PATH,path)
        }
        return checkNotNull(context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI,values)).also { created+=it }
    }
    private fun fixture(name:String):String {
        val uri=destination(name)
        instrumentation.context.assets.open(name).use { input -> context.contentResolver.openOutputStream(uri)!!.use { input.copyTo(it) } }
        return uri.toString()
    }
    private fun cleanup() { created.forEach { context.contentResolver.delete(it,null,null) } }
    private fun input(name:String,bytes:ByteArray):String {
        val uri=destination(name);context.contentResolver.openOutputStream(uri)!!.use { it.write(bytes) };return uri.toString()
    }
    private fun gzip(text:String):ByteArray=java.io.ByteArrayOutputStream().also { bytes -> java.util.zip.GZIPOutputStream(bytes).use { it.write(text.toByteArray()) } }.toByteArray()
    private fun sha(bytes:ByteArray)=MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
    private fun accepted(outcome:CommandSubmission) { assertTrue(outcome.toString(),outcome is CommandSubmission.Accepted) }

    @Test fun nativeObjectsOwnOriginalSaveTransferUndoAndRemainForFreshProcessReopen():Unit=runBlocking {
        try {
            withContext(Dispatchers.IO) {
                val outcome=importer.importFiles(listOf(fixture("native-authored.xopp")),null) {}
                assertTrue(outcome.toString(),outcome is PdfImportOutcome.Imported)
                val id=(outcome as PdfImportOutcome.Imported).documentId
                val session=(repository.openDocument(id) as OpenDocumentOutcome.Opened).session
                val original=session.state.value.document
                assertEquals(6,original.pages.size);assertEquals("Lower ink",original.pages.first().layers.first().name)
                val native=original.pages.first().layers.first().elements.filterIsInstance<DocumentElement.NativeStroke>()
                assertEquals(listOf(1.25f,3.5f,7.75f),native[1].segmentWidths)
                assertEquals(12,original.pages[1].layers.first().elements.size)
                assertTrue((original.pages[1].layers.first().elements.first() as DocumentElement.TextElement).nativeLayout)
                val source=checkNotNull(original.importedSource)
                val owned=assets.openOriginal(id,source).use { it.readBytes() }
                assertEquals(source.sha256,sha(owned))
                assertEquals(sha(instrumentation.context.assets.open("native-authored.xopp").use { it.readBytes() }),sha(owned))
                val typesetter=com.andyvale.notetaking.engine.text.TextTypesetter(context)
                val prepared=prepareInkPage(original.pages.first(),textTypesetter=typesetter,nativeGraphics=NativeGraphicRenderer(context))
                assertTrue(prepared.estimatedBytes>0)
                val from=original.pages.first();val to=original.pages[1]
                val group=from.layers.flatMap { it.elements }.filter { it is DocumentElement.NativeStroke || it is DocumentElement.NativeGraphic }.associateBy { it.id }
                accepted(session.submit(DocumentCommand.MoveElementsToPage("proof-transfer",from,to,group,10f,20f)))
                assertTrue(session.state.value.document.pages.first().layers.flatMap { it.elements }.none { it.id in group })
                assertEquals(group.size,session.state.value.document.pages[1].layers.first().elements.count { it.id in group })
                accepted(session.undo());assertEquals(original.pages,session.state.value.document.pages)
                accepted(session.redo());accepted(session.undo())
                val durable=checkNotNull(repository.durableSnapshot(id))
                assertEquals(original.pages,durable.pages)
                val evidence=File(context.cacheDir,"xopp-proof").apply { mkdirs() }
                File(evidence,"reopen-note-id.txt").writeText(id)
                for(mode in PdfExportMode.entries) {
                    val uri=destination("native-${mode.name}.pdf")
                    assertEquals(PdfExportOutcome.Exported,pdf.exportPdf(id,uri.toString(),mode) {})
                    context.contentResolver.openInputStream(uri)!!.use { input -> File(evidence,"native-${mode.name}.pdf").outputStream().use { input.copyTo(it) } }
                }
            }
        } finally { cleanup() }
    }
    @Test fun formulaCacheRetainsExactSourceTransparencyAndVectorExports():Unit=runBlocking {
        val noteIds=ArrayList<String>()
        try {
            withContext(Dispatchers.IO) {
                val outcome=importer.importFiles(listOf(fixture("formula-authored.xopp")),null) {}
                assertTrue(outcome.toString(),outcome is PdfImportOutcome.Imported)
                val id=(outcome as PdfImportOutcome.Imported).documentId;noteIds+=id
                val document=(repository.openDocument(id) as OpenDocumentOutcome.Opened).session.state.value.document
                val formula=document.pages.single().layers.single().elements.single() as DocumentElement.NativeGraphic
                assertEquals("\\frac{1}{2}+x^2",formula.source);assertEquals(NativeGraphicKind.PDF_FORMULA,formula.kind)
                val renderer=NativeGraphicRenderer(context)
                assertTrue(renderer.prepare(formula).estimatedBytes>0)
                val evidence=File(context.cacheDir,"xopp-proof").apply { mkdirs() }
                for(mode in PdfExportMode.entries) {
                    val uri=destination("formula-${mode.name}.pdf")
                    assertEquals(PdfExportOutcome.Exported,pdf.exportPdf(id,uri.toString(),mode) {})
                    context.contentResolver.openInputStream(uri)!!.use { input -> File(evidence,"formula-${mode.name}.pdf").outputStream().use { input.copyTo(it) } }
                    val imported=pdf.importPdf(uri.toString(),null) {} as PdfImportOutcome.Imported;noteIds+=imported.documentId
                    val reopened=(repository.openDocument(imported.documentId) as OpenDocumentOutcome.Opened).session.state.value.document
                    assertEquals(1,reopened.pages.size)
                }
            }
        } finally { noteIds.forEach { repository.deleteDocument(it) };cleanup() }
    }
    @Test fun missingDependenciesUnknownContentAndFailedPublicationLeaveLibraryIntact():Unit=runBlocking {
        try {
            withContext(Dispatchers.IO) {
                repository.refresh();val before=repository.libraryState.value.documents.map { it.summary.id }.toSet()
                val assetFolders=File(context.filesDir,"pdf-assets").listFiles().orEmpty().map { it.name }.toSet()
                val project = fixture("attached.xopp")
                assertTrue(importer.importFiles(listOf(project),null) {} is PdfImportOutcome.Failed)
                val background = fixture("background-source.pdf")
                val extra = fixture("attachment-candidate.xopp.bg.pdf")
                val rejected = importer.importFiles(listOf(project, background, extra), null) {}
                assertEquals(
                    PdfImportOutcome.Failed("Select only the required PDF and optional companion metadata with the XOPP document."),
                    rejected,
                )
                assertTrue(importer.importFiles(listOf(fixture("unsupported-probe.xopp")),null) {} is PdfImportOutcome.Failed)
                assertTrue(importer.importFiles(listOf(fixture("native-authored.xopp")),"missing-folder") {} is PdfImportOutcome.Failed)
                assertEquals(before,repository.libraryState.value.documents.map { it.summary.id }.toSet())
                assertEquals(assetFolders,File(context.filesDir,"pdf-assets").listFiles().orEmpty().map { it.name }.toSet())
                val outcome=importer.importFiles(listOf(project, background),null) {}
                assertTrue(outcome.toString(),outcome is PdfImportOutcome.Imported)
                val id=(outcome as PdfImportOutcome.Imported).documentId
                try {
                    val doc=(repository.openDocument(id) as OpenDocumentOutcome.Opened).session.state.value.document
                    assertEquals(listOf(0,1,2,3,4),doc.pages.map { (it.background as PageBackground.Pdf).pageIndex })
                    val reference=(doc.pages.first().background as PageBackground.Pdf).asset
                    cleanup();created.clear()
                    assertEquals(reference.sha256,sha(assets.openPdf(reference).use { it.readBytes() }))
                    assertEquals(5,checkNotNull(repository.durableSnapshot(id)).pages.size)
                } finally { repository.deleteDocument(id) }
                val attached=importer.importFiles(listOf(fixture("attachment-candidate.xopp"),fixture("attachment-candidate.xopp.bg.pdf")),null) {}
                assertTrue(attached.toString(),attached is PdfImportOutcome.Imported)
                val attachedId=(attached as PdfImportOutcome.Imported).documentId
                try {
                    val copy=checkNotNull(repository.durableSnapshot(attachedId))
                    val reference=(copy.pages.first().background as PageBackground.Pdf).asset
                    cleanup();created.clear()
                    assertEquals(reference.sha256,sha(assets.openPdf(reference).use { it.readBytes() }))
                    assertEquals(5,copy.pages.size)
                } finally { repository.deleteDocument(attachedId) }
                assertTrue(File(context.cacheDir,"xopp-staging").listFiles().orEmpty().isEmpty())
            }
        } finally { cleanup() }
    }
    @Test fun hostileXmlOversizedPngAndActiveFormulaCacheCannotPublishContent():Unit=runBlocking {
        try {
            withContext(Dispatchers.IO) {
                repository.refresh();val before=repository.libraryState.value.documents.map { it.summary.id }.toSet()
                val xml=instrumentation.context.assets.open("native-authored.xopp").use { java.util.zip.GZIPInputStream(it).bufferedReader().readText() }
                val dtd=xml.replace("<xournal ","<!DOCTYPE xournal [<!ENTITY sentinel SYSTEM 'file:///synthetic-private-sentinel'>]><xournal ")
                assertTrue(importer.importFiles(listOf(input("hostile-dtd.xopp",gzip(dtd))),null) {} is PdfImportOutcome.Failed)
                assertTrue(importer.importFiles(listOf(input("renamed-zip.xopp",byteArrayOf(80,75,3,4))),null) {} is PdfImportOutcome.Failed)
                val image=Regex("(<image[^>]*>)(.*?)(</image>)",RegexOption.DOT_MATCHES_ALL).find(xml)!!
                val png=java.util.Base64.getMimeDecoder().decode(image.groupValues[2])
                java.nio.ByteBuffer.wrap(png).putInt(16,100000)
                val crc=java.util.zip.CRC32();crc.update(png,12,17);java.nio.ByteBuffer.wrap(png).putInt(29,crc.value.toInt())
                val oversized=xml.replaceRange(image.range,image.groupValues[1]+java.util.Base64.getEncoder().encodeToString(png)+image.groupValues[3])
                assertTrue(importer.importFiles(listOf(input("oversized-png.xopp",gzip(oversized))),null) {} is PdfImportOutcome.Failed)
                assertTrue(importer.importFiles(listOf(fixture("hostile-formula-action.xopp")),null) {} is PdfImportOutcome.Failed)
                assertEquals(before,repository.libraryState.value.documents.map { it.summary.id }.toSet())
                assertTrue(File(context.cacheDir,"xopp-staging").listFiles().orEmpty().isEmpty())
                val result=importer.importFiles(listOf(fixture("untrusted-formula-source.xopp")),null) {}
                assertTrue(result.toString(),result is PdfImportOutcome.Imported)
                val id=(result as PdfImportOutcome.Imported).documentId
                try {
                    val source=(repository.openDocument(id) as OpenDocumentOutcome.Opened).session.state.value.document.pages.single().layers.single().elements.single() as DocumentElement.NativeGraphic
                    assertEquals("\\input{file:///synthetic-private-sentinel}",source.source)
                } finally { repository.deleteDocument(id) }
            }
        } finally { cleanup() }
    }
    @Test fun cancellationDuringValidationPublishesNothingAndCleansStaging():Unit=runBlocking {
        try {
            repository.refresh();val before=repository.libraryState.value.documents.map { it.summary.id }.toSet()
            val token=withContext(Dispatchers.IO) { fixture("native-authored.xopp") }
            val operation=launch(Dispatchers.IO) {
                val job=currentCoroutineContext()[Job]!!
                importer.importFiles(listOf(token),null) { progress -> if(progress.message.startsWith("Validating XOPP page"))job.cancel() }
            }
            operation.join();assertTrue(operation.isCancelled)
            assertEquals(before,repository.libraryState.value.documents.map { it.summary.id }.toSet())
            assertTrue(File(context.cacheDir,"xopp-staging").listFiles().orEmpty().isEmpty())
        } finally { cleanup() }
    }
}
