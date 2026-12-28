package com.andyvale.notetaking.engine.ink

import android.content.Context
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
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
internal data class SelectionStroke(val source: DocumentElement, val rendered: Stroke? = null, val text: PreparedText? = null, val native:NativeStrokeGeometry? = null, val graphic:PreparedNativeGraphic? = null, val offset: MeshOffset = MeshOffset.Zero) {
    fun bounds(): RectF? = when(val value=source) {
        is DocumentElement.NativeGraphic -> RectF(value.xPoints,value.yPoints,value.xPoints+value.widthPoints,value.yPoints+value.heightPoints)
        is DocumentElement.NativeStroke -> native?.bounds?.let(::RectF)
        is DocumentElement.InkStroke -> rendered?.shape?.computeBoundingBox()?.let { RectF(it.xMin,it.yMin,it.xMax,it.yMax).apply { offset(this@SelectionStroke.offset.x,this@SelectionStroke.offset.y) } }
        is DocumentElement.TextElement -> RectF(value.xPoints+minOf(0f,value.paintedBounds?.left ?: 0f),value.yPoints+minOf(0f,value.paintedBounds?.top ?: 0f),value.xPoints+maxOf(value.widthPoints,value.paintedBounds?.right ?: value.widthPoints),value.yPoints+maxOf(value.heightPoints,value.paintedBounds?.bottom ?: value.heightPoints))
    }
}
/** Document-space displacement from the immutable SDK mesh to its current stroke. */
internal data class MeshOffset(val x: Float, val y: Float) {
    companion object { val Zero = MeshOffset(0f, 0f) }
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
    val offsets: Map<String,MeshOffset> = emptyMap(),
)

internal class LassoWorker(context: Context,
    private val prepareNative:(DocumentElement.NativeStroke)->NativeStrokeGeometry={ NativeStrokeGeometry.prepare(it) },
) : AutoCloseable {
    private val typesetter=TextTypesetter(context)
    private val graphicRenderer=NativeGraphicRenderer(context)
    private val executor = Executors.newSingleThreadExecutor { task -> Thread({ android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND); task.run() }, "ink-selection").apply { isDaemon = true } }
    private val main = Handler(Looper.getMainLooper())
    private val cache = HashMap<String, List<LassoPoint>>()
    private var snapshot: List<SelectionStroke>? = null
    private var index: PageRegionIndex<SelectionStroke>? = null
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
            val edgeIndex = if (vertices.size > 16) PageRegionIndex(region.edges) { (a, b) ->
                RectF(minOf(a.x,b.x), minOf(a.y,b.y), maxOf(a.x,b.x), maxOf(a.y,b.y))
            } else null
            val polygon by lazy {
                android.graphics.Path().apply {
                    moveTo(vertices.first().x, vertices.first().y)
                    for (n in 1 until vertices.size) lineTo(vertices[n].x, vertices[n].y)
                    close()
                }
            }
            val query = bounds(vertices)
            val candidates = requireNotNull(index).query(query)
            val selected = LinkedHashSet<String>()
            val ordered = if (topmostOnly) candidates.asReversed() else candidates
            for (stroke in ordered) {
                checkActive()
                // With no possible boundary contact the entire box has one parity,
                // including the empty corners of a concave or self-crossing loop.
                val box = stroke.bounds() ?: continue
                val nearby = edgeIndex?.query(box) ?: region.edges.filter { (a,b) ->
                    maxOf(a.x,b.x) >= box.left && minOf(a.x,b.x) <= box.right &&
                        maxOf(a.y,b.y) >= box.top && minOf(a.y,b.y) <= box.bottom
                }
                if (stroke.source !is DocumentElement.NativeStroke && nearby.isEmpty() && !box.isEmpty) {
                    if (region.position(LassoPoint(box.left,box.top)) > 0) {
                        selected += stroke.source.id
                        if (topmostOnly) break
                    }
                    continue
                }
                if(stroke.source is DocumentElement.NativeStroke) {
                    val path=android.graphics.Path(requireNotNull(stroke.native).path)
                    check(path.op(polygon,if(inclusion==LassoInclusion.INCLUSIVE)android.graphics.Path.Op.INTERSECT else android.graphics.Path.Op.DIFFERENCE))
                    val matches=if(inclusion==LassoInclusion.INCLUSIVE)!path.isEmpty else path.isEmpty
                    if(matches) { selected+=stroke.source.id;if(topmostOnly)break }
                    continue
                }
                // Public outline vertices establish containment; native segment/mesh tests
                // catch crossings, boundary contact, and lasso loops wholly inside thick ink.
                val boundaryHit = if(stroke.source is DocumentElement.TextElement || stroke.source is DocumentElement.NativeGraphic) {
                    nearby.any { (a,b) -> LassoRegion(listOf(a,b,b)).selectsTriangle(
                        LassoPoint(box.left,box.top),LassoPoint(box.right,box.top),LassoPoint(box.right,box.bottom),LassoInclusion.INCLUSIVE) ||
                        LassoRegion(listOf(a,b,b)).selectsTriangle(LassoPoint(box.left,box.top),LassoPoint(box.right,box.bottom),LassoPoint(box.left,box.bottom),LassoInclusion.INCLUSIVE) }
                } else nearby.any { (a,b) ->
                    requireNotNull(stroke.rendered).shape.intersects(
                        MutableSegment(MutableVec(a.x-stroke.offset.x,a.y-stroke.offset.y),
                            MutableVec(b.x-stroke.offset.x,b.y-stroke.offset.y)),AffineTransform.IDENTITY)
                }
                val matches = if (boundaryHit) inclusion == LassoInclusion.INCLUSIVE else {
                    val outline = cache.getOrPut(stroke.source.id) { outline(stroke) }
                    when (inclusion) {
                        LassoInclusion.INCLUSIVE -> outline.any { region.position(it) >= 0 }
                        LassoInclusion.EXCLUSIVE -> outline.isNotEmpty() && outline.all { region.position(it) > 0 }
                    }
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
            val offsets = mutableMapOf<String, MeshOffset>()
            val meshes = if (transform.isTranslation && strokes.all { it.source !is DocumentElement.InkStroke || it.rendered != null }) {
                strokes.mapNotNull { entry ->
                    entry.rendered?.let { mesh ->
                        offsets[entry.source.id] = MeshOffset(entry.offset.x + transform.tx, entry.offset.y + transform.ty)
                        entry.source.id to mesh
                    }
                }.toMap()
            } else meshes(replacements.values)
            val preparedTexts = texts(replacements.values)
            val native=nativeStrokes(replacements.values)
            val graphics=graphics(replacements.values,strokes)
            publish { complete(SelectionEdit(pageId,strokes.associate { it.source.id to it.source },replacements,meshes,texts=preparedTexts,nativeStrokes=native,graphics=graphics,offsets=offsets)) }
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
        // Building all native mesh indexes and copying every outline here delayed
        // the first tap. Only candidates need either operation.
        val next = PageRegionIndex(strokes) { entry ->
            checkActive()
            entry.bounds() ?: RectF()
        }
        checkActive()
        cache.clear()
        index = next
        snapshot = strokes
    }

    private fun outline(entry: SelectionStroke): List<LassoPoint> {
        val outline = ArrayList<LassoPoint>()
        val position = MutableVec()
        if(entry.source is DocumentElement.TextElement || entry.source is DocumentElement.NativeStroke || entry.source is DocumentElement.NativeGraphic) {
            val box=requireNotNull(entry.bounds())
            return listOf(LassoPoint(box.left,box.top),LassoPoint(box.right,box.top),LassoPoint(box.right,box.bottom),LassoPoint(box.left,box.bottom))
        }
        val mesh=requireNotNull(entry.rendered).shape
        mesh.initializeSpatialIndex()
        for (group in 0 until mesh.getRenderGroupCount()) {
            for (path in 0 until mesh.getOutlineCount(group)) {
                for (i in 0 until mesh.getOutlineVertexCount(group,path)) {
                    if(i % 256 == 0) checkActive()
                    mesh.populateOutlinePosition(group,path,i,position)
                    outline += LassoPoint(position.x+entry.offset.x,position.y+entry.offset.y)
                }
            }
        }
        check(outline.isNotEmpty() || mesh.computeBoundingBox()==null) { "Ink geometry has no supported outline." }
        return outline
    }

    private fun meshes(elements: Collection<DocumentElement>): Map<String,Stroke> {
        val ink=elements.filterIsInstance<DocumentElement.InkStroke>()
        fun build(part:List<DocumentElement.InkStroke>):Map<String,Stroke> {
            val brushes=HashMap<InkBrush,androidx.ink.brush.Brush>()
            return part.associate {
                checkActive()
                it.id to it.toSdkStroke(brushes.getOrPut(it.brush) { it.brush.toSdkBrush() })
            }
        }
        if(ink.size<64)return build(ink)
        // The serialized selection worker owns publication and cancellation. Share the
        // existing two mesh lanes with page loading, retaining document order.
        return runBlocking {
            val middle=ink.size/2
            val first=async(pagePreparationDispatcher) { build(ink.subList(0,middle)) }
            val second=async(pagePreparationDispatcher) { build(ink.subList(middle,ink.size)) }
            first.await()+second.await()
        }
    }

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
    companion object {
        private fun bounds(points: List<LassoPoint>): RectF = if (points.isEmpty()) RectF() else RectF(
            points.minOf { it.x },points.minOf { it.y },points.maxOf { it.x },points.maxOf { it.y })
    }
}
