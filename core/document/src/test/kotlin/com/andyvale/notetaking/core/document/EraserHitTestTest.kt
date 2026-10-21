package com.andyvale.notetaking.core.document

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EraserHitTestTest {
    @Test
    fun crossingEraserSegment_hitsWholeStroke() {
        val stroke = testStroke(
            id = "stroke",
            captureOrder = 0,
            samples = listOf(
                StrokeSample(10f, 10f, 0),
                StrokeSample(30f, 10f, 10),
            ),
        )

        assertTrue(stroke.intersectsEraser(20f, 0f, 20f, 20f, 1f))
    }

    @Test
    fun separatedCollinearSegment_doesNotHitStroke() {
        val stroke = testStroke(
            id = "stroke",
            captureOrder = 0,
            samples = listOf(
                StrokeSample(10f, 10f, 0),
                StrokeSample(20f, 10f, 10),
            ),
        )

        assertFalse(stroke.intersectsEraser(40f, 10f, 50f, 10f, 1f))
    }

    @Test
    fun nearbyPoint_hitsSingleSampleStroke() {
        val stroke = testStroke(
            id = "dot",
            captureOrder = 0,
            samples = listOf(StrokeSample(10f, 10f, 0)),
        )

        assertTrue(stroke.intersectsEraser(12f, 10f, 12f, 10f, 1f))
    }
}
