package com.andyvale.notetaking.data.library

import android.os.SystemClock
import android.os.Trace
import androidx.test.platform.app.InstrumentationRegistry
import com.andyvale.notetaking.core.document.*
import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

/** Runs only in the separate library test package; never opens the production library. */
class LargeNoteStorageDeviceTest {
    private val context=InstrumentationRegistry.getInstrumentation().targetContext
    private val json=Json { encodeDefaults=true;ignoreUnknownKeys=true }
    @Serializable private data class Envelope(val schemaVersion:Int=4,val document:NoteDocument)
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
        val encoded=measured("Storage.legacyEncode") { json.encodeToString(Envelope.serializer(),Envelope(document=document)) }
        measured("Storage.legacyDecode") {
            json.parseToJsonElement(encoded)
            json.decodeFromString(Envelope.serializer(),encoded).document.requireValid()
        }
        val store=FileDocumentStore(root,Dispatchers.IO)
        measured("Storage.pageSave") { runBlocking { store.write(document) } }
        val loaded=measured("Storage.pageLoad") { runBlocking { store.load(document.id) } }
        assertTrue(document==loaded)
        measured("Storage.summaryScan") { runBlocking { assertEquals(1,store.scan().summaries.size) } }
        val payload=File(root,"${document.id}/pages").listFiles()!!.sumOf { it.length() }
        results.appendText("{\"legacyBytes\":"+encoded.toByteArray().size+",\"pageBytes\":"+payload+"}\n")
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

    @Test fun suppliedPrivateCopyMigratesWithoutChangingAnyContent() = runBlocking {
        check(context.packageName.endsWith(".test"))
        val supplied=File(context.filesDir,"private-note-case.json")
        org.junit.Assume.assumeTrue("Optional private recovery copy not supplied",supplied.exists())
        val document=json.decodeFromString(Envelope.serializer(),supplied.readText()).document
        val root=File(context.filesDir,"private-migration").apply { deleteRecursively();mkdirs() }
        val revisions=File(root,"${document.id}/revisions").apply { mkdirs() }
        val source=File(revisions,document.revision.toString().padStart(20,'0')+".json")
        supplied.copyTo(source)
        val store=FileDocumentStore(root,Dispatchers.IO)
        val before=measured("Storage.privateLegacyLoad") { runBlocking { checkNotNull(store.load(document.id)) } }
        measured("Storage.privateMigration") { runBlocking { store.write(before) } }
        val after=measured("Storage.privatePageLoad") { runBlocking { checkNotNull(store.load(document.id)) } }
        assertTrue("Page/layer/stroke ordering, brushes and every sample must remain identical",before==after)
        assertEquals(document.revision,after.revision)
        measured("Storage.privateSummaryScan") { runBlocking { store.scan() } }
        results.appendText("{\"privateSemanticEquality\":true,\"pages\":"+after.pages.size+",\"samples\":"+
            after.pages.sumOf { p -> p.layers.sumOf { l -> l.elements.sumOf { (it as DocumentElement.InkStroke).samples.size } } }+"}\n")
    }
}
