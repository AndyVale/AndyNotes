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
    @Test fun richRecordsRoundTripAndUntouchedPagesReuseTheirBytes()=runTest {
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
}
