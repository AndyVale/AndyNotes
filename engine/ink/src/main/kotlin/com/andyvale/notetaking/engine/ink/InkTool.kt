package com.andyvale.notetaking.engine.ink

enum class InkTool {
    PEN,
    STROKE_ERASER,
}

enum class PenSize(val points: Float) {
    SMALL(1.5f),
    MEDIUM(2.5f),
    LARGE(4f),
}

enum class EraserSize(val radiusPoints: Float) {
    SMALL(6f),
    MEDIUM(12f),
    LARGE(20f),
}

data class CapturedStroke(
    val brush: com.andyvale.notetaking.core.document.InkBrush,
    val samples: List<com.andyvale.notetaking.core.document.StrokeSample>,
)
