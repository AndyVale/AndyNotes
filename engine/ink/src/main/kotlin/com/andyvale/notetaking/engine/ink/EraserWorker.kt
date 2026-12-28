package com.andyvale.notetaking.engine.ink

import android.graphics.RectF
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.Trace
import androidx.ink.strokes.Stroke
import com.andyvale.notetaking.core.document.DocumentElement
import com.andyvale.notetaking.core.document.EraserSpatialIndex
import com.andyvale.notetaking.core.document.NotePage
import com.andyvale.notetaking.core.document.StrokeCutAccumulator
import com.andyvale.notetaking.core.document.intersectsEraser
import com.andyvale.notetaking.core.document.eraseNativePart
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

internal data class EraserSweep(val x: Float, val y: Float, val endX: Float, val endY: Float)
internal data class EraserPreview(
    val hidden: Set<String>,
    val replacements: Map<String, List<DocumentElement.InkStroke>>,
    val meshes: Map<String, List<Stroke>>,
    val nativeReplacements: Map<String,List<DocumentElement.NativeStroke>> = emptyMap(),
    val nativeGeometry: Map<String,List<NativeStrokeGeometry>> = emptyMap(),
)

/** One worker owns all mutable cut state and SDK input batches. Only immutable results cross threads. */
internal class EraserWorker {
    private val main = Handler(Looper.getMainLooper())
    private val executor = Executors.newSingleThreadExecutor { task ->
        Thread({ Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND); task.run() }, "ink-eraser").apply { isDaemon = true }
    }
    private lateinit var nativeIndex: PageRegionIndex<DocumentElement.NativeStroke>
    private var indexedPage: NotePage? = null
    private var index: EraserSpatialIndex? = null
    private val requestedPage = java.util.concurrent.atomic.AtomicReference<NotePage?>()
    private val preparing = AtomicBoolean()
    fun close() { requestedPage.set(null); executor.shutdownNow() }

    /** Coalesce page publications and warm the derived index while the page is being displayed. */
    fun prepare(page: NotePage) {
        requestedPage.set(page)
        schedulePreparation()
    }
    private fun schedulePreparation() {
        if (!preparing.compareAndSet(false,true)) return
        executor.execute {
            try { requestedPage.getAndSet(null)?.let { ensureIndex(it) } }
            finally {
                preparing.set(false)
                if (requestedPage.get() != null && !executor.isShutdown) schedulePreparation()
            }
        }
    }
    private fun ensureIndex(page: NotePage) {
        if (indexedPage === page) return
        Trace.beginSection("Eraser.index")
        try {
            index = EraserSpatialIndex(page.layers.flatMap { it.elements.filterIsInstance<DocumentElement.InkStroke>() })
            val native = page.layers.flatMap { it.elements.filterIsInstance<DocumentElement.NativeStroke>() }
            nativeIndex = PageRegionIndex(native) { it.eraserBounds() }
            indexedPage = page
        } finally { Trace.endSection() }
    }

    fun begin(page: NotePage, regular: Boolean, radius: Float,
        onPreview: (EraserPreview) -> Unit, onFinished: (EraserPreview) -> Unit): Gesture =
        Gesture(page, regular, radius, onPreview, onFinished)

    inner class Gesture(private val page: NotePage, private val regular: Boolean, private val radius: Float,
        private val onPreview: (EraserPreview) -> Unit, private val onFinished: (EraserPreview) -> Unit) {
        private val canceled = AtomicBoolean()
        private val lock = Any()
        private val pending = ArrayList<EraserSweep>()
        private var scheduled = false
        private var previewRequested = false
        private var finishRequested = false
        private val erased = linkedSetOf<String>()
        private val cuts = linkedMapOf<String, StrokeCutAccumulator>()
        private val dirty = linkedSetOf<String>()
        private val replacements = linkedMapOf<String, List<DocumentElement.InkStroke>>()
        private val meshes = linkedMapOf<String, List<Stroke>>()
        private val nativeReplacements=linkedMapOf<String,List<DocumentElement.NativeStroke>>()
        private val nativeGeometry=linkedMapOf<String,List<NativeStrokeGeometry>>()
        private val nativeDirty=linkedSetOf<String>()
        private var changed = false
        var finished = false
            private set
        fun cancel() { canceled.set(true); synchronized(lock) { pending.clear() } }
        fun add(sweeps: List<EraserSweep>) = synchronized(lock) { pending.addAll(sweeps); schedule() }
        fun requestPreview() = synchronized(lock) { previewRequested = true; schedule() }
        fun finish() = synchronized(lock) { finished = true; finishRequested = true; schedule() }
        private fun schedule() {
            if (scheduled || canceled.get()) return
            scheduled = true
            executor.execute { drain() }
        }
        private fun drain() {
            if (canceled.get()) return
            ensureIndex(page)
            while (!canceled.get()) {
                val batch: List<EraserSweep>; val preview: Boolean; val finish: Boolean
                synchronized(lock) {
                    if (pending.isEmpty() && !previewRequested && !finishRequested) { scheduled = false; return }
                    batch = pending.toList(); pending.clear()
                    preview = previewRequested; previewRequested = false
                    finish = finishRequested; finishRequested = false
                }
                Trace.beginSection("Eraser.geometry")
                try { for (sweep in batch) {
                    if (canceled.get()) return
                    val area = RectF(sweep.x,sweep.y,sweep.endX,sweep.endY)
                    area.sort()
                    area.inset(-radius,-radius)
                    nativeIndex.query(area).forEach { source ->
                        if(canceled.get())return
                        val before=nativeReplacements[source.id] ?: listOf(source)
                        val after=before.flatMap { it.eraseNativePart(sweep.x,sweep.y,sweep.endX,sweep.endY,radius) }
                        if(after!=before) {
                            nativeReplacements[source.id]=if(regular)after else emptyList()
                            nativeDirty+=source.id;changed=true
                        }
                    }
                    for (block in requireNotNull(index).query(sweep.x, sweep.y, sweep.endX, sweep.endY, radius)) {
                        val source = block.stroke
                        if (regular) {
                            val accumulator = cuts.getOrPut(source.id) { StrokeCutAccumulator(source) }
                            if (accumulator.cut(block, sweep.x, sweep.y, sweep.endX, sweep.endY, radius)) {
                                dirty += source.id; changed = true
                            }
                        } else if (source.id !in erased && source.copy(samples = source.samples.subList(block.firstSample, block.lastSample + 1))
                                .intersectsEraser(sweep.x, sweep.y, sweep.endX, sweep.endY, radius)) {
                            erased += source.id; changed = true
                        }
                    }
                } } finally { Trace.endSection() }
                if ((preview && changed) || finish) {
                    Trace.beginSection("Eraser.preview")
                    val snapshot = try {
                        dirty.forEach { id ->
                            if (canceled.get()) return
                            val pieces = cuts.getValue(id).fragments()
                            replacements[id] = pieces
                            meshes[id] = pieces.map { it.toSdkStroke() }
                        }
                        dirty.clear(); changed = false
                        nativeDirty.forEach { id -> nativeGeometry[id]=nativeReplacements.getValue(id).map(NativeStrokeGeometry::prepare) }
                        nativeDirty.clear()
                        EraserPreview(erased.toSet(), replacements.toMap(), meshes.toMap(),nativeReplacements.toMap(),nativeGeometry.toMap())
                    } finally { Trace.endSection() }
                    main.post { if (!canceled.get()) { if (finish) onFinished(snapshot) else onPreview(snapshot) } }
                }
                if (finish) return
            }
        }
    }
}
