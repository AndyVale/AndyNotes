package com.andyvale.notetaking.feature.editor

import android.graphics.Bitmap
import com.andyvale.notetaking.core.contracts.PdfTextPage
import com.andyvale.notetaking.core.document.NotePage
import com.andyvale.notetaking.core.document.PageBackground
import com.andyvale.notetaking.engine.ink.PreparedInkPage
import kotlinx.coroutines.*

/** Immutable derived resources. Eviction releases references; never recycle a bitmap still drawn by HWUI. */
internal data class PreparedEditorPage(
    val source: NotePage,
    val ink: PreparedInkPage,
    val bitmap: Bitmap? = null,
    val text: PdfTextPage? = null,
    val preparationWorkMillis:Double = 0.0,
    val rasterOnly:Boolean = false,
) {
    val displayPage = if(rasterOnly)source.copy(layers=source.layers.map { it.copy(elements=emptyList()) }) else source
    val bytes: Long = ink.estimatedBytes + (bitmap?.allocationByteCount?.toLong() ?: 0L) +
        (text?.glyphs?.size?.toLong() ?: 0L) * 64 + 4096
    fun matches(page: NotePage) = source.layers === page.layers && source.background == page.background &&
        source.widthPoints == page.widthPoints && source.heightPoints == page.heightPoints
}

internal data class PagePreloadSnapshot(val cachedPages: Int, val windowPages: Int,
    val retainedBytes: Long, val budgetBytes: Long, val speculativeMillis: Double, val preparing: Boolean, val preparationInFlight:Boolean)

/** Main-thread owner. Only preparation crosses to workers; document state is never modified. */
internal class EditorPagePreloader(
    private val scope: CoroutineScope,
    private val prepare: suspend (NotePage, PreparedEditorPage?) -> PreparedEditorPage,
    private val prepareText: suspend (NotePage) -> PdfTextPage?,
    private val nowMillis: () -> Long,
    private val windowChanged: (Set<String>) -> Unit,
    private val textReady: (NotePage, PdfTextPage) -> Unit = { _, _ -> },
    private val idleMillis: Long = 300,
    private val cacheBytesChanged:(Long)->Unit = {},
    private val sourceChanged:(Set<String>)->Unit = {},
    private val visualReady:()->Unit = {},
    private val preparePreview: (suspend (NotePage) -> PreparedEditorPage?)? = null,
) {
    private var pages: List<NotePage> = emptyList()
    private var indices = emptyMap<String,Int>()
    private var workScale = 1.0
    private var geometryScale = 1.0
    private val textFailures = hashSetOf<String>()
    private data class Flight(val page:NotePage,val result:CompletableDeferred<PreparedEditorPage>)
    private var flight:Flight?=null
    // Previews are display-only and never enter ready(), the editing or history paths.
    private val previews = LinkedHashMap<String, PreparedEditorPage>(16, .75f, true)
    private var previewLimit = 0L
    private val attemptedPreviews = hashSetOf<String>()
    private val cache = linkedMapOf<String, PreparedEditorPage>()
    private data class Visit(val count: Int, val last: Long)
    private val visits = hashMapOf<String, Visit>()
    private var focusChanges = 0L
    private val estimates = hashMapOf<String, Pair<NotePage, PagePreparationCost>>()
    private val observed = hashMapOf<String, Pair<NotePage, PagePreparationCost>>()
    private val failures = hashSetOf<String>()
    private var demand = emptySet<String>()
    private var protectedPage: String? = null
    private var current = -1
    private var direction = 1
    private var busy = false
    private var foregroundLoading = true
    private var foreground = true
    private var closed = false
    private var episode = 0L
    private var spent = 0.0
    private var lastInput = nowMillis()
    private var worker: Job? = null
    private var window = emptyList<Int>()
    private var resources = PreloadResources(0, speculationAllowed = false)
    private var viewportBytes = 0L

    val snapshot get() = PagePreloadSnapshot(cache.size, window.size, cache.values.sumOf { it.bytes } + previews.values.sumOf { it.bytes } + viewportBytes,
        resources.budgetBytes, spent, worker?.isActive == true, flight!=null)

    fun updateDocument(
        value: List<NotePage>, selected: String,
        visible: Set<String> = demand, editing: String? = protectedPage,
    ) {
        if (closed) return
        val previousId = pages.getOrNull(current)?.id
        if (pages === value && previousId == selected) {
            setDemand(visible, editing)
            return
        }
        // Change focus and pins together so a jump cannot evict its destination in between.
        demand = visible
        protectedPage = editing
        if (pages !== value) {
            indices = value.mapIndexed { i, page -> page.id to i }.toMap()
            visits.keys.retainAll(indices.keys)
        }
        val index = indices[selected] ?: -1
        val moved=previousId != selected
        previews.entries.removeAll { (id, entry) -> indices[id]?.let { !entry.matches(value[it]) } ?: true }
        if (moved) {
            attemptedPreviews.clear()
            if (index >= 0) {
                focusChanges++
                // Age old reading patterns without timers or rewarding speculative cache hits.
                if (focusChanges % 32L == 0L) {
                    visits.replaceAll { id, visit ->
                        val minimum = if (id in cache) 1 else 0
                        visit.copy(count = (visit.count / 2).coerceAtLeast(minimum))
                    }
                    visits.values.removeAll { it.count == 0 }
                }
                visits[selected] = Visit((visits[selected]?.count ?: 0) + 1, focusChanges)
            }
            if (current >= 0 && index >= 0) direction = if (index >= current) 1 else -1
            episode++; spent = 0.0; failures.clear();textFailures.clear();lastInput=nowMillis()
            // Scroll focus may follow a completed two-page publication by a frame.
            foregroundLoading = value.getOrNull(index)?.let(::ready)==null
        }
        pages = value; current = index
        if(moved || flight?.page?.let { inFlight -> value.none { sameSource(it,inFlight) } } == true)cancelWorker()
        val ids = indices.keys
        sourceChanged(cache.entries.filter { (id,entry) -> indices[id]?.let { !entry.matches(value[it]) } ?: true }.mapTo(HashSet()) { it.key })
        cache.keys.retainAll(ids); estimates.keys.retainAll(ids); observed.keys.retainAll(ids)
        failures.retainAll(ids);textFailures.retainAll(ids)
        refreshWindow(); schedule()
    }
    /** Visible pages are foreground work. Speculative entries yield to them and the editing owner. */
    fun setDemand(visible:Set<String>,editing:String?) {
        if(closed || (demand==visible && protectedPage==editing))return
        demand=visible;protectedPage=editing
        refreshWindow();schedule()
    }
    fun foregroundReady(entry:PreparedEditorPage) {
        if(closed || indices[entry.source.id]?.let { !entry.matches(pages[it]) }!=false)return
        // Scroll focus can move without changing the editing owner. In that case
        // only the visible-page loader publishes the focused page.
        if (pages.getOrNull(current)?.id == entry.source.id) foregroundLoading = false
        failures.remove(entry.source.id)
        record(entry,entry.preparationWorkMillis);refreshWindow();visualReady();schedule()
    }
    suspend fun awaitInFlight(page:NotePage):PreparedEditorPage? {
        val pending=flight?.takeIf { worker?.isActive==true && sameSource(it.page,page) } ?: return null
        return try {
            pending.result.await()
        } catch(cancelled:CancellationException) {
            // Speculation may stop while the visible page is waiting for it.
            // Only a live foreground caller may fall back to its own preparation.
            currentCoroutineContext().ensureActive()
            null
        }
    }

    fun indexOfPage(id:String):Int? = indices[id]
    fun ready(page: NotePage): PreparedEditorPage? = cache[page.id]?.takeIf { it.matches(page) }
    fun preview(page: NotePage) = previews[page.id]?.takeIf { it.matches(page) }

    fun canPreview(page: NotePage) = foreground && !closed && (page.background is PageBackground.Pdf || page.dense()) &&
        previewLimit >= 1024 * 1024 && preparePreview != null

    fun rememberPreview(entry: PreparedEditorPage) {
        val page = entry.source
        if (!canPreview(page) || entry.bytes > previewLimit || entry.bitmap == null ||
            indices[page.id]?.let { !entry.matches(pages[it]) } != false) return
        previews[page.id] = entry
        trimPreviews()
    }

    private fun trimPreviews() {
        var bytes = previews.values.sumOf { it.bytes }
        val iterator = previews.values.iterator()
        while (bytes > previewLimit && iterator.hasNext()) {
            bytes -= iterator.next().bytes
            iterator.remove()
        }
    }

    fun reusable(page: NotePage): PreparedEditorPage? = cache[page.id]
    fun setViewportBytes(value: Long) { if(closed)return; if (viewportBytes != value) { viewportBytes = value; refreshWindow(); schedule() } }
    fun setResources(value: PreloadResources) {
        if(closed)return
        if (resources == value) return
        val resumed = !resources.speculationAllowed && value.speculationAllowed
        resources = value
        if (resumed) { episode++; spent = 0.0; failures.clear() }
        cancelWorker(); refreshWindow(); schedule()
    }
    fun setForeground(value: Boolean) {
        if(closed)return
        if (foreground == value) return
        foreground = value; cancelWorker(force = !value)
        if (value) { episode++; spent = 0.0; lastInput = nowMillis() }
        refreshWindow(); schedule()
    }
    fun setBusy(value: Boolean) {
        if(closed)return
        if (busy == value) return
        busy = value; lastInput = nowMillis()
        if (value) cancelWorker() else schedule()
    }
    fun beginForegroundLoad() { if(closed)return;foregroundLoading = true; cancelWorker() }
    fun currentReady(entry: PreparedEditorPage, preparationMillis:Double?=null) {
        if (closed || pages.getOrNull(current)?.id != entry.source.id) return
        record(entry, preparationMillis); foregroundLoading = false; refreshWindow(); schedule()
    }
    fun recordText(page: NotePage, text: PdfTextPage) {
        if(closed)return
        val existing = ready(page) ?: return
        record(existing.copy(text = text), null); refreshWindow(); schedule()
    }
    fun close() {
        closed = true; cancelWorker(force = true); cache.clear(); previews.clear(); attemptedPreviews.clear(); visits.clear(); estimates.clear(); observed.clear(); failures.clear();textFailures.clear(); window = emptyList(); pages=emptyList();indices=emptyMap();current = -1;viewportBytes=0
        windowChanged(emptySet())
    }
    private fun cancelWorker(force:Boolean=false) {
        val pending = flight?.page
        if (!force && pending != null) {
            val index = indices[pending.id]
            // Visible pages become foreground work even when a different page owns focus.
            if (index != null && (pending.id in demand || (foregroundLoading && index == current)) &&
                sameSource(pages[index], pending)) return
        }
        worker?.cancel()
    }
    private fun record(entry: PreparedEditorPage, millis: Double?) {
        if(cache[entry.source.id]===entry && millis==null)return
        cache[entry.source.id] = entry
        val previous = observed[entry.source.id]?.takeIf { it.first.layers === entry.source.layers }?.second
        val estimate=PagePreloadPolicy.estimate(entry.source)
        val baseline=estimate.workMillis
        if(millis!=null && baseline>=1 && millis>0)workScale=workScale*.75+(millis/baseline).coerceIn(.1,20.0)*.25
        val variable=estimate.bytes-estimate.fixedBytes
        if(variable>0 && (previous==null || millis!=null))geometryScale=geometryScale*.5+((entry.ink.estimatedBytes-4096).toDouble()/variable).coerceIn(.5,4.0)*.5
        observed[entry.source.id] = entry.source to PagePreparationCost(entry.bytes, millis ?: previous?.workMillis ?: baseline*workScale)
    }
    private fun cost(page: NotePage): PagePreparationCost {
        if (page.id in failures && page.id !in demand && page.id!=protectedPage && pages.getOrNull(current)?.id != page.id) return PagePreparationCost(Long.MAX_VALUE, Double.POSITIVE_INFINITY)
        observed[page.id]?.takeIf { sameSource(it.first, page) }?.let { return it.second }
        val estimate=estimates[page.id]?.takeIf { sameSource(it.first,page) }?.second
            ?: PagePreloadPolicy.estimate(page).also { estimates[page.id]=page to it }
        return estimate.copy(bytes=maxOf(cache[page.id]?.bytes?:0,estimate.fixedBytes+((estimate.bytes-estimate.fixedBytes)*geometryScale).toLong()),workMillis=estimate.workMillis*workScale)
    }
    private fun refreshWindow() {
        if(closed)return
        val focused = pages.getOrNull(current)
        // Paper previews are only useful while visible meshes are missing.
        // Return their allocation to the full page window after publication.
        fun pendingInk(page:NotePage?) = page!=null && page.dense() && ready(page)==null
        previewLimit = when {
            !foreground || preparePreview==null -> 0L
            focused?.background is PageBackground.Pdf -> resources.budgetBytes / 8
            pendingInk(focused) || demand.any { pendingInk(indices[it]?.let(pages::get)) } ->
                minOf(resources.budgetBytes / 8, (4L*1024*1024+8192) *
                    if (demand.count { pendingInk(indices[it]?.let(pages::get)) } > 1) 2 else 1)
            else -> 0L
        }
        trimPreviews()
        val allowed = resources.copy(budgetBytes = resources.budgetBytes - previewLimit)
        // Lazy costs avoid scanning ink on distant pages that cannot fit the window.
        val costs=object:AbstractList<PagePreparationCost>() {
            override val size get()=pages.size
            override fun get(index:Int)=cost(pages[index]).let { if(index==current)it.copy(bytes=it.bytes+viewportBytes) else it }
        }
        val ready=cache.entries.mapNotNullTo(HashSet()) { (id,entry) -> indices[id]?.takeIf { entry.matches(pages[it]) } }
        window = if (!foreground) {
            listOfNotNull((protectedPage?.let(indices::get) ?: current).takeIf { it in pages.indices })
        } else {
            val nearby = PagePreloadPolicy.window(costs, current, ready, direction, allowed, spent)
            val pinned = (demand + listOfNotNull(protectedPage)).mapNotNullTo(linkedSetOf(), indices::get)
            if (current in pages.indices) pinned += current
            val ranked = visits.entries.asSequence()
                .filter { indices[it.key] in ready && indices[it.key] !in pinned }
                .sortedWith(compareByDescending<Map.Entry<String, Visit>> { it.value.count }
                    .thenByDescending { it.value.last })
                .map { indices.getValue(it.key) }
                .toList()
            val headroom = resources.budgetBytes - pinned.sumOf { costs[it].bytes }
            previewLimit = minOf(previewLimit, headroom.coerceAtLeast(0))
            trimPreviews()
            PagePreloadPolicy.retain(costs, pinned, nearby, ranked, ready, allowed)
        }
        val ids = window.mapTo(LinkedHashSet()) { pages[it].id }
        cache.keys.retainAll(ids)
        windowChanged(ids)
        if(flight?.page?.id?.let { it !in ids }==true)cancelWorker()
        cacheBytesChanged(snapshot.retainedBytes)
    }
    private fun nextVisual(): NotePage? = window.asSequence().map { pages[it] }
        .firstOrNull { !it.pendingContent && it.id != pages.getOrNull(current)?.id && it.id !in demand && it.id !in failures && ready(it) == null }
    // Look past the full-size window in reading order. Never let a sweep through
    // the document evict the entire tier or retry a failed preview in a loop.
    private fun nextPreview(): NotePage? {
        val slots = (previewLimit / (1024 * 1024)).toInt()
        if (slots == 0 || current !in pages.indices || window.size == pages.size) return null
        val full = window.toHashSet()
        var remaining = slots
        for (distance in 1..minOf(pages.size, slots + window.size)) {
            for (sign in intArrayOf(direction, -direction)) {
                val index = current + sign * distance
                val page = pages.getOrNull(index) ?: continue
                if (page.pendingContent || index in full || page.background !is PageBackground.Pdf) continue
                if (page.id !in attemptedPreviews && page.id !in previews) return page
                if (--remaining == 0) return null
            }
        }
        return null
    }

    private fun nextText(): NotePage? = window.asSequence().map { pages[it] }.firstOrNull {
        it.id != pages.getOrNull(current)?.id && it.background is PageBackground.Pdf && ready(it)?.text == null && ready(it) != null && it.id !in textFailures
    }
    private fun canWork() = !closed && foreground && !foregroundLoading && !busy && resources.speculationAllowed &&
        spent < resources.workBudgetMillis && pages.getOrNull(current)?.let { ready(it) != null } == true
    private fun schedule() {
        if (!canWork() || worker?.isCompleted == false || (nextVisual() == null && nextPreview() == null && nextText() == null)) return
        val task = scope.launch(start = CoroutineStart.LAZY) {
            while (canWork()) {
                delay((idleMillis - (nowMillis() - lastInput)).coerceAtLeast(0))
                if(!canWork())break
                val contextEpisode = episode
                val started = nowMillis()
                refreshWindow()
                val visual = nextVisual()
                val preview = if (visual == null) nextPreview() else null
                val page = visual ?: preview ?: nextText() ?: break
                var iterationWork=0.0
                val runningFlight = if(visual!=null)Flight(page,CompletableDeferred()) else null
                if(runningFlight!=null)flight=runningFlight
                try {
                    if (visual != null) {
                        val entry = prepare(page, cache[page.id])
                        currentCoroutineContext().ensureActive()
                        iterationWork=entry.preparationWorkMillis
                        if (pages.any { it.id == page.id && sameSource(it, page) })record(entry, maxOf((nowMillis()-started).toDouble(),iterationWork))
                        runningFlight?.result?.complete(entry)
                        visualReady()
                    } else if (preview != null) {
                        attemptedPreviews += page.id
                        val entry = preparePreview?.invoke(page)
                        currentCoroutineContext().ensureActive()
                        if (entry != null) rememberPreview(entry)
                    } else {
                        val text = prepareText(page)
                        currentCoroutineContext().ensureActive()
                        if (text != null) ready(page)?.let { record(it.copy(text = text), null); textReady(page, text) }
                        else textFailures+=page.id
                    }
                } catch (cancelled: CancellationException) { runningFlight?.result?.cancel(cancelled);throw cancelled }
                catch (error: Exception) {
                    runningFlight?.result?.completeExceptionally(error)
                    if(visual!=null)failures+=page.id else if(preview==null)textFailures+=page.id
                }
                catch (error: OutOfMemoryError) {
                    runningFlight?.result?.completeExceptionally(error)
                    if (preview == null) failures += page.id
                    resources = resources.copy(budgetBytes=0,speculationAllowed = false)
                }
                finally {
                    if(flight===runningFlight)flight=null
                    if (episode == contextEpisode) spent += maxOf((nowMillis() - started).coerceAtLeast(0).toDouble(),iterationWork,.1)
                    refreshWindow()
                }
                yield()
            }
        }
        worker = task
        task.invokeOnCompletion {
            scope.launch { if (worker === task) { worker = null; refreshWindow(); schedule() } }
        }
        task.start()
    }
    private fun sameSource(a: NotePage, b: NotePage) = a.id == b.id && a.layers === b.layers &&
        a.background == b.background && a.widthPoints == b.widthPoints && a.heightPoints == b.heightPoints
}

internal fun NotePage.dense() = layers.sumOf { it.elements.size } >= 500
