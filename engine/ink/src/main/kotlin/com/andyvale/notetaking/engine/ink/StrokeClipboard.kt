package com.andyvale.notetaking.engine.ink

import com.andyvale.notetaking.core.document.DocumentElement
import java.util.Collections

/** Private application memory: no system clipboard, persistence, or document/render handles. */
internal class StrokeClipboard {
    data class Snapshot(
        val strokes: List<DocumentElement>,
        val centerX: Float,
        val centerY: Float,
    )
    var snapshot: Snapshot? = null
        private set

    fun clear() { snapshot=null }

    /** Freeze collection ownership; samples themselves are immutable value objects. */
    fun copy(strokes: List<DocumentElement>, centerX: Float, centerY: Float) {
        require(strokes.isNotEmpty() && centerX.isFinite() && centerY.isFinite())
        snapshot = Snapshot(Collections.unmodifiableList(strokes.map { source ->
            when(source) {
                is DocumentElement.NativeGraphic -> source.copy()
                is DocumentElement.NativeStroke -> source.copy(points=Collections.unmodifiableList(source.points.toList()),segmentWidths=Collections.unmodifiableList(source.segmentWidths.toList()))
                is DocumentElement.InkStroke -> source.copy(samples = Collections.unmodifiableList(source.samples.toList()))
                is DocumentElement.TextElement -> source.copy()
            }
        }), centerX, centerY)
    }
}

/** One instance for this process, shared by editor adapters across notes and pages. */
internal object ApplicationStrokeClipboard {
    val instance = StrokeClipboard()
}
