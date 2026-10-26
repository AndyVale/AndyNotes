package com.andyvale.notetaking.feature.editor

import android.content.Context
import android.os.SystemClock
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView
import com.andyvale.notetaking.core.document.NotePage
import com.andyvale.notetaking.core.document.PageBackground
import com.andyvale.notetaking.engine.ink.InkEditorView
import com.andyvale.notetaking.engine.ink.prepareInkPage
import com.andyvale.notetaking.engine.pdf.PdfPageProvider
import kotlinx.coroutines.*

/** One editor owns the shared resource budget; View/Canvas publication stays on Main. */
internal class PdfEditorSurface(context: Context, private val provider: PdfPageProvider?) : FrameLayout(context) {
    val ink = InkEditorView(context)
    private val status = TextView(context).apply { gravity = android.view.Gravity.CENTER; setBackgroundColor(0xffeeeeee.toInt()) }
    private var scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var cache:EditorPagePreloader = createCache()
    private var resourceOverride:PreloadResources?=null
    private val resources:PreloadResourceMonitor = PreloadResourceMonitor(context) { if(resourceOverride==null)cache.setResources(it) }
    private var loading: Job? = null
    private var textLoading: Job? = null
    private var failedText:Pair<String,PageBackground.Pdf>?=null
    private var documentPages: List<NotePage> = emptyList()
    private var latestPage: NotePage? = null
    private var latestSelection = emptySet<String>()
    private var loadingSource: NotePage? = null
    private var displayed: PreparedEditorPage? = null
    var feedback: (String) -> Unit = {}
    var onDisplayedPagesChanged: (Set<String>) -> Unit = {}
    internal val preloadSnapshot get() = cache.snapshot
    internal fun setInputActiveForTesting(value:Boolean)=cache.setBusy(value)
    internal fun applyResourceStateForTesting(value:PreloadResources) { resourceOverride=value;cache.setResources(value) }
    init {
        clipChildren = true
        addView(ink, LayoutParams(-1, -1)); addView(status, LayoutParams(-1, -1)); status.visibility = GONE
        ink.onInputActivityChanged = { cache.setBusy(it) }
        ink.onRenderMemoryChanged = { cache.setViewportBytes(it) }
    }
    private fun createCache():EditorPagePreloader = EditorPagePreloader(scope,
        prepare = { page, reuse -> prepare(page, reuse, true) },
        prepareText = { page -> (page.background as? PageBackground.Pdf)?.let { checkNotNull(provider).text(it) } },
        nowMillis = SystemClock::elapsedRealtime,
        windowChanged = ink::setPageCacheWindow,
        textReady = { page, text -> if (latestPage?.id == page.id) ink.setPdfText(page.id, text) },
        cacheBytesChanged = { resources.significantGrowth(it) },sourceChanged=ink::invalidatePageCache)

    private suspend fun prepare(page: NotePage, reuse: PreparedEditorPage?, speculative: Boolean): PreparedEditorPage = coroutineScope {
        val geometry = async { prepareInkPage(page, reuse?.ink, speculative, ink.textTypesetter) }
        val pdf = page.background as? PageBackground.Pdf
        val sameBackground = reuse?.source?.background == page.background
        val renderStarted=SystemClock.elapsedRealtime()
        val reusedBitmap=reuse?.bitmap?.takeIf { sameBackground }
        val bitmap = if (pdf == null) null else reusedBitmap ?: checkNotNull(provider).render(pdf)
        val renderMillis=if(pdf!=null && reusedBitmap==null)(SystemClock.elapsedRealtime()-renderStarted).toDouble() else 0.0
        val prepared=geometry.await()
        PreparedEditorPage(page, prepared, bitmap, reuse?.text?.takeIf { sameBackground },prepared.preparationCpuMillis+renderMillis)
    }
    fun showPage(page: NotePage, selection: Set<String>, pages: List<NotePage> = listOf(page)) {
        val moved = latestPage?.id != page.id
        latestPage = page; latestSelection = selection; documentPages = pages
        cache.updateDocument(pages, page.id)
        if (moved) { textLoading?.cancel();textLoading=null;failedText=null;resources.refresh(recover = true) }
        if (loading?.isActive == true && loadingSource?.let { compatible(it, page) } == true) return
        val ready = cache.ready(page)
        if (ready != null) {
            loading?.cancel(); loadingSource = null
            if (displayed !== ready || ink.visibility != VISIBLE) publish(ready)
            else ink.updatePageSelection(page, selection)
            reportDisplayedPage(page.id)
            cache.currentReady(ready)
            ensureText(ready)
            return
        }
        val old = displayed
        val paper = page.background !is PageBackground.Pdf
        val backgroundReusable = old?.source?.background == page.background && (paper || old.bitmap != null)
        if (!ink.needsPagePreparation(page) && (paper || backgroundReusable) && loading?.isActive != true) {
            ink.updatePageSelection(page, selection)
            val entry = PreparedEditorPage(page, ink.preparationSnapshot(page), old?.bitmap?.takeIf { backgroundReusable }, old?.text?.takeIf { backgroundReusable })
            publish(entry); cache.currentReady(entry); ensureText(entry)
            return
        }
        loading?.cancel(); textLoading?.cancel(); cache.beginForegroundLoad(); loadingSource = page
        val reuse = cache.reusable(page) ?: old?.takeIf { it.source.id == page.id }
            ?: PreparedEditorPage(page,ink.preparationSnapshot(page))
        status.text = context.getString(if (paper) R.string.editor_ink_loading else R.string.editor_pdf_loading)
        status.visibility = VISIBLE; ink.visibility = INVISIBLE
        reportDisplayedPage(null)
        loading = scope.launch {
            try {
                val started=SystemClock.elapsedRealtime()
                val entry = cache.awaitInFlight(page) ?: prepare(page, reuse, false)
                val current = latestPage ?: return@launch
                if (!compatible(entry.source, current)) return@launch
                val latest = entry.copy(source = current)
                publish(latest); cache.currentReady(latest,maxOf((SystemClock.elapsedRealtime()-started).toDouble(),entry.preparationWorkMillis)); ensureText(latest)
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: OutOfMemoryError) {
                resources.onLowMemory()
                status.text=context.getString(if(paper)R.string.editor_ink_loading_failed else R.string.editor_pdf_background_failed)
            }
            catch (_: Exception) {
                if (latestPage?.let { compatible(it, page) } == true)
                    status.text = context.getString(if (paper) R.string.editor_ink_loading_failed else R.string.editor_pdf_background_failed)
            } finally { if (loadingSource === page) loadingSource = null }
        }
    }
    private fun publish(entry: PreparedEditorPage) {
        android.os.Trace.beginSection("Editor.publishPrepared")
        try {
        ink.publishPreparedPage(entry.source, entry.ink, latestSelection)
        ink.setPdfBackground(entry.source.id, entry.bitmap)
        entry.text?.let { ink.setPdfText(entry.source.id, it) }
        displayed = entry; ink.visibility = VISIBLE; status.visibility = GONE
        reportDisplayedPage(entry.source.id)
        } finally { android.os.Trace.endSection() }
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
            if (ink.visibility != VISIBLE) latestPage?.let { showPage(it,latestSelection,documentPages) }
            else reportDisplayedPage(displayed?.source?.id)
        } else { reportDisplayedPage(null);loading?.cancel();textLoading?.cancel() }
    }
    override fun onDetachedFromWindow() {
        resources.stop(); loading?.cancel(); textLoading?.cancel(); cache.close(); scope.cancel()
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
        onDisplayedPagesChanged(if (pageId != null && isAttachedToWindow && isShown && windowVisibility == VISIBLE && ink.visibility == VISIBLE)
            setOf(pageId) else emptySet())
    }
    private fun compatible(a: NotePage, b: NotePage) = a.id == b.id && a.layers === b.layers &&
        a.background == b.background && a.widthPoints == b.widthPoints && a.heightPoints == b.heightPoints
}
