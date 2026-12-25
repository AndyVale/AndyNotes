package com.andyvale.notetaking.data.library

import com.andyvale.notetaking.core.document.*
import java.io.File
import java.io.DataOutputStream
import java.security.MessageDigest
import kotlinx.coroutines.test.*
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class XoppMigrationTest {
    @get:Rule val temporary=TemporaryFolder()
    @Test fun realSchemaEightPageFourRecordsRemainReadableAndKeepVerifiedRecoveryCopies()=runTest {
        val root=temporary.newFolder();val dispatcher=StandardTestDispatcher(testScheduler)
        val text=DocumentElement.TextElement("text","# Existing Markdown",TextStyle(sizePoints=12.75f),10f,20f,144f,60f,2,36f,0x80ffff00,
            TextContentType.MARKDOWN,1,listOf(TextSizeRange(2,10,18.25f)),TextPaintedBounds(0f,0f,180f,60f))
        val blank=DocumentFactory.blankA4("doc","page","layer",0)
        val document=blank.copy(pages=listOf(blank.pages.single().copy(layers=listOf(NoteLayer("layer",listOf(text))))))
        val directory=File(root,"doc/pages").apply { mkdirs() };val record=File(directory,"old.page")
        DataOutputStream(record.outputStream()).use { output ->
            output.writeInt(0x4e544950);output.writeInt(4);output.writeInt(1);output.writeUTF("layer");output.writeInt(1)
            output.writeUTF("text");output.writeInt(1)
            val body=text.text.encodeToByteArray();output.writeInt(body.size);output.write(body)
            output.writeInt(text.style.font.ordinal);output.writeFloat(12.75f);output.writeLong(text.style.colorArgb);output.writeBoolean(false);output.writeBoolean(false)
            output.writeFloat(10f);output.writeFloat(20f);output.writeFloat(144f);output.writeFloat(60f);output.writeInt(2)
            output.writeFloat(36f);output.writeLong(0x80ffff00);output.writeInt(TextContentType.MARKDOWN.ordinal);output.writeInt(1)
            output.writeInt(1);output.writeInt(2);output.writeInt(10);output.writeFloat(18.25f)
            output.writeBoolean(true);output.writeFloat(0f);output.writeFloat(0f);output.writeFloat(180f);output.writeFloat(60f)
        }
        val bytes=record.readBytes();val digest=MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        val owned=File(directory,"$digest.page");assertTrue(record.renameTo(owned))
        val metadata=document.copy(pages=document.pages.map { it.copy(layers=it.layers.map { l -> l.copy(elements=emptyList()) }) })
        val json="{\"schemaVersion\":8,\"document\":"+Json.encodeToString(NoteDocument.serializer(),metadata)+",\"pageBlobs\":{\"page\":{\"sha256\":\"$digest\",\"bytes\":${bytes.size}}}}"
        val revisions=File(root,"doc/revisions").apply { mkdirs() };val manifest=File(revisions,"00000000000000000000.json").apply { writeText(json) }
        val store=FileDocumentStore(root,dispatcher,{})
        val loaded=checkNotNull(store.load("doc"));assertEquals(document,loaded)
        store.write(loaded)
        assertEquals(json,File(revisions,"00000000000000000000.legacy.json").readText())
        assertTrue(manifest.readText().contains("\"schemaVersion\":14"))
        assertArrayEquals(bytes,owned.readBytes())
        assertEquals(document,FileDocumentStore(root,dispatcher,{}).load("doc"))
    }
    @Test fun nativeGraphicsLayerNamesSourceAndTextPolicyRoundTripWithoutTouchingPriorRevision()=runTest {
        val root=temporary.newFolder();val dispatcher=StandardTestDispatcher(testScheduler);val store=FileDocumentStore(root,dispatcher,{})
        val blank=DocumentFactory.blankA4("doc","page","layer",0);store.write(blank)
        val prior=File(root,"doc/revisions/00000000000000000000.json").readBytes()
        val graphic=DocumentElement.NativeGraphic("formula",1.25f,-2.5f,40f,30f,NativeGraphicKind.PDF_FORMULA,"JVBERi0=","\\frac{1}{2}")
        val text=DocumentElement.TextElement("native-text","Explicit\nnewline",TextStyle(sizePoints=12.75f),10f,50f,100f,40f,nativeLayout=true)
        val source=ImportedSource("owned-original","a".repeat(64))
        val document=blank.copy(revision=1,updatedAtEpochMillis=1,importedSource=source,pages=listOf(blank.pages.single().copy(
            background=PageBackground.XoppPaper(0xffffffffL,XoppPaperStyle.DOTTED),layers=listOf(NoteLayer("layer",listOf(graphic,text),"Imported layer")))))
        store.write(document)
        assertArrayEquals(prior,File(root,"doc/revisions/00000000000000000000.json").readBytes())
        assertEquals(document,FileDocumentStore(root,dispatcher,{}).load("doc"))
    }
    @Test fun failedNewRevisionLeavesTheVerifiedPreviousNativeRecordReadable()=runTest {
        val root=temporary.newFolder();val dispatcher=StandardTestDispatcher(testScheduler)
        val blank=DocumentFactory.blankA4("doc","page","layer",0)
        val native=DocumentElement.NativeStroke("native",listOf(NativePoint(0f,0f),NativePoint(1f,1f)),2f,emptyList(),0xff000000L,false)
        val doc=blank.copy(pages=listOf(blank.pages.single().copy(layers=listOf(NoteLayer("layer",listOf(native))))))
        FileDocumentStore(root,dispatcher,{}).write(doc)
        val failing=FileDocumentStore(root,dispatcher,{ throw java.io.IOException("Injected directory sync failure") })
        try { failing.write(doc.copy(revision=1,updatedAtEpochMillis=1,title="Changed"));fail() } catch (_:java.io.IOException) { }
        assertEquals(doc,FileDocumentStore(root,dispatcher,{}).load("doc"))
    }
}
