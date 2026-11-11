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
        val text=DocumentElement.TextElement("text",body,TextStyle(TextFont.SERIF,12.5f,0xff112233,true,true),12.25f,-9.5f,200f,1000f,2,40f,0x80ffff00)
        val ink=DocumentElement.InkStroke("ink",InkBrush(InkBrushFamily.PRESSURE_PEN,0xff000000,2f,.1f),listOf(StrokeSample(1f,2f,0,.7f)),0)
        val doc=DocumentFactory.blankA4("doc","page","layer",0).let { it.copy(pages=listOf(it.pages.single().copy(layers=listOf(NoteLayer("layer",listOf(text,ink)))))) }
        store.write(doc);assertEquals(doc,store.load("doc"))
    }
    @Test fun schemaEightRichRecordsRoundTripAndUntouchedPagesReuseTheirBytes()=runTest {
        val root=temporary.newFolder();val store=FileDocumentStore(root,StandardTestDispatcher(testScheduler),{})
        val source="# Heading\n\nSelected source and math"
        val text=DocumentElement.TextElement("rich",source,TextStyle(sizePoints=12.5f),20f,30f,100f,80f,2,40f,0x80ffff00,
            TextContentType.MARKDOWN,1,listOf(TextSizeRange(2,9,24.25f)),TextPaintedBounds(-5f,0f,700f,80f))
        val blank=DocumentFactory.blankA4("doc","page","layer",0)
        val richPage=blank.pages.single().copy(layers=listOf(NoteLayer("layer",listOf(text))))
        val second=blank.pages.single().copy(id="second",layers=listOf(NoteLayer("second-layer",emptyList())))
        val document=blank.copy(pages=listOf(richPage,second))
        store.write(document);assertEquals(document,store.load("doc"))
        val records=File(root,"doc/pages").listFiles()!!.associate { it.name to it.readBytes().toList() }
        val changed=document.copy(revision=1,updatedAtEpochMillis=1,title="Changed metadata")
        store.write(changed);assertEquals(changed,store.load("doc"))
        assertEquals(records,File(root,"doc/pages").listFiles()!!.associate { it.name to it.readBytes().toList() })
    }
    @Test fun versionTwoTextRecordsDeriveTransparentLegacyGeometry() {
        val file=temporary.newFile()
        java.io.DataOutputStream(file.outputStream()).use { out ->
            out.writeInt(0x4E544950);out.writeInt(2);out.writeInt(1)
            out.writeUTF("layer");out.writeInt(1);out.writeUTF("text");out.writeInt(1)
            val body="Legacy text".encodeToByteArray();out.writeInt(body.size);out.write(body)
            out.writeInt(0);out.writeFloat(12f);out.writeLong(0xff000000);out.writeBoolean(false);out.writeBoolean(false)
            out.writeFloat(10f);out.writeFloat(20f);out.writeFloat(80f);out.writeFloat(15f);out.writeInt(1)
        }
        val digest=java.security.MessageDigest.getInstance("SHA-256").digest(file.readBytes()).joinToString("") { "%02x".format(it) }
        val text=PageBinaryCodec.read(file,PageBlob(digest,file.length())).single().elements.single() as DocumentElement.TextElement
        assertEquals(1,text.layoutVersion);assertEquals(0L,text.backgroundArgb);assertEquals(15f,text.minimumHeightPoints,0f)
        assertEquals("Legacy text",text.text)
    }
    @Test fun versionThreeFrameRecordsRemainPlainWithTheirExactGeometry() {
        val file=temporary.newFile()
        java.io.DataOutputStream(file.outputStream()).use { out ->
            out.writeInt(0x4E544950);out.writeInt(3);out.writeInt(1)
            out.writeUTF("layer");out.writeInt(1);out.writeUTF("text");out.writeInt(1)
            val body="**Legacy literal**".encodeToByteArray();out.writeInt(body.size);out.write(body)
            out.writeInt(0);out.writeFloat(12.5f);out.writeLong(0xff123456);out.writeBoolean(false);out.writeBoolean(false)
            out.writeFloat(10f);out.writeFloat(20f);out.writeFloat(80f);out.writeFloat(45f);out.writeInt(2)
            out.writeFloat(30f);out.writeLong(0x80ffff00)
        }
        val digest=java.security.MessageDigest.getInstance("SHA-256").digest(file.readBytes()).joinToString("") { "%02x".format(it) }
        val text=PageBinaryCodec.read(file,PageBlob(digest,file.length())).single().elements.single() as DocumentElement.TextElement
        assertEquals("**Legacy literal**",text.text);assertEquals(TextContentType.PLAIN,text.contentType)
        assertEquals(30f,text.minimumHeightPoints,0f);assertEquals(45f,text.heightPoints,0f)
        assertEquals(0x80ffff00,text.backgroundArgb);assertTrue(text.fontSizes.isEmpty());assertNull(text.paintedBounds)
    }
    @Test fun schemaFiveCompactPageRecordsAreReadAndCheckpointedWithoutDroppingInk()=runTest {
        val root=temporary.newFolder();val store=FileDocumentStore(root,StandardTestDispatcher(testScheduler),{})
        val ink=DocumentElement.InkStroke("ink",InkBrush(InkBrushFamily.PRESSURE_PEN,0xff000000,2f,.1f),listOf(StrokeSample(1f,2f,0,.7f)),0)
        val doc=DocumentFactory.blankA4("doc","page","layer",0).let { it.copy(pages=listOf(it.pages.single().copy(layers=listOf(NoteLayer("layer",listOf(ink)))))) }
        store.write(doc)
        // Construct an actual version-1 record; newer records also store layer names.
        val blob=File(root,"doc/pages").listFiles()!!.single { it.extension=="page" }
        val encoded=java.io.ByteArrayOutputStream()
        java.io.DataOutputStream(encoded).use { output ->
            output.writeInt(0x4E544950);output.writeInt(1);output.writeInt(1)
            output.writeUTF("layer");output.writeInt(1);output.writeUTF("ink");output.writeInt(0)
            output.writeLong(ink.brush.colorArgb);output.writeFloat(ink.brush.sizePoints);output.writeFloat(ink.brush.epsilonPoints)
            output.writeLong(0);output.writeInt(1)
            output.writeFloat(1f);output.writeFloat(2f);output.writeLong(0)
            output.writeFloat(.7f);output.writeFloat(0f);output.writeFloat(0f);output.writeInt(1)
        }
        val bytes=encoded.toByteArray()
        val digest=java.security.MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        val prior=File(blob.parentFile,"$digest.page").apply { writeBytes(bytes) }
        val manifest=File(root,"doc/revisions/00000000000000000000.json")
        val old=manifest.readText().replace("\"schemaVersion\":13","\"schemaVersion\":5").replace(blob.nameWithoutExtension,prior.nameWithoutExtension)
            .replace("\"bytes\":${blob.length()}","\"bytes\":${prior.length()}")
        manifest.writeText(old)
        val reopened=FileDocumentStore(root,StandardTestDispatcher(testScheduler),{})
        val loaded=checkNotNull(reopened.load("doc"));assertEquals(doc,loaded)
        reopened.write(loaded);assertEquals(doc,reopened.load("doc"))
        assertEquals(old,File(manifest.parentFile,"00000000000000000000.legacy.json").readText())
        assertTrue(manifest.readText().contains("\"schemaVersion\":13"))
    }
}
