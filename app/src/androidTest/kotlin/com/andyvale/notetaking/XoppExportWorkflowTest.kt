package com.andyvale.notetaking

import com.andyvale.notetaking.engine.text.editableProjection
import android.net.Uri
import android.provider.DocumentsContract
import androidx.test.platform.app.InstrumentationRegistry
import com.andyvale.notetaking.core.contracts.*
import com.andyvale.notetaking.core.document.*
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.junit.Assert.*
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.util.UUID

/** Production exporter and explicit importer, disposable provider, actual durable storage on TCL. */
@HiltAndroidTest
class XoppExportWorkflowTest {
    @get:Rule val hilt=HiltAndroidRule(this)
    @javax.inject.Inject lateinit var repository:DocumentRepository
    @javax.inject.Inject lateinit var transfer:XoppTransfer
    @javax.inject.Inject lateinit var importer:FileImport
    @javax.inject.Inject lateinit var assets:AssetStore
    @javax.inject.Inject lateinit var pdf:PdfTransfer
    private val context get()=InstrumentationRegistry.getInstrumentation().targetContext
    private val authority get()=context.packageName+".test.export-test.documents"
    private var foreground:androidx.test.core.app.ActivityScenario<MainActivity>?=null
    @Before fun inject() { check(context.packageName.endsWith(".xoppexportproof") || context.packageName.endsWith(".xoppimportproof"));hilt.inject();foreground=androidx.test.core.app.ActivityScenario.launch(MainActivity::class.java) }
    @After fun finishForeground() { foreground?.close() }
    private suspend fun fixture(title:String="Editable export",closed:Boolean=false):String {
        val id=UUID.randomUUID().toString()
        val source=DocumentElement.InkStroke("pressure",InkBrush(InkBrushFamily.PRESSURE_PEN,0xff123456,4f,.01f),
            List(30) { i->StrokeSample(40f+i*5,100f+i%3,i*8L,.2f+i/40f,.3f,-1.2f) },1)
        val pattern=source.patterned(StrokePattern(LineStyle.DASHED,phasePoints=2.25f))
        val geometry=ShapeGeometry(ShapeKind.ARROW,listOf(NativePoint(50f,220f),NativePoint(250f,220f),NativePoint(215f,225f),NativePoint(245f,185f)),
            listOf(CubicBezier(NativePoint(50f,220f),NativePoint(100f,300f),NativePoint(200f,300f),NativePoint(250f,220f))))
        val arrow=source.copy(id="arrow",captureOrder=2).recognized(geometry.copy(closedArrowHead=closed),StrokePattern(LineStyle.DOTTED,phasePoints=.7f),if(closed)6 else 2)
        val text=DocumentElement.TextElement("text","# Heading\nWrapped **bold** and *italic* text with [link](https://example.invalid).\nMath: $"+"x^2+1$",TextStyle(sizePoints=14f),45f,350f,260f,170f,2,backgroundArgb=0x80fff2ccL,contentType=TextContentType.MARKDOWN)
        val base=DocumentFactory.blankA4(id,"page","layer",0)
        val doc=base.copy(title=title,pages=listOf(base.pages[0].copy(layers=listOf(NoteLayer("bottom",listOf(pattern),"Pressure"),NoteLayer("top",listOf(arrow,text),"Shapes and text")))))
        assertTrue(repository.importDocument(doc,null) is CreateDocumentOutcome.Created)
        return id
    }
    private fun tree(id:String)=DocumentsContract.buildTreeDocumentUri(authority,id)
    private fun children(uri:Uri):List<Pair<String,Uri>> {
        val parent=DocumentsContract.getDocumentId(uri)
        val list=DocumentsContract.buildChildDocumentsUriUsingTree(uri,parent)
        return context.contentResolver.query(list,arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME,DocumentsContract.Document.COLUMN_DOCUMENT_ID),null,null,null)!!.use { cursor ->
            buildList { while(cursor.moveToNext())add(cursor.getString(0) to DocumentsContract.buildDocumentUriUsingTree(uri,cursor.getString(1))) }
        }
    }
    private val grantedRoots=HashSet<String>()
    private fun root(id:String):Uri {
        val tree=tree(id)
        if(grantedRoots.add(id)) {
            val done=java.util.concurrent.CountDownLatch(1)
            val reply=object:android.os.ResultReceiver(android.os.Handler(android.os.Looper.getMainLooper())) {
                override fun onReceiveResult(code:Int,data:android.os.Bundle?) { if(code==1)done.countDown() }
            }
            val parcel=android.os.Parcel.obtain()
            val remote=try { reply.writeToParcel(parcel,0);parcel.setDataPosition(0);android.os.ResultReceiver.CREATOR.createFromParcel(parcel) } finally { parcel.recycle() }
            context.startActivity(android.content.Intent().setClassName(context.packageName+".test",ExportTestGrantActivity::class.java.name).putExtra("root",id).putExtra("reply",remote).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
            assertTrue("Disposable tree grant activity did not complete",done.await(10,java.util.concurrent.TimeUnit.SECONDS))
        }
        val uri=DocumentsContract.buildDocumentUriUsingTree(tree,id)
        context.contentResolver.query(uri,null,null,null,null)!!.close()
        return uri
    }
    @Test fun wrappedStyledTextKeepsItsFinalRunOnTheCurrentLine() {
        val element=DocumentElement.TextElement("text","# Heading\nWrapped **bold** and *italic* text with [link](https://example.invalid).",TextStyle(sizePoints=14f),45f,350f,260f,170f,2,contentType=TextContentType.MARKDOWN)
        val runs=com.andyvale.notetaking.engine.text.TextTypesetter(context).editableProjection(element).filterIsInstance<com.andyvale.notetaking.engine.text.EditableTextPart.Run>()
        val final=runs.single { it.text==" text with " };val italic=runs.single { it.text=="italic" }
        assertTrue(final.x>italic.x);assertEquals(italic.y,final.y,.02f)
    }
    private suspend fun roundTrip(id:String) {
        val source=checkNotNull(repository.durableSnapshot(id))
        val destination="roundtrip-"+UUID.randomUUID();root(destination)
        val prepared=transfer.prepare(id) {};assertTrue(prepared.supportsStandalone);assertEquals(source.revision,prepared.revision)
        assertTrue(prepared.publish(XoppDestination.Directory(tree(destination).toString())) {} is XoppExportOutcome.Exported)
        val folder=children(root(destination)).single().second;val files=children(folder)
        assertEquals(2,files.size)
        val result=importer.importFiles(files.map { it.second.toString() },null) {} as PdfImportOutcome.Imported
        val restored=repository.durableSnapshot(result.documentId)!!
        assertTrue(restored.importWarnings.isEmpty())
        assertEquals(source.pages,restored.pages)
        assertNotNull(restored.importedCompanion)
    }

    @Test fun fixedWidthAndHighlighterRetainWidthsAndRawInput():Unit=runBlocking {
        val id=UUID.randomUUID().toString()
        val base=DocumentFactory.blankA4(id,"page","layer",0)
        val elements=listOf(StrokeTip.FIXED,StrokeTip.HIGHLIGHTER,StrokeTip.PRESSURE_HIGHLIGHTER).mapIndexed { index,tip ->
            val y=100f+index*30
            val brush=InkBrush(InkBrushFamily.PRESSURE_PEN,0xfffff000,if(index==0) .265f else 12f,.01f)
            DocumentElement.InkStroke(tip.name,brush,
                listOf(StrokeSample(100f,y,0,.1f),StrokeSample(200f,y,50,.95f)),index.toLong())
                .vectorStroke(StrokePattern(),tip)
        }
        val doc=base.copy(title="Writing tools",pages=listOf(base.pages.single().copy(layers=listOf(NoteLayer("layer",elements)))))
        assertTrue(repository.importDocument(doc,null) is CreateDocumentOutcome.Created)
        roundTrip(id)
    }

    @Test fun closedArrowRestoresItsCurveAndTriangleFromCompanion():Unit=runBlocking {
        roundTrip(fixture(closed=true))
    }

    @Test fun completeDirectoryExportReimportsSourceMetadataAndNativeGeometry():Unit=runBlocking {
        val id=fixture()
        roundTrip(id)
        // Keep one named synthetic project for independent desktop rendering/editing.
        val publicRoot="desktop-proof";root(publicRoot)
        val another=transfer.prepare(id) {};assertTrue(another.publish(XoppDestination.Directory(tree(publicRoot).toString())) {} is XoppExportOutcome.Exported)
        val references=root("reference-pdfs")
        for(mode in PdfExportMode.entries) {
            val file=DocumentsContract.createDocument(context.contentResolver,references,"application/pdf","reference-${mode.name}.pdf")!!
            assertEquals(PdfExportOutcome.Exported,pdf.exportPdf(id,file.toString(),mode) {})
        }
    }
    @Test fun cancelingBlockedPdfReadReleasesProviderAndPublishesNothing(): Unit = runBlocking {
        val parent = root("cancel-read-" + UUID.randomUUID())
        val source = checkNotNull(DocumentsContract.createDocument(
            context.contentResolver, parent, "application/pdf", "blocked-read.pdf"
        ))
        val before = repository.libraryState.first { !it.isLoading }.documents
        val read = async(Dispatchers.IO) { pdf.importPdf(source.toString(), null) {} }
        try {
            withTimeout(5_000) {
                while (children(parent).none { it.first.endsWith(".reading") }) delay(20)
            }
            withTimeout(3_000) {
                read.cancelAndJoin()
                while (children(parent).any { it.first.endsWith(".reading") }) delay(20)
            }
            assertTrue(read.isCancelled)
            assertEquals(before, repository.libraryState.value.documents)
            assertEquals(source, children(parent).single().second)
        } finally {
            read.cancelAndJoin()
            DocumentsContract.deleteDocument(context.contentResolver, source)
        }
    }

    @Test fun pdfOpenFailurePreservesTheSelectedDocument(): Unit = runBlocking {
        val id = fixture()
        val parent = root("pdf-" + UUID.randomUUID())
        val destination = checkNotNull(DocumentsContract.createDocument(
            context.contentResolver, parent, "application/pdf", "fail-write.pdf"
        ))
        try {
            var attempted = false
            val result = pdf.exportPdf(id, destination.toString()) {
                if (it.message.startsWith("Writing PDF")) attempted = true
            }
            assertTrue(attempted)
            assertTrue(result is PdfExportOutcome.Failed)
            assertEquals(destination, children(parent).single().second)
        } finally {
            repository.deleteDocument(id)
            DocumentsContract.deleteDocument(context.contentResolver, destination)
        }
    }

    @Test fun providerFailureNeverReportsSuccessAndRemovesCreatedOutputs():Unit=runBlocking {
        val id=fixture("fail-write");val destination="failure-"+UUID.randomUUID();root(destination)
        val prepared=transfer.prepare(id) {}
        assertTrue(prepared.publish(XoppDestination.Directory(tree(destination).toString())) {} is XoppExportOutcome.Failed)
        assertTrue(children(root(destination)).isEmpty())
    }
    @Test fun standaloneRequiresExplicitMetadataOmissionAndHasNoExternalDependencies():Unit=runBlocking {
        val id=fixture("Standalone");val destination="standalone-"+UUID.randomUUID();val parent=root(destination)
        val file=DocumentsContract.createDocument(context.contentResolver,parent,"application/x-xopp","Standalone.xopp")!!
        val prepared=transfer.prepare(id) {}
        assertTrue(prepared.publish(XoppDestination.Standalone(file.toString(),true)) {} is XoppExportOutcome.Exported)
        val result=importer.importFiles(listOf(file.toString()),null) {} as PdfImportOutcome.Imported
        val imported=repository.durableSnapshot(result.documentId)!!
        assertTrue(imported.pages.single().layers.flatMap { it.elements }.filterIsInstance<DocumentElement.NativeStroke>().all { it.recognition==null && it.sourceInk==null })
        assertTrue(imported.pages.single().layers.flatMap { it.elements }.any { it is DocumentElement.NativeGraphic && it.kind==NativeGraphicKind.FILLED_RECTANGLE })
    }
    @Test fun desktopChangedProjectionCannotRestoreStaleMagicOrMarkdown():Unit=runBlocking {
        val id=fixture();val destination="changed-"+UUID.randomUUID();root(destination)
        transfer.prepare(id) {}.publish(XoppDestination.Directory(tree(destination).toString())) {}
        val folder=children(root(destination)).single().second;val files=children(folder);val xopp=files.single { it.first.endsWith(".xopp") }.second
        val xml=context.contentResolver.openInputStream(xopp)!!.use { java.util.zip.GZIPInputStream(it).bufferedReader().readText() }
        val changed=xml.replaceFirst("#123456ff","#ff0000ff");assertNotEquals(xml,changed)
        context.contentResolver.openOutputStream(xopp,"wt")!!.use { raw ->java.util.zip.GZIPOutputStream(raw).use { it.write(changed.toByteArray()) } }
        val result=importer.importFiles(files.map { it.second.toString() },null) {} as PdfImportOutcome.Imported
        val imported=repository.durableSnapshot(result.documentId)!!
        assertTrue(imported.importWarnings.isNotEmpty());assertNotNull(imported.importedCompanion)
        assertTrue(imported.pages.single().layers.flatMap { it.elements }.filterIsInstance<DocumentElement.NativeStroke>().all { it.recognition==null })
        assertTrue(imported.pages.single().layers.flatMap { it.elements }.filterIsInstance<DocumentElement.TextElement>().all { it.nativeLayout })
    }
    @Test fun canceledWriteCleansUpCreatedDestinationChildren():Unit=runBlocking {
        val id=fixture();val destination="canceled-write-"+UUID.randomUUID();root(destination)
        val prepared=transfer.prepare(id) {}
        lateinit var operation:Job
        operation=launch(start=CoroutineStart.LAZY) { prepared.publish(XoppDestination.Directory(tree(destination).toString())) { operation.cancel() } }
        operation.start();operation.join();prepared.close()
        assertTrue(children(root(destination)).isEmpty())
    }
    @Test fun providerCannotReuseTheSelectedDirectoryAsAnOwnedOutput():Unit=runBlocking {
        val id=fixture();val destination="reuse-parent-"+UUID.randomUUID();val parent=root(destination)
        val sentinel=DocumentsContract.createDocument(context.contentResolver,parent,"text/plain","existing.txt")!!
        context.contentResolver.openOutputStream(sentinel)!!.use { it.write("Existing document".toByteArray()) }
        assertTrue(transfer.prepare(id) {}.publish(XoppDestination.Directory(tree(destination).toString())) {} is XoppExportOutcome.Failed)
        assertEquals(listOf("existing.txt"),children(parent).map { it.first })
        assertEquals("Existing document",context.contentResolver.openInputStream(sentinel)!!.reader().use { it.readText() })
    }
    @Test fun cancellationDuringProviderCreationCleansUpLateResults():Unit=runBlocking {
        val id=fixture();val destination="delay-create-"+UUID.randomUUID();root(destination)
        val prepared=transfer.prepare(id) {}
        val result=async {
            try { prepared.publish(XoppDestination.Directory(tree(destination).toString())) {};null }
            catch(error:XoppExportCancellation) { error }
        }
        delay(400);result.cancel()
        result.join();prepared.close()
        // createDocument has no cancellation signal: allow its late Binder result to be reclaimed.
        delay(1800)
        assertTrue(children(root(destination)).isEmpty())
    }
    @Test fun preparedRevisionIsUnaffectedByLaterEdits():Unit=runBlocking {
        val id=fixture();val captured=repository.durableSnapshot(id)!!;val prepared=transfer.prepare(id) {}
        val session=(repository.openDocument(id) as OpenDocumentOutcome.Opened).session
        val page=captured.pages.single()
        val later=DocumentElement.InkStroke("later",InkBrush(InkBrushFamily.PRESSURE_PEN,0xff000000,1f,.01f),listOf(StrokeSample(1f,1f,0,.5f),StrokeSample(2f,2f,10,.5f)),10)
        assertTrue(session.submit(DocumentCommand.AddStroke("later-command",page.id,page.layers.last().id,later)) is CommandSubmission.Accepted)
        assertTrue(repository.durableSnapshot(id)!!.revision>prepared.revision)
        val destination="snapshot-"+UUID.randomUUID();root(destination)
        assertTrue(prepared.publish(XoppDestination.Directory(tree(destination).toString())) {} is XoppExportOutcome.Exported)
        val files=children(children(root(destination)).single().second)
        val result=importer.importFiles(files.map { it.second.toString() },null) {} as PdfImportOutcome.Imported
        assertEquals(captured.pages,repository.durableSnapshot(result.documentId)!!.pages)
    }
    @Test fun multiplePdfDependenciesArePackagedAndRelocatedWithoutOriginalAssets():Unit=runBlocking {
        val id=UUID.randomUUID().toString();val base=DocumentFactory.blankA4(id,"pdf-page","pdf-layer",0)
        val pages=ArrayList<NotePage>()
        for(index in 0..1) {
            val bytes=java.io.ByteArrayOutputStream().also { output ->
                val pdf=android.graphics.pdf.PdfDocument()
                try { val page=pdf.startPage(android.graphics.pdf.PdfDocument.PageInfo.Builder(300+index*30,400+index*20,1).create())
                    page.canvas.drawText("Background ${index+1}",20f,40f,android.graphics.Paint().apply { textSize=14f });pdf.finishPage(page);pdf.writeTo(output)
                } finally { pdf.close() }
            }.toByteArray()
            val sourceRoot="pdf-source-$index-"+UUID.randomUUID();val parent=root(sourceRoot)
            val uri=DocumentsContract.createDocument(context.contentResolver,parent,"application/pdf","source.pdf")!!
            context.contentResolver.openOutputStream(uri)!!.use { it.write(bytes) }
            val imported=importer.importFiles(listOf(uri.toString()),null) {} as PdfImportOutcome.Imported
            val original=repository.durableSnapshot(imported.documentId)!!.pages.single()
            val background=original.background as PageBackground.Pdf
            val reference=background.asset.copy(documentId=id,assetId=UUID.randomUUID().toString())
            assets.openPdf(background.asset).use { assets.putPdf(reference,it) }
            pages+=original.copy(id="pdf-page-$index",background=background.copy(asset=reference),layers=listOf(NoteLayer("pdf-layer-$index",emptyList(),"PDF layer $index")))
        }
        assertTrue(repository.importDocument(base.copy(title="Portable PDFs",pages=pages),null) is CreateDocumentOutcome.Created)
        val destination="pdf-export-"+UUID.randomUUID();root(destination)
        val prepared=transfer.prepare(id) {};assertFalse(prepared.supportsStandalone)
        assertTrue(prepared.publish(XoppDestination.Directory(tree(destination).toString())) {} is XoppExportOutcome.Exported)
        val files=children(children(root(destination)).single().second);assertEquals(3,files.size)
        val result=importer.importFiles(files.map { it.second.toString() },null) {} as PdfImportOutcome.Imported
        val restored=repository.durableSnapshot(result.documentId)!!
        assertTrue(restored.importWarnings.isEmpty());assertEquals(2,restored.pages.size)
        assertEquals(listOf(300f,330f),restored.pages.map { it.widthPoints })
        assertEquals(listOf(0,1),restored.pages.map { (it.background as PageBackground.Pdf).pageIndex })
        assertEquals(1,restored.pages.map { (it.background as PageBackground.Pdf).asset }.distinct().size)
    }
    @Test fun importedDesktopCorpusExportsWithoutLosingNativeObjects():Unit=runBlocking {
        for(name in listOf("native-authored.xopp","formula-authored.xopp")) {
            val parent=root("corpus-source-"+UUID.randomUUID())
            val uri=DocumentsContract.createDocument(context.contentResolver,parent,"application/x-xopp",name)!!
            InstrumentationRegistry.getInstrumentation().context.assets.open(name).use { input->context.contentResolver.openOutputStream(uri)!!.use { input.copyTo(it) } }
            val imported=importer.importFiles(listOf(uri.toString()),null) {} as PdfImportOutcome.Imported
            val before=repository.durableSnapshot(imported.documentId)!!
            val prepared=transfer.prepare(imported.documentId) {}
            val destination=root("native-corpus")
            assertTrue(prepared.publish(XoppDestination.Directory(tree("native-corpus").toString())) {} is XoppExportOutcome.Exported)
            val folder=children(destination).last().second
            val restored=importer.importFiles(children(folder).map { it.second.toString() },null) {} as PdfImportOutcome.Imported
            val after=repository.durableSnapshot(restored.documentId)!!
            assertTrue(after.importWarnings.isEmpty());assertEquals(before.pages,after.pages)
        }
    }
    @Test fun desktopEditedProjectReimportsInFreshLibrary():Unit=runBlocking {
        org.junit.Assume.assumeTrue(context.packageName.endsWith(".xoppimportproof"))
        assertTrue(repository.libraryState.first { !it.isLoading }.documents.isEmpty())
        for(names in listOf(listOf("desktop-edited.xopp","desktop-edited.xopp.ntmeta.json"),listOf("Portable PDFs.xopp","Portable PDFs.xopp.bg.pdf","Portable PDFs.xopp.ntmeta.json"))) {
            val parent=root("relocated-"+UUID.randomUUID())
            val uris=names.map { name->
                val uri=DocumentsContract.createDocument(context.contentResolver,parent,if(name.endsWith("pdf"))"application/pdf" else "application/octet-stream",name)!!
                InstrumentationRegistry.getInstrumentation().context.assets.open(name).use { input->context.contentResolver.openOutputStream(uri)!!.use { input.copyTo(it) } };uri.toString()
            }
            val result=importer.importFiles(uris,null) {} as PdfImportOutcome.Imported
            val note=repository.durableSnapshot(result.documentId)!!
            if(names.size==2) {
                assertTrue(note.importWarnings.isNotEmpty())
                val elements=note.pages.single().layers.flatMap { it.elements }
                assertTrue(elements.none { it is DocumentElement.NativeStroke && it.recognition!=null })
                assertEquals(0xff00aa44L,(elements.first() as DocumentElement.NativeStroke).colorArgb)
                assertTrue(elements.any { it is DocumentElement.NativeGraphic && it.kind==NativeGraphicKind.PDF_FORMULA })
                assertTrue(elements.any { it is DocumentElement.NativeGraphic && it.kind==NativeGraphicKind.FILLED_RECTANGLE })
                assertEquals(listOf("Pressure","Shapes and text"),note.pages.single().layers.map { it.name })
            } else {
                assertTrue(note.importWarnings.isEmpty());assertEquals(listOf(300f,330f),note.pages.map { it.widthPoints })
                assertEquals(listOf(0,1),note.pages.map { (it.background as PageBackground.Pdf).pageIndex })
                note.pages.forEach { assets.openPdf((it.background as PageBackground.Pdf).asset).use { stream->assertTrue(stream.readBytes().isNotEmpty()) } }
            }
        }
    }
    @Test fun customPaperAndContinuousPressureInkHaveEditableNativeProjections():Unit=runBlocking {
        val id=UUID.randomUUID().toString();val base=DocumentFactory.blankA4(id,"page","layer",0)
        val ink=DocumentElement.InkStroke("continuous",InkBrush(InkBrushFamily.PRESSURE_PEN,0xff123456,4f,.01f),
            listOf(StrokeSample(20f,50f,0,.1f),StrokeSample(40f,70f,10,.5f),StrokeSample(80f,60f,20,.9f)),1)
        val page=base.pages.single().copy(widthPoints=200f,heightPoints=300f,background=PageBackground.SquareGrid(20f),layers=listOf(NoteLayer("layer",listOf(ink))))
        assertTrue(repository.importDocument(base.copy(pages=listOf(page)),null) is CreateDocumentOutcome.Created)
        val destination="custom-paper-"+UUID.randomUUID();root(destination)
        assertTrue(transfer.prepare(id) {}.publish(XoppDestination.Directory(tree(destination).toString())) {} is XoppExportOutcome.Exported)
        val main=children(children(root(destination)).single().second).single { it.first.endsWith(".xopp") }.second
        val imported=importer.importFiles(listOf(main.toString()),null) {} as PdfImportOutcome.Imported
        val projected=repository.durableSnapshot(imported.documentId)!!.pages.single()
        assertEquals(2,projected.layers.size);assertEquals("Paper",projected.layers.first().name)
        assertTrue(projected.layers.first().elements.all { it is DocumentElement.NativeStroke && it.baseWidth==.65f })
        val native=projected.layers.last().elements.single() as DocumentElement.NativeStroke
        assertEquals(ink.samples.map { NativePoint(it.xPoints,it.yPoints) },native.points)
        assertEquals(2,native.segmentWidths.size);assertTrue(native.segmentWidths[0]<native.segmentWidths[1]);assertNull(native.sourceInk)
    }
    @Test fun cancellationBeforePublishingLeavesNoOutput():Unit=runBlocking {
        val id=fixture();val destination="cancel-"+UUID.randomUUID();root(destination)
        val prepared=transfer.prepare(id) {}
        val job=launch(start=CoroutineStart.LAZY) { prepared.publish(XoppDestination.Directory(tree(destination).toString())) {} }
        job.cancel();job.join();prepared.close()
        assertTrue(children(root(destination)).isEmpty())
    }
}
