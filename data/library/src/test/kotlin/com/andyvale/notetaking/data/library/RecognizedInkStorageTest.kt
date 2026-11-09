package com.andyvale.notetaking.data.library

import com.andyvale.notetaking.core.document.*
import java.io.DataOutputStream
import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.test.*
import kotlinx.serialization.json.Json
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
    @Test fun actualPageSixPatternRetainsStyleAndDefaultsToNoRecognition() {
        val file=temporary.newFile();val stroke=source.patterned(StrokePattern(LineStyle.DASHED,phasePoints=2.5f))
        DataOutputStream(file.outputStream()).use { out ->
            out.writeInt(0x4E544950);out.writeInt(6);out.writeInt(1)
            out.writeUTF("layer");out.writeBoolean(false);out.writeInt(1)
            out.writeUTF(stroke.id);out.writeInt(2);out.writeLong(stroke.colorArgb);out.writeBoolean(false);out.writeFloat(stroke.baseWidth)
            out.writeInt(stroke.segmentWidths.size);stroke.segmentWidths.forEach(out::writeFloat)
            out.writeInt(stroke.points.size);stroke.points.forEach { out.writeFloat(it.x);out.writeFloat(it.y) }
            out.writeInt(stroke.pattern.style.ordinal);out.writeFloat(6f);out.writeFloat(3f);out.writeFloat(2.5f)
            out.writeBoolean(true);val bytes=Json.encodeToString(source).encodeToByteArray();out.writeInt(bytes.size);out.write(bytes)
        }
        val digest=MessageDigest.getInstance("SHA-256").digest(file.readBytes()).joinToString("") { "%02x".format(it) }
        val restored=PageBinaryCodec.read(file,PageBlob(digest,file.length())).single().elements.single() as DocumentElement.NativeStroke
        assertEquals(stroke,restored);assertNull(restored.recognition)
    }
}
