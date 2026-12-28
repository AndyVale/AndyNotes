package com.andyvale.notetaking.data.library

import com.andyvale.notetaking.core.document.*
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35])
class LargeNoteStorageTest {
    @get:Rule val temporary=TemporaryFolder()
    private fun note(points:Int):NoteDocument {
        val sampleList=List(points) { i -> StrokeSample(i%500+0.25f,i%700+0.5f,i.toLong(),0.4f,0.2f,0.3f,i%3==0) }
        val stroke=DocumentElement.InkStroke("stroke",InkBrush(InkBrushFamily.PRESSURE_PEN,0xff123456,2f,0.1f),sampleList,0)
        return DocumentFactory.blankA4("document","page","layer",0).let { d ->
            d.copy(pages=listOf(d.pages.single().copy(layers=listOf(NoteLayer("layer",listOf(stroke))))))
        }
    }
    @Test fun densePageReopensWithAllSamplesAndMetadata() = runTest {
        val root=temporary.newFolder();val store=FileDocumentStore(root,StandardTestDispatcher(testScheduler),{})
        val document=note(120000)
        store.write(document)
        val loaded=checkNotNull(store.load(document.id))
        assertTrue("All fields and observed sample values must round-trip",document==loaded)
        assertTrue((loaded.pages.single().layers.single().elements.single() as DocumentElement.InkStroke).samples is PackedStrokeSamples)
        assertTrue(File(root,"document/revisions/00000000000000000000.json").length()<4096)
        assertTrue(File(root,"document/pages").walkTopDown().filter { it.isFile }.sumOf { it.length() }<4L*1024*1024)
    }
    @Test fun hundredsOfPagesUseIndependentRecordsAndOnlyChangedPagesAreRewritten() = runTest {
        val root=temporary.newFolder();val store=FileDocumentStore(root,StandardTestDispatcher(testScheduler),{})
        val source=note(67).pages.single()
        val pages=List(300) { i -> source.copy(id="page-$i",layers=listOf(NoteLayer("layer-$i",
            List(500) { n -> (source.layers.single().elements.single() as DocumentElement.InkStroke).copy(id="stroke-$i-$n",captureOrder=n.toLong()) }))) }
        val document=DocumentFactory.blankA4("document","page","layer",0).copy(pages=pages)
        store.write(document)
        val records=File(root,"document/pages").listFiles()!!.filter { it.extension=="page" }.associate { it.name to it.lastModified() }
        assertEquals(300,records.size)
        val page=pages.first();val stroke=page.layers.single().elements.first() as DocumentElement.InkStroke
        val changedLayer=NoteLayer("layer-0",listOf(stroke.copy(brush=stroke.brush.copy(sizePoints=3f)))+page.layers.single().elements.drop(1))
        val changedPage=page.copy(layers=listOf(changedLayer))
        val changed=document.copy(revision=1,updatedAtEpochMillis=1,pages=listOf(changedPage)+pages.drop(1))
        store.write(changed)
        assertEquals(records,File(root,"document/pages").listFiles()!!.filter { it.name in records }.associate { it.name to it.lastModified() })
        val loaded=checkNotNull(store.load(document.id))
        assertEquals(300,loaded.pages.size)
        assertEquals(500,loaded.pages.last().layers.single().elements.size)
        assertEquals(67,(loaded.pages.last().layers.single().elements.last() as DocumentElement.InkStroke).samples.size)
        assertEquals(1,store.scan().summaries.size)
        assertTrue(store.scan().documents.isEmpty())
    }

    @Test fun unsupportedPageHeaderCannotBeReadAsCurrentInk() = runTest {
        val file = temporary.newFile()
        val blob = PageBinaryCodec.write(file, note(67).pages.single().layers)
        java.io.RandomAccessFile(file, "rw").use { it.seek(4); it.writeInt(999) }
        val digest = java.security.MessageDigest.getInstance("SHA-256").digest(file.readBytes())
            .joinToString("") { "%02x".format(it) }
        val error = runCatching { PageBinaryCodec.read(file, blob.copy(sha256 = digest)) }.exceptionOrNull()
        assertTrue(error is UnsupportedStorageVersionException)
    }
}
