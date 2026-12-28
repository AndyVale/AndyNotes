package com.andyvale.notetaking.data.library

import com.andyvale.notetaking.core.document.*
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.attribute.FileTime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ImageStorageTest {
    @get:Rule val folder = TemporaryFolder()
    private val root get() = folder.root
    private fun store(sync: (File) -> Unit = {}) = FileDocumentStore(root, Dispatchers.IO, sync)
    private val png = "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII="
    private val photo = DocumentElement.NativeGraphic("photo", 40f, 20f, 130f, 50f,
        NativeGraphicKind.PNG_IMAGE, png)
    private val blank = DocumentFactory.blankA4("doc", "page", "layer", 0)
    private fun note(image: DocumentElement.NativeGraphic = photo, revision: Long = 0): NoteDocument =
        blank.copy(revision = revision, pages = List(5) { p ->
            blank.pages.single().copy(id = "page-$p", layers = List(2) { i ->
                NoteLayer("layer-$p-$i", listOf(image.copy(id = "photo-$p-$i")), "Layer $i")
            })
        })
    private fun source(id: String = "doc") = root.resolve("$id/images/${photo.asset.sha256}")

    @Test fun stageAndPublishShareBytesPerNoteAndMovesNeverRewriteTheSource(): Unit = runBlocking {
        val store = store()
        val document = note()
        store.stageImport(document)
        assertNull(store.load("doc"))
        store.publishImport("doc")
        val reopened = checkNotNull(store.load("doc"))
        assertEquals(document, reopened)
        val assets = reopened.pages.flatMap { it.layers }.map {
            (it.elements.single() as DocumentElement.NativeGraphic).asset
        }
        assets.forEach { assertSame(assets.first(), it) }
        assertEquals(1, root.resolve("doc/images").listFiles()!!.size)
        assertArrayEquals(photo.asset.copyBytes(), source().readBytes())
        val timestamp = FileTime.fromMillis(1000)
        Files.setLastModifiedTime(source().toPath(), timestamp)
        val moved = note(photo.copy(xPoints = 60f), 1)
        store.write(moved)
        assertEquals(timestamp, Files.getLastModifiedTime(source().toPath()))
        assertEquals(moved, store().load("doc"))
        store.write(document.copy(id = "second"))
        assertFalse(Files.isSameFile(source().toPath(), source("second").toPath()))
        store.delete("doc")
        assertEquals(document.copy(id = "second"), store().load("second"))
    }

    @Test fun aFailedImageSyncLeavesThePublishedRevisionReadableAndRetryable(): Unit = runBlocking {
        val original = note()
        store().write(original)
        val changed = note(photo.copy(asset = GraphicAsset.fromBytes(byteArrayOf(9,8,7))), 1)
        val failing = store { if (it.name == "images") throw IOException("Interrupted image sync") }
        val error = runCatching { failing.write(changed) }.exceptionOrNull()
        assertTrue(error is IOException)
        assertEquals(original, store().load("doc"))
        store().write(changed)
        assertEquals(changed, store().load("doc"))
        assertArrayEquals(photo.asset.copyBytes(), source().readBytes())
    }

    @Test fun corruptImageCannotBeRepublishedAndFallbackKeepsItsOwnSource(): Unit = runBlocking {
        val older = note(photo.copy(asset = GraphicAsset.fromBytes(byteArrayOf(7))), 0)
        store().write(older)
        store().write(note(revision = 1))
        source().writeBytes(ByteArray(photo.asset.size))
        assertEquals(older, store().load("doc"))
        assertTrue(runCatching { store().write(note(revision = 2)) }.isFailure)
        assertTrue(source().delete())
        assertEquals(older, store().load("doc"))
    }

    @Test fun retainedRevisionsKeepOriginalUntilHistoryCanRepublishIt(): Unit = runBlocking {
        val document = note()
        val store = store()
        store.write(document)
        val snapshot = checkNotNull(store.load("doc"))
        for (r in 1L..2L) store.write(blank.copy(revision = r))
        assertTrue(source().isFile)
        store.write(blank.copy(revision = 3))
        assertFalse(source().exists())
        store.write(snapshot.copy(revision = 4))
        assertEquals(document.copy(revision = 4), store().load("doc"))
    }

    @Test fun copiedInlinePageKeepsBoundsOrderAndImmutableSource(): Unit = runBlocking {
        val document = note()
        val old = root.resolve("inline.page")
        val layers = document.pages.first().layers
        val blob = PageBinaryCodec.write(old, layers)
        val bytes = old.readBytes()
        val restored = PageBinaryCodec.read(old, blob)
        val copy = document.copy(pages = listOf(document.pages.first().copy(layers = restored)))
        store().write(copy)
        assertEquals(copy, store().load("doc"))
        assertArrayEquals(bytes, old.readBytes())
        assertArrayEquals(photo.asset.copyBytes(), source().readBytes())
    }

    @Test fun recoveredInlineNoteCanReplaceATruncatedRevisionWithoutMigration(): Unit = runBlocking {
        val store = store()
        store.write(blank)
        store.write(note(revision = 1))
        store.write(note(revision = 2))
        root.resolve("doc/revisions/00000000000000000002.json").writeText("{")
        val recovered = checkNotNull(store.load("doc"))
        assertEquals(note(revision = 1), recovered)
        val edited = recovered.copy(revision = 2, title = "Recovered")
        store.write(edited)
        assertFalse(root.resolve("doc/images").exists())
        assertEquals(edited, store().load("doc"))
    }

    @Test fun missingLaterImageTriggersFallbackBeforeProgressiveOpening(): Unit = runBlocking {
        val store = store()
        val withImages = note()
        val laterOnly = withImages.copy(revision = 1, pages = listOf(blank.pages.first()) + withImages.pages.drop(1))
        store.write(withImages)
        store.write(blank.copy(revision = 1))
        store.write(laterOnly.copy(revision = 2))
        assertTrue(source().delete())
        assertEquals(blank.copy(revision = 1), store.open("doc")?.initial)
    }

    @Test fun changedFileIsRecheckedBeforeAnotherSave(): Unit = runBlocking {
        val store = store()
        store.write(note())
        val changed = source()
        changed.writeBytes(ByteArray(photo.asset.size))
        Files.setLastModifiedTime(changed.toPath(), FileTime.fromMillis(1000))
        assertTrue(runCatching { store.write(note(revision = 1)) }.isFailure)
        assertEquals(1, root.resolve("doc/revisions").listFiles()!!.size)
    }

    @Test fun addingADeviceImageToAnExistingNoteSharesOriginalAndKeepsRecovery(): Unit = runBlocking {
        val store = store()
        store.write(blank)
        val image = photo.copy(kind = NativeGraphicKind.STILL_IMAGE)
        val inserted = note(image, 1)
        store.write(inserted)
        assertEquals(inserted, store().load("doc"))
        assertEquals(1, source().parentFile.listFiles()!!.size)
        val moved = note(image.copy(xPoints = 60f), 2)
        store.write(moved)
        assertEquals(moved, store().load("doc"))
        assertTrue(source().delete())
        assertEquals(blank, store().load("doc"))
    }

    @Test fun invalidAssetPathsCannotBeResolved() {
        val images = NoteImageFiles(root)
        for (digest in listOf("../other", "/tmp/file", "a".repeat(65), "g".repeat(64))) {
            assertThrows(IllegalArgumentException::class.java) { images.read(digest) }
        }
    }
}
