package com.andyvale.notetaking.core.document

/** Physical widths follow the pressure-pen range; absent pressure uses the nominal size. */
fun pressurePenWidth(sizePoints:Float, pressure:Float?):Float = sizePoints *
    (pressure?.let { 0.45f + 1.15f * ((it-0.05f)/0.95f).coerceIn(0f,1f) } ?: 1f)

/** Capture-time rendering choice. Native vectors store exact widths and the highlighter flag. */
enum class StrokeTip(val pressure: Boolean, val highlights: Boolean = false) {
    PRESSURE(true), FIXED(false), HIGHLIGHTER(false, true), PRESSURE_HIGHLIGHTER(true, true)
}

fun DocumentElement.InkStroke.patterned(pattern: StrokePattern): DocumentElement.NativeStroke =
    vectorStroke(pattern, StrokeTip.PRESSURE)

/** Retain observed pressure even when the visible mark has a constant width. */
fun DocumentElement.InkStroke.vectorStroke(pattern: StrokePattern, tip: StrokeTip): DocumentElement.NativeStroke {
    require(tip != StrokeTip.PRESSURE || pattern.style != LineStyle.CONTINUOUS)
    val highlighter = tip.highlights
    require(!highlighter || pattern.style == LineStyle.CONTINUOUS)
    val points = samples.map { NativePoint(it.xPoints, it.yPoints) }.let { if (it.size == 1) it + it else it }
    val widths = if (tip.pressure) List(points.size - 1) {
        pressurePenWidth(brush.sizePoints, samples[it].pressure)
    } else emptyList()
    val color = if (highlighter) (brush.colorArgb and 0xffffffL) or 0x7f000000L else brush.colorArgb and 0xffffffffL
    return DocumentElement.NativeStroke(id, points, brush.sizePoints, widths, color, highlighter, pattern, this).requireValid()
}

/** XOPP has no phase field and rounds custom intervals to two decimals on desktop save. */
fun DocumentElement.NativeStroke.xoppStrokeProjection():List<DocumentElement.NativeStroke> {
    if(pathBreaks.isNotEmpty())return vectorPaths().flatMap { it.xoppStrokeProjection() }
    fun exactNativeInterval(value:Float)=kotlin.math.round(value*100f)/100f==value
    return if(pattern.style==LineStyle.CONTINUOUS || (pattern.phasePoints==0f &&
        exactNativeInterval(pattern.markPoints) && exactNativeInterval(pattern.gapPoints)))listOf(this)
    else visibleMarks()
}

val DocumentElement.supportsInkTransforms:Boolean get() = this is DocumentElement.InkStroke ||
    (this is DocumentElement.NativeStroke && sourceInk!=null)

/** Imported vectors have unknown capture order; observed input retains its own order. */
val DocumentElement.captureOrderOrNull:Long? get() = when(this) {
    is DocumentElement.InkStroke -> captureOrder
    is DocumentElement.NativeStroke -> sourceInk?.captureOrder
    else -> null
}
