package com.andyvale.notetaking.data.library

import com.andyvale.notetaking.core.document.CommandResult
import com.andyvale.notetaking.core.document.DocumentCommand
import com.andyvale.notetaking.core.document.DocumentElement
import com.andyvale.notetaking.core.document.DocumentFactory
import com.andyvale.notetaking.core.document.InkBrush
import com.andyvale.notetaking.core.document.InkBrushFamily
import com.andyvale.notetaking.core.document.NoteDocument
import com.andyvale.notetaking.core.document.StrokeSample
import com.andyvale.notetaking.core.document.applyCommand
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class FileDocumentStoreTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    @Test
    fun writeAndLoad_retainsNewestThreeVerifiedRevisions() = runTest {
        val root = temporaryFolder.newFolder("library")
        val store = FileDocumentStore(
            root,
            StandardTestDispatcher(testScheduler),
            directorySync = {},
        )
        var document = blankDocument()
        store.write(document)
        repeat(5) { index ->
            document = addStroke(document, "stroke-$index", index.toLong())
            store.write(document)
        }

        assertEquals(document, store.load(document.id))
        val revisionFiles = root.resolve("document/revisions").listFiles()
            .orEmpty()
            .filter { it.extension == "json" }
        assertEquals(3, revisionFiles.size)
    }

    @Test
    fun load_corruptNewestRevisionFallsBackToPreviousValidRevision() = runTest {
        val root = temporaryFolder.newFolder("recovery")
        val store = FileDocumentStore(
            root,
            StandardTestDispatcher(testScheduler),
            directorySync = {},
        )
        val revisionOne = addStroke(blankDocument(), "stroke", 0)
        store.write(revisionOne)
        root.resolve("document/revisions/00000000000000000002.json")
            .writeText("truncated")

        assertEquals(revisionOne, store.load(revisionOne.id))
        assertNotNull(store.scan().documents.singleOrNull())
    }

    @Test
    fun write_corruptMatchingRevisionIsQuarantinedAndReplaced() = runTest {
        val root = temporaryFolder.newFolder("replacement")
        val store = FileDocumentStore(
            root,
            StandardTestDispatcher(testScheduler),
            directorySync = {},
        )
        val document = addStroke(blankDocument(), "stroke", 0)
        val revisionsDirectory = root.resolve("document/revisions")
        val revisionFile = revisionsDirectory.resolve("00000000000000000001.json")
        revisionsDirectory.mkdirs()
        revisionFile.writeText("truncated")

        store.write(document)

        assertEquals(document, store.load(document.id))
        assertEquals(
            1,
            revisionsDirectory.listFiles()
                .orEmpty()
                .count { it.name.endsWith(".corrupt") },
        )
    }

    @Test
    fun load_newerUnsupportedSchemaDoesNotFallBackAndRiskOverwrite() = runTest {
        val root = temporaryFolder.newFolder("unsupported")
        val store = FileDocumentStore(
            root,
            StandardTestDispatcher(testScheduler),
            directorySync = {},
        )
        val document = addStroke(blankDocument(), "stroke", 0)
        store.write(document)
        root.resolve("document/revisions/00000000000000000002.json")
            .writeText("""{"schemaVersion":2,"document":{}}""")

        val failure = runCatching { store.load(document.id) }.exceptionOrNull()

        assertTrue(failure is UnsupportedStorageVersionException)
    }

    @Test
    fun delete_removesThePrivateDocumentDirectory() = runTest {
        val root = temporaryFolder.newFolder("delete")
        val store = FileDocumentStore(
            root,
            StandardTestDispatcher(testScheduler),
            directorySync = {},
        )
        val document = blankDocument()
        store.write(document)

        store.delete(document.id)

        assertEquals(null, store.load(document.id))
        assertTrue(!root.resolve(document.id).exists())
        assertTrue(root.resolve(".trash").listFiles().orEmpty().isEmpty())
    }

    @Test
    fun delete_retriesCleanupOfPreviouslyStagedDocument() = runTest {
        val root = temporaryFolder.newFolder("retry-delete")
        val stagedDeletion = root.resolve(".trash/document-interrupted/revisions")
        assertTrue(stagedDeletion.mkdirs())
        stagedDeletion.resolve("revision.json").writeText("staged")
        val store = FileDocumentStore(
            root,
            StandardTestDispatcher(testScheduler),
            directorySync = {},
        )

        store.delete("document")

        assertTrue(root.resolve(".trash").listFiles().orEmpty().isEmpty())
    }

    private fun blankDocument(): NoteDocument = DocumentFactory.blankA4(
        documentId = "document",
        pageId = "page",
        layerId = "layer",
        createdAtEpochMillis = 1,
    )

    private fun addStroke(
        document: NoteDocument,
        id: String,
        captureOrder: Long,
    ): NoteDocument = (document.applyCommand(
        command = DocumentCommand.AddStroke(
            commandId = "command-$id",
            pageId = "page",
            layerId = "layer",
            stroke = DocumentElement.InkStroke(
                id = id,
                brush = InkBrush(
                    InkBrushFamily.PRESSURE_PEN,
                    colorArgb = 0xFF000000,
                    sizePoints = 2.4f,
                    epsilonPoints = 0.1f,
                ),
                samples = listOf(StrokeSample(10f, 10f, 0, pressure = 0.5f)),
                captureOrder = captureOrder,
            ),
        ),
        updatedAtEpochMillis = 2 + captureOrder,
    ) as CommandResult.Applied).document
}
