package com.andyvale.notetaking.engine.ink

import kotlin.math.ln
import kotlin.math.pow

enum class InkTool {
    PEN,
    LASSO,
    TEXT,
    WRITING,
    STROKE_ERASER,
    REGULAR_ERASER,
}

@JvmInline
value class PenSize(val value: Int) {
    init {
        require(value in MIN_VALUE..MAX_VALUE)
    }

    val points: Float
        get() = MIN_POINTS + penSizeFraction(value) * (MAX_POINTS - MIN_POINTS)

    companion object {
        const val MIN_VALUE = 0
        const val MAX_VALUE = 100
        val DEFAULT = PenSize(10)
        private const val MIN_POINTS = 0.5f
        private const val MAX_POINTS = 10f
    }
}

@JvmInline
value class EraserSize(val value: Int) {
    init {
        require(value in MIN_VALUE..MAX_VALUE)
    }

    val radiusPoints: Float
        get() = MIN_RADIUS_POINTS + eraserSizeFraction(value) *
            (MAX_RADIUS_POINTS - MIN_RADIUS_POINTS)

    companion object {
        const val MIN_VALUE = 0
        const val MAX_VALUE = 100
        val DEFAULT = EraserSize(10)
        private const val MIN_RADIUS_POINTS = 2f
        private const val MAX_RADIUS_POINTS = 40f
    }
}

// f(0.4) equals the old linear fraction. Exponents above one give small sizes
// more slider travel, with a smoothly increasing increment toward the maximum.
private val penSizeExponent = ln(0.10) / ln(0.40)
private val eraserSizeExponent = ln(0.15) / ln(0.40)

private fun penSizeFraction(value: Int): Float =
    (value / 100.0).pow(penSizeExponent).toFloat()

private fun eraserSizeFraction(value: Int): Float =
    (value / 100.0).pow(eraserSizeExponent).toFloat()

data class CapturedStroke(
    val brush: com.andyvale.notetaking.core.document.InkBrush,
    val samples: List<com.andyvale.notetaking.core.document.StrokeSample>,
    /** Live captures retain their source page; synthetic callers may omit it. Not persisted. */
    val pageId: String? = null,
    val pattern: com.andyvale.notetaking.core.document.StrokePattern = com.andyvale.notetaking.core.document.StrokePattern(),
    val penMode: com.andyvale.notetaking.core.document.PenMode = com.andyvale.notetaking.core.document.PenMode.REGULAR,
)
