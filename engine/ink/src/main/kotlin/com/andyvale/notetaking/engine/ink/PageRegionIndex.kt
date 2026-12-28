package com.andyvale.notetaking.engine.ink

import android.graphics.RectF
import com.andyvale.notetaking.core.document.DocumentElement

/** Worker-owned broad phase. Exact ink tests still decide hits. Includes edge contact and dots. */
internal class PageRegionIndex<T>(items: List<T>, boundsOf: (T) -> RectF) {
    private class Entry<T>(val item:T, val order:Int, val box:RectF)
    private class Node<T>(val box:RectF, val from:Int, val until:Int,
                          val first:Node<T>?=null, val second:Node<T>?=null)
    private val entries=items.mapIndexed { i,item -> Entry(item,i,boundsOf(item)) }.toMutableList()
    private val root=if(entries.isEmpty()) null else build(0,entries.size)

    private fun build(from:Int, until:Int):Node<T> {
        val box=RectF(entries[from].box)
        for(i in from+1 until until) {
            val b=entries[i].box
            box.set(minOf(box.left,b.left),minOf(box.top,b.top),maxOf(box.right,b.right),maxOf(box.bottom,b.bottom))
        }
        if(until-from<=16)return Node(box,from,until)
        val horizontal=box.width()>=box.height()
        entries.subList(from,until).sortWith(Comparator { a,b ->
            if(horizontal)a.box.centerX().compareTo(b.box.centerX()) else a.box.centerY().compareTo(b.box.centerY())
        })
        val mid=from+(until-from)/2
        return Node(box,from,until,build(from,mid),build(mid,until))
    }

    /** Restore stacking order after spatial traversal, including topmost-only taps. */
    fun query(area:RectF):List<T> {
        val hits=ArrayList<Entry<T>>()
        fun touches(b:RectF)=b.left<=area.right && b.right>=area.left && b.top<=area.bottom && b.bottom>=area.top
        fun visit(node:Node<T>?) {
            if(node==null || !touches(node.box))return
            if(node.first!=null) {
                visit(node.first)
                visit(node.second)
            } else for(i in node.from until node.until) {
                val entry=entries[i]
                if(touches(entry.box))hits.add(entry)
            }
        }
        visit(root)
        hits.sortBy { it.order }
        return hits.map { it.item }
    }
}

/** Enclose all possible cut fragments, including wide joins and gaps in patterned lines. */
internal fun DocumentElement.NativeStroke.eraserBounds():RectF {
    val first=points.first()
    val box=RectF(first.x,first.y,first.x,first.y)
    for(point in points)box.union(point.x,point.y)
    val pad=maxOf(baseWidth,segmentWidths.maxOrNull() ?: 0f)/2f
    box.inset(-pad,-pad)
    return box
}
