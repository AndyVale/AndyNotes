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

/** Toolbar values (0..100), independent of document units and of each other. */
data class ToolSizePreferences(
    val pen: Int = 10,
    val strokeEraser: Int = 10,
    val regularEraser: Int = 10,
) {
    init { require(pen in 0..100 && strokeEraser in 0..100 && regularEraser in 0..100) }
}

/** Independently loaded/saved sizes for one stable document identity. */
data class ToolSizeState(
    val sizes: ToolSizePreferences = ToolSizePreferences(),
    val isLoading: Boolean = false,
    val saveFailed: Boolean = false,
)

/** Global writing options. Highlighter color includes the native 50% alpha. */
data class WritingOptions(
    val fixedWidth: Boolean = false,
    val highlighterSize: Int = 80,
    val highlighterFixed: Boolean = true,
    val highlighterMode: com.andyvale.notetaking.core.document.PenMode = com.andyvale.notetaking.core.document.PenMode.REGULAR,
    val highlighterArgb: Int = 0x7FFFF000,
) {
    init {
        require(highlighterSize in 0..100)
        require(highlighterArgb ushr 24 == 127)
    }
}

/** Shared opaque swatches, with each drawing tool retaining its own selected color. */
enum class DrawingColorTarget { PEN, HIGHLIGHTER }

data class PenColorState(
    val colors: PenColorPreferences = PenColorPreferences(),
    val isLoading: Boolean = false,
    val saveFailed: Boolean = false,
    val penMode: com.andyvale.notetaking.core.document.PenMode = com.andyvale.notetaking.core.document.PenMode.REGULAR,
    val writing: WritingOptions = WritingOptions(),
    val lineStyle: com.andyvale.notetaking.core.document.LineStyle = com.andyvale.notetaking.core.document.LineStyle.CONTINUOUS,
) {
    fun swatch(target: DrawingColorTarget): Int = when (target) {
        DrawingColorTarget.PEN -> colors.selectedArgb
        DrawingColorTarget.HIGHLIGHTER -> writing.highlighterArgb or 0xFF000000.toInt()
    }

    fun selectColor(target: DrawingColorTarget, argb: Int): PenColorState {
        val palette = colors.select(argb)
        return when (target) {
            DrawingColorTarget.PEN -> copy(colors = palette)
            DrawingColorTarget.HIGHLIGHTER -> copy(
                colors = palette.copy(selectedArgb = colors.selectedArgb),
                writing = writing.copy(highlighterArgb = (palette.selectedArgb and 0xFFFFFF) or 0x7F000000),
            )
        }
    }
}

/** Global colors and per-note sizes; writes outlive editors without changing note revisions. */
interface EditorPreferencesRepository {
    val penColors: StateFlow<PenColorState>
    fun selectWritingOptions(options: WritingOptions)
    fun selectPenMode(mode: com.andyvale.notetaking.core.document.PenMode)
    fun selectLineStyle(style: com.andyvale.notetaking.core.document.LineStyle)
    fun selectPenColor(argb: Int, target: DrawingColorTarget = DrawingColorTarget.PEN)
    fun toggleFavoriteColor(argb: Int)
    fun toolSizes(documentId: String): StateFlow<ToolSizeState>
    fun selectPenSize(documentId: String, value: Int)
    fun selectEraserSize(documentId: String, value: Int, regular: Boolean)
    fun retryToolSizes(documentId: String)
    fun retrySave()
}
