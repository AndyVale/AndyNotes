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
    @Test fun versionTwelveManifestAndVersionEightPageMigrateWithRecoveryRetained()=runTest {
        val dispatcher=StandardTestDispatcher(testScheduler);val root=temporary.newFolder()
        val store=FileDocumentStore(root,dispatcher,{})
        val blank=DocumentFactory.blankA4("old","page","layer",0)
        val stroke=DocumentElement.NativeStroke("stroke",listOf(NativePoint(10f,20f),NativePoint(90f,30f)),3f,emptyList(),0xff123456L,false,StrokePattern(LineStyle.DASHED,phasePoints=2f))
        val document=blank.copy(pages=listOf(blank.pages.single().copy(layers=listOf(NoteLayer("layer",listOf(stroke))))))
        store.write(document)
        val manifest=java.io.File(root,"old/revisions/00000000000000000000.json")
        val page=java.io.File(root,"old/pages").listFiles()!!.single()
        val bytes=page.readBytes();java.nio.ByteBuffer.wrap(bytes).putInt(4,8)
        val hash=java.security.MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        java.io.File(page.parentFile,"$hash.page").writeBytes(bytes)
        val previous=manifest.readText().replace("\"schemaVersion\":15","\"schemaVersion\":12").replace(page.nameWithoutExtension,hash)
        manifest.writeText(previous)
        val migrated=FileDocumentStore(root,dispatcher,{})
        assertEquals(document,migrated.load("old"));migrated.write(document)
        assertEquals(previous,java.io.File(manifest.parentFile,"00000000000000000000.legacy.json").readText())
        assertEquals(document,FileDocumentStore(root,dispatcher,{}).load("old"))
    }

}
