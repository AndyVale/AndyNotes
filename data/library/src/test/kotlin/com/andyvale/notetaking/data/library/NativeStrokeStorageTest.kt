package com.andyvale.notetaking.data.library

import com.andyvale.notetaking.core.document.*
import java.io.File
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class NativeStrokeStorageTest {
    @get:Rule val temporary=TemporaryFolder()
    @Test fun nativeWidthsAndOrderSaveReopenAndReuseUnchangedRecords()=runTest {
        val root=temporary.newFolder();val store=FileDocumentStore(root,StandardTestDispatcher(testScheduler),{})
        val pen=DocumentElement.NativeStroke("native",listOf(NativePoint(1.25f,2f),NativePoint(4f,6f),NativePoint(8f,9f)),2.75f,listOf(1.25f,7.75f),0xff123456L,false)
        val marker=pen.copy(id="highlighter",highlighter=true,colorArgb=0x7fffff00L,segmentWidths=emptyList(),baseWidth=24f)
        val blank=DocumentFactory.blankA4("doc","page","layer",0)
        val document=blank.copy(pages=listOf(blank.pages.single().copy(layers=listOf(NoteLayer("layer",listOf(pen,marker))))))
        store.write(document)
        val reopened=FileDocumentStore(root,StandardTestDispatcher(testScheduler),{}).load("doc")
        assertEquals(document,reopened)
        val records=File(root,"doc/pages").listFiles()!!.associate { it.name to it.readBytes().toList() }
        val renamed=document.copy(revision=1,updatedAtEpochMillis=1,title="Renamed")
        store.write(renamed)
        assertEquals(records,File(root,"doc/pages").listFiles()!!.associate { it.name to it.readBytes().toList() })
        assertEquals(renamed,store.load("doc"))
    }
    @Test fun malformedWidthCountCannotProduceAReadablePageRecord() {
        val bad=DocumentElement.NativeStroke("native",listOf(NativePoint(0f,0f),NativePoint(1f,1f)),2f,listOf(1f,2f),0xff000000L,false)
        try { PageBinaryCodec.write(temporary.newFile(),listOf(NoteLayer("layer",listOf(bad))));fail() }
        catch (_:IllegalArgumentException) { }
    }
}
