package com.andyvale.notetaking.engine.ink

import android.graphics.Path
import android.graphics.Color
import androidx.ink.geometry.outlinesToPath
import androidx.ink.brush.Brush
import androidx.ink.strokes.Stroke
import com.andyvale.notetaking.core.document.DocumentElement
import com.andyvale.notetaking.core.document.InkBrushFamily
import com.andyvale.notetaking.core.document.InkBrush
import com.andyvale.notetaking.core.document.NotePage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** Opaque immutable renderer data; never a saved representation or document truth. */
class PreparedInkPage internal constructor(
    internal val strokes:Map<String,Pair<DocumentElement.InkStroke,Stroke>>,
    internal val outlines:Map<String,Path> = emptyMap(),
)

// Two CPU lanes shared by all surfaces, also bounding future multi-page preparation.
private val pagePreparationDispatcher=Dispatchers.Default.limitedParallelism(2)

suspend fun prepareInkPage(page:NotePage,reuse:PreparedInkPage?=null):PreparedInkPage = coroutineScope {
    val strokes=page.layers.flatMap { it.elements }.filterIsInstance<DocumentElement.InkStroke>()
    // Partition contiguous ordered runs, then join in document order, never completion order.
    val partitions=strokes.chunked(maxOf(32,(strokes.size+1)/2))
    val ready=partitions.map { partition -> async(pagePreparationDispatcher) {
        android.os.Trace.beginSection("Ink.preparePage")
        try {
            val brushes=HashMap<InkBrush,Brush>()
            val paths=HashMap<String,Path>()
            val rendered=partition.map { element ->
                currentCoroutineContext().ensureActive()
                val previous=reuse?.strokes?.get(element.id)?.takeIf { it.first===element }
                val stroke=previous ?: (element to element.toSdkStroke(brushes.getOrPut(element.brush) { element.brush.toSdkBrush() }))
                // This app's opaque pressure pen is a flat fill of its completed mesh outline.
                // Keep translucent strokes on the SDK renderer to retain its overlap semantics.
                if(element.brush.family==InkBrushFamily.PRESSURE_PEN && Color.alpha(element.brush.colorArgb.toInt())==255 && stroke.second.shape.getRenderGroupCount()==1 &&
                    stroke.second.shape.getOutlineCount(0)>0) {
                    paths[element.id]=reuse?.outlines?.get(element.id)?.takeIf { previous!=null }
                        ?: stroke.second.shape.outlinesToPath(0) // Retain SDK non-zero winding: overlaps must stay filled.
                }
                element.id to stroke
            }
            rendered to paths
        } finally { android.os.Trace.endSection() }
    } }.awaitAll()
    PreparedInkPage(ready.flatMap { it.first }.toMap(),ready.flatMap { it.second.entries.map { entry -> entry.key to entry.value } }.toMap())
}
