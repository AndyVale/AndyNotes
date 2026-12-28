package com.andyvale.notetaking.feature.editor

import android.content.Context
import android.graphics.Bitmap
import android.os.SystemClock
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView
import com.andyvale.notetaking.core.document.DocumentElement
import com.andyvale.notetaking.core.document.NotePage
import com.andyvale.notetaking.core.document.PageBackground
import com.andyvale.notetaking.engine.ink.InkEditorView
import com.andyvale.notetaking.engine.ink.prepareInkPage
import com.andyvale.notetaking.engine.ink.PreparedInkPage
import com.andyvale.notetaking.engine.ink.handwritingPreview
import com.andyvale.notetaking.engine.pdf.PdfPageProvider
import kotlinx.coroutines.*

/** One editor owns the shared resource budget; View/Canvas publication stays on Main. */
internal class PdfEditorSurface(context: Context, private val provider: PdfPageProvider?) : FrameLayout(context) {
    val ink = InkEditorView(context)
    private val nativeGraphics=com.andyvale.notetaking.engine.ink.NativeGraphicRenderer(context)
    private val status = TextView(context).apply { gravity = android.view.Gravity.CENTER; setBackgroundColor(0xffeeeeee.toInt()) }
    private var scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val files=PagePreviewFiles(context.cacheDir)
    private var warmPreview:Job?=null
    private var cache:EditorPagePreloader = createCache()
    private var resourceOverride:PreloadResources?=null
    private val resources:PreloadResourceMonitor = PreloadResourceMonitor(context) { if(resourceOverride==null)cache.setResources(it) }
    private var activePageAvailable=true
    private var scrollMode=false
    private var visibleIds=emptyList<String>()
    private var visibleLoading:Job?=null
    private var visibleTarget: String? = null
    private var inputActive = false
    private var fastScroll = false
    private var lastTop: Double? = null
    private var lastMotion = 0L
    private var movingFrame = false
    private val restoreDetail = Runnable {
        resetMotion()
        loadVisible()
    }

    private fun resetMotion() {
        removeCallbacks(restoreDetail)
        movingFrame = false
        lastTop = ink.stackTopPixels
        if (!fastScroll) return
        fastScroll = false
        cache.setBusy(inputActive)
    }

    // Sample actual stack movement, including scrollbar drags. A short quiet
    // interval restores detail even if the user keeps holding the thumb.
    private fun observeScroll() {
        val top = ink.stackTopPixels ?: return
        val now = SystemClock.uptimeMillis()
        val previous = lastTop
        val elapsed = (now - lastMotion).coerceIn(16L, 100L)
        lastMotion = now
        lastTop = top
        if (previous == null || height == 0) return
        val screensPerSecond = kotlin.math.abs(top - previous) * 1000 / height / elapsed
        if (screensPerSecond < 2.0) return
        if (!fastScroll) {
            fastScroll = true
            cache.setBusy(true)
        }
        removeCallbacks(restoreDetail)
        postDelayed(restoreDetail, 120L)
    }

    private var previewWorker:Job?=null
    private var previewDemand=emptyList<NotePage>()
    private val visibleFailures=hashSetOf<String>()
    private var viewportSelected:String?=null
    private var boundViewport = emptyList<String>()
    private var reportedPages=emptySet<String>()
    // Undo and redo restore immutable strokes without the drag worker's staged meshes.
    // Keep the last complete frame on screen, with the same input guard as a transfer.
    private var holdingFrame=false
        set(value) {
            if(field==value)return
            field=value
            ink.pagePublicationPending=value || pendingPageSwap.isNotEmpty()
        }
    private var pendingPageSwap=emptySet<String>()
    var onInputActivityChanged:(Boolean)->Unit={}
    var onScrollPosition: (Float?) -> Unit = {}
    var onViewportPageChanged:(String)->Unit={}
    var onEditingPageChanged:(String)->Unit={}
    var beforeEditingPage:((()->Unit)->Unit)={it()}
    private var loading: Job? = null
    private var loadingGeneration = 0L
    private var textLoading: Job? = null
    private var failedText:Pair<String,PageBackground.Pdf>?=null
    private var documentPages: List<NotePage> = emptyList()
    private var latestPage: NotePage? = null
    private var latestSelection = emptySet<String>()
    private var loadingSource: NotePage? = null
    private var displayed: PreparedEditorPage? = null
    private var activePreview: PreparedEditorPage? = null
    internal var previewIds: Set<String> = emptySet()
        private set
    private var previewContact = false

    override fun dispatchTouchEvent(event: android.view.MotionEvent): Boolean {
        if (event.actionMasked == android.view.MotionEvent.ACTION_DOWN) previewContact = !scrollMode && activePreview != null && !ink.appendOnlyPreview
        return previewContact || super.dispatchTouchEvent(event)
    }

    /** Test gate for a deliberately slow worker; never runs on the input path. */
    internal var beforePagePreparation: suspend (NotePage) -> Unit = {}
    var feedback: (String) -> Unit = {}
    var onDisplayedPagesChanged: (Set<String>) -> Unit = {}
    internal val preloadSnapshot get() = cache.snapshot
    private fun setInputActive(value: Boolean) {
        inputActive = value
        cache.setBusy(value || fastScroll)
    }
    internal fun setInputActiveForTesting(value:Boolean)=setInputActive(value)
    internal fun applyResourceStateForTesting(value:PreloadResources) { resourceOverride=value;cache.setResources(value) }
    init {
        clipChildren = true
        addView(ink, LayoutParams(-1, -1)); addView(status, LayoutParams(-1, -1)); status.visibility = GONE
        ink.onStackMotion = { ids ->
            movingFrame = scrollMode
            if (scrollMode && ids != boundViewport && pendingPageSwap.isEmpty()) {
                bindVisibleEntries(ids)
            }
        }
        ink.onViewportChanged={ ids,selected ->
            if(scrollMode) {
                if (movingFrame) observeScroll() else lastTop = ink.stackTopPixels
                movingFrame = false
                val bounds = selected?.let(ink::pageViewportBounds)
                val fits = bounds != null && bounds.left >= -0.5f && bounds.right <= ink.width + 0.5f
                onScrollPosition(if (fits) ink.scrollFraction else null)
                visibleIds=ids
                if(viewportSelected!=selected) { viewportSelected=selected;selected?.let(onViewportPageChanged) }
                if (selected == null) cache.setDemand(ids.toSet(), latestPage?.id)
                else cache.updateDocument(documentPages, selected, ids.toSet(), latestPage?.id)
                refreshVisible();loadVisible()
            }
        }
        ink.onBeginPreviewInk=::beginPreviewInk
        ink.onActivatePage={ id -> activatePage(id) }
        ink.onIsPageReady={ id -> pageById(id)?.let { cache.ready(it)!=null || keepsDisplayedInk(it) }==true }
        ink.onDeferPageEdit={ id,continuation ->
            val target=pageById(id)
            if(target==null || cache.ready(target)==null)false
            else {
                beforeEditingPage {
                    ink.textDraft=null
                    if(activatePage(id)) { onEditingPageChanged(id);continuation() }
                }
                true
            }
        }
        ink.onEditingPageChanged={ id -> onEditingPageChanged(id) }
        ink.onInputActivityChanged = { setInputActive(it);onInputActivityChanged(it) }
        ink.onRenderMemoryChanged = { cache.setViewportBytes(it) }
    }
    private fun createCache():EditorPagePreloader = EditorPagePreloader(scope,
        prepare = { page, reuse -> prepare(page, reuse, true) },
        prepareText = { page -> (page.background as? PageBackground.Pdf)?.let { checkNotNull(provider).text(it) } },
        nowMillis = SystemClock::elapsedRealtime,
        windowChanged = ink::setPageCacheWindow,
        textReady = { page, text -> if (latestPage?.id == page.id) ink.setPdfText(page.id, text) },
        cacheBytesChanged = { resources.significantGrowth(it) },sourceChanged={ ids -> ink.invalidatePageCache(ids);visibleFailures.removeAll(ids) },
        visualReady={ if(scrollMode)refreshVisible() },
        preparePreview = { page ->
            val pdf = page.background as PageBackground.Pdf
            provider?.preview(pdf)?.let { image ->
                val geometry = prepareInkPage(page, null, true, ink.textTypesetter, nativeGraphics)
                PreparedEditorPage(page, geometry, image)
            }
        })

    private fun showPreview(entry: PreparedEditorPage) {
        if (scrollMode) {
            if (pendingPageSwap.isEmpty()) bindVisibleEntries(ink.visibleStackPages)
        } else if (latestPage?.let { compatible(entry.source, it) } == true && activePreview !== entry) {
            bindPreview(entry)
            previewIds = setOf(entry.source.id)
        }
    }

    private fun PreparedEditorPage.acceptsInk() = !source.pendingContent &&
        (rasterOnly || source.layers.all { it.elements.isEmpty() })

    private fun bindPreview(entry: PreparedEditorPage) {
        activePreview = entry
        displayed = null
        activePageAvailable = false
        ink.appendOnlyPreview = entry.acceptsInk() && ink.textDraft == null
        ink.publishPreparedPage(entry.displayPage, entry.ink, emptySet())
        ink.setPdfBackground(entry.source.id, entry.bitmap)
        ink.setEditingPageAvailable(true)
        ink.visibility = VISIBLE
        status.visibility = GONE
    }

    private fun beginPreviewInk(id: String): Boolean {
        if (!scrollMode || holdingFrame || pendingPageSwap.isNotEmpty() || id !in previewIds) return false
        val target = pageById(id) ?: return false
        if (target.pendingContent || ink.textDraft != null) return false
        if (acceptsPreviewAppend(target)) return true
        val entry = cache.preview(target)?.takeIf { it.acceptsInk() } ?: return false
        // Transfer ownership from passive loading to the normal editing page worker.
        if (loadingSource?.id != id) {
            visibleLoading?.cancel()
            visibleLoading=null
            showPage(target,emptySet(),documentPages)
            if (cache.ready(target)!=null) return true
        }
        bindPreview(entry)
        bindVisibleEntries(ink.visibleStackPages)
        return true
    }

    private fun acceptsPreviewAppend(page: NotePage) = ink.appendOnlyPreview &&
        activePreview?.let { compatible(it.source,page) || penAppend(it.source,page) } == true

    // A passive image alone never expands history scope. A visible stroke
    // completed against it must be undoable before mesh preparation ends.
    private fun hasPreviewInk(page: NotePage): Boolean {
        val base = activePreview?.source ?: return false
        return acceptsPreviewAppend(page) && base.layers.indices.any {
            page.layers[it].elements.size > base.layers[it].elements.size
        }
    }

    private fun clearActivePreview() {
        if (activePreview == null) return
        ink.appendOnlyPreview=false
        activePreview = null
        previewIds = emptySet()
        if (scrollMode) ink.setEditingPageAvailable(false)
        else { ink.visibility = INVISIBLE; status.visibility = VISIBLE; reportDisplayedPage(null) }
    }

    private suspend fun rasterize(page: NotePage, background: Bitmap?): Bitmap? = try {
        handwritingPreview(page, background)
    } catch (_: OutOfMemoryError) {
        resources.onLowMemory()
        null
    } catch (_: IllegalArgumentException) {
        null
    }

    private suspend fun storedPreview(page: NotePage) = try {
        files.read(page)
    } catch (_: OutOfMemoryError) {
        resources.onLowMemory()
        null
    }

    private suspend fun pdfPreview(pdf: PageBackground.Pdf) = try {
        provider?.preview(pdf)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: OutOfMemoryError) {
        resources.onLowMemory()
        null
    } catch (_: Exception) {
        null
    }

    private fun NotePage.canPreviewIndependently() =
        if (background is PageBackground.Pdf) layers.all { it.elements.isEmpty() } else dense()

    // One bounded worker can pass a slow mesh build without starting more full renders.
    // Annotated PDFs still need the regular composite path to avoid hiding annotations.
    private fun requestVisiblePreviews() {
        val wanted = visibleIds.asSequence().filterNot { it == loadingSource?.id || it in visibleFailures }
            .mapNotNull(::pageById)
            .filter { !it.pendingContent && it.canPreviewIndependently() && cache.canPreview(it) &&
                cache.ready(it) == null && cache.preview(it) == null && !keepsDisplayedInk(it) }
            .sortedByDescending { it.id == viewportSelected }.take(3).toList()
        if (wanted.size == previewDemand.size && wanted.indices.all { compatible(wanted[it],previewDemand[it]) }) return
        previewDemand = wanted
        previewWorker?.cancel()
        if (wanted.isEmpty()) return
        previewWorker = scope.launch {
            for (page in wanted) {
                if (cache.ready(page) != null || cache.preview(page) != null) continue
                val stored = storedPreview(page)
                val image = stored ?: when (val background = page.background) {
                    is PageBackground.Pdf -> pdfPreview(background)
                    else -> rasterize(page,null)
                } ?: continue
                ensureActive()
                if (cache.ready(page) != null || cache.preview(page) != null ||
                    pageById(page.id)?.let { compatible(it,page) } != true) continue
                cache.rememberPreview(PreparedEditorPage(page,PreparedInkPage.empty(),image,rasterOnly=true))
                cache.preview(page)?.let(::showPreview)
                if (stored == null) scope.launch { files.store(page,image) }
            }
            // A failed or evicted preview must fall back even during sustained motion.
            if (fastScroll && wanted.any { cache.ready(it) == null && cache.preview(it) == null })
                post { if (previewDemand === wanted) loadVisible() }
        }
    }

    private fun stopVisiblePreviews() {
        previewWorker?.cancel()
        previewDemand=emptyList()
    }

    // A speculative worker may already be building the meshes. Don't wait for it
    // before showing verified pixels, and never publish an old request over a ready page.
    private suspend fun foregroundPage(page: NotePage, reuse: PreparedEditorPage?): PreparedEditorPage {
        if (!holdingFrame && cache.canPreview(page) && cache.preview(page) == null && reuse?.bitmap == null) {
            val stored = storedPreview(page)
            cache.ready(page)?.let { return it }
            if (stored != null && cache.preview(page) == null) {
                cache.rememberPreview(PreparedEditorPage(page, PreparedInkPage.empty(), stored, rasterOnly = true))
                cache.preview(page)?.let(::showPreview)
            }
        }
        return cache.awaitInFlight(page) ?: prepare(page, reuse, false)
    }

    private suspend fun prepare(page: NotePage, reuse: PreparedEditorPage?, speculative: Boolean, independentPreview: Boolean=false): PreparedEditorPage = coroutineScope {
        beforePagePreparation(page)
        val preview = cache.preview(page)
        val geometry = async { preview?.takeUnless { it.rasterOnly }?.ink ?: prepareInkPage(page, reuse?.ink, speculative, ink.textTypesetter,nativeGraphics) }
        val pdf = page.background as? PageBackground.Pdf
        val sameBackground = reuse?.source?.background == page.background
        val renderStarted=SystemClock.elapsedRealtime()
        val reusedBitmap=reuse?.bitmap?.takeIf { sameBackground }
        var rasterJob:Job?=null
        if (!independentPreview && !holdingFrame && !speculative && reusedBitmap == null && preview == null && cache.canPreview(page)) {
            val image = pdf?.let { pdfPreview(it) }
            // Keep the full renderer independent. A late raster must never replace it.
            rasterJob=launch {
                val raster=if(page.dense() && !geometry.isCompleted && (reuse?.ink?.estimatedBytes ?: 0L) <= 4096L) {
                    rasterize(page, image)
                } else null
                val entry=when {
                    raster!=null -> PreparedEditorPage(page,PreparedInkPage.empty(),raster,rasterOnly=true)
                    image!=null -> PreparedEditorPage(page,geometry.await(),image)
                    else -> return@launch
                }
                ensureActive()
                cache.rememberPreview(entry)
                cache.preview(page)?.let(::showPreview)
                if(raster!=null || page.layers.all { it.elements.isEmpty() }) {
                    val pixels=checkNotNull(entry.bitmap)
                    scope.launch { files.store(page,pixels) }
                }
            }
        }
        val bitmap = if (pdf == null) null else reusedBitmap ?: checkNotNull(provider).render(pdf)
        val renderMillis=if(pdf!=null && reusedBitmap==null)(SystemClock.elapsedRealtime()-renderStarted).toDouble() else 0.0
        val prepared=geometry.await()
        rasterJob?.cancelAndJoin()
        PreparedEditorPage(page, prepared, bitmap, reuse?.text?.takeIf { sameBackground },prepared.preparationCpuMillis+prepared.nativePreparationMillis+renderMillis)
    }
    // A cross-page move (including undo) changes two layer lists in one revision.
    // Hold the existing views while the normal visible-page worker prepares both.
    // Page additions, paper changes and single-page edits use the usual path.
    private fun changedPair(page:NotePage,pages:List<NotePage>):Set<String> {
        if(page.id !in reportedPages || pages.size!=documentPages.size || reportedPages.size<2)return emptySet()
        val changed=mutableSetOf<String>()
        for(id in reportedPages) {
            val index=cache.indexOfPage(id) ?: return emptySet()
            val next=pages.getOrNull(index) ?: return emptySet()
            val old=documentPages[index]
            if(old.id!=id || next.id!=id || old.background!=next.background || old.widthPoints!=next.widthPoints || old.heightPoints!=next.heightPoints)return emptySet()
            if(old.layers!==next.layers)changed+=id
        }
        if(changed.isEmpty() && page.id in pendingPageSwap)return pendingPageSwap
        return if(changed.size==2 && page.id in changed)changed else emptySet()
    }

    fun showDocument(page:NotePage,selection:Set<String>,pages:List<NotePage>,scroll:Boolean,selected:String,navigation:Long) {
        pendingPageSwap=when {
            !scroll || !scrollMode -> emptySet()
            pages!==documentPages -> changedPair(page,pages)
            page.id in pendingPageSwap -> pendingPageSwap
            else -> emptySet()
        }
        if (scrollMode != scroll) {
            resetMotion()
            clearActivePreview()
            stopVisiblePreviews()
            visibleLoading?.cancel()
            visibleLoading=null
            visibleFailures.clear()
            visibleIds=emptyList()
            reportedPages=emptySet()
            scrollMode=scroll
        }
        documentPages=pages
        ink.configurePages(pages,scroll,selected,navigation)
        if(scroll) {
            visibleIds=ink.visibleStackPages
            if(!visibleIds.containsAll(pendingPageSwap))pendingPageSwap=emptySet()
        }
        ink.pagePublicationPending=holdingFrame || pendingPageSwap.isNotEmpty()
        showPage(page,selection,pages)
        if(scroll) { refreshVisible();loadVisible() }
    }
    private fun activatePage(id:String):Boolean {
        val target=pageById(id) ?: return false
        if(keepsDisplayedInk(target))return true
        val ready=cache.ready(target)
        if(ready==null) {
            visibleFailures.remove(id);loadVisible()
            feedback(context.getString(R.string.editor_page_edit_retry));return false
        }
        // Draft application and input replay are owned by onDeferPageEdit above.
        if(ink.textDraft!=null && ink.textDraft?.pageId!=id)return false
        if(latestPage?.id!=target.id) { textLoading?.cancel();textLoading=null;failedText=null }
        latestPage=target;latestSelection=emptySet()
        publish(ready);ensureText(ready);refreshVisible()
        return true
    }
    private fun refreshVisible() {
        if(!scrollMode)return
        if(pendingPageSwap.isNotEmpty()) {
            val canSwap=pendingPageSwap.all { it in visibleIds && it !in visibleFailures }
            if(canSwap && pendingPageSwap.any { id -> cache.indexOfPage(id)?.let { cache.ready(documentPages[it]) }==null })return
            // No frame can be drawn between publishing the editing page and its
            // siblings. A failure or viewport change falls back to normal retry.
            pendingPageSwap=emptySet()
            // Keep the tap sequence only through a successful same-viewport publication.
            if(!canSwap)ink.pagePublicationPending=false
            try { latestPage?.let { showPage(it,latestSelection,documentPages) } }
            finally { ink.pagePublicationPending=false }
        }
        latestPage?.let { active -> cache.ready(active)?.let { ready ->
            if(!activePageAvailable || displayed?.let { compatible(it.source,active) }!=true)publish(ready)
        } }
        bindVisibleEntries(ink.visibleStackPages)
    }

    private fun pageById(id: String): NotePage? =
        cache.indexOfPage(id)?.let(documentPages::getOrNull)?.takeIf { it.id == id }

    // Motion can precede the next frame's demand update. Only bind ready pages here;
    // keep the loader's demand and eviction pins in sync until that update arrives.
    private fun bindVisibleEntries(ids: List<String>) {
        boundViewport = ids
        val entries=ids.mapNotNull { id -> pageById(id)?.let { current ->
            cache.ready(current) ?: displayed?.takeIf {
                keepsDisplayedInk(current) || (holdingFrame && it.source.id == id)
            }
        } }
        val actual=entries.mapTo(hashSetOf()) { it.source.id }
        val previews = ids.mapNotNull { id ->
            if (id in actual || id in visibleFailures) null else pageById(id)?.let { page ->
                if (acceptsPreviewAppend(page)) activePreview else cache.preview(page)
            }
        }
        previewIds = previews.mapTo(hashSetOf()) { it.source.id }
        ink.showVisiblePreparedPages((entries + previews).map {
            com.andyvale.notetaking.engine.ink.VisibleInkPage(it.displayPage, it.ink, it.bitmap)
        }, visibleFailures)
        displayed?.let { entry ->
            if (entry.source.id in ids && ink.visibility == VISIBLE &&
                pageById(entry.source.id)?.let(entry::matches) == true) actual += entry.source.id
        }
        latestPage?.takeIf { it.id in ids && hasPreviewInk(it) }?.let { actual += it.id }
        reportPages(actual)
    }
    private fun loadVisible() {
        if(!scrollMode || !isAttachedToWindow || windowVisibility!=VISIBLE)return
        if (pendingPageSwap.isEmpty() && !holdingFrame) requestVisiblePreviews() else stopVisiblePreviews()
        // This worker owns passive pages only. Never cancel the editor's active
        // load or split an atomic two-page handoff to chase a new viewport.
        if (visibleLoading?.isActive == true) {
            if (holdingFrame || pendingPageSwap.isNotEmpty() || visibleTarget in visibleIds) return
            visibleLoading?.cancel()
            visibleLoading = null
        }
        visibleLoading=scope.launch {
            try {
                while(scrollMode) {
                    val focus = viewportSelected?.takeIf { it in visibleIds }
                    val next = (sequenceOf(focus).filterNotNull() + visibleIds.asSequence().filterNot { it == focus })
                        .filterNot { it in visibleFailures || it == loadingSource?.id }
                        .mapNotNull(::pageById)
                        .filterNot { it.pendingContent || cache.ready(it) != null }
                        .firstOrNull { page ->
                            !fastScroll || holdingFrame || pendingPageSwap.isNotEmpty() ||
                                !page.canPreviewIndependently() || !cache.canPreview(page) ||
                                (cache.preview(page) == null && (previewWorker?.isActive != true ||
                                    previewDemand.none { compatible(it, page) }))
                        } ?: break
                    visibleTarget = next.id
                    try {
                        val entry = if (next.canPreviewIndependently() && pendingPageSwap.isEmpty() && !holdingFrame) {
                            cache.awaitInFlight(next) ?: prepare(next,cache.reusable(next),false,independentPreview=true)
                        } else foregroundPage(next,cache.reusable(next))
                        ensureActive()
                        if(pageById(next.id)?.let(entry::matches) == true) cache.foregroundReady(entry)
                    } catch(cancelled:CancellationException) { throw cancelled }
                    catch(_:OutOfMemoryError) {
                        resources.onLowMemory()
                        if(documentPages.any { compatible(it,next) })visibleFailures+=next.id
                    }
                    catch(_:Exception) { if(documentPages.any { compatible(it,next) })visibleFailures+=next.id }
                    refreshVisible()
                }
            } finally {
                if (visibleLoading === coroutineContext[Job]) {
                    visibleLoading = null
                    visibleTarget = null
                }
            }
        }
    }
    private fun reportPages(ids:Set<String>) {
        val value=if(isAttachedToWindow && isShown && windowVisibility==VISIBLE)ids else emptySet()
        if(reportedPages!=value) { reportedPages=value;onDisplayedPagesChanged(value) }
    }
    fun showPage(page: NotePage, selection: Set<String>, pages: List<NotePage> = listOf(page)) {
        val previousPage = latestPage
        val moved = previousPage?.id != page.id
        if (!moved && ink.appendOnlyPreview && previousPage != null &&
            previousPage.layers !== page.layers && !penAppend(previousPage,page)) {
            ink.discardWithdrawnCaptures(previousPage,page)
        }
        latestPage = page; latestSelection = selection; documentPages = pages
        // AndroidView can bind before the resource monitor assigns a preview budget.
        // onAttachedToWindow replays the latest request once that budget is known.
        if (!isAttachedToWindow && (page.background is PageBackground.Pdf || page.dense())) return
        if (scrollMode) {
            val focus = viewportSelected?.takeIf { it in visibleIds } ?: page.id
            cache.updateDocument(pages, focus, visibleIds.toSet(), page.id)
        } else cache.updateDocument(pages, page.id, emptySet(), null)
        if (moved) { textLoading?.cancel();textLoading=null;failedText=null;resources.refresh(recover = true) }
        if(pendingPageSwap.isNotEmpty()) {
            holdingFrame=false
            loading?.cancel()
            loadingSource=null
            cache.beginForegroundLoad()
            return
        }
        val preparing = loadingSource
        if (loading?.isActive == true && preparing != null &&
            (compatible(preparing,page) || ((keepsDisplayedInk(page) || acceptsPreviewAppend(page)) && penAppend(preparing,page)))) {
            if (!scrollMode && ink.appendOnlyPreview) reportDisplayedPage(page.id.takeIf { hasPreviewInk(page) })
            return
        }
        holdingFrame=false
        clearActivePreview()
        val ready = cache.ready(page)
        if (ready != null) {
            loading?.cancel(); loadingSource = null
            if (displayed !== ready || ink.visibility != VISIBLE) publish(ready)
            else ink.updatePageSelection(page, selection)
            reportDisplayedPage(page.id)
            cache.currentReady(ready)
            if(scrollMode)cache.foregroundReady(ready)
            ensureText(ready)
            return
        }
        if (page.pendingContent) {
            loading?.cancel(); loadingSource=null
            if (!scrollMode) {
                ink.visibility=INVISIBLE
                status.text=context.getString(R.string.editor_ink_loading)
                status.visibility=VISIBLE
                reportDisplayedPage(null)
            } else {
                activePageAvailable=false
                ink.setEditingPageAvailable(false)
            }
            return
        }
        val old = displayed
        val paper = page.background !is PageBackground.Pdf
        val backgroundReusable = old?.source?.background == page.background && (paper || old.bitmap != null)
        if (!ink.needsPagePreparation(page) && (paper || backgroundReusable) && loading?.isActive != true) {
            ink.updatePageSelection(page, selection)
            val entry = PreparedEditorPage(page, ink.preparationSnapshot(page), old?.bitmap?.takeIf { backgroundReusable }, old?.text?.takeIf { backgroundReusable })
            // Binding above may have selected new copies. Rebinding would restore the old selection.
            displayBoundPage(entry)
            cache.currentReady(entry)
            if(scrollMode)cache.foregroundReady(entry)
            ensureText(entry)
            return
        }
        val keepInk = keepsDisplayedInk(page)
        loading?.cancel(); textLoading?.cancel(); cache.beginForegroundLoad(); loadingSource = page
        holdingFrame = !keepInk && activePageAvailable && ink.isShown && backgroundReusable &&
            old?.source?.id == page.id && old.source.widthPoints == page.widthPoints &&
            old.source.heightPoints == page.heightPoints
        val showInk = keepInk || holdingFrame
        if(scrollMode && !showInk) { activePageAvailable=false;ink.setEditingPageAvailable(false) }
        val reuse = cache.reusable(page) ?: old?.takeIf { it.source.id == page.id }
            ?: PreparedEditorPage(page,ink.preparationSnapshot(page))
        status.text = context.getString(if (paper) R.string.editor_ink_loading else R.string.editor_pdf_loading)
        status.visibility = if(scrollMode || showInk)GONE else VISIBLE; ink.visibility = if(scrollMode || showInk)VISIBLE else INVISIBLE
        if(!scrollMode && !showInk) {
            reportDisplayedPage(null)
            cache.preview(page)?.let(::showPreview)
        }
        val generation = ++loadingGeneration
        loading = scope.launch {
            try {
                var source = page
                var previous = reuse
                while (true) {
                    val started=SystemClock.elapsedRealtime()
                    val entry = if (ink.appendOnlyPreview && source !== page)
                        prepare(source, previous, false, independentPreview=true)
                    else foregroundPage(source, previous)
                    val current = latestPage ?: return@launch
                    // Publishing a prefix clears pending ink. Reuse its meshes offscreen
                    // until the prepared revision contains every accepted preview stroke.
                    if (!compatible(entry.source,current) && acceptsPreviewAppend(current) &&
                        penAppend(entry.source,current)) {
                        previous=entry
                        source=current
                        loadingSource=current
                        continue
                    }
                    // Publish completed prefixes without cancelling the next contact or dropping
                    // its wet preview. Destructive edits/page changes must never accept a prefix.
                    if (!compatible(entry.source, current) && !(keepInk && penAppend(entry.source, current))) return@launch
                    publish(entry)
                    cache.currentReady(entry,maxOf((SystemClock.elapsedRealtime()-started).toDouble(),entry.preparationWorkMillis))
                    if(scrollMode)cache.foregroundReady(entry)
                    ensureText(entry)
                    if (compatible(entry.source, current)) break
                    source = current
                    previous = entry
                    loadingSource = source
                    cache.beginForegroundLoad()
                }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: OutOfMemoryError) {
                clearActivePreview()
                resources.onLowMemory()
                if(keepInk)feedback(context.getString(R.string.editor_ink_loading_failed))
                if(scrollMode) { visibleFailures+=page.id;refreshVisible() }
                status.text=context.getString(if(paper)R.string.editor_ink_loading_failed else R.string.editor_pdf_background_failed)
            }
            catch (_: Exception) {
                clearActivePreview()
                if(keepInk)feedback(context.getString(R.string.editor_ink_loading_failed))
                if(scrollMode) { visibleFailures+=page.id;refreshVisible() }
                if (latestPage?.let { compatible(it, page) } == true)
                    status.text = context.getString(if (paper) R.string.editor_ink_loading_failed else R.string.editor_pdf_background_failed)
            } finally {
                if (loadingGeneration == generation) {
                    loadingSource = null
                    if (holdingFrame && isActive) {
                        // A failed rebuild must not leave the old revision editable.
                        holdingFrame=false
                        activePageAvailable=false
                        if(scrollMode) ink.setEditingPageAvailable(false)
                        else { ink.visibility=INVISIBLE;status.visibility=VISIBLE;reportDisplayedPage(null) }
                    }
                }
            }
        }
    }
    private fun publish(entry: PreparedEditorPage) {
        android.os.Trace.beginSection("Editor.publishPrepared")
        try {
            ink.publishPreparedPage(entry.source, entry.ink, latestSelection)
            displayBoundPage(entry)
        } finally { android.os.Trace.endSection() }
    }

    private fun displayBoundPage(entry: PreparedEditorPage) {
        holdingFrame=false
        ink.appendOnlyPreview=false
        activePreview = null
        if (!scrollMode) previewIds = emptySet()
        activePageAvailable=true;ink.setEditingPageAvailable(true)
        ink.setPdfBackground(entry.source.id, entry.bitmap)
        entry.text?.let { ink.setPdfText(entry.source.id, it) }
        if(displayed?.source?.layers!==entry.source.layers) {
            warmPreview?.cancel()
            if(entry.source.dense() && cache.canPreview(entry.source)) {
                warmPreview=scope.launch {
                    delay(800)
                    val page=entry.source
                    if(page.verifiedRecord==null || files.exists(page))return@launch
                    rasterize(page, entry.bitmap)?.let { files.store(page, it) }
                }
            }
        }
        displayed = entry; ink.visibility = VISIBLE; status.visibility = GONE
        reportDisplayedPage(entry.source.id)
        if(scrollMode) { refreshVisible();loadVisible() }
    }
    private fun ensureText(entry: PreparedEditorPage) {
        val pdf = entry.source.background as? PageBackground.Pdf ?: return
        if (entry.text != null || textLoading?.isActive == true || failedText==(entry.source.id to pdf)) return
        textLoading = scope.launch {
            try {
                val text = checkNotNull(provider).text(pdf)
                val current = latestPage ?: return@launch
                if (current.id == entry.source.id && current.background == pdf) {
                    ink.setPdfText(current.id, text); cache.recordText(current, text)
                }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { if (latestPage?.id == entry.source.id) {
                failedText=entry.source.id to pdf
                feedback(context.getString(R.string.editor_pdf_text_failed))
            } }
        }
    }
    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility); cache.setForeground(visibility == View.VISIBLE)
        if (visibility == View.VISIBLE) {
            resources.refresh(recover = true)
            if (holdingFrame || ink.visibility != VISIBLE) latestPage?.let { showPage(it,latestSelection,documentPages) }
            else reportDisplayedPage(displayed?.source?.id)
            if(scrollMode) { refreshVisible();loadVisible() }
        } else { resetMotion();stopVisiblePreviews();warmPreview?.cancel();clearActivePreview(); provider?.releaseReader(); ink.releaseVisibleResources();reportPages(emptySet());loading?.cancel();textLoading?.cancel();visibleLoading?.cancel();visibleLoading=null }
    }
    override fun onDetachedFromWindow() {
        resetMotion()
        clearActivePreview()
        pendingPageSwap=emptySet()
        holdingFrame=false
        ink.pagePublicationPending=false
        stopVisiblePreviews()
        resources.stop(); loading?.cancel(); textLoading?.cancel();visibleLoading?.cancel();visibleLoading=null; cache.close(); scope.cancel()
        provider?.releaseReader()
        reportDisplayedPage(null)
        displayed = null; loadingSource = null; super.onDetachedFromWindow()
    }
    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (!scope.isActive) { scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate); cache = createCache() }
        resourceOverride?.let(cache::setResources)
        resources.start()
        latestPage?.let { showPage(it, latestSelection, documentPages) }
    }
    private fun reportDisplayedPage(pageId: String?) {
        if(scrollMode) { refreshVisible();return }
        onDisplayedPagesChanged(if (pageId != null && isAttachedToWindow && isShown && windowVisibility == VISIBLE && ink.visibility == VISIBLE)
            setOf(pageId) else emptySet())
    }
    /** Only captured pen appends may keep a displayed prefix editable during preparation. */
    private fun penAppend(base: NotePage, next: NotePage): Boolean =
        base.id == next.id && base.background == next.background &&
            base.widthPoints == next.widthPoints && base.heightPoints == next.heightPoints &&
            base.layers.size == next.layers.size && base.layers.indices.all { index ->
                val old = base.layers[index]; val updated = next.layers[index]
                old.id == updated.id && updated.elements.size >= old.elements.size &&
                    old.elements.indices.all { old.elements[it] === updated.elements[it] } &&
                    (old.elements.size until updated.elements.size).all { elementIndex ->
                        val element = updated.elements[elementIndex]
                        element is DocumentElement.InkStroke ||
                            (element is DocumentElement.NativeStroke && element.sourceInk != null)
                    }
            }

    private fun keepsDisplayedInk(next: NotePage): Boolean = activePageAvailable && ink.visibility == VISIBLE &&
        latestPage?.id == next.id && displayed?.let { penAppend(it.source, next) } == true

    private fun compatible(a: NotePage, b: NotePage) = a.id == b.id && a.layers === b.layers &&
        a.background == b.background && a.widthPoints == b.widthPoints && a.heightPoints == b.heightPoints
}
