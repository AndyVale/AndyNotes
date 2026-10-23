package com.andyvale.notetaking.core.document

import kotlin.math.max
import kotlin.math.min

/** Derived immutable bounds; never part of a document snapshot. Blocks share their source samples. */
class EraserSpatialIndex(strokes: List<DocumentElement.InkStroke>) {
    data class Block(val stroke: DocumentElement.InkStroke, val firstSample: Int, val lastSample: Int,
        val left: Float, val top: Float, val right: Float, val bottom: Float)
    private class Node(val left: Float, val top: Float, val right: Float, val bottom: Float,
        val blocks: List<Block>, val a: Node? = null, val b: Node? = null)
    private val root = build(strokes.flatMap { stroke ->
        if (stroke.samples.size == 1) listOf(block(stroke, 0, 0))
        else (0 until stroke.samples.lastIndex step 32).map { first -> block(stroke, first, min(first + 32, stroke.samples.lastIndex)) }
    }.toMutableList())

    /** Conservative capsule bounds are followed by an exact geometric test by the caller. */
    fun query(x: Float, y: Float, endX: Float, endY: Float, radius: Float): List<Block> {
        val result = ArrayList<Block>()
        val l = min(x, endX) - radius; val t = min(y, endY) - radius
        val r = max(x, endX) + radius; val b = max(y, endY) + radius
        fun visit(node: Node?) {
            if (node == null || node.right < l || node.left > r || node.bottom < t || node.top > b) return
            if (node.a != null) { visit(node.a); visit(node.b) }
            else node.blocks.forEach { if (it.right >= l && it.left <= r && it.bottom >= t && it.top <= b) result += it }
        }
        visit(root)
        return result
    }
    private fun block(stroke: DocumentElement.InkStroke, first: Int, last: Int): Block {
        var l = Float.POSITIVE_INFINITY; var t = l; var r = Float.NEGATIVE_INFINITY; var b = r
        for (i in first..last) { val s = stroke.samples[i]; l = min(l, s.xPoints); t = min(t, s.yPoints); r = max(r, s.xPoints); b = max(b, s.yPoints) }
        val padding = stroke.brush.sizePoints / 2f
        return Block(stroke, first, last, l-padding, t-padding, r+padding, b+padding)
    }
    private fun build(blocks: MutableList<Block>, from: Int = 0, until: Int = blocks.size): Node? {
        if (from == until) return null
        var l = Float.POSITIVE_INFINITY; var t = l; var r = Float.NEGATIVE_INFINITY; var b = r
        for (i in from until until) {
            val block = blocks[i]
            l = min(l, block.left); t = min(t, block.top); r = max(r, block.right); b = max(b, block.bottom)
        }
        if (until-from <= 8) return Node(l, t, r, b, blocks.subList(from,until))
        val horizontal = r-l >= b-t
        fun center(block: Block): Float = if (horizontal) block.left+block.right else block.top+block.bottom
        // Median partition avoids boxing centers and repeatedly sorting whole child lists.
        val half = (from+until)/2
        var low=from; var high=until-1
        while(low<high) {
            val pivot=center(blocks[(low+high)/2])
            var i=low; var j=high
            while(i<=j) {
                while(center(blocks[i])<pivot) i++
                while(center(blocks[j])>pivot) j--
                if(i<=j) { val temporary=blocks[i]; blocks[i]=blocks[j]; blocks[j]=temporary; i++; j-- }
            }
            if(half<=j) high=j else if(half>=i) low=i else break
        }
        return Node(l,t,r,b,emptyList(),build(blocks,from,half),build(blocks,half,until))
    }
}

/** A gesture unions cuts in original segment coordinates, so repeated passes do not reclip fragments. */
class StrokeCutAccumulator(private val stroke: DocumentElement.InkStroke) {
    private val cuts = mutableMapOf<Int, List<Pair<Double, Double>>>()
    private var dotRemoved = false
    var version: Long = 0
        private set
    fun cut(block: EraserSpatialIndex.Block, x: Float, y: Float, endX: Float, endY: Float, radius: Float): Boolean {
        require(block.stroke === stroke)
        var changed = false
        if (stroke.samples.size == 1) {
            if (!dotRemoved && stroke.intersectsEraser(x, y, endX, endY, radius)) { dotRemoved = true; changed = true }
        } else for (i in block.firstSample + 1..block.lastSample) {
            val intervals = capsuleIntervals(stroke.samples[i-1], stroke.samples[i], x.toDouble(), y.toDouble(),
                endX.toDouble(), endY.toDouble(), radius.toDouble() + stroke.brush.sizePoints / 2.0)
            if (intervals.isEmpty()) continue
            val old = cuts[i].orEmpty()
            val merged = ArrayList<Pair<Double, Double>>()
            (old + intervals).sortedBy { it.first }.forEach { interval ->
                val last = merged.lastOrNull()
                if (last != null && interval.first <= last.second) merged[merged.lastIndex] = last.first to max(last.second, interval.second)
                else merged += interval
            }
            if (old != merged) { cuts[i] = merged; changed = true }
        }
        if (changed) version++
        return changed
    }
    fun fragments(): List<DocumentElement.InkStroke> {
        if (version == 0L) return listOf(stroke)
        if (dotRemoved) return emptyList()
        val result = ArrayList<DocumentElement.InkStroke>()
        var current = ArrayList<StrokeSample>()
        fun flush() { if (current.isNotEmpty()) result += stroke.copy(samples = current); current = ArrayList() }
        for (i in 1..stroke.samples.lastIndex) {
            val a = stroke.samples[i-1]; val b = stroke.samples[i]
            var start = 0.0
            for ((low, high) in cuts[i].orEmpty()) {
                if (low > start) {
                    val first = interpolate(a, b, start)
                    if (current.lastOrNull() != first) current += first
                    current += interpolate(a, b, low)
                }
                flush(); start = high
            }
            if (start < 1.0) {
                val first = interpolate(a, b, start)
                if (current.lastOrNull() != first) current += first
                current += b
            }
        }
        flush()
        return result
    }
}
