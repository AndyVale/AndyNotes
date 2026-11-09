package com.andyvale.notetaking.core.document

import kotlin.math.abs
import kotlin.math.min

/** Whole-stroke hit test in document points. */
fun DocumentElement.InkStroke.intersectsEraser(
    fromXPoints: Float,
    fromYPoints: Float,
    toXPoints: Float,
    toYPoints: Float,
    eraserRadiusPoints: Float,
): Boolean {
    require(eraserRadiusPoints.isFinite() && eraserRadiusPoints > 0f)
    val hitRadius = eraserRadiusPoints + (brush.sizePoints / 2f)
    val hitRadiusSquared = hitRadius * hitRadius
    if (samples.size == 1) {
        return pointToSegmentDistanceSquared(
            samples[0].xPoints,
            samples[0].yPoints,
            fromXPoints,
            fromYPoints,
            toXPoints,
            toYPoints,
        ) <= hitRadiusSquared
    }

    for (index in 1 until samples.size) {
        val start = samples[index - 1]
        val end = samples[index]
        if (segmentDistanceSquared(
                start.xPoints,
                start.yPoints,
                end.xPoints,
                end.yPoints,
                fromXPoints,
                fromYPoints,
                toXPoints,
                toYPoints,
            ) <= hitRadiusSquared
        ) {
            return true
        }
    }
    return false
}

private fun segmentDistanceSquared(
    aX: Float,
    aY: Float,
    bX: Float,
    bY: Float,
    cX: Float,
    cY: Float,
    dX: Float,
    dY: Float,
): Float {
    if (segmentsIntersect(aX, aY, bX, bY, cX, cY, dX, dY)) return 0f
    return min(
        min(
            pointToSegmentDistanceSquared(aX, aY, cX, cY, dX, dY),
            pointToSegmentDistanceSquared(bX, bY, cX, cY, dX, dY),
        ),
        min(
            pointToSegmentDistanceSquared(cX, cY, aX, aY, bX, bY),
            pointToSegmentDistanceSquared(dX, dY, aX, aY, bX, bY),
        ),
    )
}

internal fun pointToSegmentDistanceSquared(
    pointX: Float,
    pointY: Float,
    startX: Float,
    startY: Float,
    endX: Float,
    endY: Float,
): Float {
    val deltaX = endX - startX
    val deltaY = endY - startY
    val lengthSquared = (deltaX * deltaX) + (deltaY * deltaY)
    if (lengthSquared == 0f) {
        val x = pointX - startX
        val y = pointY - startY
        return (x * x) + (y * y)
    }
    val projection = (((pointX - startX) * deltaX) + ((pointY - startY) * deltaY)) /
        lengthSquared
    val fraction = projection.coerceIn(0f, 1f)
    val closestX = startX + (fraction * deltaX)
    val closestY = startY + (fraction * deltaY)
    val x = pointX - closestX
    val y = pointY - closestY
    return (x * x) + (y * y)
}

private fun segmentsIntersect(
    aX: Float,
    aY: Float,
    bX: Float,
    bY: Float,
    cX: Float,
    cY: Float,
    dX: Float,
    dY: Float,
): Boolean {
    val first = cross(aX, aY, bX, bY, cX, cY)
    val second = cross(aX, aY, bX, bY, dX, dY)
    val third = cross(cX, cY, dX, dY, aX, aY)
    val fourth = cross(cX, cY, dX, dY, bX, bY)
    if (first * second < 0f && third * fourth < 0f) return true
    return (abs(first) <= GEOMETRY_EPSILON && pointInBounds(cX, cY, aX, aY, bX, bY)) ||
        (abs(second) <= GEOMETRY_EPSILON && pointInBounds(dX, dY, aX, aY, bX, bY)) ||
        (abs(third) <= GEOMETRY_EPSILON && pointInBounds(aX, aY, cX, cY, dX, dY)) ||
        (abs(fourth) <= GEOMETRY_EPSILON && pointInBounds(bX, bY, cX, cY, dX, dY))
}

private fun pointInBounds(
    pointX: Float,
    pointY: Float,
    startX: Float,
    startY: Float,
    endX: Float,
    endY: Float,
): Boolean = pointX >= min(startX, endX) - GEOMETRY_EPSILON &&
    pointX <= maxOf(startX, endX) + GEOMETRY_EPSILON &&
    pointY >= min(startY, endY) - GEOMETRY_EPSILON &&
    pointY <= maxOf(startY, endY) + GEOMETRY_EPSILON

private fun cross(
    startX: Float,
    startY: Float,
    endX: Float,
    endY: Float,
    pointX: Float,
    pointY: Float,
): Float = ((endX - startX) * (pointY - startY)) -
    ((endY - startY) * (pointX - startX))

private const val GEOMETRY_EPSILON = 0.0001f
