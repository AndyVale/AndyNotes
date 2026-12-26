package com.andyvale.notetaking.engine.ink

import com.andyvale.notetaking.core.document.PageBackground
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class InkToolTest {
    @Test
    fun penSize_spansHairlineToOneGridSquare() {
        assertEquals(0.1f, PenSize(0).points, 0f)
        assertEquals(PageBackground.SquareGrid().spacingPoints, PenSize(100).points, 0f)
    }

    @Test
    fun penSize_defaultsToTenAtHalfThePreviousWidth() {
        assertEquals(PenSize(10), PenSize.DEFAULT)
        assertEquals(0.5291596f, PenSize(20).points, 0f)
        assertEquals(PenSize(20).points / 2, PenSize.DEFAULT.points, 0f)
    }

    @Test
    fun eraserSize_mapsCompleteUiRangeToDocumentRadius() {
        for (position in 0..20) {
            assertEquals(PenSize(position).points, 2 * EraserSize(position).radiusPoints, 0f)
        }
        assertEquals(40f, EraserSize(100).radiusPoints, 0f)
    }

    @Test
    fun position40_preservesPenWidthAndWidensBothErasers() {
        assertEquals(1.45f, PenSize(40).points, 0.00001f)
        assertEquals(2.475f, EraserSize(40).radiusPoints, 0.00001f)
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
