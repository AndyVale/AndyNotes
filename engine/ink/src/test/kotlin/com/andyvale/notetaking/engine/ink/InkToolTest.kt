package com.andyvale.notetaking.engine.ink

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class InkToolTest {
    @Test
    fun penSize_mapsCompleteUiRangeToDocumentPoints() {
        assertEquals(0.5f, PenSize(0).points, 0f)
        assertEquals(10f, PenSize(100).points, 0f)
    }

    @Test
    fun eraserSize_mapsCompleteUiRangeToDocumentRadius() {
        assertEquals(2f, EraserSize(0).radiusPoints, 0f)
        assertEquals(40f, EraserSize(100).radiusPoints, 0f)
    }

    @Test
    fun position40_matchesRequestedFormerLinearSizes() {
        assertEquals(1.45f, PenSize(40).points, 0.00001f)
        assertEquals(7.7f, EraserSize(40).radiusPoints, 0.00001f)
    }

    @Test
    fun everyStep_increasesSizeWithProgressivelyLargerIncrements() {
        for (sizeAt in listOf<(Int) -> Float>(
            { PenSize(it).points },
            { EraserSize(it).radiusPoints },
        )) {
            var previousIncrement = 0f
            for (position in 1..100) {
                val increment = sizeAt(position) - sizeAt(position - 1)
                assertTrue("Increasing increment at $position", increment > previousIncrement)
                previousIncrement = increment
            }
        }
    }

    @Test
    fun toolSizes_rejectValuesOutsideUiRange() {
        assertThrows(IllegalArgumentException::class.java) { PenSize(-1) }
        assertThrows(IllegalArgumentException::class.java) { PenSize(101) }
        assertThrows(IllegalArgumentException::class.java) { EraserSize(-1) }
        assertThrows(IllegalArgumentException::class.java) { EraserSize(101) }
    }
}
