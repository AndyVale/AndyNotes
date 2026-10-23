package com.andyvale.notetaking.engine.ink

enum class InkTool {
    PEN,
    STROKE_ERASER,
}

@JvmInline
value class PenSize(val value: Int) {
    init {
        require(value in MIN_VALUE..MAX_VALUE)
    }

    val points: Float
        get() = MIN_POINTS + value * (MAX_POINTS - MIN_POINTS) / MAX_VALUE

    companion object {
        const val MIN_VALUE = 0
        const val MAX_VALUE = 100
        val DEFAULT = PenSize(21)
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
        get() = MIN_RADIUS_POINTS + value *
            (MAX_RADIUS_POINTS - MIN_RADIUS_POINTS) / MAX_VALUE

    companion object {
        const val MIN_VALUE = 0
        const val MAX_VALUE = 100
        val DEFAULT = EraserSize(26)
        private const val MIN_RADIUS_POINTS = 2f
        private const val MAX_RADIUS_POINTS = 40f
    }
}

data class CapturedStroke(
    val brush: com.andyvale.notetaking.core.document.InkBrush,
    val samples: List<com.andyvale.notetaking.core.document.StrokeSample>,
)
