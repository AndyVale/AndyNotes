package com.andyvale.notetaking.core.document

import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.math.roundToLong

/**
 * Clips the polyline against the swept circular eraser in document points.
 * Includes half the nominal brush width to keep round stroke ends outside the cut.
 * Retained observed samples are unchanged; new boundary samples are marked as interpolated.
 * Returns the original samples for a miss, or ordered fragments for a hit.
 */
fun DocumentElement.InkStroke.erasePart(
    fromX: Float, fromY: Float, toX: Float, toY: Float, radiusPoints: Float,
): List<List<StrokeSample>> {
    require(radiusPoints.isFinite() && radiusPoints > 0f)
    if (!intersectsEraser(fromX, fromY, toX, toY, radiusPoints)) return listOf(samples)
    if (samples.size == 1) return emptyList()
    val radius = radiusPoints.toDouble() + brush.sizePoints / 2.0
    val result = mutableListOf<List<StrokeSample>>()
    var current = mutableListOf<StrokeSample>()
    fun flush() { if (current.isNotEmpty()) result += current; current = mutableListOf() }
    for (index in 1 until samples.size) {
        val a = samples[index - 1]
        val b = samples[index]
        val cuts = capsuleIntervals(a, b, fromX.toDouble(), fromY.toDouble(),
            toX.toDouble(), toY.toDouble(), radius)
        var start = 0.0
        for ((low, high) in cuts) {
            if (low > start) {
                val first = interpolate(a, b, start)
                if (current.lastOrNull() != first) current += first
                current += interpolate(a, b, low)
            }
            flush()
            start = high
        }
        if (start < 1.0) {
            val first = interpolate(a, b, start)
            if (current.lastOrNull() != first) current += first
            current += b
        }
    }
    flush()
    return if (result.size == 1 && result.single() == samples) listOf(samples) else result
}

internal fun capsuleIntervals(
    a: StrokeSample, b: StrokeSample, x: Double, y: Double,
    endX: Double, endY: Double, radius: Double,
): List<Pair<Double, Double>> = capsuleIntervals(a.xPoints.toDouble(),a.yPoints.toDouble(),b.xPoints.toDouble(),b.yPoints.toDouble(),x,y,endX,endY,radius)

internal fun capsuleIntervals(
    ax: Double, ay: Double, bx: Double, by: Double, x: Double, y: Double,
    endX: Double, endY: Double, radius: Double,
): List<Pair<Double, Double>> {
    val dx = bx - ax
    val dy = by - ay
    val intervals = mutableListOf<Pair<Double, Double>>()
    fun circle(cx: Double, cy: Double) {
        val px = ax - cx; val py = ay - cy
        val aa = dx * dx + dy * dy
        val cc = px * px + py * py - radius * radius
        if (aa == 0.0) { if (cc <= 0.0) intervals += 0.0 to 1.0; return }
        val bb = 2 * (px * dx + py * dy)
        val discriminant = bb * bb - 4 * aa * cc
        if (discriminant <= 0) return
        val low = ((-bb - sqrt(discriminant)) / (2 * aa)).coerceAtLeast(0.0)
        val high = ((-bb + sqrt(discriminant)) / (2 * aa)).coerceAtMost(1.0)
        if (low < high) intervals += low to high
    }
    circle(x, y); circle(endX, endY)
    val ex = endX - x; val ey = endY - y
    val length = sqrt(ex * ex + ey * ey)
    if (length > 0) {
        var low = 0.0; var high = 1.0
        fun slab(origin: Double, delta: Double, minimum: Double, maximum: Double) {
            if (abs(delta) < 1e-12) {
                if (origin < minimum || origin > maximum) high = -1.0
            } else {
                val t1 = (minimum - origin) / delta; val t2 = (maximum - origin) / delta
                low = maxOf(low, minOf(t1, t2)); high = minOf(high, maxOf(t1, t2))
            }
        }
        val px = ax - x; val py = ay - y
        slab((px * ex + py * ey) / length, (dx * ex + dy * ey) / length, 0.0, length)
        slab((px * -ey + py * ex) / length, (dx * -ey + dy * ex) / length, -radius, radius)
        if (low < high) intervals += low to high
    }
    val merged = mutableListOf<Pair<Double, Double>>()
    intervals.sortedBy { it.first }.forEach { interval ->
        val last = merged.lastOrNull()
        if (last != null && interval.first <= last.second) {
            merged[merged.lastIndex] = last.first to maxOf(last.second, interval.second)
        } else merged += interval
    }
    return merged
}

internal fun interpolate(a: StrokeSample, b: StrokeSample, t: Double): StrokeSample {
    if (t == 0.0) return a
    if (t == 1.0) return b
    fun blend(x: Float, y: Float) = (x + (y - x) * t).toFloat()
    fun optional(x: Float?, y: Float?) = if (x != null && y != null) blend(x, y) else null
    return StrokeSample(
        xPoints = blend(a.xPoints, b.xPoints), yPoints = blend(a.yPoints, b.yPoints),
        elapsedTimeMillis = (a.elapsedTimeMillis + (b.elapsedTimeMillis - a.elapsedTimeMillis) * t).roundToLong(),
        pressure = optional(a.pressure, b.pressure),
        tiltRadians = optional(a.tiltRadians, b.tiltRadians),
        orientationRadians = optional(a.orientationRadians, b.orientationRadians),
        isInterpolated = true,
    )
}
