package com.andyvale.notetaking.data.library

import com.andyvale.notetaking.core.document.*
import java.io.File
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class CurvedArrowStorageTest {
    @get:Rule val temporary=TemporaryFolder()
    private val source=DocumentElement.InkStroke("source",InkBrush(InkBrushFamily.PRESSURE_PEN,0xff123456,2f,.01f),
        listOf(StrokeSample(0f,50f,0,.2f,-.3f,-1.5f),StrokeSample(140f,50f,20,.8f)),3)
    private val geometry=ShapeGeometry(ShapeKind.ARROW,listOf(NativePoint(0f,50f),NativePoint(140f,50f),NativePoint(110f,40f),NativePoint(135f,20f)),
        listOf(CubicBezier(NativePoint(0f,50f),NativePoint(35f,-20f),NativePoint(100f,-20f),NativePoint(140f,50f))))
    @Test fun curvedGeometryEditsStylesAndOriginalSamplesSurviveDurabilityAndRecovery()=runTest {
        val root=temporary.newFolder();val dispatcher=StandardTestDispatcher(testScheduler)
        val store=FileDocumentStore(root,dispatcher,{})
        val blank=DocumentFactory.blankA4("doc","page","layer",0);store.write(blank)
        val shapes=LineStyle.entries.map { style ->
            val original=source.recognized(geometry,StrokePattern(style,phasePoints=1.25f),2)
            StrokeTransform(dx=10f,dy=50f,scale=1.5f,radians=.4f).apply(original).withIdentity(style.name,3)
        }
        val edited=(shapes[0] as DocumentElement.NativeStroke).eraseNativePart(95f,62f,95f,62f,12f)
        val elements=shapes+edited.mapIndexed { i,s->s.withIdentity("fragment-$i",3) }
        val document=blank.copy(revision=1,updatedAtEpochMillis=1,pages=listOf(blank.pages.single().copy(layers=listOf(NoteLayer("layer",elements)))))
        store.write(document)
        assertEquals(document,FileDocumentStore(root,dispatcher,{}).load("doc"))
        val manifest=File(root,"doc/revisions/00000000000000000001.json")
        assertTrue(manifest.readText().contains("\"schemaVersion\":14"))
        manifest.writeText("interrupted")
        assertEquals(blank,FileDocumentStore(root,dispatcher,{}).load("doc"))
    }
    @Test fun closedAndOpenHeadsSurviveReopenAndRecoveryTogether()=runTest {
        val root=temporary.newFolder()
        val dispatcher=StandardTestDispatcher(testScheduler)
        val store=FileDocumentStore(root,dispatcher,{})
        val blank=DocumentFactory.blankA4("doc","page","layer",0)
        val arrows=listOf(false,true).map { closed ->
            val shape=source.recognized(geometry.copy(closedArrowHead=closed),StrokePattern(),6)
            StrokeTransform(dx=10f,dy=5f,scale=1.5f).apply(shape).withIdentity("arrow-$closed",3)
        }
        val doc=blank.copy(pages=listOf(blank.pages.single().copy(layers=listOf(NoteLayer("layer",arrows)))))
        store.write(doc)
        assertEquals(doc,FileDocumentStore(root,dispatcher,{}).load("doc"))
        store.write(doc.copy(revision=1,updatedAtEpochMillis=1))
        File(root,"doc/revisions/00000000000000000001.json").writeText("interrupted")
        assertEquals(doc,FileDocumentStore(root,dispatcher,{}).load("doc"))
    }

    @Test fun actualVersionSevenLegacyArrowRecordMigratesWithoutChangingItsProjection()=runTest {
        val root=temporary.newFolder();val dispatcher=StandardTestDispatcher(testScheduler)
        val store=FileDocumentStore(root,dispatcher,{})
        val legacyGeometry=geometry.copy(arrowShaft=emptyList())
        val shape=source.recognized(legacyGeometry,StrokePattern(LineStyle.DASHED,phasePoints=2f),1)
        val blank=DocumentFactory.blankA4("old","page","layer",0)
        val document=blank.copy(pages=listOf(blank.pages.single().copy(layers=listOf(NoteLayer("layer",listOf(shape))))))
        store.write(document)
        val manifest=File(root,"old/revisions/00000000000000000000.json")
        val page=File(root,"old/pages").listFiles()!!.single()
        val bytes=page.readBytes();java.nio.ByteBuffer.wrap(bytes).putInt(4,7)
        val sha=java.security.MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        File(page.parentFile,"$sha.page").writeBytes(bytes)
        val prior=manifest.readText().replace("\"schemaVersion\":14","\"schemaVersion\":11").replace(page.nameWithoutExtension,sha)
        manifest.writeText(prior)
        val reopened=checkNotNull(FileDocumentStore(root,dispatcher,{}).load("old"))
        assertEquals(document,reopened)
        val migration=FileDocumentStore(root,dispatcher,{})
        migration.write(checkNotNull(migration.load("old")))
        assertEquals(prior,File(manifest.parentFile,"00000000000000000000.legacy.json").readText())
        assertEquals(document,FileDocumentStore(root,dispatcher,{}).load("old"))
        val restored=document.pages.single().layers.single().elements.single() as DocumentElement.NativeStroke
        assertEquals(listOf(3),restored.pathBreaks);assertEquals(shape.points,restored.points)
    }
}
