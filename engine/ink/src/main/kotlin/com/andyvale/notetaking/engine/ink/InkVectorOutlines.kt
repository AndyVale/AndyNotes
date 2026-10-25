package com.andyvale.notetaking.engine.ink

import android.os.Looper
import androidx.ink.geometry.MutableVec
import com.andyvale.notetaking.core.document.DocumentElement

/** Filled outline vertices in physical document points, ready for a vector export adapter. */
data class InkOutlinePoint(val x: Float, val y: Float)
data class InkVectorShape(val colorArgb: Int, val contours: List<List<InkOutlinePoint>>)

/**
 * Uses the same pinned brush and public rendered-mesh outlines as the editor.
 * Call on a background worker with an immutable revision. Layer/stroke order is
 * the caller's order; neither the document nor cached editor geometry is mutated.
 * All contours of one render group must be filled together with the non-zero winding
 * rule, as in the pinned SDK renderer. Even-odd filling incorrectly cuts out overlaps.
 */
fun prepareInkVectorOutlines(strokes: List<DocumentElement.InkStroke>): List<InkVectorShape> {
    check(Looper.myLooper() != Looper.getMainLooper()) { "Prepare vector outlines off the input thread" }
    return buildList {
        strokes.forEach { source ->
            val mesh = source.toSdkStroke().shape
            val position = MutableVec()
            for (group in 0 until mesh.getRenderGroupCount()) {
                val contours = buildList {
                    for (outline in 0 until mesh.getOutlineCount(group)) {
                        val points = buildList {
                            for (vertex in 0 until mesh.getOutlineVertexCount(group, outline)) {
                                mesh.populateOutlinePosition(group, outline, vertex, position)
                                add(InkOutlinePoint(position.x, position.y))
                            }
                        }
                        if (points.size >= 3) add(points)
                    }
                }
                if (contours.isNotEmpty()) add(InkVectorShape(source.brush.colorArgb.toInt(), contours))
            }
        }
    }
}
