package com.andyvale.notetaking.data.library

import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Bundle
import androidx.test.platform.app.InstrumentationRegistry
import com.andyvale.notetaking.core.document.*
import com.andyvale.notetaking.engine.ink.NativeGraphicRenderer
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Base64
import java.util.UUID
import kotlin.random.Random
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Test

/** Only synthetic pixels and timing counters leave the fixture. All stores are disposable. */
class ImageStorageDeviceTest {
    private val runner = InstrumentationRegistry.getInstrumentation()
    private val context = runner.targetContext.also { check(it.packageName.endsWith(".test")) }
    private val renderer = NativeGraphicRenderer(context)

    private fun fixture(): NoteDocument {
        val random = Random(42)
        val pixels = IntArray(320 * 240) { random.nextInt() or 0xff000000.toInt() }
        val bitmap = Bitmap.createBitmap(pixels, 320, 240, Bitmap.Config.ARGB_8888)
        val png = ByteArrayOutputStream()
        check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, png))
        val encoded = Base64.getEncoder().encodeToString(png.toByteArray())
        val blank = DocumentFactory.blankA4("images", "page", "layer", 0)
        return blank.copy(pages = List(5) { p ->
            blank.pages.single().copy(id = "page-$p", layers = List(2) { i ->
                val image = DocumentElement.NativeGraphic("photo-$p-$i", 30f + 120*i, 80f + 140*i,
                    320f, 240f, NativeGraphicKind.PNG_IMAGE, encoded)
                NoteLayer("layer-$p-$i", listOf(image), "Layer $i")
            })
        })
    }

    private suspend fun render(page: NotePage): Bitmap {
        val target = Bitmap.createBitmap(512, 512, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(target)
        page.layers.forEach { layer ->
            renderer.prepare(layer.elements.single() as DocumentElement.NativeGraphic).draw(canvas)
        }
        return target
    }

    @Test fun fivePagesTenPlacements(): Unit = runBlocking {
        // Repeat the comparison in reverse order to reduce warm-up bias.
        val doc = fixture()
        for (linked in listOf(false, true, true, false)) measure(doc, linked)
    }

    private suspend fun measure(doc: NoteDocument, linked: Boolean) {
        val root = File(context.cacheDir, "image-test-${UUID.randomUUID()}")
        try {
            // An already published inline note stays in its format until migration.
            if (!linked) {
                val blank = DocumentFactory.blankA4(doc.id, "page", "layer", 0)
                FileDocumentStore(root, Dispatchers.IO).write(blank)
            }
            val initial = doc.copy(revision = 1)
            val original = render(doc.pages.first())
            var expected = original
            val document = File(root, doc.id)
            fun bytes() = document.walkTopDown().filter { it.isFile }.sumOf { it.length() }
            val start = System.nanoTime()
            FileDocumentStore(root, Dispatchers.IO).write(initial)
            val save = (System.nanoTime() - start) / 1000
            val initialBytes = bytes() - File(document, "revisions/00000000000000000000.json").length()
            val images = File(document, "images")
            check(images.isDirectory == linked)
            if (linked) check(images.listFiles()!!.size == 1)
            if (!linked) {
                val inline = checkNotNull(FileDocumentStore(root, Dispatchers.IO).load(doc.id))
                val copy = File(root, "conversion")
                FileDocumentStore(copy, Dispatchers.IO).write(inline)
                val reopened = checkNotNull(FileDocumentStore(copy, Dispatchers.IO).load(doc.id))
                check(reopened == inline)
                check(File(copy, "images/images").listFiles()!!.size == 1)
                reopened.pages.forEach { check(original.sameAs(render(it))) }
            }
            repeat(6) { run ->
                val store = FileDocumentStore(root, Dispatchers.IO)
                val before = System.nanoTime()
                val opening = checkNotNull(store.open(doc.id))
                val first = System.nanoTime()
                val image = render(opening.initial.pages.first())
                val drawn = System.nanoTime()
                val remaining = doc.pages.drop(1).map { render(opening.readPage(it.id)) }
                val end = System.nanoTime()
                check(expected.sameAs(image) && remaining.all { original.sameAs(it) })
                val loaded = checkNotNull(store.load(doc.id))
                val page = loaded.pages.first()
                val layer = page.layers.first()
                val graphic = layer.elements.single() as DocumentElement.NativeGraphic
                val moved = layer.copy(elements = listOf(graphic.copy(yPoints = graphic.yPoints + 1)))
                val changed = page.copy(layers = listOf(moved) + page.layers.drop(1))
                val revision = loaded.copy(revision = loaded.revision + 1, updatedAtEpochMillis = run + 1L,
                    pages = listOf(changed) + loaded.pages.drop(1))
                val move = System.nanoTime()
                store.write(revision)
                val elapsed = (System.nanoTime() - move) / 1000
                check(revision == FileDocumentStore(root, Dispatchers.IO).load(doc.id))
                runner.sendStatus(2, Bundle().apply {
                    putString("images", "linked=$linked run=$run bytes=$initialBytes saveUs=$save openUs=${(first-before)/1000} " +
                        "drawUs=${(drawn-first)/1000} nextFourUs=${(end-drawn)/1000} moveSaveUs=$elapsed")
                })
                expected = render(changed)
            }
        } finally {
            root.deleteRecursively()
        }
    }
}
