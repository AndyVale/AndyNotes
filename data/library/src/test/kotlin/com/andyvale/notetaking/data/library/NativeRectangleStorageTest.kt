package com.andyvale.notetaking.data.library

import com.andyvale.notetaking.core.document.*
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class NativeRectangleStorageTest {
    @get:Rule val temporary=TemporaryFolder()
    @Test fun fillOpacityAndRecoveryProvenanceSurvivePageRecordAndManifest()=runTest {
        val dispatcher=StandardTestDispatcher(testScheduler);val root=temporary.newFolder();val store=FileDocumentStore(root,dispatcher,{})
        val shape=DocumentElement.NativeGraphic("background",10f,20f,100f,40f,NativeGraphicKind.FILLED_RECTANGLE,"",rectangle=NativeRectangleStyle(0xffff0000L,128))
        val blank=DocumentFactory.blankA4("doc","page","layer",0)
        val source=ImportedSource("companion","a".repeat(64))
        val document=blank.copy(importedCompanion=source,importWarnings=listOf("Metadata changed."),pages=listOf(blank.pages.single().copy(layers=listOf(NoteLayer("layer",listOf(shape))))))
        store.write(document)
        val loaded=FileDocumentStore(root,dispatcher,{}).load("doc")!!
        assertEquals(document,loaded)
        val moved=StrokeTransform(dx=10f,dy=20f,scale=2f).apply(shape)
        assertEquals(200f,moved.widthPoints,0f);assertEquals(128,moved.rectangle!!.fillOpacity)
    }
}
