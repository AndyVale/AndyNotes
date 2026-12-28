package com.andyvale.notetaking.core.document

import kotlin.math.abs

/** Document-space lasso vertices. Filling is even–odd, including self intersections. */
data class LassoPoint(val x: Float, val y: Float)
enum class LassoShape { RECTANGLE, FREEHAND }
enum class LassoInclusion { INCLUSIVE, EXCLUSIVE }
data class LassoSettings(
    val shape: LassoShape = LassoShape.RECTANGLE,
    val inclusion: LassoInclusion = LassoInclusion.INCLUSIVE,
)

/** Tests rendered mesh triangles, never a stroke's sample centerline or nominal brush width. */
class LassoRegion(val vertices: List<LassoPoint>) {
    init { require(vertices.size >= 3) }
    val edges = vertices.indices.map { vertices[it] to vertices[(it + 1) % vertices.size] }

    fun selectsTriangle(a: LassoPoint, b: LassoPoint, c: LassoPoint, inclusion: LassoInclusion): Boolean {
        val triangle = listOf(a, b, c)
        val positions = triangle.map(::position)
        val boundaryIntersects = edges.any { (p, q) ->
            insideTriangle(p, a, b, c) || triangle.indices.any { i ->
                intersects(p, q, triangle[i], triangle[(i + 1) % 3])
            }
        }
        return when (inclusion) {
            LassoInclusion.INCLUSIVE -> positions.any { it >= 0 } || boundaryIntersects
            LassoInclusion.EXCLUSIVE -> positions.all { it > 0 } && !boundaryIntersects
        }
    }

    /** -1 outside, 0 boundary, 1 strictly inside. */
    fun position(p: LassoPoint): Int {
        var inside = false
        for ((a, b) in edges) {
            if (p.y < minOf(a.y, b.y) || p.y > maxOf(a.y, b.y)) continue
            if (onSegment(p, a, b)) return 0
            if ((a.y > p.y) != (b.y > p.y) &&
                p.x.toDouble() < (b.x.toDouble()-a.x)*(p.y-a.y)/(b.y-a.y)+a.x) inside = !inside
        }
        return if (inside) 1 else -1
    }

    companion object {
        private fun cross(a: LassoPoint, b: LassoPoint, c: LassoPoint): Double =
            (b.x.toDouble()-a.x)*(c.y.toDouble()-a.y)-(b.y.toDouble()-a.y)*(c.x.toDouble()-a.x)
        private fun onSegment(p: LassoPoint, a: LassoPoint, b: LassoPoint): Boolean =
            abs(cross(a,b,p)) <= 1e-7 && p.x >= minOf(a.x,b.x) && p.x <= maxOf(a.x,b.x) &&
                p.y >= minOf(a.y,b.y) && p.y <= maxOf(a.y,b.y)
        private fun intersects(a: LassoPoint,b: LassoPoint,c: LassoPoint,d: LassoPoint): Boolean {
            if (onSegment(a,c,d) || onSegment(b,c,d) || onSegment(c,a,b) || onSegment(d,a,b)) return true
            return (cross(a,b,c)>0) != (cross(a,b,d)>0) && (cross(c,d,a)>0) != (cross(c,d,b)>0)
        }
        private fun insideTriangle(p: LassoPoint,a: LassoPoint,b: LassoPoint,c: LassoPoint): Boolean {
            if (abs(cross(a,b,c)) < 1e-10) return onSegment(p,a,b) || onSegment(p,b,c) || onSegment(p,c,a)
            val x=cross(a,b,p); val y=cross(b,c,p); val z=cross(c,a,p)
            return (x>=0 && y>=0 && z>=0) || (x<=0 && y<=0 && z<=0)
        }
    }
}
