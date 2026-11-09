package com.andyvale.notetaking.format.xopp

import java.io.File
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.GZIPOutputStream
import org.junit.Assert.*
import org.junit.Test

class PenStyleCompatibilityTest {
    @Test fun desktopAuthoredPatternsKeepWidthsAndIndividualPhasePreservingMarks() {
        val doc=File("../../testing/pen-styles/fixtures/native-authored.xopp").inputStream().use { XoppCodec().read(it) }
        val strokes=doc.pages.single().layers.single().elements.filterIsInstance<XoppElement.Stroke>()
        assertEquals(36,strokes.size)
        assertEquals(listOf(6f,3f),strokes[0].dashes)
        assertEquals(listOf(0.5f,3f),strokes[1].dashes)
        assertEquals(listOf(0.5f,1f,2f,1f,0.5f),strokes[0].segmentWidths)
        assertEquals(listOf(XoppPoint(30f,130f),XoppPoint(34f,130f)),strokes[2].points)
        assertTrue(strokes.drop(2).all { it.dashes.isEmpty() })
    }
    @Test fun unsupportedUnsafeOrHighlighterPatternsAreRefused() {
        for(style in listOf("dashdot","cust: 0 3","cust: -6 3","cust: 6 3 1 3","cust: NaN 3","cust: 1 1")) {
            try { read(style);fail("Unsupported style admitted: $style") } catch(_:XoppRejected) {}
        }
        try { read("dash","highlighter");fail() } catch(_:XoppRejected) {}
        assertEquals(listOf(0.62f,3.69f),(read("cust: 0.62 3.69").pages[0].layers[0].elements[0] as XoppElement.Stroke).dashes)
        assertEquals(listOf(12f,6f),(read("cust: 12 6").pages[0].layers[0].elements[0] as XoppElement.Stroke).dashes)
    }
    private fun read(style:String,tool:String="pen"):XoppDocument {
        val alpha=if(tool=="highlighter")"7f" else "ff"
        val xml="""<xournal fileversion="4"><page width="400" height="300"><background type="solid" color="#ffffffff" style="plain"/><layer><stroke tool="$tool" color="#123456$alpha" width="1" style="$style">0 0 30 0</stroke></layer></page></xournal>"""
        val bytes=ByteArrayOutputStream().also { output -> GZIPOutputStream(output).use { it.write(xml.toByteArray()) } }.toByteArray()
        return XoppCodec().read(ByteArrayInputStream(bytes))
    }
}
