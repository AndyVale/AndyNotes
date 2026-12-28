package com.andyvale.notetaking

import android.content.ContentValues
import android.net.Uri
import android.provider.MediaStore
import androidx.test.platform.app.InstrumentationRegistry
import com.andyvale.notetaking.core.contracts.*
import com.andyvale.notetaking.core.document.*
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import java.io.File
import java.util.UUID
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test

/** Explicit opt-in only. Create two synthetic, editable notes in the existing Test folder. */
@HiltAndroidTest
class ImageStorageWorkflowTest {
    @get:Rule val hilt = HiltAndroidRule(this)
    @Inject lateinit var repository: DocumentRepository
    @Inject lateinit var transfer: XoppTransfer
    @Inject lateinit var importer: FileImport
    private val runner = InstrumentationRegistry.getInstrumentation()
    private val context get() = runner.targetContext
    private val resolver get() = context.contentResolver

    private suspend fun <T> temporaryFile(name: String, action: suspend (Uri) -> T): T {
        val metadata = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, "$name.xopp")
            put(MediaStore.MediaColumns.MIME_TYPE, "application/octet-stream")
            put(MediaStore.MediaColumns.RELATIVE_PATH, "Download/NoteTaking/${UUID.randomUUID()}")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = checkNotNull(resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, metadata))
        try {
            return action(uri)
        } finally {
            resolver.delete(uri, null, null)
        }
    }

    private fun fixture(): String {
        val xml = GZIPInputStream(runner.context.assets.open("native-authored.xopp")).bufferedReader().use { it.readText() }
        val png = xml.substringAfter("<image ").substringAfter('>').substringBefore("</image>")
        return buildString {
            append("""<xournal creator="xournalpp 1.3.8" fileversion="4"><title>Image placement</title>""")
            repeat(5) { p ->
                append("""<page width="595" height="842"><background type="solid" color="#ffffffff" style="plain"/>""")
                append("""<layer name="Bottom"><text font="DejaVu Sans" size="18" x="48" y="52" color="#193c90ff">Image study · ${p+1}</text>""")
                append("""<image left="48" top="112" right="368" bottom="292">$png</image></layer>""")
                append("""<layer name="Top"><image left="220" top="260" right="540" bottom="440">$png</image></layer></page>""")
            }
            append("</xournal>")
        }
    }

    @Test fun importExportAndReopen(): Unit = runBlocking(Dispatchers.IO) {
        val phase = InstrumentationRegistry.getArguments().getString("imageFixture")
        assumeTrue(phase == "create" || phase == "reopen")
        hilt.inject()
        repository.refresh()
        val state = repository.libraryState.value
        val folder = state.folders.single { it.name == "Test" && it.parentId == null }
        val marker = File(context.cacheDir, "image-fixture-ids")
        suspend fun ingest(uri: Uri): String {
            val result = importer.importFiles(listOf(uri.toString()), folder.id) {}
            check(result is PdfImportOutcome.Imported) { result.toString() }
            return result.documentId
        }
        if (phase == "create") {
            val source = temporaryFile("Image study") { uri ->
                GZIPOutputStream(checkNotNull(resolver.openOutputStream(uri))).use { it.write(fixture().toByteArray()) }
                ingest(uri)
            }
            val copy = temporaryFile("Image study - reimport") { uri ->
                transfer.prepare(source) {}.use { prepared ->
                    check(prepared.publish(XoppDestination.Standalone(uri.toString(), true)) {} is XoppExportOutcome.Exported)
                }
                ingest(uri)
            }
            marker.writeText(listOf(source, copy).joinToString("\n"))
        }
        val notes = marker.readLines().map { id ->
            check(repository.libraryState.value.documents.any { it.summary.id == id && it.folderId == folder.id })
            val doc = checkNotNull(repository.durableSnapshot(id))
            check(doc.pages.size == 5)
            val pictures = doc.pages.flatMap { page ->
                check(page.widthPoints == 595f && page.heightPoints == 842f)
                check(page.layers.map { it.name } == listOf("Bottom", "Top"))
                page.layers.map { it.elements.last() as DocumentElement.NativeGraphic }
            }
            check(pictures.all { it.asset === pictures.first().asset })
            val sources = File(context.filesDir, "note-library-v1/$id/images")
            check(sources.listFiles()!!.single().name == pictures.first().asset.sha256)
            pictures.map { it.copy(id = "compare") }
        }
        check(notes.size == 2 && notes.first() == notes.last())
    }
}
