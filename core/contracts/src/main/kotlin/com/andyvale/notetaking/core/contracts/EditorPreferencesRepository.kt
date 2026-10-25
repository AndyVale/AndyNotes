package com.andyvale.notetaking.core.contracts

import kotlinx.coroutines.flow.StateFlow

/** Opaque ARGB colors. Favorites retain insertion order independently of the recent queue. */
data class PenColorPreferences(
    val selectedArgb: Int = 0xFF000000.toInt(),
    val favorites: List<Int> = emptyList(),
    val recent: List<Int> = DEFAULT_COLORS,
) {
    fun select(argb: Int): PenColorPreferences {
        val opaque = argb or 0xFF000000.toInt()
        return copy(selectedArgb = opaque, recent = if (opaque in favorites) recent
            else (listOf(opaque) + recent.filterNot { it == opaque }).take(MAX_RECENT_COLORS))
    }

    fun toggleFavorite(argb: Int): PenColorPreferences {
        val opaque = argb or 0xFF000000.toInt()
        return if (opaque in favorites) copy(favorites = favorites - opaque,
            recent = (listOf(opaque) + recent.filterNot { it == opaque }).take(MAX_RECENT_COLORS))
        else if (favorites.size < MAX_FAVORITE_COLORS) copy(favorites = favorites + opaque, recent = recent - opaque)
        else this
    }

    companion object {
        const val MAX_RECENT_COLORS = 4
        const val MAX_FAVORITE_COLORS = 12
        val INITIAL_FAVORITES = listOf(0xFF000000, 0xFF1565C0, 0xFFC62828, 0xFF2E7D32).map(Long::toInt)
        val DEFAULT_COLORS = listOf(0xFF000000, 0xFF616161, 0xFF1565C0, 0xFF00838F,
            0xFF2E7D32, 0xFFC62828, 0xFFEF6C00, 0xFF7B1FA2).map(Long::toInt).take(MAX_RECENT_COLORS)
    }
}

data class PenColorState(
    val colors: PenColorPreferences = PenColorPreferences(),
    val isLoading: Boolean = false,
    val saveFailed: Boolean = false,
)

/** App-wide preferences; writes outlive an editor screen and never change document revisions. */
interface EditorPreferencesRepository {
    val penColors: StateFlow<PenColorState>
    fun selectPenColor(argb: Int)
    fun toggleFavoriteColor(argb: Int)
    fun retrySave()
}
