package com.andyvale.notetaking.engine.ink

import androidx.ink.brush.Brush
import androidx.ink.brush.InputToolType
import androidx.ink.brush.StockBrushes
import androidx.ink.strokes.MutableStrokeInputBatch
import androidx.ink.strokes.Stroke
import androidx.ink.strokes.StrokeInput
import com.andyvale.notetaking.core.document.DocumentElement
import com.andyvale.notetaking.core.document.InkBrush
import com.andyvale.notetaking.core.document.InkBrushFamily
import com.andyvale.notetaking.core.document.StrokeSample

internal fun DocumentElement.InkStroke.toSdkStroke(): Stroke {
    val inputs = MutableStrokeInputBatch()
    samples.forEach { sample ->
        inputs.add(
            InputToolType.STYLUS,
            sample.xPoints,
            sample.yPoints,
            sample.elapsedTimeMillis,
            StrokeInput.NO_STROKE_UNIT_LENGTH,
            sample.pressure ?: StrokeInput.NO_PRESSURE,
            sample.tiltRadians ?: StrokeInput.NO_TILT,
            sample.orientationRadians ?: StrokeInput.NO_ORIENTATION,
        )
    }
    return Stroke(brush.toSdkBrush(), inputs)
}

internal fun Stroke.toCapturedStroke(): CapturedStroke {
    val convertedSamples = ArrayList<StrokeSample>(inputs.size)
    for (index in 0 until inputs.size) {
        val sample = inputs[index]
        convertedSamples += StrokeSample(
            xPoints = sample.x,
            yPoints = sample.y,
            elapsedTimeMillis = sample.elapsedTimeMillis,
            pressure = sample.pressure.takeIf { sample.hasPressure },
            tiltRadians = sample.tiltRadians.takeIf { sample.hasTilt },
            orientationRadians = sample.orientationRadians.takeIf { sample.hasOrientation },
        )
    }
    return CapturedStroke(
        brush = InkBrush(
            family = InkBrushFamily.PRESSURE_PEN,
            colorArgb = brush.colorIntArgb.toLong(),
            sizePoints = brush.size,
            epsilonPoints = brush.epsilon,
        ),
        samples = convertedSamples,
    )
}

internal fun InkBrush.toSdkBrush(): Brush = Brush.createWithColorIntArgb(
    family = when (family) {
        InkBrushFamily.PRESSURE_PEN -> StockBrushes.pressurePen()
    },
    colorIntArgb = colorArgb.toInt(),
    size = sizePoints,
    epsilon = epsilonPoints,
)
