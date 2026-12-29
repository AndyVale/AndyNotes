package com.andyvale.notetaking.engine.ink

import com.andyvale.notetaking.core.contracts.DrawingColorTarget
import com.andyvale.notetaking.core.document.StrokeTip
import com.andyvale.notetaking.core.document.PageBackground

enum class InkTool(val colorTarget: DrawingColorTarget? = null) {
    PEN(DrawingColorTarget.PEN),
    HIGHLIGHTER(DrawingColorTarget.HIGHLIGHTER),
    LASSO,
    TEXT,
    WRITING,
    IMAGE,
    STROKE_ERASER,
    REGULAR_ERASER;

    val drawsInk get() = colorTarget != null
}

@JvmInline
value class PenSize(val value: Int) {
    init {
        require(value in MIN_VALUE..MAX_VALUE)
    }

    /** Nominal diameter in document points, before stylus pressure is applied. */
    val points: Float
        get() = pointsByPosition[value]

    companion object {
        const val MIN_VALUE = 0
        const val MAX_VALUE = 100
        val DEFAULT = PenSize(10)

        // Fit one smooth curve through the five widths using Lagrange interpolation.
        // Compute it once so hover and capture only look up the selected diameter.
        private val pointsByPosition = run {
            val previousDefault = 0.5291596 // Position 10 on the former 0.5–10 pt scale.
            val anchors = listOf(
                MIN_VALUE to 0.1,
                DEFAULT.value to previousDefault / 2,
                20 to previousDefault,
                40 to 1.45,
                MAX_VALUE to PageBackground.DEFAULT_SPACING_POINTS.toDouble(),
            )
            FloatArray(MAX_VALUE + 1) { position ->
                anchors.sumOf { (x, width) ->
                    var term = width
                    for ((other, _) in anchors) {
                        if (other != x) term *= (position - other).toDouble() / (x - other)
                    }
                    term
                }.toFloat()
            }
        }
    }
}

@JvmInline
value class EraserSize(val value: Int) {
    init {
        require(value in MIN_VALUE..MAX_VALUE)
    }

    /** Match the pen diameter for precision, then widen smoothly to the original maximum. */
    val radiusPoints: Float
        get() {
            val extra = (value - PRECISION_END).coerceAtLeast(0).toFloat() / (MAX_VALUE - PRECISION_END)
            return PenSize(value).points / 2 + extra * extra * (MAX_RADIUS_POINTS - PenSize(MAX_VALUE).points / 2)
        }

    companion object {
        const val MIN_VALUE = PenSize.MIN_VALUE
        const val MAX_VALUE = PenSize.MAX_VALUE
        val DEFAULT = EraserSize(10)
        private const val PRECISION_END = 20
        private const val MAX_RADIUS_POINTS = 40f
    }
}

data class CapturedStroke(
    val brush: com.andyvale.notetaking.core.document.InkBrush,
    val samples: List<com.andyvale.notetaking.core.document.StrokeSample>,
    /** Live captures retain their source page; synthetic callers may omit it. Not persisted. */
    val pageId: String? = null,
    val pattern: com.andyvale.notetaking.core.document.StrokePattern = com.andyvale.notetaking.core.document.StrokePattern(),
    val penMode: com.andyvale.notetaking.core.document.PenMode = com.andyvale.notetaking.core.document.PenMode.REGULAR,
    val tip: StrokeTip = StrokeTip.PRESSURE,
)
