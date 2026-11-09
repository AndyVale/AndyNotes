package com.andyvale.notetaking.engine.ink

import android.content.Context
import android.graphics.RectF
import com.andyvale.notetaking.engine.text.PreparedText
import com.andyvale.notetaking.engine.text.TextTypesetter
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
internal data class SelectionStroke(val source: DocumentElement, val rendered: Stroke? = null, val text: PreparedText? = null, val native:NativeStrokeGeometry? = null, val graphic:PreparedNativeGraphic? = null) {
    fun bounds(): RectF? = when(val value=source) {
        is DocumentElement.NativeGraphic -> RectF(value.xPoints,value.yPoints,value.xPoints+value.widthPoints,value.yPoints+value.heightPoints)
        is DocumentElement.NativeStroke -> native?.bounds?.let(::RectF)
        is DocumentElement.InkStroke -> rendered?.shape?.computeBoundingBox()?.let { RectF(it.xMin,it.yMin,it.xMax,it.yMax) }
        is DocumentElement.TextElement -> RectF(value.xPoints+minOf(0f,value.paintedBounds?.left ?: 0f),value.yPoints+minOf(0f,value.paintedBounds?.top ?: 0f),value.xPoints+maxOf(value.widthPoints,value.paintedBounds?.right ?: value.widthPoints),value.yPoints+maxOf(value.heightPoints,value.paintedBounds?.bottom ?: value.heightPoints))
    }
}
internal data class SelectionEdit(
    val pageId: String,
    val expected: Map<String, DocumentElement>,
    val replacements: Map<String, DocumentElement?>,
    val meshes: Map<String, Stroke>,
    val insertions: Map<String, List<DocumentElement>> = emptyMap(),
    val selectAfter: Set<String>? = null,
    val texts: Map<String, Pair<DocumentElement.TextElement, PreparedText>> = emptyMap(),
    val nativeStrokes: Map<String,NativeStrokeGeometry> = emptyMap(),
    val graphics: Map<String,PreparedNativeGraphic> = emptyMap(),
)

internal class LassoWorker(context: Context,
    private val prepareNative:(DocumentElement.NativeStroke)->NativeStrokeGeometry={ NativeStrokeGeometry.prepare(it) },
) : AutoCloseable {
    private val typesetter=TextTypesetter(context)
    private val graphicRenderer=NativeGraphicRenderer(context)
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
                if(stroke.source is DocumentElement.NativeStroke) {
                    val polygon=android.graphics.Path().apply {
                        vertices.firstOrNull()?.let { moveTo(it.x,it.y) }
                        vertices.drop(1).forEach { lineTo(it.x,it.y) };close()
                    }
                    val path=android.graphics.Path(requireNotNull(stroke.native).path)
                    check(path.op(polygon,if(inclusion==LassoInclusion.INCLUSIVE)android.graphics.Path.Op.INTERSECT else android.graphics.Path.Op.DIFFERENCE))
                    val matches=if(inclusion==LassoInclusion.INCLUSIVE)!path.isEmpty else path.isEmpty
                    if(matches) { selected+=stroke.source.id;if(topmostOnly)break }
                    continue
                }
                // Public outline vertices establish containment; native segment/mesh tests
                // catch crossings, boundary contact, and lasso loops wholly inside thick ink.
                val boundaryHit = if(stroke.source is DocumentElement.TextElement || stroke.source is DocumentElement.NativeGraphic) {
                    val box=geometry.bounds
                    region.edges.any { (a,b) -> LassoRegion(listOf(a,b,b)).selectsTriangle(
                        LassoPoint(box.left,box.top),LassoPoint(box.right,box.top),LassoPoint(box.right,box.bottom),LassoInclusion.INCLUSIVE) ||
                        LassoRegion(listOf(a,b,b)).selectsTriangle(LassoPoint(box.left,box.top),LassoPoint(box.right,box.bottom),LassoPoint(box.left,box.bottom),LassoInclusion.INCLUSIVE) }
                } else region.edges.any { (a,b) ->
                    requireNotNull(geometry.entry.rendered).shape.intersects(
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

    fun translateForTransfer(sources:Map<String,DocumentElement>,dx:Float,dy:Float,
        complete:(PreparedElementTranslation)->Unit,failed:()->Unit)=execute {
        try {
            checkActive()
            val translated=PreparedElementTranslation.prepare(sources,dx,dy)
            checkActive();publish { complete(translated) }
        } catch(_:java.util.concurrent.CancellationException) { /* Superseded gesture. */ }
        catch(_:RuntimeException) { publish(failed) }
    }

    fun transform(pageId: String, strokes: List<SelectionStroke>, transform: StrokeTransform,
        complete: (SelectionEdit) -> Unit, failed: () -> Unit) = execute {
        Trace.beginSection("Lasso.prepareTransform")
        try {
            val replacements = strokes.associate { entry -> checkActive(); entry.source.id to transform.applyElement(entry.source) }
            val meshes = meshes(replacements.values)
            val preparedTexts = texts(replacements.values)
            val native=nativeStrokes(replacements.values)
            val graphics=graphics(replacements.values,strokes)
            publish { complete(SelectionEdit(pageId,strokes.associate { it.source.id to it.source },replacements,meshes,texts=preparedTexts,nativeStrokes=native,graphics=graphics)) }
        } catch (_: java.util.concurrent.CancellationException) { /* Superseded by navigation/Undo. */ }
        catch (_: OutOfMemoryError) { publish(failed) }
        catch (_: RuntimeException) { publish(failed) }
        finally { Trace.endSection() }
    }

    fun recolor(pageId: String, strokes: List<SelectionStroke>, argb: Int,
        complete: (SelectionEdit) -> Unit, failed: () -> Unit) = execute {
        Trace.beginSection("Lasso.recolor")
        try {
            val replacements = strokes.associate { entry ->
                checkActive()
                entry.source.id to entry.source.recolored(argb.toLong() and 0xFFFFFFFFL)
            }
            val meshes = meshes(replacements.values)
            val preparedTexts = texts(replacements.values)
            val native=nativeStrokes(replacements.values,strokes)
            val graphics=graphics(replacements.values,strokes)
            publish { complete(SelectionEdit(pageId, strokes.associate { it.source.id to it.source },replacements,meshes,texts=preparedTexts,nativeStrokes=native,graphics=graphics)) }
        } catch (_: java.util.concurrent.CancellationException) { /* Superseded by navigation/Undo. */ }
        catch (_: OutOfMemoryError) { publish(failed) }
        catch (_: RuntimeException) { publish(failed) }
        finally { Trace.endSection() }
    }

    fun insert(pageId: String, expected: Map<String, DocumentElement>,
        destinations: Map<String, List<DocumentElement>>, dx: Float, dy: Float,
        complete: (SelectionEdit) -> Unit, failed: () -> Unit) = execute {
        Trace.beginSection("Lasso.insert")
        try {
            val insertions = destinations.mapValues { (_, sources) -> sources.map { source ->
                checkActive()
                StrokeTransform(dx=dx,dy=dy).applyElement(source)
            } }
            val meshes=meshes(insertions.values.flatten())
            val preparedTexts = texts(insertions.values.flatten())
            val native=nativeStrokes(insertions.values.flatten())
            val graphics=graphics(insertions.values.flatten())
            publish { complete(SelectionEdit(pageId,expected,emptyMap(),meshes,insertions,insertions.values.flatten().mapTo(linkedSetOf()) { it.id },preparedTexts,native,graphics)) }
        } catch (_: java.util.concurrent.CancellationException) { /* Superseded by navigation/Undo. */ }
        catch (_: OutOfMemoryError) { publish(failed) }
        catch (_: RuntimeException) { publish(failed) }
        finally { Trace.endSection() }
    }

    private fun prepareNow(strokes: List<SelectionStroke>) {
        if (snapshot === strokes) return
        val old = cache
        val updated = strokes.associate { entry -> checkActive(); entry.source.id to
            (old[entry.source.id]?.takeIf { it.entry.source == entry.source && it.entry.rendered === entry.rendered } ?: geometry(entry)) }
        checkActive()
        cache = updated
        root = Node.build(cache.values.toList())
        snapshot = strokes
    }

    private fun geometry(entry: SelectionStroke): Geometry {
        val outline = ArrayList<LassoPoint>()
        val position = MutableVec()
        if(entry.source is DocumentElement.TextElement || entry.source is DocumentElement.NativeStroke || entry.source is DocumentElement.NativeGraphic) {
            val box=requireNotNull(entry.bounds())
            return Geometry(entry,listOf(LassoPoint(box.left,box.top),LassoPoint(box.right,box.top),LassoPoint(box.right,box.bottom),LassoPoint(box.left,box.bottom)),box)
        }
        val mesh=requireNotNull(entry.rendered).shape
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

    private fun meshes(elements: Collection<DocumentElement>) = elements.filterIsInstance<DocumentElement.InkStroke>().associate { checkActive();it.id to it.toSdkStroke() }
    private fun nativeStrokes(elements:Collection<DocumentElement>,recolorSources:List<SelectionStroke> = emptyList()):Map<String,NativeStrokeGeometry> {
        val available=recolorSources.associateBy { it.source.id }
        return elements.filterIsInstance<DocumentElement.NativeStroke>().associate { source ->
            checkActive()
            val old=available[source.id]?.native
            source.id to if(old!=null)old.withColorSource(source) else prepareNative(source)
        }
    }
    private fun graphics(elements:Collection<DocumentElement>,previous:List<SelectionStroke> = emptyList()):Map<String,PreparedNativeGraphic> {
        val available=previous.associateBy { it.source.id }
        return elements.filterIsInstance<DocumentElement.NativeGraphic>().associate { source ->
            checkActive()
            val old=available[source.id]?.graphic
            // A move changes placement only; keep the already validated pixels/cache handle.
            val prepared=if(old!=null && old.source.encodedAsset==source.encodedAsset && old.source.kind==source.kind && old.source.widthPoints==source.widthPoints && old.source.heightPoints==source.heightPoints)
                old.withSource(source) else kotlinx.coroutines.runBlocking { graphicRenderer.prepare(source,old) }
            checkActive();source.id to prepared
        }
    }
    private fun texts(elements: Collection<DocumentElement>) = elements.filterIsInstance<DocumentElement.TextElement>().associate {
        checkActive(); it.id to (it to typesetter.prepare(it))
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
