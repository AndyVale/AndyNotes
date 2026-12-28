package com.andyvale.notetaking.data.library

import com.andyvale.notetaking.core.document.*
import java.io.File
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class RecognizedInkStorageTest {
    @get:Rule val temporary=TemporaryFolder()
    private val source=DocumentElement.InkStroke("source",InkBrush(InkBrushFamily.PRESSURE_PEN,0xff123456,1f,.01f),
        listOf(StrokeSample(1f,2f,0,.2f,.3f,.4f),StrokeSample(100f,3f,70,.8f,.4f,.5f)),3)
    @Test fun explicitGeometryOriginalSamplesAndEditedFragmentsSurviveRecoveryAndReopen()=runTest {
        val root=temporary.newFolder();val dispatcher=StandardTestDispatcher(testScheduler)
        val store=FileDocumentStore(root,dispatcher,{})
        val blank=DocumentFactory.blankA4("doc","page","layer",0);store.write(blank)
        val shape=source.recognized(ShapeGeometry(ShapeKind.LINE,listOf(NativePoint(1f,2f),NativePoint(100f,2f))),StrokePattern(LineStyle.DOTTED,phasePoints=1.25f))
        val pieces=shape.eraseNativePart(50f,2f,50f,2f,3f).mapIndexed { i,s -> s.withIdentity("fragment-$i",3) }
        val doc=blank.copy(revision=1,updatedAtEpochMillis=1,pages=listOf(blank.pages.single().copy(layers=listOf(NoteLayer("layer",pieces)))))
        store.write(doc)
        assertEquals(doc,FileDocumentStore(root,dispatcher,{}).load("doc"))
        val newest=File(root,"doc/revisions/00000000000000000001.json");val saved=newest.readBytes()
        newest.writeText("broken")
        assertEquals(blank,FileDocumentStore(root,dispatcher,{}).load("doc"))
        newest.writeBytes(saved)
        val reopened=FileDocumentStore(root,dispatcher,{}).load("doc")!!
        assertEquals(doc,reopened)
        reopened.pages.single().layers.single().elements.forEach { element ->
            val s=element as DocumentElement.NativeStroke
            val provenance=checkNotNull(s.recognition)
            assertEquals(source,provenance.original)
            assertEquals(ShapeKind.FRAGMENT,provenance.geometry.kind)
            assertEquals(s.points,provenance.geometry.anchors)
        }
    }
    @Test fun arrowPathBreaksSurviveBinaryRecords() {
        val shape=source.recognized(ShapeGeometry(ShapeKind.ARROW,listOf(NativePoint(0f,40f),NativePoint(100f,40f),NativePoint(70f,10f),NativePoint(70f,70f))),StrokePattern(LineStyle.DOTTED))
        val file=temporary.newFile();val blob=PageBinaryCodec.write(file,listOf(NoteLayer("layer",listOf(shape))))
        val loaded=PageBinaryCodec.read(file,blob).single().elements.single() as DocumentElement.NativeStroke
        assertEquals(shape,loaded);assertEquals(shape.visibleMarks(),loaded.visibleMarks())
    }
}
