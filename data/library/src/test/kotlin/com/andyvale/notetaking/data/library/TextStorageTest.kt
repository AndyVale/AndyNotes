package com.andyvale.notetaking.data.library

import com.andyvale.notetaking.core.document.*
import java.io.File
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class TextStorageTest {
    @get:Rule val temporary=TemporaryFolder()
    @Test fun largeUnicodeTextAndInkRoundTripWithoutUtfLengthTruncation()=runTest {
        val root=temporary.newFolder();val store=FileDocumentStore(root,StandardTestDispatcher(testScheduler),{})
        val body="café αβ\n".repeat(9000)
        val text=DocumentElement.TextElement("text",body,TextStyle(TextFont.SERIF,12.5f,0xff112233,true,true),12.25f,-9.5f,200f,1000f)
        val ink=DocumentElement.InkStroke("ink",InkBrush(InkBrushFamily.PRESSURE_PEN,0xff000000,2f,.1f),listOf(StrokeSample(1f,2f,0,.7f)),0)
        val doc=DocumentFactory.blankA4("doc","page","layer",0).let { it.copy(pages=listOf(it.pages.single().copy(layers=listOf(NoteLayer("layer",listOf(text,ink)))))) }
        store.write(doc);assertEquals(doc,store.load("doc"))
    }
    @Test fun schemaFiveCompactPageRecordsAreReadAndCheckpointedWithoutDroppingInk()=runTest {
        val root=temporary.newFolder();val store=FileDocumentStore(root,StandardTestDispatcher(testScheduler),{})
        val ink=DocumentElement.InkStroke("ink",InkBrush(InkBrushFamily.PRESSURE_PEN,0xff000000,2f,.1f),listOf(StrokeSample(1f,2f,0,.7f)),0)
        val doc=DocumentFactory.blankA4("doc","page","layer",0).let { it.copy(pages=listOf(it.pages.single().copy(layers=listOf(NoteLayer("layer",listOf(ink)))))) }
        store.write(doc)
        // Version 1 and 2 have identical ink-only payloads; construct the prior format explicitly.
        val blob=File(root,"doc/pages").listFiles()!!.single { it.extension=="page" }
        val bytes=blob.readBytes();java.nio.ByteBuffer.wrap(bytes).putInt(4,1)
        val digest=java.security.MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        val prior=File(blob.parentFile,"$digest.page").apply { writeBytes(bytes) }
        val manifest=File(root,"doc/revisions/00000000000000000000.json")
        val old=manifest.readText().replace("\"schemaVersion\":6","\"schemaVersion\":5").replace(blob.nameWithoutExtension,prior.nameWithoutExtension)
        manifest.writeText(old)
        val reopened=FileDocumentStore(root,StandardTestDispatcher(testScheduler),{})
        val loaded=checkNotNull(reopened.load("doc"));assertEquals(doc,loaded)
        reopened.write(loaded);assertEquals(doc,reopened.load("doc"))
        assertEquals(old,File(manifest.parentFile,"00000000000000000000.legacy.json").readText())
        assertTrue(manifest.readText().contains("\"schemaVersion\":6"))
    }
}
