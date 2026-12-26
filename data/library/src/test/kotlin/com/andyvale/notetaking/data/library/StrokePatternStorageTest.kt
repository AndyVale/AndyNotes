package com.andyvale.notetaking.data.library

import com.andyvale.notetaking.core.document.*
import java.io.DataOutputStream
import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class StrokePatternStorageTest {
    @get:Rule val temporary=TemporaryFolder()
    private fun source()=DocumentElement.InkStroke("stroke",InkBrush(InkBrushFamily.PRESSURE_PEN,0xff123456,1f,0.01f),
        listOf(StrokeSample(0f,0f,0,0.1f,0.2f,0.3f),StrokeSample(30f,0f,50,1f,0.4f,0.5f)),4)
    @Test fun fixedWidthAndHighlightRetainPressureThroughSaveAndPartialErasure()=runTest {
        val root=temporary.newFolder()
        val dispatcher=StandardTestDispatcher(testScheduler)
        val blank=DocumentFactory.blankA4("doc","page","layer",0)
        val strokes=listOf(StrokeTip.FIXED, StrokeTip.HIGHLIGHTER, StrokeTip.PRESSURE_HIGHLIGHTER).mapIndexed { index,tip ->
            source().copy(id=tip.name,captureOrder=index.toLong()).vectorStroke(StrokePattern(),tip)
        }
        val document=blank.copy(pages=listOf(blank.pages.single().copy(layers=listOf(NoteLayer("layer",strokes)))))
        FileDocumentStore(root,dispatcher,{}).write(document)
        assertEquals(document,FileDocumentStore(root,dispatcher,{}).load("doc"))
        for (stroke in strokes) {
            assertEquals(stroke.id.contains("HIGHLIGHTER"),stroke.highlighter)
            val pieces=stroke.eraseNativePart(15f,0f,15f,0f,0.1f)
            assertEquals(2,pieces.size)
            pieces.forEach {
                assertEquals(stroke.id=="PRESSURE_HIGHLIGHTER",it.segmentWidths.isNotEmpty())
                assertEquals(1f,it.baseWidth,0f)
                assertEquals(source().samples,it.sourceInk?.samples)
                assertEquals(stroke.colorArgb,it.colorArgb)
            }
        }
    }
    @Test fun patternedPressureGeometryAndSourceSurviveSaveReopenAndUnchangedReuse()=runTest {
        val root=temporary.newFolder();val dispatcher=StandardTestDispatcher(testScheduler)
        val store=FileDocumentStore(root,dispatcher,{})
        val blank=DocumentFactory.blankA4("doc","page","layer",0)
        val element=source().patterned(StrokePattern(LineStyle.DASHED,phasePoints=2f))
        val document=blank.copy(pages=listOf(blank.pages.single().copy(layers=listOf(NoteLayer("layer",listOf(element))))))
        store.write(document)
        val reopened=FileDocumentStore(root,dispatcher,{}).load("doc")
        assertEquals(document,reopened)
        assertEquals(element.visibleMarks(),(reopened!!.pages.single().layers.single().elements.single() as DocumentElement.NativeStroke).visibleMarks())
        val records=File(root,"doc/pages").listFiles()!!.associate { it.name to it.readBytes().toList() }
        store.write(document.copy(revision=1,updatedAtEpochMillis=1,title="Renamed"))
        assertEquals(records,File(root,"doc/pages").listFiles()!!.associate { it.name to it.readBytes().toList() })
    }
    @Test fun actualVersionFiveNativePageDefaultsToContinuousWithoutInventedSamples() {
        val file=temporary.newFile()
        DataOutputStream(file.outputStream()).use { out ->
            out.writeInt(0x4E544950);out.writeInt(5);out.writeInt(1)
            out.writeUTF("layer");out.writeBoolean(false);out.writeInt(1)
            out.writeUTF("native");out.writeInt(2);out.writeLong(0xff123456);out.writeBoolean(false);out.writeFloat(1f)
            out.writeInt(0);out.writeInt(2);out.writeFloat(0f);out.writeFloat(0f);out.writeFloat(30f);out.writeFloat(0f)
        }
        val digest=MessageDigest.getInstance("SHA-256").digest(file.readBytes()).joinToString("") { "%02x".format(it) }
        val s=PageBinaryCodec.read(file,PageBlob(digest,file.length())).single().elements.single() as DocumentElement.NativeStroke
        assertEquals(StrokePattern(),s.pattern);assertNull(s.sourceInk)
    }
}
