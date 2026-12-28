package com.andyvale.notetaking.data.library

import android.os.SystemClock
import android.os.Trace
import androidx.test.platform.app.InstrumentationRegistry
import com.andyvale.notetaking.core.document.*
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

/** Runs only in the separate library test package; never opens the production library. */
class LargeNoteStorageDeviceTest {
    private val context=InstrumentationRegistry.getInstrumentation().targetContext
    private val results=File(context.filesDir,"storage-measurements.jsonl")
    private fun <T> measured(name:String,block:()->T):T {
        val start=SystemClock.elapsedRealtimeNanos();Trace.beginSection(name)
        try { return block() } finally {
            Trace.endSection()
            results.appendText("{\"operation\":\"$name\",\"milliseconds\":"+(SystemClock.elapsedRealtimeNanos()-start)/1000000.0+"}\n")
        }
    }
    private fun fixture():NoteDocument {
        val points=List(67) { i -> StrokeSample(i*1f,i*0.5f,i.toLong(),0.5f,0.2f,0.1f) }
        val strokes=List(1500) { i -> DocumentElement.InkStroke("stroke-$i",InkBrush(InkBrushFamily.PRESSURE_PEN,0xff123456,2f,0.1f),points,i.toLong()) }
        return DocumentFactory.blankA4("large-note","page","layer",0).let { it.copy(pages=listOf(it.pages.single().copy(layers=listOf(NoteLayer("layer",strokes))))) }
    }
    @Test fun compactPageSaveLoadAndLibraryScan() = runBlocking {
        check(context.packageName.endsWith(".test"))
        val document=fixture();val root=File(context.filesDir,"synthetic-storage").apply { deleteRecursively();mkdirs() }
        val store=FileDocumentStore(root,Dispatchers.IO)
        measured("Storage.pageSave") { runBlocking { store.write(document) } }
        val loaded=measured("Storage.pageLoad") { runBlocking { store.load(document.id) } }
        assertTrue(document==loaded)
        measured("Storage.summaryScan") { runBlocking { assertEquals(1,store.scan().summaries.size) } }
        val payload=File(root,"${document.id}/pages").listFiles()!!.sumOf { it.length() }
        results.appendText("{\"pageBytes\":"+payload+"}\n")
    }
    @Test fun threeHundredPopulatedPagesSaveAndOpenWithMappedSamples():Unit = runBlocking {
        check(context.packageName.endsWith(".test"))
        val template=fixture().pages.single()
        val source=template.layers.single().elements.take(500).map { it as DocumentElement.InkStroke }
        val pages=List(300) { n -> template.copy(id="page-$n",layers=listOf(NoteLayer("layer-$n",source.mapIndexed { i,s -> s.copy(id="stroke-$n-$i") }))) }
        val document=DocumentFactory.blankA4("hundreds","page","layer",0).copy(pages=pages)
        val root=File(context.filesDir,"dense-storage").apply { deleteRecursively();mkdirs() }
        val store=FileDocumentStore(root,Dispatchers.IO)
        measured("Storage.300PageSave") { runBlocking { store.write(document) } }
        val loaded=measured("Storage.300PageLoad") { runBlocking { checkNotNull(store.load(document.id)) } }
        assertEquals(300,loaded.pages.size)
        assertEquals(500,loaded.pages.last().layers.single().elements.size)
        assertTrue((loaded.pages.last().layers.single().elements.last() as DocumentElement.InkStroke).samples is PackedStrokeSamples)
        measured("Storage.300PageSummary") { runBlocking { assertEquals(1,store.scan().summaries.size) } }
        val bytes=File(root,"hundreds/pages").listFiles()!!.sumOf { it.length() }
        results.appendText("{\"densePages\":300,\"denseStrokes\":150000,\"denseSamples\":10050000,\"densePayloadBytes\":"+bytes+"}\n")
    }
}
