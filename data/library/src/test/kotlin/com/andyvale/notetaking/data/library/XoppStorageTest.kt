package com.andyvale.notetaking.data.library

import com.andyvale.notetaking.core.document.*
import java.io.File
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class XoppStorageTest {
    @get:Rule val temporary=TemporaryFolder()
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
