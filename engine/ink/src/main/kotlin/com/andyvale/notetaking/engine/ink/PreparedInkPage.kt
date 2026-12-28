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
    internal val strokeBytes:Map<String,Long> = emptyMap(),
    val preparationCpuMillis:Double = 0.0,
    internal val texts:Map<String,Pair<DocumentElement.TextElement,com.andyvale.notetaking.engine.text.PreparedText>> = emptyMap(),
    internal val nativeStrokes:Map<String,NativeStrokeGeometry> = emptyMap(),
    internal val graphics:Map<String,PreparedNativeGraphic> = emptyMap(),
    internal val nativePaper:NativePaperGeometry?=null,
    val nativePreparationMillis:Double=0.0,
    internal val offsets:Map<String, MeshOffset> = emptyMap(),
) {
    /** Conservative public-geometry estimate including native/path/display-list overhead; not a heap measurement. */
    val estimatedBytes:Long = 4096 + (nativePaper?.estimatedBytes ?: 0) + graphics.values.sumOf { it.estimatedBytes } + nativeStrokes.values.sumOf { it.estimatedBytes } + texts.values.sumOf { it.second.estimatedBytes } + strokes.entries.sumOf { (id,value) ->
        strokeBytes[id] ?: (2048L + value.first.samples.size * 256L)
    }
    companion object { fun empty():PreparedInkPage = PreparedInkPage(emptyMap()) }
}

// Two CPU lanes shared by all surfaces, also bounding future multi-page preparation.
internal val pagePreparationDispatcher=Dispatchers.Default.limitedParallelism(2)

suspend fun prepareInkPage(page:NotePage,reuse:PreparedInkPage?=null,speculative:Boolean=false,textTypesetter:com.andyvale.notetaking.engine.text.TextTypesetter?=null,nativeGraphics:NativeGraphicRenderer?=null):PreparedInkPage = coroutineScope {
    val nativeStarted=android.os.SystemClock.elapsedRealtime()
    val hasNative=page.background is com.andyvale.notetaking.core.document.PageBackground.XoppPaper || page.layers.any { layer -> layer.elements.any { it is DocumentElement.NativeStroke || it is DocumentElement.NativeGraphic } }
    val paperJob=async(pagePreparationDispatcher) {
        (page.background as? com.andyvale.notetaking.core.document.PageBackground.XoppPaper)?.let { paper ->
            reuse?.nativePaper?.takeIf { it.matches(page) } ?: NativePaperGeometry.prepare(page.widthPoints,page.heightPoints,paper)
        }
    }
    val graphicsJob=async(pagePreparationDispatcher) {
        page.layers.flatMap { it.elements }.filterIsInstance<DocumentElement.NativeGraphic>().associate { source ->
            currentCoroutineContext().ensureActive()
            source.id to requireNotNull(nativeGraphics) { "Imported graphics require their bounded adapter." }.prepare(source,reuse?.graphics?.get(source.id),maxOf(page.widthPoints,page.heightPoints))
        }
    }
    val nativeJob=async(pagePreparationDispatcher) {
        page.layers.flatMap { it.elements }.filterIsInstance<DocumentElement.NativeStroke>().associate { source ->
            currentCoroutineContext().ensureActive()
            source.id to (reuse?.nativeStrokes?.get(source.id)?.takeIf { it.source === source } ?: NativeStrokeGeometry.prepare(source))
        }
    }
    val strokes=page.layers.flatMap { it.elements }.filterIsInstance<DocumentElement.InkStroke>()
    // Partition contiguous ordered runs, then join in document order, never completion order.
    val partitions=if(speculative) listOf(strokes) else strokes.chunked(maxOf(32,(strokes.size+1)/2))
    val textJob=async(pagePreparationDispatcher) {
        val cpuStart=android.os.SystemClock.currentThreadTimeMillis()
        val layouts=page.layers.flatMap { it.elements }.filterIsInstance<DocumentElement.TextElement>().associate { source ->
            currentCoroutineContext().ensureActive()
            source.id to (reuse?.texts?.get(source.id)?.takeIf { it.first===source }
                ?: (source to requireNotNull(textTypesetter) { "Text page preparation requires its adapter." }.prepare(source)))
        }
        layouts to (android.os.SystemClock.currentThreadTimeMillis()-cpuStart).toDouble()
    }
    val ready=partitions.map { partition -> async(pagePreparationDispatcher) {
        android.os.Trace.beginSection(if(speculative) "Ink.prefetchPage" else "Ink.preparePage")
        val cpuStart=android.os.SystemClock.currentThreadTimeMillis()
        try {
            val bytes=HashMap<String,Long>()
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
                bytes[element.id]=reuse?.strokeBytes?.get(element.id)?.takeIf { previous!=null } ?: run {
                    val shape=stroke.second.shape
                    // Ink 1.0 restricts raw mesh-buffer APIs to its library group. Use
                    // public input/outline counts with conservative native/path overhead,
                    // calibrated against isolated-process memory measurements instead.
                    var total=2048L+element.samples.size*64L
                    for(group in 0 until shape.getRenderGroupCount()) {
                        for(outline in 0 until shape.getOutlineCount(group))total+=shape.getOutlineVertexCount(group,outline)*96L
                    }
                    total
                }
                element.id to stroke
            }
            PreparationPartition(rendered,paths,bytes,(android.os.SystemClock.currentThreadTimeMillis()-cpuStart).toDouble())
        } finally { android.os.Trace.endSection() }
    } }.awaitAll()
    val text=textJob.await()
    val native=nativeJob.await();val graphics=graphicsJob.await();val paper=paperJob.await()
    val renderedStrokes = ready.flatMap { it.strokes }.toMap()
    PreparedInkPage(renderedStrokes,ready.flatMap { it.paths.entries.map { entry -> entry.key to entry.value } }.toMap(),
        ready.flatMap { it.bytes.entries.map { entry -> entry.key to entry.value } }.toMap(),ready.sumOf { it.cpuMillis }+text.second,text.first,native,graphics,paper,
        if(hasNative)(android.os.SystemClock.elapsedRealtime()-nativeStarted).toDouble() else 0.0,
        reuse?.offsets?.filterKeys { id -> renderedStrokes[id] != null && renderedStrokes[id] === reuse.strokes[id] }.orEmpty())
}

private data class PreparationPartition(
    val strokes:List<Pair<String,Pair<DocumentElement.InkStroke,Stroke>>>,
    val paths:Map<String,Path>,val bytes:Map<String,Long>,val cpuMillis:Double,
)
