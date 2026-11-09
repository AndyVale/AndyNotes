package com.andyvale.notetaking

import android.content.ContentValues
import android.provider.MediaStore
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

/** Requires the separate proof application; never reads or writes the ordinary library. */
@HiltAndroidTest
class PenStylePdfWorkflowTest {
    @get:Rule val hilt=HiltAndroidRule(this)
    @javax.inject.Inject lateinit var repository:DocumentRepository
    @javax.inject.Inject lateinit var pdf:PdfTransfer
    private val context get()=InstrumentationRegistry.getInstrumentation().targetContext
    @Before fun inject() { assertTrue("Use -PxoppProof=true",context.packageName.endsWith(".xoppproof"));hilt.inject() }
    @Test fun patternedPressureAndErasedPhaseExportInBothPdfModes():Unit=runBlocking {
        withContext(Dispatchers.IO) {
            val id=(repository.createBlankDocument("Synthetic pen style proof") as CreateDocumentOutcome.Created).documentId
            val session=(repository.openDocument(id) as OpenDocumentOutcome.Opened).session
            val page=session.state.value.document.pages.single();val layer=page.layers.single()
            val elements=(0..2).map { index ->
                val source=DocumentElement.InkStroke("pen-style-$index",InkBrush(InkBrushFamily.PRESSURE_PEN,0xff123456,1f,0.01f),
                    (0..6).map { n -> StrokeSample(40f+n*45,80f+index*60,n*20L,listOf(0.05f,0.2f,0.5f,1f,0.5f,0.2f,0.05f)[n]) },index.toLong())
                source.patterned(StrokePattern(if(index==1)LineStyle.DOTTED else LineStyle.DASHED,phasePoints=if(index==2)2f else 0f))
            }
            assertTrue(session.submit(DocumentCommand.EditElements("pen-styles",page.id,emptyMap(),emptyMap(),mapOf(layer.id to elements))) is CommandSubmission.Accepted)
            val durable=checkNotNull(repository.durableSnapshot(id))
            assertEquals(elements,durable.pages.single().layers.single().elements)
            val evidence=File(context.cacheDir,"pen-style-proof").apply { mkdirs() }
            for(mode in PdfExportMode.entries) {
                val values=ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME,"pen-style-${mode.name}-${java.util.UUID.randomUUID()}.pdf")
                    put(MediaStore.MediaColumns.MIME_TYPE,"application/pdf")
                    put(MediaStore.MediaColumns.RELATIVE_PATH,"Download/NoteTaking pen style proof")
                }
                val uri=checkNotNull(context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI,values))
                try {
                    assertEquals(PdfExportOutcome.Exported,pdf.exportPdf(id,uri.toString(),mode) {})
                    context.contentResolver.openInputStream(uri)!!.use { input -> File(evidence,"${mode.name}.pdf").outputStream().use { input.copyTo(it) } }
                } finally {
                    if(InstrumentationRegistry.getArguments().getString("keepPenStyleProof")!="true")context.contentResolver.delete(uri,null,null)
                }
            }
            File(evidence,"note-id.txt").writeText(id)
        }
    }
}
