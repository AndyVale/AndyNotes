package com.andyvale.notetaking.engine.ink

enum class InkTool {
    PEN,
    STROKE_ERASER,
}

data class CapturedStroke(
    val brush: com.andyvale.notetaking.core.document.InkBrush,
    val samples: List<com.andyvale.notetaking.core.document.StrokeSample>,
)
