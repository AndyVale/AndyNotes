package com.andyvale.notetaking.format.xopp

import java.io.File
import org.junit.Assert.*
import org.junit.Test

/** Independent native rendering accompanies this structural editable-subset check. */
class NaturalShapeProjectionCompatibilityTest {
    @Test fun curvedAndSparseHeadArrowsRemainEditableNativeGeometry() {
        val file=File("../../testing/magic-pen/recognition-v2/magic-v2-projections.xopp")
        val document=file.inputStream().use { XoppCodec().read(it) }
        val strokes=document.pages.single().layers.single().elements.map { it as XoppElement.Stroke }
        assertEquals(28,strokes.size)
        assertTrue(strokes.all { it.baseWidth>0 && it.segmentWidths.isEmpty() })
        assertTrue(strokes.any { it.points.size>20 })
        assertTrue(strokes.any { it.dashes==listOf(6f,3f) })
        assertTrue(strokes.any { it.dashes==listOf(.5f,3f) })
    }
}
