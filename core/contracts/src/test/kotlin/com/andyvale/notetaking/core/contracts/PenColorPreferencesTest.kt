package com.andyvale.notetaking.core.contracts

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class PenColorPreferencesTest {
    @Test fun twelveFavoritesAreRetainedAtTheLimitAndUnpinningFreesASlot() {
        var colors = PenColorPreferences()
        for (color in 1..12) colors = colors.toggleFavorite(color)
        val original = colors.favorites
        assertEquals(12, original.size)
        assertEquals(original, colors.toggleFavorite(13).favorites)
        assertEquals(original, colors.select(13).favorites)
        colors = colors.toggleFavorite(1).toggleFavorite(13)
        assertEquals(original.drop(1) + 0xFF00000D.toInt(), colors.favorites)
    }
    @Test fun recentColorsAreBoundedUniqueAndOpaque() {
        var colors = PenColorPreferences()
        for (color in 1..20) colors = colors.select(color)
        colors = colors.select(19)
        assertEquals(4, colors.recent.size)
        assertEquals(4, colors.recent.distinct().size)
        assertEquals(0xFF000013.toInt(), colors.recent.first())
        assertEquals(0xFF000013.toInt(), colors.selectedArgb)
    }

    @Test fun pinningAndSelectingNeverReordersExistingFavorites() {
        val first = 0xFF000000.toInt()
        val second = 0xFF1565C0.toInt()
        var colors = PenColorPreferences().toggleFavorite(first).toggleFavorite(second)
        for (color in 1..30) colors = colors.select(color)
        colors = colors.select(second).select(first)
        assertEquals(listOf(first, second), colors.favorites)
        assertFalse(colors.recent.any { it in colors.favorites })
        colors = colors.toggleFavorite(first)
        assertEquals(listOf(second), colors.favorites)
        assertEquals(first, colors.recent.first())
    }
}
