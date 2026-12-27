package com.andyvale.notetaking.engine.ink

import com.andyvale.notetaking.core.document.NotePage
import kotlin.math.abs

/** Stack geometry uses double precision; only viewport-relative coordinates become screen floats. */
internal class ContinuousPageViewport(private val margin: Float, private val gapPoints: Double = 16.0) {
    data class Bounds(val index: Int, val page: NotePage, val left: Double, val top: Double) {
        val right get() = left + page.widthPoints
        val bottom get() = top + page.heightPoints
    }
    var bounds: List<Bounds> = emptyList(); private set
    private var byId = emptyMap<String, Bounds>()
    private var pages: List<NotePage> = emptyList()
    private var widest = 1.0
    private var totalHeight = 1.0
    private var width = 0
    private var height = 0
    var scale = 1.0; private set
    var left = 0.0; private set
    var top = 0.0; private set
    private var fitted = false
    fun page(id: String) = byId[id]

    fun update(value: List<NotePage>, viewWidth: Int, viewHeight: Int) {
        if(pages===value && width==viewWidth && height==viewHeight)return
        val anchor = nearest(width / 2f, height / 2f, null)?.let { page(it) }
        val anchorX = anchor?.let { (width / 2.0 - left) / scale - it.left }
        val anchorY = anchor?.let { (height / 2.0 - top) / scale - it.top }
        val sizeChanged = width != viewWidth
        val layoutChanged = pages !== value
        if (layoutChanged) {
            pages = value
            widest = value.maxOfOrNull { it.widthPoints.toDouble() } ?: 1.0
            var y = 0.0
            bounds = value.mapIndexed { index, p -> Bounds(index, p, (widest - p.widthPoints) / 2, y).also { y += p.heightPoints + gapPoints } }
            totalHeight = (y - gapPoints).coerceAtLeast(1.0)
            byId = bounds.associateBy { it.page.id }
        }
        width = viewWidth; height = viewHeight
        if (viewWidth <= 0 || viewHeight <= 0) return
        if (!fitted) {
            scale = (viewWidth - 2 * margin).coerceAtLeast(1f) / widest
            left = (viewWidth - widest * scale) / 2
            top = margin.toDouble(); fitted = true
        } else if (sizeChanged || layoutChanged) {
            // Preserve effective physical zoom, and the point under the old viewport center.
            val updated = anchor?.let { byId[it.page.id] }
            if (updated != null && anchorX != null && anchorY != null) {
                left = viewWidth / 2.0 - (updated.left + anchorX) * scale
                top = viewHeight / 2.0 - (updated.top + anchorY) * scale
            }
        }
        clamp()
    }
    fun pan(dx: Float, dy: Float) { left += dx; top += dy; clamp() }
    fun zoom(factor: Float, previousX: Float, previousY: Float, focusX: Float, focusY: Float) {
        val x = (previousX - left) / scale; val y = (previousY - top) / scale
        val fit = (width - 2 * margin).coerceAtLeast(1f) / widest
        scale = (scale * factor).coerceIn(fit * .1, fit * 8)
        left = focusX - x * scale; top = focusY - y * scale
        clamp()
    }
    // Scroll through physical page heights and gaps, including partial pages at either end.
    private val travel get() = (totalHeight * scale + 2 * margin - height).coerceAtLeast(0.0)
    val scrollFraction: Float?
        get() = if (travel > 0) ((margin - top) / travel).toFloat().coerceIn(0f, 1f) else null

    private fun topAt(fraction: Float) = margin - fraction.coerceIn(0f, 1f) * travel

    fun scrollTo(fraction: Float) { top = topAt(fraction) }

    fun previewIndex(fraction: Float): Int {
        val y = (height / 2.0 - topAt(fraction)) / scale
        return nearestAt(y, null)?.let { byId[it]?.index } ?: 0
    }

    fun jump(id: String) { page(id)?.let { top = margin - it.top * scale; clamp() } }
    fun hit(x: Float, y: Float): String? {
        val px = (x - left) / scale; val py = (y - top) / scale
        val index = bounds.binarySearch { b -> when { py < b.top -> 1; py > b.bottom -> -1; else -> 0 } }
        return bounds.getOrNull(index)?.takeIf { px >= it.left && px <= it.right }?.page?.id
    }
    fun visible(): List<String> {
        val minY = -top / scale; val maxY = (height - top) / scale
        val first = firstEndingAfter(minY)
        if (first >= bounds.size) return emptyList()
        return buildList {
            for (index in first until bounds.size) {
                val item = bounds[index]
                if (item.top > maxY) break
                if (left + item.right * scale > 0 && left + item.left * scale < width) add(item.page.id)
            }
        }
    }
    fun nearest(x: Float, y: Float, previous: String?): String? {
        hit(x, y)?.let { return it }
        return nearestAt((y - top) / scale, previous)
    }
    private fun nearestAt(py: Double, previous: String?): String? {
        fun distance(b: Bounds) = when { py < b.top -> b.top - py; py > b.bottom -> py - b.bottom; else -> 0.0 }
        val insertion=firstEndingAfter(py)
        val closest=listOfNotNull(bounds.getOrNull(insertion-1),bounds.getOrNull(insertion)).minByOrNull(::distance) ?: return null
        val old = previous?.let(byId::get)
        return if (old != null && abs(distance(old) - distance(closest)) < .000001) old.page.id else closest.page.id
    }
    private fun firstEndingAfter(y:Double):Int {
        var low=0;var high=bounds.size
        while(low<high) { val middle=(low+high) ushr 1;if(bounds[middle].bottom<y)low=middle+1 else high=middle }
        return low
    }
    fun snapshot() = doubleArrayOf(scale, left, top)
    fun restore(value: DoubleArray) { scale = value[0]; left = value[1]; top = value[2] }
    fun viewLeft(id: String) = page(id)?.let { (left + it.left * scale).toFloat() } ?: 0f
    fun viewTop(id: String) = page(id)?.let { (top + it.top * scale).toFloat() } ?: 0f
    private fun clamp() {
        val stackWidth = widest * scale; val stackHeight = totalHeight * scale
        left = if (stackWidth <= width - 2 * margin) (width - stackWidth) / 2
            else left.coerceIn(width - margin - stackWidth, margin.toDouble())
        top = if (stackHeight <= height - 2 * margin) margin.toDouble()
            else top.coerceIn(height - margin - stackHeight, margin.toDouble())
    }
}
