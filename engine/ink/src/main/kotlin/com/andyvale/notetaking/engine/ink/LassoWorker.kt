package com.andyvale.notetaking.engine.ink

import android.graphics.RectF
import android.os.Handler
import android.os.Looper
import android.os.Trace
import androidx.ink.geometry.MutableVec
import androidx.ink.geometry.MutableSegment
import androidx.ink.geometry.AffineTransform
import androidx.ink.geometry.Intersection.intersects
import androidx.ink.strokes.Stroke
import com.andyvale.notetaking.core.document.*
import java.util.concurrent.Executors

/** Immutable input/render handles. All mesh inspection and replacement meshing is worker-owned. */
internal data class SelectionStroke(val source: DocumentElement.InkStroke, val rendered: Stroke)
internal data class SelectionEdit(
    val pageId: String,
    val expected: Map<String, DocumentElement.InkStroke>,
    val replacements: Map<String, DocumentElement.InkStroke?>,
    val meshes: Map<String, Stroke>,
    val insertions: Map<String, List<DocumentElement.InkStroke>> = emptyMap(),
    val selectAfter: Set<String>? = null,
)

internal class LassoWorker : AutoCloseable {
    private val executor = Executors.newSingleThreadExecutor { task -> Thread({ android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND); task.run() }, "ink-selection").apply { isDaemon = true } }
    private val main = Handler(Looper.getMainLooper())
    private var cache = emptyMap<String, Geometry>()
    private var snapshot: List<SelectionStroke>? = null
    private var root: Node? = null
    @Volatile private var closed = false
    @Volatile private var epoch = 0
    private var runningEpoch = 0
    fun invalidate() { epoch++ }
    private fun checkActive() {
        if(closed || runningEpoch != epoch) throw java.util.concurrent.CancellationException()
    }

    fun prepare(strokes: List<SelectionStroke>) = execute {
        try { prepareNow(strokes) }
        catch (_: java.util.concurrent.CancellationException) { /* A newer page is queued. */ }
        catch (_: RuntimeException) { snapshot=null /* A selection request reports its failure to the user. */ }
    }

    fun select(strokes: List<SelectionStroke>, vertices: List<LassoPoint>, inclusion: LassoInclusion,
        topmostOnly: Boolean, complete: (Set<String>) -> Unit, failed: () -> Unit) = execute {
        Trace.beginSection("Lasso.select")
        try {
            prepareNow(strokes)
            val region = LassoRegion(vertices)
            val query = bounds(vertices)
            val candidates = HashSet<String>()
            root?.query(query, candidates)
            val selected = LinkedHashSet<String>()
            val ordered = if (topmostOnly) strokes.asReversed() else strokes
            for (stroke in ordered) {
                checkActive()
                val geometry = cache.getValue(stroke.source.id)
                if (stroke.source.id !in candidates) continue
                // Public outline vertices establish containment; native segment/mesh tests
                // catch crossings, boundary contact, and lasso loops wholly inside thick ink.
                val boundaryHit = region.edges.any { (a,b) ->
                    geometry.entry.rendered.shape.intersects(
                        MutableSegment(MutableVec(a.x,a.y),MutableVec(b.x,b.y)),AffineTransform.IDENTITY)
                }
                val matches = when(inclusion) {
                    LassoInclusion.INCLUSIVE -> boundaryHit || geometry.outline.any { region.position(it)>=0 }
                    LassoInclusion.EXCLUSIVE -> !boundaryHit && geometry.outline.isNotEmpty() &&
                        geometry.outline.all { region.position(it)>0 }
                }
                if (matches) { selected += stroke.source.id; if (topmostOnly) break }
            }
            publish { complete(selected) }
        } catch (_: java.util.concurrent.CancellationException) { /* Invalidated page or gesture. */ }
        catch (_: RuntimeException) { publish(failed) }
        finally { Trace.endSection() }
    }

    fun move(pageId: String, strokes: List<SelectionStroke>, dx: Float, dy: Float,
        complete: (SelectionEdit) -> Unit, failed: () -> Unit) = execute {
        Trace.beginSection("Lasso.prepareMove")
        try {
            val replacements = strokes.associate { entry -> checkActive(); entry.source.id to entry.source.copy(samples = entry.source.samples.map {
                it.copy(xPoints = it.xPoints + dx, yPoints = it.yPoints + dy)
            }) }
            val meshes = replacements.mapValues { (_, stroke) -> checkActive(); stroke.toSdkStroke() }
            publish { complete(SelectionEdit(pageId, strokes.associate { it.source.id to it.source }, replacements, meshes)) }
        } catch (_: java.util.concurrent.CancellationException) { /* Invalidated page or gesture. */ }
        catch (_: RuntimeException) { publish(failed) }
        finally { Trace.endSection() }
    }

    fun recolor(pageId: String, strokes: List<SelectionStroke>, argb: Int,
        complete: (SelectionEdit) -> Unit, failed: () -> Unit) = execute {
        Trace.beginSection("Lasso.recolor")
        try {
            val replacements = strokes.associate { entry ->
                checkActive()
                entry.source.id to entry.source.copy(brush = entry.source.brush.copy(colorArgb = argb.toLong() and 0xFFFFFFFFL))
            }
            val meshes = replacements.mapValues { (_, stroke) -> checkActive(); stroke.toSdkStroke() }
            publish { complete(SelectionEdit(pageId, strokes.associate { it.source.id to it.source },replacements,meshes)) }
        } catch (_: java.util.concurrent.CancellationException) { /* Superseded by navigation/Undo. */ }
        catch (_: RuntimeException) { publish(failed) }
        finally { Trace.endSection() }
    }

    fun insert(pageId: String, expected: Map<String, DocumentElement.InkStroke>,
        destinations: Map<String, List<DocumentElement.InkStroke>>, dx: Float, dy: Float,
        complete: (SelectionEdit) -> Unit, failed: () -> Unit) = execute {
        Trace.beginSection("Lasso.insert")
        try {
            val insertions = destinations.mapValues { (_, sources) -> sources.map { source ->
                checkActive()
                source.copy(samples = source.samples.map { it.copy(xPoints=it.xPoints+dx,yPoints=it.yPoints+dy) })
            } }
            val meshes=insertions.values.flatten().associate { stroke -> checkActive(); stroke.id to stroke.toSdkStroke() }
            publish { complete(SelectionEdit(pageId,expected,emptyMap(),meshes,insertions,meshes.keys)) }
        } catch (_: java.util.concurrent.CancellationException) { /* Superseded by navigation/Undo. */ }
        catch (_: RuntimeException) { publish(failed) }
        finally { Trace.endSection() }
    }

    private fun prepareNow(strokes: List<SelectionStroke>) {
        if (snapshot === strokes) return
        val old = cache
        val updated = strokes.associate { entry -> checkActive(); entry.source.id to
            (old[entry.source.id]?.takeIf { it.entry.rendered === entry.rendered } ?: geometry(entry)) }
        checkActive()
        cache = updated
        root = Node.build(cache.values.toList())
        snapshot = strokes
    }

    private fun geometry(entry: SelectionStroke): Geometry {
        val outline = ArrayList<LassoPoint>()
        val position = MutableVec()
        val mesh=entry.rendered.shape
        mesh.initializeSpatialIndex()
        for (group in 0 until mesh.getRenderGroupCount()) {
            for (path in 0 until mesh.getOutlineCount(group)) {
                for (i in 0 until mesh.getOutlineVertexCount(group,path)) {
                    if(i % 256 == 0) checkActive()
                    mesh.populateOutlinePosition(group,path,i,position)
                    outline += LassoPoint(position.x,position.y)
                }
            }
        }
        check(outline.isNotEmpty() || mesh.computeBoundingBox()==null) { "Ink geometry has no supported outline." }
        val box=mesh.computeBoundingBox()?.let { RectF(it.xMin,it.yMin,it.xMax,it.yMax) } ?: RectF()
        return Geometry(entry, outline, box)
    }

    private fun execute(work: () -> Unit) {
        val token=epoch
        if (!closed) executor.execute {
            if(!closed && token==epoch) {
                runningEpoch=token
                try { check(Looper.myLooper() != Looper.getMainLooper()); work() }
                catch (_: java.util.concurrent.CancellationException) { /* Preparation superseded. */ }
            }
        }
    }
    private fun publish(work: () -> Unit) { val token=runningEpoch; main.post { if (!closed && epoch==token) work() } }
    override fun close() { closed = true; executor.shutdownNow() }
    private data class Geometry(val entry: SelectionStroke, val outline: List<LassoPoint>, val bounds: RectF)
    /** Balanced bounds hierarchy, rebuilt only when a page snapshot changes. */
    private class Node(val bounds: RectF, val leaves: List<Geometry>, val children: List<Node>) {
        fun query(area: RectF, out: MutableSet<String>) {
            if (!touches(bounds,area)) return
            leaves.forEach { if (touches(it.bounds,area)) out += it.entry.source.id }
            children.forEach { it.query(area,out) }
        }
        companion object {
            fun build(entries: List<Geometry>): Node? {
                if (entries.isEmpty()) return null
                val box = RectF(entries.first().bounds).apply { entries.drop(1).forEach { union(it.bounds) } }
                if (entries.size <= 16) return Node(box,entries, emptyList())
                val sorted = entries.sortedBy { if (box.width() >= box.height()) it.bounds.centerX() else it.bounds.centerY() }
                val middle = sorted.size/2
                return Node(box, emptyList(), listOfNotNull(build(sorted.subList(0,middle)),build(sorted.subList(middle,sorted.size))))
            }
            private fun touches(a: RectF,b: RectF) = a.left<=b.right && a.right>=b.left && a.top<=b.bottom && a.bottom>=b.top
        }
    }
    companion object {
        private fun bounds(points: List<LassoPoint>): RectF = if (points.isEmpty()) RectF() else RectF(
            points.minOf { it.x },points.minOf { it.y },points.maxOf { it.x },points.maxOf { it.y })
    }
}
