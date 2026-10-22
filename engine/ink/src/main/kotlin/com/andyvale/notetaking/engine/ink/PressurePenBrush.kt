package com.andyvale.notetaking.engine.ink

import android.annotation.SuppressLint
import androidx.ink.brush.Brush
import androidx.ink.brush.BrushBehavior
import androidx.ink.brush.BrushFamily
import androidx.ink.brush.BrushTip
import androidx.ink.brush.ExperimentalInkCustomBrushApi
import androidx.ink.brush.InputToolType
import androidx.ink.brush.StockBrushes

/**
 * App-owned pressure curve for the pinned Ink API version.
 *
 * The stock pressure pen only changes width at very high pressure. This curve covers the normal
 * stylus range while retaining the stock input model and prediction fade. The experimental API is
 * isolated here so a future stable brush API can replace it without changing document records.
 */
@OptIn(ExperimentalInkCustomBrushApi::class)
@SuppressLint("RestrictedApi")
internal object PressurePenBrush {
    private val family: BrushFamily by lazy {
        val stockFamily = StockBrushes.pressurePen()
        BrushFamily(
            tip = BrushTip(
                behaviors = listOf(
                    StockBrushes.predictionFadeOutBehavior,
                    BrushBehavior(
                        source = BrushBehavior.Source.NORMALIZED_PRESSURE,
                        target = BrushBehavior.Target.SIZE_MULTIPLIER,
                        sourceValueRangeStart = 0.05f,
                        sourceValueRangeEnd = 1f,
                        targetModifierRangeStart = 0.45f,
                        targetModifierRangeEnd = 1.6f,
                        sourceOutOfRangeBehavior = BrushBehavior.OutOfRange.CLAMP,
                        responseTimeMillis = 20L,
                        enabledToolTypes = setOf(InputToolType.STYLUS),
                    ),
                ),
            ),
            clientBrushFamilyId = "com.andyvale.notetaking.pressure-pen.v1",
            inputModel = stockFamily.inputModel,
        )
    }

    fun create(sizePoints: Float, colorArgb: Int, epsilonPoints: Float): Brush =
        Brush.createWithColorIntArgb(
            family = family,
            colorIntArgb = colorArgb,
            size = sizePoints,
            epsilon = epsilonPoints,
        )
}
