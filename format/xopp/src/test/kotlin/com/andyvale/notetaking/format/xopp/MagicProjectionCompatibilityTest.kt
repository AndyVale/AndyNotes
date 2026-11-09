package com.andyvale.notetaking.format.xopp

import java.io.File
import org.junit.Assert.*
import org.junit.Test

/** Complements independent native CLI rendering; self-import alone is not desktop acceptance. */
class MagicProjectionCompatibilityTest {
    @Test fun cleanShapesAndPhasePreservingArrowMarksRemainNativeEditableStrokes() {
        val doc=File("../../testing/magic-pen/evidence/magic-projections.xopp").inputStream().use { XoppCodec().read(it) }
        val strokes=doc.pages.single().layers.single().elements.map { it as XoppElement.Stroke }
        assertEquals(19,strokes.size)
        assertTrue(strokes.all { it.segmentWidths.isEmpty() && it.baseWidth>0 })
        assertEquals(listOf(6f,3f),strokes[1].dashes)
        assertEquals(listOf(.5f,3f),strokes[2].dashes)
        assertEquals(3,strokes[5].points.size)
        assertTrue(strokes.drop(6).all { it.dashes.isEmpty() })
    }
}
