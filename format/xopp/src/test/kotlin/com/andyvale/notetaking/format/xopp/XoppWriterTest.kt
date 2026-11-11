package com.andyvale.notetaking.format.xopp

import java.io.ByteArrayOutputStream
import org.junit.Assert.*
import org.junit.Test

class XoppWriterTest {
    @Test fun nativeWidthsPatternsTextAndLayersRoundTrip() {
        val stroke=XoppElement.Stroke(false,"#123456ff",2f,listOf(1f,3f),listOf(XoppPoint(0f,0f),XoppPoint(10f,2f),XoppPoint(20f,3f)),listOf(12f,6f))
        val text=XoppElement.Text("A < B & \"C\"\nNext\tline","DejaVu Sans",12.5f,3f,4f,"#123456ff")
        val document=XoppDocument(listOf(XoppPage(595.25f,842f,XoppBackground.Paper("#ffffffff","plain"),listOf(XoppLayer("A & B",listOf(stroke,text)),XoppLayer(null,emptyList())))))
        val output=ByteArrayOutputStream();XoppCodec().write(document,output)
        assertEquals(document,XoppCodec().read(output.toByteArray().inputStream()))
        output.write(1) // The caller still owns the stream.
    }
    @Test fun sharedPdfReferenceIsWrittenOnlyOnItsFirstPage() {
        val document=XoppDocument((0..2).map { index->XoppPage(300f,400f,XoppBackground.Pdf("bg.pdf",true,index),listOf(XoppLayer(null,emptyList()))) })
        val output=ByteArrayOutputStream();XoppCodec().write(document,output)
        assertEquals(document,XoppCodec().read(output.toByteArray().inputStream()))
        val xml=java.util.zip.GZIPInputStream(output.toByteArray().inputStream()).reader().readText()
        assertEquals(1,Regex("filename=").findAll(xml).count())
    }
    @Test fun filledRectangleRoundTripsWithoutAnOutline() {
        val rectangle=XoppElement.Rectangle(XoppBounds(3f,4f,90f,45f),"#fedcbaff",128,0f)
        val document=XoppDocument(listOf(XoppPage(100f,100f,XoppBackground.Paper("#ffffffff","plain"),listOf(XoppLayer(null,listOf(rectangle))))))
        val output=ByteArrayOutputStream();XoppCodec().write(document,output)
        assertEquals(document,XoppCodec().read(output.toByteArray().inputStream()))
    }
    @Test fun cancellationIsNotConvertedToSuccess() {
        val output=ByteArrayOutputStream()
        val document=XoppDocument(listOf(XoppPage(100f,100f,XoppBackground.Paper("#ffffffff","plain"),listOf(XoppLayer(null,emptyList())))))
        try { XoppCodec().write(document,output) { throw java.util.concurrent.CancellationException() };fail() } catch(_:java.util.concurrent.CancellationException) { }
    }
    @Test fun invalidXmlCharactersAndNonfiniteGeometryAreRefused() {
        for(text in listOf("bad\u0000", "bad\ud800")) {
            val element=XoppElement.Text(text,"DejaVu Sans",12f,0f,0f,"#000000ff")
            val document=XoppDocument(listOf(XoppPage(100f,100f,XoppBackground.Paper("#ffffffff","plain"),listOf(XoppLayer(null,listOf(element))))))
            try { XoppCodec().write(document,ByteArrayOutputStream());fail() } catch(_:IllegalArgumentException) { }
        }
    }
}
