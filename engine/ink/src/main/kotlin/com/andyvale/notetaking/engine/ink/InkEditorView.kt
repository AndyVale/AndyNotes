package com.andyvale.notetaking.engine.ink

import com.andyvale.notetaking.core.document.StrokeTip
import com.andyvale.notetaking.core.document.translationFrom
import com.andyvale.notetaking.core.contracts.WritingOptions
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.ViewConfiguration
import android.widget.FrameLayout
import androidx.core.graphics.withSave
import androidx.ink.authoring.InProgressStrokeId
import androidx.ink.authoring.InProgressStrokesFinishedListener
import androidx.ink.authoring.InProgressStrokesView
import androidx.ink.brush.Brush
import androidx.ink.rendering.android.canvas.CanvasStrokeRenderer
import androidx.ink.rendering.android.view.ViewStrokeRenderer
import androidx.ink.strokes.Stroke
import androidx.input.motionprediction.MotionEventPredictor
import com.andyvale.notetaking.core.document.DocumentElement
import com.andyvale.notetaking.core.document.NotePage
import com.andyvale.notetaking.core.document.PageBackground

/**
 * Owns the high-frequency MotionEvent and wet-ink path. Only completed edits leave this view.
 * Coordinates passed to the app are physical document points.
 */
class InkEditorView(context: Context) : FrameLayout(context), InProgressStrokesFinishedListener {
    private var edgeX=0f
    private var edgeY=0f
    private var edgeRunning=false
    private val edgeFrame=object:Runnable {
        override fun run() {
            val viewport=continuous
            if(!edgeRunning || viewport==null || !selection.translationDragging) { stopEdgeScroll();return }
            val edge=48*resources.displayMetrics.density
            val dy=when { edgeY<edge -> (edge-edgeY)/edge;edgeY>height-edge -> -(edgeY-height+edge)/edge;else -> 0f }.coerceIn(-1f,1f)*12*resources.displayMetrics.density
            if(dy!=0f) { viewport.pan(0f,dy);updateTransforms(width,height);selection.updateDragAfterViewport(edgeX,edgeY) }
            postOnAnimation(this)
        }
    }
    private fun stopEdgeScroll() { edgeRunning=false;removeCallbacks(edgeFrame) }
    private fun moveSelectionAcrossPages(sources:List<SelectionStroke>,grabPoint:com.andyvale.notetaking.core.document.LassoPoint,x:Float,y:Float):Boolean {
        val viewport=continuous ?: return false
        val source=page ?: return true
        val destinationId=viewport.hit(x,y)
        if(destinationId==source.id)return false
        val destination=stackPages.firstOrNull { it.id==destinationId }
        if(destination==null) { selection.cancel();return true }
        // Resolve the release locally at the destination instead of subtracting two
        // large float offsets after a long edge scroll through thousands of pages.
        val dx=((x-viewport.viewLeft(destination.id))/viewport.scale).toFloat()-grabPoint.x
        val dy=((y-viewport.viewTop(destination.id))/viewport.scale).toFloat()-grabPoint.y
        selection.preparePageTransfer(sources.associate { it.source.id to it.source },dx,dy) { translated ->
            onMoveSelectionToPage(source,destination,translated)
        }
        return true
    }
    private var continuous: ContinuousPageViewport? = null
    private var stackPages: List<NotePage> = emptyList()
    private var navigationToken: Long? = null
    private var pendingNavigationPageId: String? = null
    private var viewportPageId: String? = null
    private var centerSelectionPending=false
    private class PageEditHandoff(val pageId:String,val viewToPage:Matrix) { val events=ArrayList<MotionEvent>() }
    private var pageEditHandoff:PageEditHandoff?=null
    var onDeferPageEdit:((String,()->Unit)->Boolean)?=null
    private fun cancelPageEditHandoff() {
        pageEditHandoff?.events?.forEach(MotionEvent::recycle);pageEditHandoff=null
    }
    private fun replayPageEdit(handoff:PageEditHandoff) {
        if(pageEditHandoff!==handoff)return
        pageEditHandoff=null
        if(page?.id==handoff.pageId && textDraft==null && hasWindowFocus()) {
            val remap=Matrix().apply { setConcat(documentToView,handoff.viewToPage) }
            try { handoff.events.forEach { it.transform(remap);dispatchTouchEvent(it) } }
            finally { handoff.events.forEach(MotionEvent::recycle) }
        } else handoff.events.forEach(MotionEvent::recycle)
    }
    private var stackGesture: DoubleArray? = null
    private val passive = linkedMapOf<String,CommittedInkView>()
    private val passiveSources = hashMapOf<String,PreparedInkPage>()
    private var readyPageIds = emptySet<String>()
    private var failedPageIds = emptySet<String>()
    private var viewportPosted = false
    private var pageInputSuppressed = false
    private val loadingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style=Paint.Style.STROKE
        strokeCap=Paint.Cap.ROUND
        strokeWidth=3*resources.displayMetrics.density
    }
    private val placeholderPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    /** Bind existing resources before draw. Loading and focus changes stay frame-coalesced. */
    var onStackMotion: (List<String>) -> Unit = {}
    var onViewportChanged: (List<String>,String?) -> Unit = { _,_ -> }
    /** Synchronous true means the ready editing page was activated before input delivery. */
    var onActivatePage: (String) -> Boolean = { false }
    /** A verified raster can accept stylus ink, never hit tests against missing geometry. */
    var appendOnlyPreview=false
    var onBeginPreviewInk:(String)->Boolean={false}
    var onIsPageReady:(String)->Boolean={true}
    /** A visible pair is still showing the previous revision during a cross-page edit. */
    var pagePublicationPending:Boolean=false
        set(value) {
            if(field==value)return
            field=value
            if(value && selection.isCommitting) {
                // A transfer can finish on the worker between the two taps. Its
                // command is accepted now, so observe the queued contacts under
                // the same undo-only rules as contacts arriving during rendering.
                while(deferredInput.isNotEmpty()) {
                    val event=deferredInput.removeFirst().event
                    try { observePublicationTouch(event) } finally { event.recycle() }
                }
            }
        }
    private var interruptedByPublication=false
    fun setEditingPageAvailable(available:Boolean) {
        committedView.visibility=if(available)VISIBLE else INVISIBLE
        selection.overlay.visibility=if(available)VISIBLE else INVISIBLE
    }
    var onEditingPageChanged: (String) -> Unit = {}
    var onMoveSelectionToPage: (NotePage,NotePage,com.andyvale.notetaking.core.document.PreparedElementTranslation) -> Boolean = { _,_,_ -> false }
    val editingPageId: String? get() = page?.id
    val visibleStackPages: List<String> get() = continuous?.visible().orEmpty()
    val continuousMode: Boolean get() = continuous != null
    /** Screen pixels, independent of document length and page size. */
    val stackTopPixels: Double? get() = continuous?.top
    val scrollFraction: Float? get() = continuous?.scrollFraction
    fun previewPageIndex(fraction: Float): Int = continuous?.previewIndex(fraction) ?: 0

    /** Same transform and page demand as a pan, without snapping to a page boundary. */
    fun scrollToFraction(fraction: Float) {
        val viewport = continuous ?: return
        viewport.scrollTo(fraction)
        centerSelectionPending = true
        updateTransforms(width, height)
    }

    fun pageViewportBounds(id:String):RectF? {
        val viewport=continuous ?: return null
        val b=viewport.page(id) ?: return null
        val x=viewport.viewLeft(id);val y=viewport.viewTop(id)
        return RectF(x,y,x+b.page.widthPoints*viewport.scale.toFloat(),y+b.page.heightPoints*viewport.scale.toFloat())
    }

    fun configurePages(pages:List<NotePage>,scroll:Boolean,selected:String,navigation:Long) {
        val modeChanged=scroll!=(continuous!=null)
        if(modeChanged) {
            resetInputForWindowTransition()
            continuous=if(scroll)ContinuousPageViewport(PAGE_MARGIN_DP*resources.displayMetrics.density) else null
            // Single-page drawing owns an opaque canvas background. In a stack it must
            // live on the host so one full-viewport page view cannot cover its siblings.
            setBackgroundColor(if(scroll)Color.rgb(238,238,238) else Color.TRANSPARENT)
            committedView.setBackgroundColor(if(scroll)Color.TRANSPARENT else Color.rgb(238,238,238))
            navigationToken = null
            pendingNavigationPageId = null
            readyPageIds=emptySet();stateDescription=null;clearPassive();resetViewport()
        }
        stackPages=pages
        // AndroidView can bind before layout. Remember the request now so the
        // first edit or save update cannot replay it after the user has panned.
        if (scroll && navigationToken != navigation) {
            navigationToken = navigation
            pendingNavigationPageId = selected
        }
        updateTransforms(width,height)
    }

    /** Passive views contain committed drawing only, with no pen surfaces or input filters. */
    fun showVisiblePreparedPages(entries:List<VisibleInkPage>,failed:Set<String> = emptySet()) {
        failedPageIds=failed
        readyPageIds=entries.mapTo(hashSetOf()) { it.page.id }
        val visible=continuous?.visible()?.toSet().orEmpty()
        stateDescription = when {
            visible.any { it in failed } -> context.getString(R.string.ink_page_load_failed)
            visible.any { it !in readyPageIds } -> context.getString(R.string.ink_page_loading)
            else -> null
        }
        val wanted=entries.filter { (it.page.id!=page?.id || committedView.visibility != VISIBLE) && it.page.id in visible }
        passive.keys.filter { id -> wanted.none { it.page.id==id } }.toList().forEach { id ->
            passive.remove(id)?.let(::removeView);passiveSources.remove(id)
        }
        wanted.forEach { entry ->
            val view=passive.getOrPut(entry.page.id) {
                CommittedInkView(context).also { child ->
                    child.allowCompositingLayers=false
                    child.setBackgroundColor(Color.TRANSPARENT)
                    addView(child,0,LayoutParams(-1,-1))
                }
            }
            if(passiveSources[entry.page.id]!==entry.ink) {
                view.preparedPage=entry.ink
                try { view.setPage(entry.page) } finally { view.preparedPage=null }
                passiveSources[entry.page.id]=entry.ink
            }
            // A full-resolution background can replace a preview with identical ink.
            view.setPdfBackground(entry.bitmap)
        }
        updateStackDrawing(notify=false);invalidate()
    }
    fun releaseVisibleResources() { clearPassive();readyPageIds=emptySet() }
    private fun clearPassive() {
        passive.values.toList().forEach(::removeView);passive.clear();passiveSources.clear()
    }
    private fun stackMatrix(id:String):Matrix? {
        val viewport=continuous ?: return null
        if(viewport.page(id)==null)return null
        return Matrix().apply { setValues(floatArrayOf(viewport.scale.toFloat(),0f,viewport.viewLeft(id),0f,viewport.scale.toFloat(),viewport.viewTop(id),0f,0f,1f)) }
    }
    private fun updateStackDrawing(notify:Boolean=true) {
        val viewport=continuous ?: return
        if (notify && centerSelectionPending) onStackMotion(viewport.visible())
        passive.forEach { (id,view) -> viewport.page(id)?.let { view.setTransform(it.page,stackMatrix(id) ?: return@let) } }
        invalidate()
        if(notify && !viewportPosted) {
            viewportPosted=true
            postOnAnimation {
                viewportPosted=false
                continuous?.let { current ->
                    val selected=if(centerSelectionPending && activeMode==null && !selection.isDragging)
                        current.nearest(width/2f,height/2f,viewportPageId) else viewportPageId
                    centerSelectionPending=false
                    viewportPageId=selected
                    onViewportChanged(current.visible(),selected)
                }
            }
        }
    }
    override fun onDraw(canvas:Canvas) {
        super.onDraw(canvas)
        continuous?.let { viewport -> viewport.visible().forEach { id ->
            if(id !in readyPageIds)viewport.page(id)?.let { b ->
                val x=viewport.viewLeft(id);val y=viewport.viewTop(id)
                val right=x+b.page.widthPoints*viewport.scale.toFloat();val bottom=y+b.page.heightPoints*viewport.scale.toFloat()
                placeholderPaint.color=Color.WHITE;canvas.drawRect(x,y,right,bottom,placeholderPaint)
                placeholderPaint.color=Color.DKGRAY;placeholderPaint.textSize=14*resources.displayMetrics.scaledDensity
                canvas.save();canvas.clipRect(x,y,right,bottom)
                val density=resources.displayMetrics.density
                if(id in failedPageIds) {
                    canvas.drawText(context.getString(R.string.ink_page_load_failed),
                        x+12*density,maxOf(y+32*density,32*density),placeholderPaint)
                } else {
                    val cx=(maxOf(x,0f)+minOf(right,width.toFloat()))/2
                    val cy=(maxOf(y,0f)+minOf(bottom,height.toFloat()))/2
                    val radius=13*density
                    val animate=android.animation.ValueAnimator.areAnimatorsEnabled()
                    val angle=if(animate) (android.os.SystemClock.uptimeMillis()%1000)*.36f else -90f
                    loadingPaint.color=0xffe6e9fa.toInt()
                    canvas.drawCircle(cx,cy,radius,loadingPaint)
                    loadingPaint.color=0xff3f51b5.toInt()
                    canvas.drawArc(cx-radius,cy-radius,cx+radius,cy+radius,angle,105f,false,loadingPaint)
                    if(animate && isShown && windowVisibility==VISIBLE) postInvalidateOnAnimation()
                }
                canvas.restore()
            }
        } }
    }
    var tool: InkTool = InkTool.PEN
        set(value) {
            val next=if(value==InkTool.TEXT)InkTool.WRITING else value
            if (field == next) return
            textToolGesture.cancel()
            frameGesture.cancel()
            field = next
            pdfText.enabled=next==InkTool.WRITING
            pasteHold.cancel()
            if(value==InkTool.STROKE_ERASER || value==InkTool.REGULAR_ERASER) selection.dismissPaste()
            refreshHoverPreview()
        }
    var writingOptions = WritingOptions()
        set(value) {
            if (field == value) return
            field = value
            highlighterBrush = createHighlighterBrush()
            refreshHoverPreview()
        }
    var penSize: PenSize = PenSize.DEFAULT
        set(value) {
            if (field == value) return
            field = value
            penBrush = createPenBrush(value)
            refreshHoverPreview()
        }
    var eraserSize: EraserSize = EraserSize.DEFAULT
        set(value) {
            if (field == value) return
            field = value
            refreshHoverPreview()
        }
    var penColorArgb: Int = Color.BLACK
        set(value) {
            val opaque = value or Color.BLACK
            if (field == opaque) return
            field = opaque
            penBrush = createPenBrush(penSize)
            refreshHoverPreview()
        }
    var regularEraserSize: EraserSize = EraserSize.DEFAULT
        set(value) { field = value; refreshHoverPreview() }
    var eraserTool: InkTool = InkTool.STROKE_ERASER
        set(value) { field = value; refreshHoverPreview() }
    /** True accepts one completed edit; the owner must publish the resulting page via [setPage]. */
    var onStrokePartsErased: (Map<String, List<DocumentElement.InkStroke>>) -> Boolean = { false }
    var onElementsErased:(ElementErase)->Boolean = { false }
    private var eraserWorker = EraserWorker()
    private var eraserGesture: EraserWorker.Gesture? = null
    private var pendingPreview: EraserPreview? = null
    private var eraserFrameScheduled = false
    private var awaitingEraserPage: NotePage? = null
    private data class QueuedInput(val event:MotionEvent,val config:PenInputConfiguration,val continuation:Boolean)
    private val deferredInput = java.util.ArrayDeque<QueuedInput>()
    private val pendingPenCompletion=hashSetOf<InProgressStrokeId>()
    private val pendingPenPublication=mutableListOf<Pair<String,List<com.andyvale.notetaking.core.document.StrokeSample>>>()
    private var replayingInput=false
    /** A capture undone before its first full frame must not keep erasing queued forever.
     * Only retire input known to have reached a previous document revision. */
    fun discardWithdrawnCaptures(previous:NotePage, current:NotePage) {
        pendingPenPublication.removeAll { (id,samples) ->
            if(id!=current.id || !pageContainsCapture(previous,samples) || pageContainsCapture(current,samples)) false
            else {
                patternedPen.reject(samples)
                committedView.discardPendingStroke(samples)
                true
            }
        }
    }

    private fun waitingForPen()=pendingPenCompletion.any { strokePages[it]==page?.id } || pendingPenPublication.any { it.first==page?.id }
    private fun pageContainsCapture(value:NotePage,samples:List<com.andyvale.notetaking.core.document.StrokeSample>)=value.layers.any { layer ->
        layer.elements.any { (it is DocumentElement.InkStroke && it.samples===samples) ||
            (it is DocumentElement.NativeStroke && it.sourceInk?.samples===samples) }
    }
    private var committingEraser = false
    private val eraserFrame = object : Runnable {
        override fun run() {
            eraserFrameScheduled = false
            pendingPreview?.let { committedView.setEraserPreview(it); pendingPreview = null }
            eraserGesture?.takeUnless { it.finished }?.requestPreview()
            if (eraserGesture != null && awaitingEraserPage == null) scheduleEraserFrame()
        }
    }
    internal val eraserPendingForTesting: Boolean get() = eraserGesture != null || awaitingEraserPage != null
    internal var onEraserPreviewDrawnForTesting: (() -> Unit)? = null
    internal val chunkRecordingsForTesting get() = committedView.recordings
    internal val committedChunkCountForTesting: Int get() = committedView.chunkCount
    private fun scheduleEraserFrame() {
        if (!eraserFrameScheduled) { eraserFrameScheduled = true; postOnAnimation(eraserFrame) }
    }
    private fun recycleDeferredInput() { while (deferredInput.isNotEmpty()) deferredInput.removeFirst().event.recycle() }
    private fun resumeDeferredInput() {
        post {
            while (deferredInput.isNotEmpty() && eraserGesture?.finished != true && awaitingEraserPage == null && !selection.isCommitting) {
                val front=deferredInput.peekFirst() ?: break
                if(!front.config.tool.drawsInk && waitingForPen())break
                val next = deferredInput.removeFirst()
                replayingInput=true
                try { dispatchLogicalInput(next.event,next.config,next.continuation) } finally { replayingInput=false;next.event.recycle() }
            }
            reportInputActivity()
        }
    }
    private var activeRegularEraser = false
    private var activeEraserRadius = EraserSize.DEFAULT.radiusPoints
    /** Eligible canvas tap or pen DOWN; does not consume or delay writing. */
    var onMenuDismissRequested: () -> Unit = {}
    private val outsideFingerTap = SingleFingerTapDetector(ViewConfiguration.get(context),
        isInBounds = { x, y -> x >= 0f && y >= 0f && x < width && y < height },
        onTap = { x, y ->
            selection.dismissSelection()
            if (effectiveTool == InkTool.IMAGE) {
                if (imageFrame != null) onDismissImageFrame()
                imageAt(x, y)?.let { selection.restoreSelection(setOf(it.id)) }
            } else if (textDraft != null || effectiveTool == InkTool.WRITING) requestWriting(x,y)
            else onMenuDismissRequested()
        })
    /** True only when Undo applied; blocked/no-op requests must break rolling taps. */
    var onUndo: () -> Boolean = { false }
    private val undoDetector = TwoFingerUndoDetector(
        ViewConfiguration.get(context),
        // This view fills only the editor canvas. Paper margins and page gaps
        // are valid for Undo. Toolbar and system chrome lie outside its bounds.
        isOnCanvas = { x, y -> page!=null && x>=0 && y>=0 && x<width && y<height },
        onUndo = { onUndo() },
    )
    var onStrokeCompleted: (CapturedStroke) -> Boolean = { false }
    private val strokePages = mutableMapOf<InProgressStrokeId, String>()
    /** Explicit history navigation invalidates provisional ink, including queued completions. */
    var inputResetToken: Long = 0
        set(value) {
            if (field == value) return
            field = value
            cancelPageEditHandoff()
            strokePages.clear()
            patternedPen.clear();pendingPenPublication.clear()
            resetInputForWindowTransition(preserveUndoSequence = true)
        }
    /** Explicit non-gesture history changes reset tap sequences without coupling them to ink cancellation. */
    var undoSequenceToken: Long = 0
        set(value) {
            if (field == value) return
            field = value
            undoDetector.reset()
        }
    /** True accepts one completed edit; the owner must publish the resulting page via [setPage]. */
    var onStrokesErased: (Set<String>) -> Boolean = { false }
    var onPageStrokesErased: ((String,Set<String>)->Boolean)?=null
    var onPageStrokePartsErased: ((String,Map<String,List<DocumentElement.InkStroke>>)->Boolean)?=null

    var onPdfFeedback: (String)->Unit = {}
    private val pdfText=PdfTextSelection(context)
    fun setPdfText(pageId:String, text:com.andyvale.notetaking.core.contracts.PdfTextPage) {
        if(page?.id==pageId) { textToolGesture.cancel();pdfText.setText(text) }
    }
    fun setPdfBackground(pageId:String, bitmap:android.graphics.Bitmap?) {
        if(page?.id==pageId) committedView.setPdfBackground(bitmap)
    }
    val textTypesetter = com.andyvale.notetaking.engine.text.TextTypesetter(context)
    private val committedView = CommittedInkView(context)
    var onTextRectangleRequested:(Float,Float,Float,Float)->Unit={_,_,_,_->}
    var onFinishTextRequested:()->Unit={}
    /** The owner invokes continuation only after accepting the active draft. */
    var onSelectPageTextRequested:((()->Unit)->Unit)={ it() }
    var onTextBackgroundRequested:()->Unit={}
    var onTextDraftChanged:(com.andyvale.notetaking.core.document.TextDraft)->Unit={}
    private val writingOverlay=TextWritingOverlay(context,textTypesetter) { onTextDraftChanged(it) }
    var textDraft:com.andyvale.notetaking.core.document.TextDraft?=null
        set(value) {
            if(field==value)return
            if(field!=null && value==null)writingOverlay.hideKeyboard()
            field=value;committedView.editingTextId=value?.original?.id;committedView.editingGraphicId=value?.formulaConversion?.elementId;writingOverlay.bind(value);committedView.invalidate();reportInputActivity()
        }
    var textKeyboardRequestToken:Long=0
        set(value) { if(field!=value) { field=value;writingOverlay.requestKeyboard() } }
    /** Apply/navigation must observe completed local font and geometry edits, not their previews. */
    fun afterPendingTextEdits(action:()->Unit) { writingOverlay.afterLayout(action) }
    internal val textEditorForTesting:android.widget.EditText get()=writingOverlay.editor
    /** Freeze the accepted draft while its immutable layout is being prepared. */
    var textCommitting: Boolean = false
        set(value) { if(field!=value) { field=value;writingOverlay.setCommitting(value) } }
    var onImageRectangleRequested: (String, Float, Float, Float, Float) -> Unit = { _, _, _, _, _ -> }
    var onDismissImageFrame: () -> Unit = {}
    var onImageBounds: (RectF?) -> Unit = {}
    private var framePage: String? = null
    private var imageFrame: RectF? = null

    /** Project only the temporary chooser. Committed frames use the ordinary page renderer. */
    fun setImageFrame(pageId: String?, bounds: RectF?) {
        if (framePage == null && pageId == null) return
        framePage = pageId
        imageFrame = bounds
        projectFrame()
    }

    private fun projectFrame() {
        val frame = imageFrame?.takeIf { framePage == page?.id }
        onImageBounds(frame?.let { RectF(it).apply { documentToView.mapRect(this) } })
    }

    private fun imageAt(x: Float, y: Float): DocumentElement.NativeGraphic? {
        if (!mapToDocument(x, y)) return null
        val current = page ?: return null
        for (layer in current.layers.asReversed()) for (element in layer.elements.asReversed()) {
            if (element is DocumentElement.NativeGraphic && element.kind.isImage &&
                mappedPoint[0] in element.xPoints..element.xPoints + element.widthPoints &&
                mappedPoint[1] in element.yPoints..element.yPoints + element.heightPoints) return element
        }
        return null
    }

    private val frameGesture = FrameGesture(context, { x, y ->
        mapToDocument(x, y) && (effectiveTool == InkTool.IMAGE || textAt(x,y)?.id?.let { it != textDraft?.elementId } != true)
    }, { onMenuDismissRequested() }, { box ->
        val rect = RectF(box)
        viewToDocument.mapRect(rect)
        if (effectiveTool == InkTool.IMAGE) {
            page?.let { owner ->
                if (rect.intersect(0f, 0f, owner.widthPoints, owner.heightPoints) && rect.width() >= 1 && rect.height() >= 1)
                    onImageRectangleRequested(owner.id, rect.left, rect.top, rect.width(), rect.height())
            }
        } else writingOverlay.afterLayout {
            onTextRectangleRequested(rect.left, rect.top, rect.width().coerceAtLeast(1f), rect.height().coerceAtLeast(1f))
        }
    }, { x, y -> if (effectiveTool != InkTool.IMAGE) requestWriting(x, y) })

    private fun textAt(x:Float,y:Float):DocumentElement.TextElement? {
        if(!mapToDocument(x,y))return null
        val px=mappedPoint[0];val py=mappedPoint[1]
        return page?.layers?.flatMap { it.elements }?.asReversed()?.filterIsInstance<DocumentElement.TextElement>()?.firstOrNull {
            px>=it.xPoints && py>=it.yPoints && px<=it.xPoints+it.widthPoints && py<=it.yPoints+it.heightPoints
        }
    }
    private fun requestWriting(x:Float,y:Float) {
        val current=textDraft
        if(current?.original==null && current?.text?.isBlank()==true) {
            onMenuDismissRequested();writingOverlay.afterLayout { onFinishTextRequested() };return
        }
        val text=textAt(x,y)
        if(text!=null && textDraft?.elementId!=text.id) { onEditTextRequested(text);return }
        onMenuDismissRequested()
        if(textDraft!=null)writingOverlay.afterLayout { onFinishTextRequested() }
    }
    private val textToolGesture=TextToolGesture(this,pdfText,pdfText::beginWord,pdfText::handle,
        { action -> if(textDraft!=null)writingOverlay.afterLayout { onSelectPageTextRequested(action) } else action() },
        { frameGesture.cancel();outsideFingerTap.reset();onMenuDismissRequested() },
        { x,y -> if(mapToDocument(x,y))onPdfFeedback(context.getString(R.string.ink_pdf_tap_text)) })

    var penMode=com.andyvale.notetaking.core.document.PenMode.REGULAR
    var lineStyle=com.andyvale.notetaking.core.document.LineStyle.CONTINUOUS
    private val patternedPen=PatternedPenView(context)
    private val inProgressView = InProgressStrokesView(context)
    private var liveInkWidth = 0
    private var liveInkHeight = 0
    private val liveInkAllocation by lazy {
        context.getSystemService(android.view.WindowManager::class.java).maximumWindowMetrics.bounds
    }
    internal val liveInkSizeForTesting get() = inProgressView.width to inProgressView.height
    private val hoverPreviewView = HoverPreviewView(context)
    var lassoSettings = com.andyvale.notetaking.core.document.LassoSettings()
        set(value) { field=value; selection.settings=value }
    var onSelectionChanged: (Set<String>) -> Unit = {}
    var newStrokeIdentity: () -> String = { java.util.UUID.randomUUID().toString() }
    /** Completed document-point edit with expected sources; true requires publication via [setPage]. */
    var onSelectionEdit: (String, Map<String, DocumentElement.InkStroke>, Map<String, DocumentElement.InkStroke?>, Map<String,List<DocumentElement.InkStroke>>) -> Boolean = { _,_,_,_ -> false }
    var onElementSelectionEdit: ((String, Map<String,DocumentElement>,Map<String,DocumentElement?>,Map<String,List<DocumentElement>>) -> Boolean)? = null
    var onEditTextRequested: (DocumentElement.TextElement) -> Unit = {}
    var onConvertFormulaRequested:(DocumentElement.NativeGraphic)->Unit = {}
    var onSelectionError: () -> Unit = {}
    private val selection = LassoController(context,
        strokes = { committedView.selectionStrokes },
        preview = committedView::setSelectionPreview,
        meshPreview = { committedView.setSelectionMeshPreview(it);onSelectionMeshPreviewReadyForTesting?.invoke() },
        prepareEdit = committedView::prepareSelectionEdit,
        submit = { edit ->
            var accepted=false
            try {
                accepted=onElementSelectionEdit?.invoke(edit.pageId,edit.expected,edit.replacements,edit.insertions) ?: run {
                    if(edit.expected.values.any { it !is DocumentElement.InkStroke } || edit.replacements.values.any { it!=null && it !is DocumentElement.InkStroke } || edit.insertions.values.flatten().any { it !is DocumentElement.InkStroke }) false
                    else onSelectionEdit(edit.pageId,edit.expected.mapValues { it.value as DocumentElement.InkStroke },
                        edit.replacements.mapValues { it.value as? DocumentElement.InkStroke },edit.insertions.mapValues { it.value.filterIsInstance<DocumentElement.InkStroke>() })
                }
                accepted
            } finally { if(!accepted)committedView.discardSelectionEdit(edit) }
        }, editText = { onEditTextRequested(it) },convertFormula={onConvertFormulaRequested(it)},
        changed = { if(!bindingSelection)onSelectionChanged(it) }, ready = { resumeDeferredInput() },
        failed = { onSelectionError() }, newIdentity = { newStrokeIdentity() })
    private val pasteHold = PenPasteHold(this,selection::canOfferPasteAt,
        activated = { x,y ->
            cancelProvisionalPen(null)
            clearInteractionState()
            selection.cancel()
            selection.showPaste(x,y)
        },canceled = selection::dismissPaste)
    private var preserveFilteredContact=false
    private var bindingSelection=false
    fun updatePageSelection(page:NotePage,ids:Set<String>) {
        val before=selection.ids
        val moved=this.page?.id!=page.id
        if(moved)bindingSelection=true
        try { setPage(page) } finally { bindingSelection=false }
        // Accepted insertion publication selects its new IDs and already notifies the owner.
        // Do not overwrite those with the owner's pre-publication selection in this UI update.
        if(moved || selection.ids==before) selection.restoreSelection(ids)
    }
    fun recolorSelection(pageId:String,ids:Set<String>,argb:Int):Boolean=selection.recolor(pageId,ids,argb)
    internal val pasteBoundsForTesting get()=RectF(selection.overlay.actionBounds(SelectionAction.PASTE))
    internal fun actionBoundsForTesting(action:SelectionAction)=RectF(selection.overlay.actionBounds(action))
    fun setSelectedStrokeIds(ids: Set<String>) { selection.restoreSelection(ids) }
    internal val selectedStrokeIdsForTesting get() = selection.ids
    internal var onSelectionMeshPreviewReadyForTesting:(()->Unit)?=null
    internal val selectionMeshPreviewForTesting get()=committedView.selectionPreviewMeshes
    internal val selectionOutlineForTesting get()=RectF(selection.overlay.box).apply { inset(24*resources.displayMetrics.density,24*resources.displayMetrics.density) }
    internal val selectionFrameForTesting get() = RectF(selection.overlay.handleFrame)
    internal val selectionBoundsForTesting get() = RectF(selection.overlay.dockBounds)
    internal val selectionDeleteBoundsForTesting get() = RectF(selection.overlay.deleteBounds)
    internal val selectionPendingForTesting get() = selection.isCommitting
    private val motionPredictor = MotionEventPredictor.newInstance(this)
    private val documentToView = Matrix()
    private val viewToDocument = Matrix()
    private val mappedPoint = FloatArray(2)
    private var activePointerId = MotionEvent.INVALID_POINTER_ID
    private var activeDeviceId: Int? = null
    private var activeStrokeId: InProgressStrokeId? = null
    private var activeMode: ActiveMode? = null
    private val dismissalRegion = TapRegion(ViewConfiguration.get(context))
    private var dismissalTap = false
    private var selectionBeforePageSwitch = false
    private var previousEraserX = 0f
    private var previousEraserY = 0f
    private var page: NotePage? = null
    private var viewportScale = 1f
    private var viewportPanX = 0f
    private var viewportPanY = 0f
    private var baseScale = 1f
    private var fitWidth=0
    private var fitHeight=0
    private var fitPageWidth=Float.NaN
    private var fitPageHeight=Float.NaN
    private var baseLeft = 0f
    private var baseTop = 0f
    private var lastScaleFocusX = 0f
    private var lastScaleFocusY = 0f
    private var gestureViewport: FloatArray? = null
    private val palmProfiles = PalmSizeProfiles(context)
    private val fingerFilter = FingerContactFilter(
        onEvent = ::handleFingerEvent,
        onCancel = { event, rollback ->
            if(writingFingerRoute!=null) {
                writingOverlay.cancelContact();writingOverlay.viewportGestureActive=false;writingFingerRoute=null
            }
            textToolGesture.cancel(onlyFinger=true)
            if(!pdfText.penActive)pdfText.cancel()
            selection.cancelFinger()
            outsideFingerTap.reset()
            undoDetector.reset()
            cancelFingerNavigation(event)
            if (rollback) restoreGestureViewport()
            gestureViewport = null
        },
        profileForDevice = palmProfiles::forDevice,
    )
    var onPenButtonReport:(com.andyvale.notetaking.core.contracts.PenButtonReport)->Unit={}
    var onEffectiveToolChanged:(InkTool?)->Unit={}
    var onPenLatchChanged:(com.andyvale.notetaking.core.contracts.PenButtonLatch?)->Unit={}
    fun restorePenLatch(latch:com.andyvale.notetaking.core.contracts.PenButtonLatch?) {
        shortcutRouter.baseTool=tool
        val allowed=latch?.takeIf { connectedPenDevices==null || it.descriptor in connectedPenDevices.orEmpty() }
        if(shortcutRouter.latch!=allowed) { shortcutRouter.restoreLatch(allowed);publishShortcut() }
    }
    private val shortcutRouter=PenShortcutRouter()
    var shortcutProfiles:List<com.andyvale.notetaking.core.contracts.PenDeviceProfile> = emptyList()
        set(value) { if(field==value)return;field=value;shortcutRouter.profiles=value;resetShortcuts();refreshHoverPreview() }
    var connectedPenDevices:Set<String>?=null
        set(value) {
            if(field==value)return
            field=value
            if(value!=null && shortcutRouter.disconnected(value)) {
                resetInputForWindowTransition();penButtons.reset(forgetDevice=true);shortcutRouter.disconnected(value);publishShortcut()
            }
        }
    var manualToolToken:Long=0
        set(value) { if(field==value)return;field=value;resetInputForWindowTransition();shortcutRouter.reset();publishShortcut() }
    private var processingInput:PenInputConfiguration?=null
    private var continuingInput=false
    private var signalTime=0L
    private val penContacts=PenContactRouter(::inputConfiguration,::dispatchLogicalInput)
    internal var penDeviceIdentityForTesting:PenDeviceIdentity?=null
    private val penButtons=PenButtonInput(device={ id -> penDeviceIdentityForTesting ?: android.view.InputDevice.getDevice(id)?.let { PenDeviceIdentity(it.descriptor,it.name) } }) { report ->
        shortcutRouter.baseTool=tool;shortcutRouter.currentEraser=eraserTool
        shortcutRouter.buttons(report);onPenButtonReport(report)
        if(report.canceled) {
            // Leaving hover after physical UP is not cancellation of completed queued edits.
            if(penContacts.isInContact) { penContacts.reset();cancelInteraction(null);selection.cancelActiveGesture() }
        }
        else penContacts.changed(signalTime)
        publishShortcut()
    }
    private val effectiveTool get()=processingInput?.tool ?: shortcutRouter.effective?.tool ?: tool
    private fun inputConfiguration():PenInputConfiguration {
        shortcutRouter.baseTool=tool;shortcutRouter.currentEraser=eraserTool
        val override=shortcutRouter.effective
        val selected=override?.tool ?: tool
        val highlighting = selected == InkTool.HIGHLIGHTER
        val tip = when {
            highlighting -> if (writingOptions.highlighterFixed) StrokeTip.HIGHLIGHTER else StrokeTip.PRESSURE_HIGHLIGHTER
            writingOptions.fixedWidth -> StrokeTip.FIXED
            else -> StrokeTip.PRESSURE
        }
        return PenInputConfiguration(selected,override?.lasso ?: lassoSettings,if (highlighting) highlighterBrush else penBrush,
            if(selected==InkTool.REGULAR_ERASER)regularEraserSize.radiusPoints else eraserSize.radiusPoints,
            if(eraserTool==InkTool.REGULAR_ERASER)regularEraserSize.radiusPoints else eraserSize.radiusPoints,
            override!=null,override==null && !shortcutRouter.configuredHeldSignal && !shortcutRouter.eraserSignalConfigured,
            if (highlighting) com.andyvale.notetaking.core.document.StrokePattern() else com.andyvale.notetaking.core.document.StrokePattern(lineStyle),
            if (highlighting) writingOptions.highlighterMode else penMode, tip)
    }
    private fun publishShortcut() {
        if((shortcutRouter.effective?.tool ?: tool)!=InkTool.WRITING)textToolGesture.cancel()
        pdfText.enabled=(shortcutRouter.effective?.tool ?: tool)==InkTool.WRITING
        onEffectiveToolChanged(shortcutRouter.effective?.tool);onPenLatchChanged(shortcutRouter.latch);refreshHoverPreview()
    }
    private fun resetShortcuts() { penContacts.reset();shortcutRouter.reset();publishShortcut() }

    private val touchDiagnostics = TouchContactDiagnostics(context)
    private var hoverX = 0f
    private var hoverY = 0f
    private var hoverToolType = MotionEvent.TOOL_TYPE_UNKNOWN
    private var isStylusHoverActive = false
    private val twoFingerPanTracker = TwoFingerPanTracker(
        viewConfiguration = ViewConfiguration.get(context),
        onPan = { deltaX, deltaY ->
            page?.let { currentPage ->
                if(continuous!=null) { continuous?.pan(deltaX,deltaY);centerSelectionPending=true }
                else { viewportPanX += deltaX;viewportPanY += deltaY }
                if(textDraft==null)constrainViewport(currentPage, width, height)
                updateTransforms(width, height)
            }
        },
    )
    private val scaleGestureDetector = ScaleGestureDetector(
        context,
        object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScaleBegin(detector: ScaleGestureDetector): Boolean {
                if (activeMode != null) return false
                lastScaleFocusX = detector.focusX
                lastScaleFocusY = detector.focusY
                return true
            }

            override fun onScale(detector: ScaleGestureDetector): Boolean {
                val currentPage = page ?: return false
                continuous?.let { viewport ->
                    centerSelectionPending=true
                    viewport.zoom(detector.scaleFactor,lastScaleFocusX,lastScaleFocusY,detector.focusX,detector.focusY)
                    updateTransforms(width,height)
                    lastScaleFocusX=detector.focusX;lastScaleFocusY=detector.focusY
                    return true
                }
                mappedPoint[0] = lastScaleFocusX
                mappedPoint[1] = lastScaleFocusY
                viewToDocument.mapPoints(mappedPoint)
                viewportScale = (viewportScale * detector.scaleFactor)
                    .coerceIn(MIN_VIEWPORT_SCALE, MAX_VIEWPORT_SCALE)
                viewportPanX = detector.focusX - baseLeft -
                    mappedPoint[0] * baseScale * viewportScale
                viewportPanY = detector.focusY - baseTop -
                    mappedPoint[1] * baseScale * viewportScale
                if(textDraft==null)constrainViewport(currentPage, width, height)
                updateTransforms(width, height)
                lastScaleFocusX = detector.focusX
                lastScaleFocusY = detector.focusY
                return true
            }
        },
    ).apply {
        isQuickScaleEnabled = false
        isStylusScaleEnabled = false
    }

    private fun createHighlighterBrush() = PressurePenBrush.create(
        PenSize(writingOptions.highlighterSize).points, writingOptions.highlighterArgb or Color.BLACK, PEN_EPSILON_POINTS)
    private var highlighterBrush = createHighlighterBrush()
    private var penBrush: Brush = createPenBrush(penSize)

    internal val viewportScaleForTesting: Float
        get() = viewportScale

    internal val viewportPanForTesting: Pair<Float, Float>
        get() = viewportPanX to viewportPanY

    internal val isHoverPreviewVisibleForTesting: Boolean
        get() = hoverPreviewView.isPreviewVisible

    internal val isEraserHoverPreviewForTesting: Boolean
        get() = hoverPreviewView.isEraser

    internal val hoverPreviewRadiusForTesting: Float
        get() = hoverPreviewView.radius

    internal fun dispatchHoverEventForTesting(event: MotionEvent): Boolean =
        dispatchHoverEvent(event)

    internal fun documentPointForTesting(viewX: Float, viewY: Float): Pair<Float, Float> {
        mappedPoint[0] = viewX
        mappedPoint[1] = viewY
        viewToDocument.mapPoints(mappedPoint)
        return mappedPoint[0] to mappedPoint[1]
    }

    init {
        selection.onTranslationFinished=::moveSelectionAcrossPages
        selection.onDragPosition={ x,y ->
            edgeX=x;edgeY=y
            if(continuous!=null && !edgeRunning) { edgeRunning=true;postOnAnimation(edgeFrame) }
        }
        selection.onDragStopped=::stopEdgeScroll
        // The page transform can extend beyond the viewport, but no child may cover UI.
        setWillNotDraw(false)
        isFocusableInTouchMode=true
        isAutoHandwritingEnabled=false
        clipChildren = true
        clipToPadding = true
        committedView.onPreviewDrawn = { onEraserPreviewDrawnForTesting?.invoke() }
        contentDescription = context.getString(R.string.ink_surface_description)
        addView(
            committedView,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT),
        )
        addView(
            inProgressView,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT),
        )
        addView(patternedPen,LayoutParams(LayoutParams.MATCH_PARENT,LayoutParams.MATCH_PARENT))
        addView(
            hoverPreviewView,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT),
        )
        addView(selection.overlay, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        addView(pdfText.overlay, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        addView(writingOverlay, LayoutParams(LayoutParams.MATCH_PARENT,LayoutParams.MATCH_PARENT))
        addView(frameGesture, LayoutParams(LayoutParams.MATCH_PARENT,LayoutParams.MATCH_PARENT))
        writingOverlay.onOutside={ event -> frameGesture.handle(event) }
        writingOverlay.onBackground={onTextBackgroundRequested()}
        writingOverlay.onReveal={x,y ->
            val margin=48*resources.displayMetrics.density
            val dx=when { x<margin -> margin-x; x>width-margin -> width-margin-x;else -> 0f }
            val dy=when { y<margin -> margin-y;y>height-margin -> height-margin-y;else -> 0f }
            if(dx!=0f || dy!=0f) { if(continuous!=null)continuous?.pan(dx,dy) else { viewportPanX+=dx;viewportPanY+=dy };updateTransforms(width,height) }
        }
        committedView.onLayerMemoryChanged={ onRenderMemoryChanged(it) }
        inProgressView.addFinishedStrokesListener(this)
        inProgressView.eagerInit()
    }

    /** Snapshot on the UI thread; immutable SDK geometry can be reused by background preparation. */
    fun preparationSnapshot(page:NotePage):PreparedInkPage=committedView.preparationSnapshot(page)
    fun stageRecognizedGeometry(values:List<NativeStrokeGeometry>)=committedView.stageRecognizedGeometry(values)
    fun needsPagePreparation(page:NotePage):Boolean=committedView.needsPreparation(page)
    fun setPageCacheWindow(pageIds:Set<String>)=committedView.setCacheWindow(pageIds)
    fun invalidatePageCache(pageIds:Set<String>)=committedView.invalidateRetained(pageIds)
    fun publishPreparedPage(page:NotePage,prepared:PreparedInkPage,ids:Set<String>) {
        committedView.preparedPage=prepared
        try { updatePageSelection(page,ids) }
        finally { committedView.preparedPage=null }
    }

    fun setPage(page: NotePage) {
        if (this.page === page) return
        pasteHold.cancel()
        val wasWaiting = this.page?.id==page.id && (awaitingEraserPage != null || waitingForPen())
        awaitingEraserPage = null
        if (!committingEraser) {
            eraserGesture?.cancel(); eraserGesture = null; pendingPreview = null
            if (!wasWaiting) recycleDeferredInput()
        }
        val previousPage = this.page
        val preservesCaptureSpace = previousPage?.id == page.id &&
            previousPage.widthPoints == page.widthPoints && previousPage.heightPoints == page.heightPoints &&
            previousPage.background == page.background
        // A prior finished stroke can publish after the next pen contact has already started.
        // Keep that contact's frozen capture transform; destructive edits still cancel it.
        val appendOnly = preservesCaptureSpace && previousPage != null &&
            previousPage.layers.size == page.layers.size && previousPage.layers.indices.all { index ->
                val old = previousPage.layers[index]; val updated = page.layers[index]
                old.id == updated.id && updated.elements.size >= old.elements.size &&
                    old.elements.indices.all { old.elements[it] === updated.elements[it] }
            }
        if (activeMode != null && !(activeMode == ActiveMode.PEN && appendOnly)) cancelInteraction(null)
        if (previousPage?.id != page.id) {
            if(continuous!=null)viewportPageId=page.id
            cancelTextLassoHandoff()
            penContacts.reset();shortcutRouter.releaseHolds();publishShortcut()
            committedView.setPdfBackground(null)
            pdfText.setPage(page.widthPoints,page.heightPoints)
            if(page.background !is PageBackground.Pdf) pdfText.setText(com.andyvale.notetaking.core.contracts.PdfTextPage(emptyList()))
            // Publishing a completed move changes the editing owner without
            // navigating. Keep an eligible two-finger tap across that boundary.
            if(!pagePublicationPending)undoDetector.reset()
            outsideFingerTap.reset()
            textToolGesture.cancel();frameGesture.cancel()
            if(!preserveFilteredContact) {
                if(!pagePublicationPending)fingerFilter.reset()
                cancelFingerNavigation()
            }
            gestureViewport = null
            if(continuous==null)resetViewport()
        }
        this.page = page
        pendingPenPublication.removeAll { it.first!=page.id || pageContainsCapture(page,it.second) }
        contentDescription = context.getString(
            when (page.background) {
                is PageBackground.Pdf -> R.string.ink_surface_pdf_description
                is PageBackground.XoppPaper -> R.string.ink_surface_blank_description
                PageBackground.Blank -> R.string.ink_surface_blank_description
                is PageBackground.Ruled -> R.string.ink_surface_ruled_description
                is PageBackground.SquareGrid -> R.string.ink_surface_grid_description
            },
        )
        if (!workerDetached) eraserWorker.prepare(page)
        committedView.setPage(page)
        patternedPen.published(page)
        selection.setPage(page)
        updateTransforms(width, height)
        if (wasWaiting) resumeDeferredInput()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        // Ink 1.0 destroys/recreates hardware buffers on every SurfaceView resize.
        // IME animation and the draft bar can resize the viewport on consecutive
        // frames while those buffers are still drawing. Allocate the window's
        // maximum bounds once, including space released by a shrinking toolbar;
        // the parent clips this live surface to the real canvas.
        // Input, page fitting and all ordinary children still use the actual size.
        liveInkWidth = maxOf(liveInkWidth, liveInkAllocation.width(), measuredWidth)
        liveInkHeight = maxOf(liveInkHeight, liveInkAllocation.height(), measuredHeight)
        inProgressView.measure(
            MeasureSpec.makeMeasureSpec(liveInkWidth, MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(liveInkHeight, MeasureSpec.EXACTLY),
        )
    }

    override fun onSizeChanged(width: Int, height: Int, oldWidth: Int, oldHeight: Int) {
        super.onSizeChanged(width, height, oldWidth, oldHeight)
        // IME/layout resizing must not cancel an accepted text-field touch stream.
        if(textDraft==null && tool!=InkTool.WRITING && textLassoHandoff==null)resetInputForWindowTransition()
        updateTransforms(width, height)
    }

    override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
        super.onWindowFocusChanged(hasWindowFocus)
        if (!hasWindowFocus) resetInputForWindowTransition()
    }

    private fun resetInputForWindowTransition(preserveUndoSequence: Boolean = false) {
        cancelPageEditHandoff()
        stopEdgeScroll()
        cancelTextLassoHandoff()
        textToolGesture.cancel();frameGesture.cancel()
        writingOverlay.cancelContact();writingOverlay.viewportGestureActive=false;writingFingerRoute=null
        penContacts.reset();pendingPenCompletion.clear();pendingPenPublication.clear();shortcutRouter.releaseHolds();penButtons.reset();publishShortcut()
        if (!preserveUndoSequence) undoDetector.reset()
        outsideFingerTap.reset()
        fingerFilter.reset()
        cancelFingerNavigation()
        restoreGestureViewport()
        gestureViewport = null
        cancelInteraction(null)
        pasteHold.cancel()
        pdfText.cancel()
        selection.cancelActiveGesture()
        clearHoverPreview()
    }

    /** Activity transitions only, never individual coordinates/samples or Compose state. */
    var onInputActivityChanged:(Boolean)->Unit = {}
    var onRenderMemoryChanged:(Long)->Unit = {}
    private var inputReportedActive=false
    private fun reportInputActivity() {
        val active=activeMode!=null || frameGesture.active || selection.penActive || pdfText.penActive || pasteHold.isActive ||
            fingerFilter.hasEligibleContacts || deferredInput.isNotEmpty() || selection.isCommitting ||
            eraserGesture?.finished==true || awaitingEraserPage!=null || textDraft!=null
        if(active!=inputReportedActive) { inputReportedActive=active;onInputActivityChanged(active) }
    }
    private fun observePublicationTouch(event:MotionEvent) {
        // The session already owns the move. Undo can observe filtered taps,
        // but no contact started on stale content can edit or navigate it.
        val pen=(0 until event.pointerCount).any {
            event.getToolType(it)==MotionEvent.TOOL_TYPE_STYLUS || event.getToolType(it)==MotionEvent.TOOL_TYPE_ERASER
        }
        if(pen)undoDetector.reset()
        fingerFilter.onTouchEvent(event,penActive=pen)
        interruptedByPublication=event.actionMasked!=MotionEvent.ACTION_UP && event.actionMasked!=MotionEvent.ACTION_CANCEL
    }

    override fun dispatchTouchEvent(event: MotionEvent):Boolean {
        if(event.actionMasked==MotionEvent.ACTION_DOWN)interruptedByPublication=false
        if(pagePublicationPending || interruptedByPublication) {
            observePublicationTouch(event)
            reportInputActivity()
            return true
        }
        pageEditHandoff?.let { handoff ->
            if(event.actionMasked==MotionEvent.ACTION_DOWN)cancelPageEditHandoff()
            else {
                if(event.actionMasked==MotionEvent.ACTION_CANCEL || event.flags and MotionEvent.FLAG_CANCELED!=0 || handoff.events.size>=256) {
                    cancelPageEditHandoff()
                    if(handoff.events.size>=256)onPdfFeedback(context.getString(R.string.ink_page_handoff_retry))
                } else handoff.events+=MotionEvent.obtain(event)
                return true
            }
        }
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            pageInputSuppressed = false
            val pen = event.getToolType(0) == MotionEvent.TOOL_TYPE_STYLUS ||
                event.getToolType(0) == MotionEvent.TOOL_TYPE_ERASER
            if (pen) selectionBeforePageSwitch = false
            val hasSelection = textDraft != null || selection.ids.isNotEmpty() || imageFrame != null
            if (pen && imageFrame != null) onDismissImageFrame()
            if (pen && (continuous != null || hasSelection) && !selection.owns(event.x,event.y) &&
                !(textDraft != null && writingOverlay.owns(event))) {
                val target = continuous?.hit(event.x,event.y)
                val outside = if (continuous == null) !mapToDocument(event.x,event.y) else target == null
                if (outside) {
                    // Only the canvas receives these contacts. Consume the entire gesture
                    // so moving back over paper cannot start a stroke after dismissal.
                    if (hasSelection && !textCommitting) {
                        selection.dismissSelection()
                        if (textDraft != null) requestWriting(event.x,event.y)
                    }
                    pageInputSuppressed = true
                } else if (target != null) {
                    if(!onIsPageReady(target)) {
                        if(event.getToolType(event.actionIndex)==MotionEvent.TOOL_TYPE_STYLUS &&
                            effectiveTool.drawsInk && textDraft==null && onBeginPreviewInk(target)) {
                            viewportPageId=target
                            onEditingPageChanged(target)
                        } else {
                            onActivatePage(target);pageInputSuppressed=true
                        }
                    }
                    else if(target!=page?.id) {
                        if(textDraft!=null) {
                            val targetInverse=Matrix()
                            stackMatrix(target)?.invert(targetInverse)
                            val handoff=PageEditHandoff(target,targetInverse)
                            pageEditHandoff=handoff;handoff.events+=MotionEvent.obtain(event)
                            val deferred=onDeferPageEdit?.invoke(target) { post { replayPageEdit(handoff) } }==true
                            if(deferred)return true
                            cancelPageEditHandoff()
                        }
                        // Activation may clear the selection before this DOWN reaches the pen.
                        selectionBeforePageSwitch=selection.ids.isNotEmpty()
                        if(onActivatePage(target)) { viewportPageId=target;onEditingPageChanged(target) }
                        else pageInputSuppressed=true
                    } else { viewportPageId=target;onEditingPageChanged(target) }
                }
            }
        }
        if (pageInputSuppressed) {
            if ((0 until event.pointerCount).none { event.getToolType(it) == MotionEvent.TOOL_TYPE_STYLUS ||
                    event.getToolType(it) == MotionEvent.TOOL_TYPE_ERASER }) {
                fingerFilter.onTouchEvent(event, penActive = true)
            }
            if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL)
                pageInputSuppressed = false
            return true
        }
        signalTime=event.eventTime
        penContacts.beginObservation()
        try { penButtons.motion(event) } finally { penContacts.endObservation() }
        return try { penContacts.touch(event) } finally { reportInputActivity() }
    }
    private class TextLassoHandoff(val pageId:String) {
        val inputs=ArrayList<QueuedInput>()
        var released=false
        var scheduled=false
    }
    private var textLassoHandoff:TextLassoHandoff?=null
    private fun cancelTextLassoHandoff() {
        textLassoHandoff?.inputs?.forEach { it.event.recycle() };textLassoHandoff=null
    }
    private fun scheduleTextLassoHandoff(handoff:TextLassoHandoff) {
        if(handoff.scheduled || textLassoHandoff!==handoff)return
        handoff.scheduled=true
        postOnAnimation {
            handoff.scheduled=false
            if(textLassoHandoff!==handoff)return@postOnAnimation
            if(page?.id!=handoff.pageId) { cancelTextLassoHandoff();return@postOnAnimation }
            if(textDraft!=null) { scheduleTextLassoHandoff(handoff);return@postOnAnimation }
            textLassoHandoff=null
            try { for(input in handoff.inputs)dispatchLogicalInput(input.event,input.config,input.continuation) }
            finally { handoff.inputs.forEach { it.event.recycle() } }
        }
    }
    private fun copyTextLassoPointer(event:MotionEvent,index:Int):MotionEvent {
        val property=MotionEvent.PointerProperties().also { event.getPointerProperties(index,it) }
        val coordinate=MotionEvent.PointerCoords()
        val history=if(event.actionMasked==MotionEvent.ACTION_MOVE)event.historySize else 0
        if(history>0)event.getHistoricalPointerCoords(index,0,coordinate) else event.getPointerCoords(index,coordinate)
        val action=when(event.actionMasked) { MotionEvent.ACTION_POINTER_DOWN->MotionEvent.ACTION_DOWN;MotionEvent.ACTION_POINTER_UP->MotionEvent.ACTION_UP;else->event.actionMasked }
        val copy=MotionEvent.obtain(event.downTime,if(history>0)event.getHistoricalEventTime(0) else event.eventTime,action,1,
            arrayOf(property),arrayOf(coordinate),event.metaState,event.buttonState,event.xPrecision,event.yPrecision,event.deviceId,event.edgeFlags,event.source,event.flags)
        for(h in 1 until history) {
            event.getHistoricalPointerCoords(index,h,coordinate);copy.addBatch(event.getHistoricalEventTime(h),arrayOf(coordinate),event.metaState)
        }
        if(history>0) { event.getPointerCoords(index,coordinate);copy.addBatch(event.eventTime,arrayOf(coordinate),event.metaState) }
        return copy
    }
    /** Hold at most one bounded lasso contact while its active field is applied. */
    private fun deferTextLasso(event:MotionEvent,config:PenInputConfiguration,continuation:Boolean):Boolean {
        val penIndex=(0 until event.pointerCount).firstOrNull { event.getToolType(it)==MotionEvent.TOOL_TYPE_STYLUS }
        if(penIndex==null) {
            if(textLassoHandoff?.released==true && event.actionMasked==MotionEvent.ACTION_DOWN)cancelTextLassoHandoff()
            return false
        }
        val starting=(event.actionMasked==MotionEvent.ACTION_DOWN || event.actionMasked==MotionEvent.ACTION_POINTER_DOWN) && event.actionIndex==penIndex
        if(starting)cancelTextLassoHandoff()
        var handoff=textLassoHandoff
        if(handoff==null && textDraft!=null && config.tool==InkTool.LASSO &&
            starting) {
            handoff=TextLassoHandoff(page?.id ?: return false);textLassoHandoff=handoff
            val requested=handoff
            writingOverlay.afterLayout { if(textLassoHandoff===requested)onSelectPageTextRequested {
                if(textLassoHandoff===requested) { scheduleTextLassoHandoff(requested) }
            } }
        }
        if(handoff==null)return false
        if((event.actionMasked==MotionEvent.ACTION_POINTER_UP || event.actionMasked==MotionEvent.ACTION_POINTER_DOWN) && event.actionIndex!=penIndex)return true
        if(event.actionMasked==MotionEvent.ACTION_CANCEL || event.flags and MotionEvent.FLAG_CANCELED!=0 || handoff.inputs.size>=256) {
            val overflow=handoff.inputs.size>=256
            cancelTextLassoHandoff()
            if(overflow)onPdfFeedback(context.getString(R.string.ink_text_lasso_retry))
            return true
        }
        if(event.actionMasked==MotionEvent.ACTION_UP || event.actionMasked==MotionEvent.ACTION_POINTER_UP)handoff.released=true
        handoff.inputs+=QueuedInput(copyTextLassoPointer(event,penIndex),config,continuation)
        return true
    }
    private fun dispatchLogicalInput(event:MotionEvent,config:PenInputConfiguration,continuation:Boolean):Boolean {
        if(appendOnlyPreview && (0 until event.pointerCount).any {
            event.getToolType(it)==MotionEvent.TOOL_TYPE_ERASER ||
                (event.getToolType(it)==MotionEvent.TOOL_TYPE_STYLUS && !config.tool.drawsInk)
        }) return true
        if(deferTextLasso(event,config,continuation))return true
        if(eraserGesture?.finished==true || awaitingEraserPage!=null || selection.isCommitting ||
            (!replayingInput && deferredInput.isNotEmpty()) || (!config.tool.drawsInk && waitingForPen())) {
            deferredInput.addLast(QueuedInput(MotionEvent.obtain(event),config,continuation));return true
        }
        val previous=processingInput;val oldContinuation=continuingInput
        processingInput=config;continuingInput=continuation
        selection.settings=config.lasso;pdfText.enabled=config.tool==InkTool.WRITING
        return try { dispatchCanvasTouchEvent(event) } finally { processingInput=previous;continuingInput=oldContinuation;selection.settings=lassoSettings }
    }
    override fun dispatchKeyEvent(event:android.view.KeyEvent):Boolean {
        signalTime=event.eventTime
        return penButtons.key(event) || super.dispatchKeyEvent(event)
    }
    override fun dispatchGenericMotionEvent(event:MotionEvent):Boolean {
        if((event.actionMasked==MotionEvent.ACTION_BUTTON_PRESS || event.actionMasked==MotionEvent.ACTION_BUTTON_RELEASE) &&
            (0 until event.pointerCount).any { event.getToolType(it)==MotionEvent.TOOL_TYPE_STYLUS || event.getToolType(it)==MotionEvent.TOOL_TYPE_ERASER }) {
            signalTime=event.eventTime;penButtons.motion(event);return true
        }
        return super.dispatchGenericMotionEvent(event)
    }

    private fun dispatchCanvasTouchEvent(event: MotionEvent): Boolean {
        if (eraserGesture?.finished == true || awaitingEraserPage != null || selection.isCommitting) {
            deferredInput.addLast(QueuedInput(MotionEvent.obtain(event),inputConfiguration(),false))
            return true
        }
        touchDiagnostics.record(event)
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            clearHoverPreview()
            parent?.requestDisallowInterceptTouchEvent(true)
        }
        if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) {
            parent?.requestDisallowInterceptTouchEvent(false)
        }
        val actionToolType = event.getToolType(event.actionIndex)
        fingerFilter.onTouchEvent(event, penActive = activeMode != null || selection.penActive || pasteHold.isActive || pdfText.penActive || frameGesture.isActive || writingOverlay.penActive || textToolGesture.penActive || textLassoHandoff?.released==false)
        val containsPen=(0 until event.pointerCount).any { event.getToolType(it)==MotionEvent.TOOL_TYPE_STYLUS || event.getToolType(it)==MotionEvent.TOOL_TYPE_ERASER }
        if (effectiveTool == InkTool.IMAGE && containsPen && textDraft == null &&
            !(actionToolType == MotionEvent.TOOL_TYPE_ERASER && processingInput?.nativeEraser == true)) {
            if (selection.penActive || (event.actionMasked == MotionEvent.ACTION_DOWN && selection.owns(event.x, event.y))) {
                selection.handlePen(event, false)
            } else {
                if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                    selection.dismissSelection()
                    onMenuDismissRequested()
                    imageAt(event.x, event.y)?.let {
                        selection.beginBody(event, true, it.id, editOnTap = false)
                        return true
                    }
                }
                frameGesture.handle(event)
            }
            return true
        }
        if(effectiveTool==InkTool.WRITING && containsPen) {
            if(textDraft==null) {
                if(selection.penActive || selection.owns(event.getX(event.actionIndex),event.getY(event.actionIndex))) {
                    selection.handlePen(event,false,editOnTap=true);return true
                }
                if(event.actionMasked==MotionEvent.ACTION_DOWN)textAt(event.x,event.y)?.let {
                    selection.beginBody(event,true,it.id);return true
                }
            }
            if(textDraft!=null && writingOverlay.owns(event))writingOverlay.handle(event)
            else if(!textToolGesture.handle(event,true,textDraft!=null || textAt(event.x,event.y)==null)) {
                if(textDraft!=null)writingOverlay.handle(event) else frameGesture.handle(event)
            }
            return true
        }
        if(textDraft!=null)return true
        if(!appendOnlyPreview && !continuingInput && pasteHold.onEvent(event,effectiveTool.drawsInk || effectiveTool==InkTool.LASSO)) return true
        val selected=selection.ids.isNotEmpty()
        if (activeMode == null && (!continuingInput || effectiveTool==InkTool.LASSO) &&
            !(processingInput?.shortcut==true && (effectiveTool==InkTool.STROKE_ERASER || effectiveTool==InkTool.REGULAR_ERASER)) &&
            selection.handlePen(event, effectiveTool == InkTool.LASSO, allowEraser=processingInput?.nativeEraser==false,
                forceLasso=(continuingInput || processingInput?.shortcut==true) && effectiveTool==InkTool.LASSO)) {
            if (actionToolType == MotionEvent.TOOL_TYPE_STYLUS &&
                (event.actionMasked == MotionEvent.ACTION_DOWN || event.actionMasked == MotionEvent.ACTION_POINTER_DOWN)) {
                onMenuDismissRequested(); undoDetector.reset(); cancelFingerNavigation(event)
            }
            return true
        }
        if (activeMode == null &&
            (event.actionMasked == MotionEvent.ACTION_DOWN ||
                event.actionMasked == MotionEvent.ACTION_POINTER_DOWN) &&
            (actionToolType == MotionEvent.TOOL_TYPE_STYLUS ||
                actionToolType == MotionEvent.TOOL_TYPE_ERASER)
        ) {
            outsideFingerTap.reset()
            undoDetector.reset()
            cancelFingerNavigation(event)
            onMenuDismissRequested()
            motionPredictor.record(event)
            val dismissed=selected || (continuous!=null && selectionBeforePageSwitch)
            selectionBeforePageSwitch=false
            return startInteraction(event, dismissed && !continuingInput)
        }
        if (activeMode == null) return true
        // Separate pen/touch devices can reuse the same pointer IDs. An unrelated touch
        // cancellation or UP must not finish or cancel the active pen/eraser operation.
        if (event.deviceId != activeDeviceId) return true
        val activeIndex = event.findPointerIndex(activePointerId)
        val activeType = if (activeIndex >= 0) event.getToolType(activeIndex) else MotionEvent.TOOL_TYPE_UNKNOWN
        if (event.actionMasked != MotionEvent.ACTION_CANCEL &&
            activeType != MotionEvent.TOOL_TYPE_STYLUS && activeType != MotionEvent.TOOL_TYPE_ERASER
        ) return true
        if(dismissalTap && !dismissalRegion.contains(event,activeIndex) { _,_ -> true })dismissalTap=false
        if (activeMode != null) motionPredictor.record(event)
        return when (event.actionMasked) {
            MotionEvent.ACTION_MOVE -> updateInteraction(event)
            MotionEvent.ACTION_UP -> finishInteraction(event)
            MotionEvent.ACTION_POINTER_UP -> handlePointerUp(event)
            MotionEvent.ACTION_CANCEL -> {
                cancelInteraction(event)
                true
            }
            else -> activeMode != null
        }
    }

    override fun dispatchHoverEvent(event: MotionEvent): Boolean {
        signalTime=event.eventTime
        if(hasWindowFocus() && textDraft==null && effectiveTool!=InkTool.WRITING)requestFocus()
        penButtons.motion(event)
        val pointerIndex = event.actionIndex
        val toolType = if (pointerIndex in 0 until event.pointerCount) {
            event.getToolType(pointerIndex)
        } else {
            MotionEvent.TOOL_TYPE_UNKNOWN
        }
        if (toolType != MotionEvent.TOOL_TYPE_STYLUS &&
            toolType != MotionEvent.TOOL_TYPE_ERASER
        ) {
            if (event.actionMasked == MotionEvent.ACTION_HOVER_EXIT) clearHoverPreview()
            return super.dispatchHoverEvent(event)
        }
        when (event.actionMasked) {
            MotionEvent.ACTION_HOVER_ENTER,
            MotionEvent.ACTION_HOVER_MOVE,
            -> {
                hoverX = event.getX(pointerIndex)
                hoverY = event.getY(pointerIndex)
                hoverToolType = toolType
                isStylusHoverActive = true
                refreshHoverPreview()
            }
            MotionEvent.ACTION_HOVER_EXIT,
            MotionEvent.ACTION_CANCEL,
            -> { clearHoverPreview();if(!penContacts.isInContact) { shortcutRouter.releaseHolds();penButtons.reset();publishShortcut() } }
        }
        return true
    }

    override fun onStrokesFinished(strokes: Map<InProgressStrokeId, Stroke>) {
        strokes.forEach { (id, stroke) ->
            val sourcePageId = strokePages.remove(id)
            if(sourcePageId==null) { pendingPenCompletion.remove(id);return@forEach }
            val captured = stroke.toCapturedStroke().copy(pageId = sourcePageId)
            val publication=sourcePageId to captured.samples
            if(page?.id==sourcePageId)pendingPenPublication+=publication
            val accepted=onStrokeCompleted(captured)
            pendingPenCompletion.remove(id)
            // The completion callback can publish synchronously. Never overlay
            // that stroke a second time on the freshly committed page.
            val current=page
            if (accepted && current?.id==sourcePageId && !pageContainsCapture(current,captured.samples)) {
                committedView.addPendingStroke(stroke,captured.samples)
            } else pendingPenPublication.removeAll { it.second===captured.samples }
        }
        inProgressView.removeFinishedStrokes(strokes.keys)
        resumeDeferredInput()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (workerDetached) {
            eraserWorker = EraserWorker()
            selection.attach()
            inProgressView.addFinishedStrokesListener(this)
            workerDetached = false
            page?.let(eraserWorker::prepare)
        }
    }
    private var workerDetached = false

    override fun onDetachedFromWindow() {
        patternedPen.clear()
        cancelPageEditHandoff();clearPassive();stopEdgeScroll()
        cancelTextLassoHandoff()
        textToolGesture.cancel();pdfText.cancel()
        penContacts.reset();shortcutRouter.releaseHolds();penButtons.reset();publishShortcut()
        undoDetector.reset()
        outsideFingerTap.reset()
        fingerFilter.reset()
        cancelFingerNavigation()
        gestureViewport = null
        cancelInteraction(null)
        pasteHold.cancel()
        selection.cancel()
        clearHoverPreview()
        twoFingerPanTracker.cancel()
        inProgressView.removeFinishedStrokesListener(this)
        eraserWorker.close()
        selection.detach()
        workerDetached = true
        recycleDeferredInput()
        removeCallbacks(eraserFrame)
        eraserFrameScheduled = false
        super.onDetachedFromWindow()
    }

    private fun startInteraction(event: MotionEvent, dismissedSelection:Boolean): Boolean {
        val pointerIndex = event.actionIndex
        val toolType = event.getToolType(pointerIndex)
        if (toolType != MotionEvent.TOOL_TYPE_STYLUS && toolType != MotionEvent.TOOL_TYPE_ERASER) {
            return false
        }
        if (page == null || !mapToDocument(event.getX(pointerIndex), event.getY(pointerIndex))) {
            return false
        }

        requestFocus()
        activePointerId = event.getPointerId(pointerIndex)
        activeDeviceId = event.deviceId
        clearHoverPreview()
        requestUnbufferedDispatch(event)
        val config=processingInput ?: inputConfiguration()
        val nativeEraser=toolType==MotionEvent.TOOL_TYPE_ERASER && config.nativeEraser
        return if (effectiveTool == InkTool.STROKE_ERASER || effectiveTool == InkTool.REGULAR_ERASER || nativeEraser) {
            activeRegularEraser = effectiveTool == InkTool.REGULAR_ERASER || (nativeEraser && eraserTool == InkTool.REGULAR_ERASER)
            activeEraserRadius = if(nativeEraser)config.nativeEraserRadius else config.eraserRadius
            activeMode = ActiveMode.ERASER
            val sourcePage = requireNotNull(page)
            lateinit var gesture: EraserWorker.Gesture
            gesture = eraserWorker.begin(sourcePage, activeRegularEraser, activeEraserRadius,
                onPreview = { preview ->
                    if (eraserGesture === gesture && page === sourcePage) {
                        pendingPreview = preview; scheduleEraserFrame()
                    }
                }, onFinished = { preview ->
                    if (eraserGesture === gesture && page === sourcePage) {
                        pendingPreview = null
                        committedView.setEraserPreview(preview)
                        committingEraser = true
                        val accepted = try {
                            android.os.Trace.beginSection("Eraser.commit")
                            when {
                                preview.nativeReplacements.isNotEmpty() || sourcePage.layers.size>1 -> {
                                    val ids=preview.replacements.keys+preview.hidden+preview.nativeReplacements.keys
                                    val expected=sourcePage.layers.flatMap { it.elements }.filter { it.id in ids }.associateBy { it.id }
                                    val replacements=expected.mapValues { (id,_) -> preview.nativeReplacements[id] ?: preview.replacements[id] ?: emptyList() }
                                    onElementsErased(ElementErase(sourcePage.id,expected,replacements))
                                }
                                preview.replacements.isNotEmpty() -> (onPageStrokePartsErased?.invoke(sourcePage.id,preview.replacements) ?: onStrokePartsErased(preview.replacements))
                                preview.hidden.isNotEmpty() -> (onPageStrokesErased?.invoke(sourcePage.id,preview.hidden) ?: onStrokesErased(preview.hidden))
                                else -> false
                            }
                        } finally { android.os.Trace.endSection(); committingEraser = false }
                        eraserGesture = null
                        if (accepted && page === sourcePage) awaitingEraserPage = sourcePage
                        else {
                            if (!accepted) committedView.setEraserPreview(EraserPreview(emptySet(), emptyMap(), emptyMap()))
                            resumeDeferredInput()
                        }
                    }
                })
            eraserGesture = gesture
            scheduleEraserFrame()
            previousEraserX = mappedPoint[0]
            previousEraserY = mappedPoint[1]
            eraseSegment(previousEraserX, previousEraserY, previousEraserX, previousEraserY)
            true
        } else {
            activeMode = ActiveMode.PEN
            // Capture from DOWN so a real stroke never loses its first samples.
            dismissalTap=dismissedSelection
            if(dismissalTap)dismissalRegion.start(event,pointerIndex)
            if (config.tip != StrokeTip.PRESSURE ||
                config.pattern.style != com.andyvale.notetaking.core.document.LineStyle.CONTINUOUS ||
                config.penMode == com.andyvale.notetaking.core.document.PenMode.MAGIC) {
                val brush=config.brush ?: penBrush
                patternedPen.start(event,pointerIndex,com.andyvale.notetaking.core.document.InkBrush(
                    com.andyvale.notetaking.core.document.InkBrushFamily.PRESSURE_PEN,brush.colorIntArgb.toLong() and 0xffffffffL,brush.size,brush.epsilon),
                    config.pattern,requireNotNull(page).id,viewToDocument,config.penMode,config.tip)
                return true
            }
            activeStrokeId = inProgressView.startStroke(
                event,
                activePointerId,
                config.brush ?: penBrush,
                Matrix(viewToDocument),
                Matrix(),
            ).also { strokePages[it] = requireNotNull(page).id }
            true
        }
    }

    private fun updateInteraction(event: MotionEvent): Boolean {
        val mode = activeMode ?: return false
        val pointerIndex = event.findPointerIndex(activePointerId)
        if (pointerIndex < 0) {
            cancelInteraction(event)
            return true
        }
        when (mode) {
            ActiveMode.PEN -> {
                if(patternedPen.isCapturing) { patternedPen.append(event,pointerIndex);return true }
                val strokeId = activeStrokeId ?: return true
                val predicted = motionPredictor.predict()
                try {
                    inProgressView.addToStroke(event, activePointerId, strokeId, predicted)
                } finally {
                    predicted?.recycle()
                }
            }
            ActiveMode.ERASER -> updateEraser(event, pointerIndex)
        }
        return true
    }

    private fun finishInteraction(event: MotionEvent): Boolean {
        val mode = activeMode ?: return false
        if (event.flags and MotionEvent.FLAG_CANCELED != 0) {
            cancelInteraction(event)
            return true
        }
        when (mode) {
            ActiveMode.PEN -> {
                if(dismissalTap)cancelProvisionalPen(event)
                else if(patternedPen.isCapturing) {
                    val index=event.findPointerIndex(activePointerId)
                    if(index>=0)patternedPen.finish(event,index)?.let { captured ->
                        val publication=requireNotNull(captured.pageId) to captured.samples
                        pendingPenPublication+=publication
                        val accepted=onStrokeCompleted(captured)
                        if(!accepted)patternedPen.reject(captured.samples)
                        if(!accepted || page?.let { it.id!=captured.pageId || pageContainsCapture(it,captured.samples) }==true)
                            pendingPenPublication.removeAll { it.second===captured.samples }
                    } else patternedPen.cancel()
                } else activeStrokeId?.let { strokeId ->
                    pendingPenCompletion+=strokeId
                    inProgressView.finishStroke(event, activePointerId, strokeId)
                }
            }
            ActiveMode.ERASER -> {
                val pointerIndex = event.findPointerIndex(activePointerId)
                if (pointerIndex >= 0) updateEraser(event, pointerIndex)
                eraserGesture?.finish()
            }
        }
        clearInteractionState()
        return true
    }

    private fun handlePointerUp(event: MotionEvent): Boolean {
        if (event.getPointerId(event.actionIndex) != activePointerId) return activeMode != null
        val canceled = (event.flags and MotionEvent.FLAG_CANCELED) == MotionEvent.FLAG_CANCELED
        return if (canceled) {
            cancelInteraction(event)
            true
        } else {
            finishInteraction(event)
        }
    }

    private fun cancelProvisionalPen(event: MotionEvent?) {
        patternedPen.cancel()
        activeStrokeId?.let { strokeId ->
            strokePages.remove(strokeId)
            inProgressView.cancelStroke(strokeId, event)
        }
    }

    private fun cancelInteraction(event: MotionEvent?) {
        cancelProvisionalPen(event)
        if (!committingEraser) {
            eraserGesture?.cancel(); eraserGesture = null; pendingPreview = null
            awaitingEraserPage = null
            recycleDeferredInput()
        }
        committedView.setEraserPreview(EraserPreview(emptySet(), emptyMap(), emptyMap()))
        clearInteractionState()
    }

    private fun clearInteractionState() {
        activePointerId = MotionEvent.INVALID_POINTER_ID
        activeDeviceId = null
        activeStrokeId = null
        activeMode = null
        dismissalTap=false
        reportInputActivity()
    }

    private fun updateEraser(event: MotionEvent, pointerIndex: Int) {
        for (historyIndex in 0 until event.historySize) {
            if (mapToDocument(
                    event.getHistoricalX(pointerIndex, historyIndex),
                    event.getHistoricalY(pointerIndex, historyIndex),
                )
            ) {
                eraseSegment(previousEraserX, previousEraserY, mappedPoint[0], mappedPoint[1])
                previousEraserX = mappedPoint[0]
                previousEraserY = mappedPoint[1]
            }
        }
        if (mapToDocument(event.getX(pointerIndex), event.getY(pointerIndex))) {
            eraseSegment(previousEraserX, previousEraserY, mappedPoint[0], mappedPoint[1])
            previousEraserX = mappedPoint[0]
            previousEraserY = mappedPoint[1]
        }
    }

    private fun eraseSegment(fromX: Float, fromY: Float, toX: Float, toY: Float) {
        eraserGesture?.add(listOf(EraserSweep(fromX, fromY, toX, toY)))
    }

    private fun mapToDocument(viewX: Float, viewY: Float): Boolean {
        val currentPage = page ?: return false
        mappedPoint[0] = viewX
        mappedPoint[1] = viewY
        viewToDocument.mapPoints(mappedPoint)
        return mappedPoint[0] in 0f..currentPage.widthPoints &&
            mappedPoint[1] in 0f..currentPage.heightPoints
    }

    private fun updateTransforms(width: Int, height: Int) {
        if (width <= 0 || height <= 0) return
        continuous?.let { viewport ->
            viewport.update(stackPages, width, height)
            pendingNavigationPageId?.let { target ->
                pendingNavigationPageId = null
                if (viewport.page(target) != null) {
                    viewport.jump(target)
                    viewportPageId = target
                    centerSelectionPending = false
                }
            }
            // Report demand even when the first page is still loading or failed.
            // A pen retry uses the visible IDs to decide what to prepare.
            updateStackDrawing()
            val currentPage = page ?: return
            stackMatrix(currentPage.id)?.let(documentToView::set)
            documentToView.invert(viewToDocument)
            if (imageFrame != null) projectFrame()
            inProgressView.motionEventToViewTransform=Matrix()
            committedView.extendSelectionPreview=true
            committedView.setTransform(currentPage,documentToView)
            selection.setTransform(documentToView);patternedPen.setTransform(documentToView);pdfText.setTransform(documentToView);writingOverlay.setTransform(documentToView)
            refreshHoverPreview()
            return
        }
        val currentPage = page ?: return
        committedView.extendSelectionPreview=false
        val margin = PAGE_MARGIN_DP * resources.displayMetrics.density
        val availableWidth = (width - margin * 2f).coerceAtLeast(1f)
        val availableHeight = (height - margin * 2f).coerceAtLeast(1f)
        val oldLeft=baseLeft+viewportPanX;val oldTop=baseTop+viewportPanY
        val pageSizeChanged=fitPageWidth!=currentPage.widthPoints || fitPageHeight!=currentPage.heightPoints
        val heightOnly=fitWidth==width && fitHeight!=height && !pageSizeChanged
        if(fitWidth!=width || fitWidth==0 || pageSizeChanged)baseScale=minOf(availableWidth/currentPage.widthPoints,availableHeight/currentPage.heightPoints)
        fitWidth=width;fitHeight=height;fitPageWidth=currentPage.widthPoints;fitPageHeight=currentPage.heightPoints
        val fittedWidth = currentPage.widthPoints * baseScale
        val fittedHeight = currentPage.heightPoints * baseScale
        baseLeft = (width - fittedWidth) / 2f
        baseTop = (height - fittedHeight) / 2f
        if(heightOnly) { viewportPanX=oldLeft-baseLeft;viewportPanY=oldTop-baseTop }
        if(textDraft==null && effectiveTool!=InkTool.WRITING && !heightOnly)constrainViewport(currentPage, width, height)
        val scale = baseScale * viewportScale
        documentToView.setValues(
            floatArrayOf(
                scale,
                0f,
                baseLeft + viewportPanX,
                0f,
                scale,
                baseTop + viewportPanY,
                0f,
                0f,
                1f,
            ),
        )
        if (imageFrame != null) projectFrame()
        check(documentToView.invert(viewToDocument)) { "Page transform must be invertible." }
        inProgressView.motionEventToViewTransform = Matrix()
        committedView.setTransform(currentPage, documentToView)
        selection.setTransform(documentToView)
        patternedPen.setTransform(documentToView)
        pdfText.setTransform(documentToView)
        writingOverlay.setTransform(documentToView)
        refreshHoverPreview()
    }

    private fun constrainViewport(page: NotePage, width: Int, height: Int) {
        if(continuous!=null)return
        if (width <= 0 || height <= 0) return
        val margin = PAGE_MARGIN_DP * resources.displayMetrics.density
        val scaledWidth = page.widthPoints * baseScale * viewportScale
        val scaledHeight = page.heightPoints * baseScale * viewportScale
        viewportPanX = viewportPanX.constrainToViewport(
            pageStart = baseLeft,
            scaledPageSize = scaledWidth,
            viewportSize = width.toFloat(),
            margin = margin,
        )
        viewportPanY = viewportPanY.constrainToViewport(
            pageStart = baseTop,
            scaledPageSize = scaledHeight,
            viewportSize = height.toFloat(),
            margin = margin,
        )
    }

    private enum class WritingFingerRoute { FIELD, SELECTION, OUTSIDE, VIEWPORT }
    private var writingFingerRoute:WritingFingerRoute?=null

    /** Capture the initial owner; never reinterpret a surviving navigation finger as a tap. */
    private fun handleWritingFingerEvent(event:MotionEvent,allowTap:Boolean) {
        if(event.actionMasked==MotionEvent.ACTION_DOWN) {
            gestureViewport=floatArrayOf(viewportScale,viewportPanX,viewportPanY);stackGesture=continuous?.snapshot()
            outsideFingerTap.reset()
            writingFingerRoute=when {
                !allowTap -> WritingFingerRoute.VIEWPORT // Restart after a rejected/canceled contact.
                textDraft!=null && writingOverlay.owns(event) -> WritingFingerRoute.FIELD
                textDraft==null && (selection.owns(event.x,event.y) || textAt(event.x,event.y)!=null) -> WritingFingerRoute.SELECTION
                else -> WritingFingerRoute.OUTSIDE
            }
            if(writingFingerRoute==WritingFingerRoute.FIELD || writingFingerRoute==WritingFingerRoute.SELECTION)textToolGesture.cancel()
            if(writingFingerRoute==WritingFingerRoute.SELECTION && !selection.owns(event.x,event.y)) {
                textAt(event.x,event.y)?.let { selection.beginBody(event,false,it.id) }
            }
            writingOverlay.viewportGestureActive=writingFingerRoute==WritingFingerRoute.VIEWPORT
            // The detectors need DOWN even if the first finger belongs to the field.
            handlePageNavigation(event,allowTap && textDraft==null)
        }
        if(event.pointerCount>1) {
            if(writingFingerRoute!=WritingFingerRoute.VIEWPORT)writingOverlay.cancelContact()
            selection.cancelFinger()
            textToolGesture.cancel(onlyFinger=true);pdfText.cancel();outsideFingerTap.reset();writingFingerRoute=WritingFingerRoute.VIEWPORT
            onMenuDismissRequested()
            writingOverlay.viewportGestureActive=true
        }
        when(writingFingerRoute) {
            WritingFingerRoute.FIELD -> writingOverlay.handle(event)
            WritingFingerRoute.SELECTION -> selection.handleFinger(event,editOnTap=true)
            WritingFingerRoute.OUTSIDE -> {
                if(!textToolGesture.handle(event,false,textAt(event.x,event.y)==null)) {
                    outsideFingerTap.onTouchEvent(event)
                }
            }
            WritingFingerRoute.VIEWPORT -> if(event.actionMasked!=MotionEvent.ACTION_DOWN) {
                handlePageNavigation(event,allowTap && textDraft==null)
            }
            null -> Unit
        }
        if(event.actionMasked==MotionEvent.ACTION_UP || event.actionMasked==MotionEvent.ACTION_CANCEL) {
            if(writingFingerRoute!=WritingFingerRoute.VIEWPORT) {
                handlePageNavigation(event,allowTap && textDraft==null)
            }
            writingFingerRoute=null;writingOverlay.viewportGestureActive=false;gestureViewport=null
        }
    }

    private fun handleFingerEvent(event: MotionEvent, allowUndo: Boolean) {
        // This callback sees only contacts admitted by the shared palm filter.
        if(pagePublicationPending || interruptedByPublication) {
            if(allowUndo && textDraft==null)undoDetector.onTouchEvent(event) else undoDetector.reset()
            return
        }
        if(!appendOnlyPreview && continuous!=null && textDraft==null && event.actionMasked==MotionEvent.ACTION_DOWN &&
            (effectiveTool==InkTool.WRITING || effectiveTool==InkTool.IMAGE) && !selection.owns(event.x,event.y)) {
            val target=continuous?.hit(event.x,event.y)
            if(target!=null && target!=page?.id) {
                preserveFilteredContact=true
                try { if(onActivatePage(target)) { viewportPageId=target;onEditingPageChanged(target) } }
                finally { preserveFilteredContact=false }
            }
        }
        if(!appendOnlyPreview && (textDraft!=null || effectiveTool==InkTool.WRITING)) { handleWritingFingerEvent(event,allowUndo);return }
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            gestureViewport = floatArrayOf(viewportScale, viewportPanX, viewportPanY);stackGesture=continuous?.snapshot()
        }

        // The first finger can be over a selection. Keep the initial DOWN and
        // motion history so a second finger can take over without losing a tap.
        val selectionContact=!appendOnlyPreview && selection.handleFinger(event)
        if (!appendOnlyPreview && allowUndo && !selectionContact) outsideFingerTap.onTouchEvent(event) else outsideFingerTap.reset()
        handlePageNavigation(event,allowUndo)
        if (event.actionMasked == MotionEvent.ACTION_UP) gestureViewport = null
    }

    /** Shared page gesture policy for every tool; field/lasso controls arbitrate before this. */
    private fun handlePageNavigation(event:MotionEvent,allowUndo:Boolean) {
        if (!allowUndo) undoDetector.reset()
        if (allowUndo && undoDetector.onTouchEvent(event)) {
            cancelFingerNavigation(event)
            restoreGestureViewport()
        } else if (event.pointerCount <= 2) {
            scaleGestureDetector.onTouchEvent(event)
            twoFingerPanTracker.onTouchEvent(event, scaleGestureDetector.isInProgress)
        } else {
            cancelFingerNavigation(event)
            restoreGestureViewport()
        }
    }

    private fun restoreGestureViewport() {
        val previous = gestureViewport ?: return
        stackGesture?.let { continuous?.restore(it) }
        viewportScale = previous[0]
        viewportPanX = previous[1]
        viewportPanY = previous[2]
        updateTransforms(width, height)
    }

    private fun cancelFingerNavigation(event: MotionEvent? = null) {
        val cancelEvent = if (event != null) MotionEvent.obtain(event)
            else MotionEvent.obtain(0, 0, MotionEvent.ACTION_CANCEL, 0f, 0f, 0)
        try {
            cancelEvent.action = MotionEvent.ACTION_CANCEL
            scaleGestureDetector.onTouchEvent(cancelEvent)
        } finally {
            cancelEvent.recycle()
        }
        twoFingerPanTracker.cancel()
    }

    private fun resetViewport() {
        viewportScale = 1f
        fitWidth=0;fitHeight=0
        viewportPanX = 0f
        viewportPanY = 0f
    }

    private fun createPenBrush(size: PenSize): Brush = PressurePenBrush.create(
        sizePoints = size.points,
        colorArgb = penColorArgb,
        epsilonPoints = PEN_EPSILON_POINTS,
    )

    private fun refreshHoverPreview() {
        if (!isStylusHoverActive || effectiveTool == InkTool.LASSO || !mapToDocument(hoverX, hoverY)) {
            hoverPreviewView.hide()
            return
        }
        val documentScale = continuous?.scale?.toFloat() ?: (baseScale * viewportScale)
        if(effectiveTool==InkTool.WRITING || effectiveTool==InkTool.IMAGE) { hoverPreviewView.showCross(hoverX,hoverY);return }
        if ((hoverToolType == MotionEvent.TOOL_TYPE_ERASER && inputConfiguration().nativeEraser) || effectiveTool == InkTool.STROKE_ERASER || effectiveTool == InkTool.REGULAR_ERASER) {
            hoverPreviewView.showEraser(
                x = hoverX,
                y = hoverY,
                radius = (if (effectiveTool == InkTool.REGULAR_ERASER || (effectiveTool.drawsInk && eraserTool == InkTool.REGULAR_ERASER)) regularEraserSize else eraserSize).radiusPoints * documentScale,
            )
        } else {
            hoverPreviewView.showPen(
                x = hoverX,
                y = hoverY,
                radius = (if (effectiveTool == InkTool.HIGHLIGHTER) highlighterBrush.size else penSize.points) * documentScale / 2f,
                color = if (effectiveTool == InkTool.HIGHLIGHTER) writingOptions.highlighterArgb else penColorArgb,
            )
        }
    }

    private fun clearHoverPreview() {
        isStylusHoverActive = false
        hoverToolType = MotionEvent.TOOL_TYPE_UNKNOWN
        hoverPreviewView.hide()
    }

    private enum class ActiveMode {
        PEN,
        ERASER,
    }

    private companion object {
        // Physical geometry tolerance, retained in each newly captured brush. Existing
        // strokes reconstruct with their own saved epsilon, including 0.1 pt.
        const val PEN_EPSILON_POINTS = 0.01f
        const val PAGE_MARGIN_DP = 12f
        const val MIN_VIEWPORT_SCALE = 1f
        const val MAX_VIEWPORT_SCALE = 5f
    }
}

private class HoverPreviewView(context: Context) : View(context) {
    private val previewPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var cross=false
    private var centerX = 0f
    private var centerY = 0f
    var radius = 0f
        private set
    var isEraser = false
        private set
    var isPreviewVisible = false
        private set

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    fun showCross(x:Float,y:Float) {
        centerX=x;centerY=y;cross=true;isPreviewVisible=true;previewPaint.color=Color.DKGRAY
        previewPaint.strokeWidth=2*resources.displayMetrics.density;invalidate()
    }
    fun showPen(x: Float, y: Float, radius: Float, color: Int) {
        cross=false
        centerX = x
        centerY = y
        this.radius = radius
        isEraser = false
        isPreviewVisible = true
        previewPaint.color = color
        previewPaint.style = Paint.Style.FILL
        invalidate()
    }

    fun showEraser(x: Float, y: Float, radius: Float) {
        cross=false
        centerX = x
        centerY = y
        this.radius = radius
        isEraser = true
        isPreviewVisible = true
        previewPaint.color = Color.DKGRAY
        previewPaint.style = Paint.Style.STROKE
        previewPaint.strokeWidth = resources.displayMetrics.density.coerceAtLeast(1f)
        invalidate()
    }

    fun hide() {
        if (!isPreviewVisible) return
        isPreviewVisible = false
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        android.os.Trace.beginSection("Ink.hoverDraw")
        try {
        super.onDraw(canvas)
        if(isPreviewVisible && cross) {
            val size=8*resources.displayMetrics.density
            canvas.drawLine(centerX-size,centerY,centerX+size,centerY,previewPaint)
            canvas.drawLine(centerX,centerY-size,centerX,centerY+size,previewPaint)
        } else if (isPreviewVisible) canvas.drawCircle(centerX, centerY, radius, previewPaint)

        } finally { android.os.Trace.endSection() }
    }
}

private fun Float.constrainToViewport(
    pageStart: Float,
    scaledPageSize: Float,
    viewportSize: Float,
    margin: Float,
): Float {
    val alignStart = margin - pageStart
    val alignEnd = viewportSize - margin - scaledPageSize - pageStart
    return coerceIn(minOf(alignStart, alignEnd), maxOf(alignStart, alignEnd))
}

private class TwoFingerPanTracker(
    viewConfiguration: ViewConfiguration,
    private val onPan: (deltaX: Float, deltaY: Float) -> Unit,
) {
    private val touchSlopSquared = viewConfiguration.scaledTouchSlop.toFloat().let { it * it }
    private var startFocusX = 0f
    private var startFocusY = 0f
    private var lastFocusX = 0f
    private var lastFocusY = 0f
    private var trackedPointerCount = 0
    private var isPanning = false

    fun onTouchEvent(event: MotionEvent, scalingInProgress: Boolean) {
        when (event.actionMasked) {
            MotionEvent.ACTION_POINTER_DOWN -> if (event.pointerCount == 2) {
                startTracking(event)
            } else {
                cancel()
            }
            MotionEvent.ACTION_MOVE -> if (event.pointerCount == 2) {
                if (trackedPointerCount != event.pointerCount) {
                    startTracking(event)
                    return
                }
                val focusX = event.pointerFocusX()
                val focusY = event.pointerFocusY()
                val deltaX = focusX - lastFocusX
                val deltaY = focusY - lastFocusY
                if (!isPanning) {
                    val distanceX = focusX - startFocusX
                    val distanceY = focusY - startFocusY
                    isPanning = distanceX * distanceX + distanceY * distanceY > touchSlopSquared
                }
                if (isPanning && !scalingInProgress) onPan(deltaX, deltaY)
                lastFocusX = focusX
                lastFocusY = focusY
            } else {
                cancel()
            }
            MotionEvent.ACTION_POINTER_UP,
            MotionEvent.ACTION_UP,
            MotionEvent.ACTION_CANCEL,
            -> cancel()
        }
    }

    fun cancel() {
        trackedPointerCount = 0
        isPanning = false
    }

    private fun startTracking(event: MotionEvent) {
        trackedPointerCount = event.pointerCount
        startFocusX = event.pointerFocusX()
        startFocusY = event.pointerFocusY()
        lastFocusX = startFocusX
        lastFocusY = startFocusY
        isPanning = false
    }
}

private fun MotionEvent.pointerFocusX(): Float {
    var total = 0f
    for (pointerIndex in 0 until pointerCount) total += getX(pointerIndex)
    return total / pointerCount
}

private fun MotionEvent.pointerFocusY(): Float {
    var total = 0f
    for (pointerIndex in 0 until pointerCount) total += getY(pointerIndex)
    return total / pointerCount
}

data class VisibleInkPage(val page:NotePage,val ink:PreparedInkPage,val bitmap:android.graphics.Bitmap?=null)

private class CommittedInkView(context: Context) : View(context) {
    var allowCompositingLayers=true
    var extendSelectionPreview=false
    private val canvasRenderer = CanvasStrokeRenderer.create()
    private val viewRenderer = ViewStrokeRenderer(canvasRenderer, this)
    private val pagePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private val pageBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.LTGRAY
        style = Paint.Style.STROKE
        strokeWidth = resources.displayMetrics.density
    }
    private val paperLinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = PAPER_LINE_WIDTH_POINTS
    }
    private val pageRect = RectF()
    private val documentToView = Matrix()
    private val cache = mutableMapOf<String, CachedStroke>()
    private var renderedStrokes: List<CachedStroke> = emptyList()
    private var chunks: List<RenderChunk> = emptyList()
    private sealed interface RenderItem
    private data class CachedNative(val geometry:NativeStrokeGeometry):RenderItem
    private val nativeCache=mutableMapOf<String,NativeStrokeGeometry>()
    private data class CachedGraphic(val prepared:PreparedNativeGraphic):RenderItem
    private val graphicCache=mutableMapOf<String,PreparedNativeGraphic>()
    private var nativePaper:NativePaperGeometry?=null
    private data class CachedText(val source:DocumentElement.TextElement,val prepared:com.andyvale.notetaking.engine.text.PreparedText):RenderItem
    private val textCache=mutableMapOf<String,CachedText>()
    private val textBackgroundPaint=Paint(Paint.ANTI_ALIAS_FLAG)
    private var orderedItems:List<RenderItem> = emptyList()
    var editingTextId:String?=null
    var editingGraphicId:String?=null
    val chunkCount: Int get() = chunks.size
    var recordings=0
        private set
    private val transformValues=FloatArray(9)
    private var pageScale=1f
    val selectionStrokes: List<SelectionStroke> get() = selectionSnapshot
    private var selectionSnapshot: List<SelectionStroke> = emptyList()
    private var selectionIds: Set<String> = emptySet()
    private var selectionTransform = com.andyvale.notetaking.core.document.StrokeTransform()
    private var selectionTranslation=true
    private var selectionMatrix = Matrix()
    private var selectionMeshes: Map<String,Stroke> = emptyMap()
    val selectionPreviewMeshes get()=selectionMeshes
    private var pendingSelectionEdit:SelectionEdit?=null
    private var recognizedGeometry=emptyList<NativeStrokeGeometry>()
    fun stageRecognizedGeometry(values:List<NativeStrokeGeometry>) { recognizedGeometry=values.takeLast(8) }
    fun discardSelectionEdit(edit:SelectionEdit) { if(pendingSelectionEdit===edit)pendingSelectionEdit=null }
    private fun selectionNative(page:NotePage,source:DocumentElement.NativeStroke)=pendingSelectionEdit?.takeIf { it.pageId==page.id }?.nativeStrokes?.get(source.id)?.takeIf { it.source===source }
        ?: recognizedGeometry.firstOrNull { it.source===source }
    private fun selectionGraphic(page:NotePage,source:DocumentElement.NativeGraphic)=pendingSelectionEdit?.takeIf { it.pageId==page.id }?.graphics?.get(source.id)?.takeIf { it.source===source }
    private fun selectionText(page:NotePage,source:DocumentElement.TextElement)=pendingSelectionEdit?.takeIf { it.pageId==page.id }?.texts?.get(source.id)?.takeIf { it.first===source }
    fun prepareSelectionEdit(edit: SelectionEdit) {
        // Keep uncommitted resources separate from the displayed source. Rejection or
        // navigation cannot replace a visible element with an unpublished version.
        pendingSelectionEdit=edit
        edit.replacements.forEach { (id, stroke) -> if(stroke is DocumentElement.InkStroke) {
            edit.meshes[id]?.let { preparedFragments[stroke.samples] = it to (cache[id]?.group ?: nextGroup++) }
        } }
        edit.insertions.values.forEach { inserted ->
            var group=nextGroup++
            inserted.filterIsInstance<DocumentElement.InkStroke>().forEachIndexed { index,stroke ->
                if(index>0 && index%32==0) group=nextGroup++
                edit.meshes[stroke.id]?.let { preparedFragments[stroke.samples]=it to group }
            }
        }
    }
    fun setSelectionPreview(ids: Set<String>, value: com.andyvale.notetaking.core.document.StrokeTransform) {
        if(selectionIds == ids && selectionTransform == value && selectionMeshes.isEmpty()) return
        val matrix=value.toMatrix()
        val next=if(matrix.isIdentity) emptySet() else ids
        // A whole group translating together keeps the same display list. A mixed
        // group or a shape-changing edit still needs individual stroke transforms.
        val nextTranslation=value.isTranslation
        for(chunk in chunks) {
            fun needsRecording(selected:Set<String>, translation:Boolean):Boolean {
                if(selected.isEmpty())return false
                val count=chunk.strokes.count { it.domain.id in selected }
                return count>0 && (!translation || count!=chunk.strokes.size)
            }
            if(needsRecording(selectionIds,selectionTranslation) || needsRecording(next,nextTranslation))
                chunk.dirty=true
        }
        selectionTranslation=nextTranslation
        selectionIds=next
        selectionTransform=value
        selectionMatrix=matrix
        selectionMeshes=emptyMap()
        invalidate()
    }
    fun setSelectionMeshPreview(meshes:Map<String,Stroke>) {
        val affected=(selectionIds+meshes.keys).mapNotNullTo(HashSet()) { cache[it]?.group }
        selectionTranslation=false
        selectionMeshes=meshes;selectionIds=meshes.keys;selectionMatrix.reset()
        selectionTransform=com.andyvale.notetaking.core.document.StrokeTransform()
        chunks.forEach { if(it.strokes.first().group in affected) it.dirty=true }
        invalidate()
    }
    private var nextGroup = 0
    private var pendingStrokes: List<Pair<Stroke,List<com.andyvale.notetaking.core.document.StrokeSample>>> = emptyList()
    private var partialPreview: Map<String, List<Stroke>> = emptyMap()
    private var partialNative:Map<String,List<NativeStrokeGeometry>> = emptyMap()
    private var hiddenStrokeIds: Set<String> = emptySet()
    private val cutOutlines = java.util.IdentityHashMap<List<com.andyvale.notetaking.core.document.NativePoint>, NativeStrokeGeometry>()
    private val preparedFragments = java.util.IdentityHashMap<List<com.andyvale.notetaking.core.document.StrokeSample>, Pair<Stroke, Int>>()
    var onPreviewDrawn: (() -> Unit)? = null
    var onLayerMemoryChanged:((Long)->Unit)?=null
    private var reportedLayerBytes=0L
    private var previewNeedsDraw = false
    private var page: NotePage? = null

    init {
        setBackgroundColor(Color.rgb(238, 238, 238))
        // Individual committed chunks already cache display lists. A full-view hardware
        // layer forces a costly offscreen-layer flush whenever any chunk changes.
    }

    // Resource ownership/eviction belongs to the editor coordinator. These display lists
    // share its prepared geometry; no independent page-count cache competes with that budget.
    private data class RetainedPage(
        val cache: Map<String, CachedStroke>,
        val chunks: List<RenderChunk>,
        val nextGroup: Int,
        val transform: Matrix,
        val texts: Map<String,CachedText>,
        val nativeStrokes: Map<String,NativeStrokeGeometry>,
        val graphics: Map<String,PreparedNativeGraphic>,
        val nativePaper:NativePaperGeometry?,
    )
    private val retainedPages = LinkedHashMap<String, RetainedPage>()
    private var cacheWindow=emptySet<String>()
    fun invalidateRetained(pageIds:Set<String>) {
        pageIds.forEach { id -> retainedPages.remove(id)?.chunks?.forEach { it.node.discardDisplayList() } }
    }
    fun setCacheWindow(pageIds:Set<String>) {
        if(cacheWindow==pageIds)return
        cacheWindow=pageIds
        val removed=retainedPages.keys.filter { it !in pageIds }
        removed.forEach { id -> retainedPages.remove(id)?.chunks?.forEach { it.node.discardDisplayList() } }
    }
    private fun retainedStrokes(page: NotePage): Map<String, CachedStroke> =
        if (this.page?.id == page.id) cache else retainedPages[page.id]?.cache.orEmpty()

    private fun retainCurrentPage() {
        val current = page ?: return
        val transientIds = selectionIds + hiddenStrokeIds + partialPreview.keys
        chunks.forEach { chunk -> if (chunk.strokes.any { it.domain.id in transientIds }) chunk.dirty = true }
        // Inactive pages retain display lists, never full compositing textures.
        chunks.forEach { it.node.setUseCompositingLayer(false,null);it.layer=false }
        if(current.id !in cacheWindow) {
            chunks.forEach { it.node.discardDisplayList() }
            return
        }
        retainedPages.remove(current.id)?.chunks?.forEach { it.node.discardDisplayList() }
        retainedPages[current.id] = RetainedPage(cache.toMap(), chunks, nextGroup, Matrix(documentToView),textCache.toMap(),nativeCache.toMap(),graphicCache.toMap(),nativePaper)
    }

    var preparedPage:PreparedInkPage?=null
    private fun preparedCut(page: NotePage, stroke: DocumentElement.NativeStroke): NativeStrokeGeometry? =
        if (this.page?.id != page.id) null else cutOutlines[stroke.points]?.takeIf { it.matchesFragment(stroke) }

    fun needsPreparation(page:NotePage):Boolean {
        if(page.background is PageBackground.XoppPaper && (if(this.page?.id==page.id)nativePaper else retainedPages[page.id]?.nativePaper)?.matches(page)!=true)return true
        val graphicsAvailable=if(this.page?.id==page.id)graphicCache else retainedPages[page.id]?.graphics.orEmpty()
        if(page.layers.any { layer -> layer.elements.any { it is DocumentElement.NativeGraphic && graphicsAvailable[it.id]?.source !== it && selectionGraphic(page,it)==null } })return true
        val nativeAvailable=if(this.page?.id==page.id)nativeCache else retainedPages[page.id]?.nativeStrokes.orEmpty()
        if(page.layers.any { layer -> layer.elements.any { it is DocumentElement.NativeStroke && nativeAvailable[it.id]?.source !== it && selectionNative(page,it)==null && preparedCut(page,it)==null } })return true
        val available = retainedStrokes(page)
        val availableText=if(this.page?.id==page.id)textCache else retainedPages[page.id]?.texts.orEmpty()
        if(page.layers.any { layer -> layer.elements.any { it is DocumentElement.TextElement && availableText[it.id]?.source!==it && selectionText(page,it)==null } })return true
        var strokes=0;var samples=0L
        page.layers.forEach { layer -> layer.elements.forEach { element ->
            if(element is DocumentElement.InkStroke && available[element.id]?.domain !== element) {
                // setPage consumes these exact worker meshes synchronously. Counting
                // them again would hide large selections while rebuilding the same ink.
                val staged = pendingSelectionEdit
                val prepared = this.page?.id == page.id && preparedFragments.containsKey(element.samples) &&
                    (partialPreview.isNotEmpty() || (staged?.pageId == page.id &&
                        staged.meshes[element.id] === preparedFragments[element.samples]?.first))
                if (!prepared && available[element.id]?.let { element.translationFrom(it.domain) } == null) {
                    strokes++
                    samples += element.samples.size
                    if (strokes > 32 || samples > 4096) return true
                }
            }
        } }
        return false
    }
    fun preparationSnapshot(page:NotePage):PreparedInkPage {
        val available = retainedStrokes(page)
        return PreparedInkPage(page.layers.flatMap { it.elements }
        .filterIsInstance<DocumentElement.InkStroke>().mapNotNull { domain ->
            available[domain.id]?.takeIf { it.domain===domain }?.let { domain.id to (domain to it.sdk) }
        }.toMap(), available.mapNotNull { (id,stroke) -> stroke.outline?.let { id to it } }.toMap(),
            available.mapValues { it.value.estimatedBytes },texts=(if(this.page?.id==page.id)textCache else retainedPages[page.id]?.texts.orEmpty()).mapValues { it.value.source to it.value.prepared },
            nativeStrokes=(if(this.page?.id==page.id)nativeCache else retainedPages[page.id]?.nativeStrokes.orEmpty()).toMap(),
            graphics=(if(this.page?.id==page.id)graphicCache else retainedPages[page.id]?.graphics.orEmpty()).toMap(),
            nativePaper=if(this.page?.id==page.id)nativePaper else retainedPages[page.id]?.nativePaper,
            offsets=available.mapNotNull { (id, cached) ->
                cached.offset.takeUnless { it == MeshOffset.Zero }?.let { id to it }
            }.toMap())
    }

    fun setPage(page: NotePage) {
        if (this.page?.id != page.id) {
            val restored = retainedPages.remove(page.id)
            retainCurrentPage()
            pdfBackground = null
            cache.clear()
            cache.putAll(restored?.cache.orEmpty())
            textCache.clear();textCache.putAll(restored?.texts.orEmpty())
            nativeCache.clear();nativeCache.putAll(restored?.nativeStrokes.orEmpty())
            graphicCache.clear();graphicCache.putAll(restored?.graphics.orEmpty())
            nativePaper=restored?.nativePaper
            chunks = restored?.chunks.orEmpty()
            nextGroup = restored?.nextGroup ?: 0
            documentToView.set(restored?.transform ?: Matrix())
        }
        this.page = page
        nativePaper=if(page.background is PageBackground.XoppPaper)preparedPage?.nativePaper?.takeIf { it.matches(page) }
            ?: nativePaper?.takeIf { it.matches(page) } ?: error("Imported paper must be prepared before publication.") else null
        val oldChunks = chunks.associateBy { it.strokes.first().domain.id }
        val domainStrokes = page.layers.flatMap { layer ->
            layer.elements.filterIsInstance<DocumentElement.InkStroke>()
        }
        val updatedStrokes = ArrayList<CachedStroke>(domainStrokes.size)
        var previousGroup: Int? = null
        var groupCount = 0
        for (domain in domainStrokes) {
            val cached = cache[domain.id]?.takeIf { it.domain === domain }
            val rendered = cached ?: run {
                val prepared = preparedFragments[domain.samples]
                val group = prepared?.second ?: if (previousGroup != null && groupCount < 32) previousGroup else nextGroup++
                // Undo and redo publish prior domain objects without a staged selection edit.
                if (prepared == null) cache[domain.id]?.let { old ->
                    domain.translationFrom(old.domain)?.let { move ->
                        return@run old.copy(domain = domain, offset = MeshOffset(
                            old.offset.x + move.dx, old.offset.y + move.dy
                        )).also { cache[domain.id] = it }
                    }
                }
                val ready = preparedPage?.takeIf { it.strokes[domain.id]?.first === domain }
                val sdk = prepared?.first ?: ready?.strokes?.get(domain.id)?.second ?: domain.toSdkStroke()
                val staged = pendingSelectionEdit?.takeIf {
                    prepared != null && it.replacements[domain.id] === domain && it.meshes[domain.id] === sdk
                }
                val offset = if (prepared != null) staged?.offsets?.get(domain.id) else ready?.offsets?.get(domain.id)
                val previous = cache[domain.id]?.takeIf { it.sdk === sdk }
                val outline = previous?.outline ?: ready?.takeIf { it.strokes[domain.id]?.second === sdk }?.outlines?.get(domain.id)
                CachedStroke(domain, sdk, requireNotNull(group), outline,
                    previous?.estimatedBytes ?: ready?.strokeBytes?.get(domain.id) ?: (2048L+domain.samples.size*256L),
                    offset ?: MeshOffset.Zero)
                    .also { cache[domain.id] = it }
            }
            if (rendered.group == previousGroup) groupCount++ else { previousGroup = rendered.group; groupCount = 1 }
            updatedStrokes += rendered
        }
        renderedStrokes = updatedStrokes
        val allElements=page.layers.flatMap { it.elements }
        allElements.filterIsInstance<DocumentElement.NativeGraphic>().forEach { source ->
            if(graphicCache[source.id]?.source !== source) {
                graphicCache[source.id]=preparedPage?.graphics?.get(source.id)?.takeIf { it.source === source }
                    ?: selectionGraphic(page,source)
                    ?: error("Imported graphics must be prepared before publication.")
            }
        }
        graphicCache.keys.retainAll(allElements.mapTo(hashSetOf()) { it.id })
        allElements.filterIsInstance<DocumentElement.NativeStroke>().forEach { source ->
            if(nativeCache[source.id]?.source !== source) {
                nativeCache[source.id]=preparedPage?.nativeStrokes?.get(source.id)?.takeIf { it.source === source }
                    ?: selectionNative(page,source)
                    ?: preparedCut(page,source)?.bindFragment(source)
                    ?: error("Native geometry must be prepared before publication.")
            }
        }
        nativeCache.keys.retainAll(allElements.mapTo(hashSetOf()) { it.id })
        allElements.filterIsInstance<DocumentElement.TextElement>().forEach { source ->
            if(textCache[source.id]?.source!==source) {
                val value=preparedPage?.texts?.get(source.id)?.takeIf { it.first===source }
                    ?: selectionText(page,source)
                    ?: error("Text layout must be prepared before publication.")
                textCache[source.id]=CachedText(source,value.second)
            }
        }
        textCache.keys.retainAll(allElements.mapTo(hashSetOf()) { it.id })
        selectionSnapshot = allElements.mapNotNull { source -> when(source) {
            is DocumentElement.NativeGraphic -> SelectionStroke(source,graphic=graphicCache[source.id])
            is DocumentElement.NativeStroke -> nativeCache[source.id]?.let { SelectionStroke(source,native=it) }
            is DocumentElement.InkStroke -> cache[source.id]?.let { SelectionStroke(source,it.sdk,offset=it.offset) }
            is DocumentElement.TextElement -> textCache[source.id]?.let { SelectionStroke(source,text=it.prepared) }
        } }
        val positions=allElements.mapIndexed { index,e -> e.id to index }.toMap()
        val updatedChunks = ArrayList<RenderChunk>()
        var first = 0
        while (first < renderedStrokes.size) {
            var end = first + 1
            while (end < renderedStrokes.size && end-first < 32 && renderedStrokes[end].group == renderedStrokes[first].group && positions.getValue(renderedStrokes[end].domain.id)==positions.getValue(renderedStrokes[end-1].domain.id)+1) end++
            val strokes = renderedStrokes.subList(first, end).toList()
            val previous = oldChunks[strokes.first().domain.id]
            updatedChunks += when {
                previous == null -> RenderChunk(strokes)
                previous.strokes.size == strokes.size && strokes.indices.all { previous.strokes[it] === strokes[it] } -> previous
                selectionTranslation && hiddenStrokeIds.isEmpty() && partialPreview.isEmpty() &&
                    previous.commitTranslation(strokes) -> previous
                else -> RenderChunk(strokes)
            }
            first = end
        }
        val retainedChunks = java.util.Collections.newSetFromMap(java.util.IdentityHashMap<RenderChunk, Boolean>())
        retainedChunks.addAll(updatedChunks)
        chunks.filterNot { it in retainedChunks }.forEach { it.node.discardDisplayList() }
        chunks = updatedChunks
        val firstChunks=chunks.associateBy { it.strokes.first().domain.id }
        orderedItems=allElements.mapNotNull { element -> when(element) {
            is DocumentElement.NativeGraphic -> graphicCache[element.id]?.let(::CachedGraphic)
            is DocumentElement.NativeStroke -> nativeCache[element.id]?.let(::CachedNative)
            is DocumentElement.TextElement -> textCache[element.id]
            is DocumentElement.InkStroke -> firstChunks[element.id]
        } }
        val liveIds = domainStrokes.mapTo(HashSet()) { it.id }
        cache.keys.retainAll(liveIds)
        pendingStrokes = emptyList()
        hiddenStrokeIds = emptySet()
        selectionIds = emptySet(); selectionTransform = com.andyvale.notetaking.core.document.StrokeTransform(); selectionMatrix.reset(); selectionMeshes=emptyMap()
        partialPreview = emptyMap()
        partialNative = emptyMap()
        cutOutlines.clear()
        preparedFragments.clear()
        pendingSelectionEdit?.let { edit ->
            val elements=allElements.associateBy { it.id }
            val published=edit.replacements.all { (id,value) -> if(value==null)id !in elements else elements[id]===value } &&
                edit.insertions.values.flatten().all { elements[it.id]===it }
            // An unchanged source may be republished while the accepted command is
            // still reaching the UI. Retain its handoff until consumption or supersession.
            if(edit.pageId!=page.id || published || edit.expected.any { (id,value)->elements[id]!==value })pendingSelectionEdit=null
        }
        invalidate()
    }

    fun setTransform(page: NotePage, transform: Matrix) {
        // Stack and single-page transforms are uniform scale plus translation.
        // Compare with each recording, since retained pages can return at another zoom.
        transform.getValues(transformValues)
        pageScale=transformValues[Matrix.MSCALE_X]
        documentToView.set(transform)
        val corners = floatArrayOf(0f, 0f, page.widthPoints, page.heightPoints)
        documentToView.mapPoints(corners)
        pageRect.set(corners[0], corners[1], corners[2], corners[3])
        invalidate()
    }

    fun discardPendingStroke(samples:List<com.andyvale.notetaking.core.document.StrokeSample>) {
        pendingStrokes = pendingStrokes.filterNot { it.second === samples }
        invalidate()
    }

    fun addPendingStroke(stroke: Stroke, samples:List<com.andyvale.notetaking.core.document.StrokeSample>) {
        pendingStrokes = pendingStrokes + (stroke to samples)
        invalidate()
    }

    fun setEraserPreview(preview: EraserPreview) {
        if (hiddenStrokeIds == preview.hidden && partialPreview === preview.meshes && partialNative === preview.nativeGeometry) return
        val changedIds = HashSet<String>()
        hiddenStrokeIds.forEach { if (it !in preview.hidden) changedIds += it }
        preview.hidden.forEach { if (it !in hiddenStrokeIds) changedIds += it }
        partialPreview.forEach { (id, pieces) -> if (preview.meshes[id] !== pieces) changedIds += id }
        preview.meshes.forEach { (id, pieces) -> if (partialPreview[id] !== pieces) changedIds += id }
        val changedGroups = changedIds.mapNotNullTo(HashSet()) { cache[it]?.group }
        chunks.forEach { if (it.strokes.first().group in changedGroups) it.dirty = true }
        hiddenStrokeIds = preview.hidden
        partialPreview = preview.meshes
        partialNative = preview.nativeGeometry
        cutOutlines.clear()
        preparedFragments.clear()
        preview.nativeGeometry.values.forEach { pieces ->
            pieces.forEach { cutOutlines[it.source.points] = it }
        }
        preview.replacements.forEach { (id, pieces) -> pieces.forEachIndexed { i, piece ->
            preparedFragments[piece.samples] = preview.meshes.getValue(id)[i] to (cache[id]?.group ?: nextGroup++)
        } }
        previewNeedsDraw = true
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        android.os.Trace.beginSection("Ink.committedDraw")
        try {
            super.onDraw(canvas)
            canvas.drawRect(pageRect, pagePaint)
            page?.let { currentPage ->
                canvas.withSave {
                    clipRect(pageRect)
                    concat(documentToView)
                    drawPaperBackground(this, currentPage)
                }
            }
            canvas.drawRect(pageRect, pageBorderPaint)
            canvas.withSave {
                clipRect(pageRect)
                if (isHardwareAccelerated) {
                    // Small tight layers reduce GPU/Vulkan work for unchanged ink. Bound their
                    // combined area to two viewports; widely scattered chunks stay display-list only.
                    val viewportBounds = RectF(0f,0f,width.toFloat(),height.toFloat())
                    val viewportArea = width.toLong()*height
                    var remainingLayerPixels = viewportArea*2
                    orderedItems.forEach { item ->
                        if(item is CachedGraphic) { drawGraphic(this,item);return@forEach }
                        if(item is CachedNative) { drawNative(this,item);return@forEach }
                        if(item is CachedText) { drawText(this,item);return@forEach }
                        val chunk=item as RenderChunk
                        val bounds = RectF(chunk.documentBounds)
                        val moving=selectionTranslation && selectionIds.isNotEmpty() &&
                            chunk.strokes.all { it.domain.id in selectionIds }
                        val originX=pageRect.left + if(moving) selectionTransform.tx*pageScale else 0f
                        val originY=pageRect.top + if(moving) selectionTransform.ty*pageScale else 0f
                        if(moving) selectionMatrix.mapRect(bounds)
                        else if(chunk.strokes.any { it.domain.id in selectionIds }) {
                            bounds.union(RectF(chunk.documentBounds).apply { selectionMatrix.mapRect(this) })
                            chunk.strokes.forEach { entry -> selectionMeshes[entry.domain.id]?.shape?.computeBoundingBox()?.let {
                                bounds.union(it.xMin,it.yMin,it.xMax,it.yMax)
                            } }
                        }
                        documentToView.mapRect(bounds)
                        bounds.inset(-1f,-1f)
                        // Keep small groups whole across the viewport edge. Huge groups must
                        // remain clipped so a zoomed page cannot create page-sized layers.
                        val complete = bounds.width() <= width && bounds.height() <= height
                        if (!RectF.intersects(bounds,viewportBounds)) {
                            if (chunk.layer) {
                                chunk.node.setUseCompositingLayer(false,null)
                                chunk.layer = false
                            }
                            chunk.node.discardDisplayList()
                            chunk.dirty = true
                            return@forEach
                        }
                        if (!complete) bounds.intersect(viewportBounds)
                        val left = kotlin.math.floor(bounds.left).toInt()
                        val top = kotlin.math.floor(bounds.top).toInt()
                        val right = kotlin.math.ceil(bounds.right).toInt()
                        val bottom = kotlin.math.ceil(bounds.bottom).toInt()
                        val area = (right-left).toLong()*(bottom-top)
                        val cacheLayer = allowCompositingLayers && area <= viewportArea/8 && area <= remainingLayerPixels
                        if (cacheLayer) remainingLayerPixels -= area
                        if (chunk.layer != cacheLayer) {
                            chunk.node.setUseCompositingLayer(cacheLayer,null)
                            chunk.layer = cacheLayer
                        }
                        val translateOnly = complete && chunk.complete && chunk.scale == pageScale
                        if (translateOnly && !chunk.dirty && chunk.node.hasDisplayList()) {
                            chunk.node.translationX=originX-chunk.originX
                            chunk.node.translationY=originY-chunk.originY
                        } else if (chunk.dirty || !chunk.node.hasDisplayList() || chunk.scale != pageScale ||
                            chunk.originX != originX || chunk.originY != originY ||
                            chunk.complete != complete || chunk.node.left != left || chunk.node.top != top ||
                            chunk.node.right != right || chunk.node.bottom != bottom) {
                            chunk.node.translationX=0f
                            chunk.node.translationY=0f
                            chunk.originX=originX
                            chunk.originY=originY
                            chunk.complete=complete
                            chunk.scale=pageScale
                            recordings++
                            chunk.node.setPosition(left,top,right,bottom)
                            val recording = chunk.node.beginRecording(right-left,bottom-top)
                            try {
                                recording.translate(-left.toFloat(),-top.toFloat())
                                drawStrokes(recording, chunk.strokes)
                            } finally { chunk.node.endRecording() }
                            chunk.dirty = false
                        }
                        drawRenderNode(chunk.node)
                    }
                    if (pendingStrokes.isNotEmpty()) drawStrokes(this, emptyList())
                } else {
                    orderedItems.forEach { item -> when(item) { is CachedGraphic -> drawGraphic(this,item);is CachedNative -> drawNative(this,item);is CachedText -> drawText(this,item);is RenderChunk -> drawStrokes(this,item.strokes) } }
                    if(pendingStrokes.isNotEmpty())drawStrokes(this,emptyList())
                }
            }
        } finally { android.os.Trace.endSection() }
        if(extendSelectionPreview && selectionIds.isNotEmpty())canvas.withSave {
            clipOutRect(pageRect)
            val current=page ?: return@withSave
            val outside=renderedStrokes.filter { stroke ->
                if(stroke.domain.id !in selectionIds) false
                else if(!selectionTranslation || stroke.bounds==null) true
                else {
                    val b=stroke.bounds
                    val dx=selectionTransform.tx
                    val dy=selectionTransform.ty
                    b.left+dx<0 || b.top+dy<0 || b.right+dx>current.widthPoints || b.bottom+dy>current.heightPoints
                }
            }
            if(outside.isNotEmpty())drawStrokes(this,outside)
            orderedItems.filterIsInstance<CachedText>().filter { it.source.id in selectionIds }.forEach { drawText(this,it) }
            orderedItems.filterIsInstance<CachedNative>().filter { it.geometry.source.id in selectionIds }.forEach { drawNative(this,it) }
            orderedItems.filterIsInstance<CachedGraphic>().filter { it.prepared.source.id in selectionIds }.forEach { drawGraphic(this,it) }
        }
        val layerBytes=chunks.sumOf { if(it.layer)(it.node.right-it.node.left).toLong()*(it.node.bottom-it.node.top)*4 else 0L }
        if(layerBytes!=reportedLayerBytes) {
            reportedLayerBytes=layerBytes
            post { onLayerMemoryChanged?.invoke(reportedLayerBytes) }
        }
        if (previewNeedsDraw) { previewNeedsDraw = false; onPreviewDrawn?.invoke() }
    }

    private val outlinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style=Paint.Style.FILL }

    private fun drawStrokes(canvas: Canvas, strokes: List<CachedStroke>) {
        viewRenderer.drawWithStrokes(canvas) { drawCanvas, scope ->
            drawCanvas.concat(documentToView)
            strokes.forEach { rendered ->
                if (rendered.domain.id !in hiddenStrokeIds) {
                    val pieces = partialPreview[rendered.domain.id]
                    if (rendered.domain.id in selectionIds) {
                        drawCanvas.withSave {
                            concat(selectionMatrix)
                            val preview = selectionMeshes[rendered.domain.id]
                            if (preview == null) translate(rendered.offset.x, rendered.offset.y)
                            scope.drawStroke(preview ?: rendered.sdk)
                        }
                    } else if (pieces == null) {
                        if (rendered.bounds?.let { drawCanvas.quickReject(it) } == true) return@forEach
                        val shifted = rendered.offset != MeshOffset.Zero
                        if (shifted) {
                            drawCanvas.save()
                            drawCanvas.translate(rendered.offset.x, rendered.offset.y)
                        }
                        val outline=rendered.outline
                        if(outline!=null) {
                            outlinePaint.color=rendered.domain.brush.colorArgb.toInt()
                            drawCanvas.drawPath(outline,outlinePaint)
                        } else scope.drawStroke(rendered.sdk)
                        if (shifted) drawCanvas.restore()
                    } else pieces.forEach(scope::drawStroke)
                }
            }
            // Pending wet-to-dry handoff is drawn once, outside the cached committed chunks.
            if (strokes === renderedStrokes || strokes.isEmpty()) pendingStrokes.forEach { scope.drawStroke(it.first) }
        }
    }
    private fun drawText(canvas:Canvas,item:CachedText) {
        if(item.source.id==editingTextId)return
        canvas.withSave {
            concat(documentToView)
            if(item.source.id in selectionIds)concat(selectionMatrix)
            translate(item.source.xPoints,item.source.yPoints);item.prepared.drawBox(this,item.source.widthPoints,item.source.heightPoints,item.source.backgroundArgb,textBackgroundPaint)
        }
    }
    private fun drawNative(canvas:Canvas,item:CachedNative) {
        if(item.geometry.source.id in hiddenStrokeIds)return
        canvas.withSave {
            concat(documentToView)
            if(item.geometry.source.id in selectionIds)concat(selectionMatrix)
            val pieces=partialNative[item.geometry.source.id]
            if(pieces==null) {
                if(!quickReject(item.geometry.bounds))item.geometry.draw(this)
            } else pieces.forEach { if(!quickReject(it.bounds))it.draw(this) }
        }
    }
    private fun drawGraphic(canvas:Canvas,item:CachedGraphic) {
        if(item.prepared.source.id==editingGraphicId)return
        canvas.withSave {
            concat(documentToView)
            val selected = item.prepared.source.id in selectionIds
            if (selected && item.prepared.source.kind.isImage &&
                (selectionTransform.stretchX != 1f || selectionTransform.stretchY != 1f)) {
                item.prepared.drawResized(this, selectionMatrix)
            } else {
                if (selected) concat(selectionMatrix)
                item.prepared.draw(this)
            }
        }
    }
    private class RenderChunk(strokes: List<CachedStroke>):RenderItem {
        var strokes = strokes
            private set

        // Rebase the recording to the committed page origin. A mixed group, clipped
        // recording or different mesh needs a fresh display list at the new position.
        fun commitTranslation(next: List<CachedStroke>): Boolean {
            if (dirty || !complete || !node.hasDisplayList() || strokes.size != next.size) return false
            val dx = next.first().offset.x - strokes.first().offset.x
            val dy = next.first().offset.y - strokes.first().offset.y
            for (index in next.indices) {
                val old = strokes[index]
                val new = next[index]
                if (old.sdk !== new.sdk || new.offset.x - old.offset.x != dx || new.offset.y - old.offset.y != dy)
                    return false
            }
            strokes = next
            documentBounds.offset(dx, dy)
            originX -= dx * scale
            originY -= dy * scale
            return true
        }

        val node = android.graphics.RenderNode("ink-chunk")
        var dirty = true
        var complete = false
        var scale = 0f
        var originX = 0f
        var originY = 0f
        var layer = false
        val documentBounds = RectF().apply {
            var initialized = false
            strokes.forEach { stroke ->
                // The prepared mesh already owns exact pressure-aware bounds. Do not
                // walk mapped samples and allocate point objects on the publication thread.
                stroke.bounds?.let { bounds ->
                    if (!initialized) {
                        set(bounds)
                        initialized = true
                    } else union(bounds)
                }
            }
        }
    }
    private data class CachedStroke(
        val domain: DocumentElement.InkStroke,
        val sdk: Stroke,
        val group: Int,
        val outline: android.graphics.Path? = null,
        val estimatedBytes:Long,
        val offset: MeshOffset,
    ) {
        val bounds=sdk.shape.computeBoundingBox()?.let {
            RectF(it.xMin + offset.x, it.yMin + offset.y, it.xMax + offset.x, it.yMax + offset.y)
        }
    }
    override fun onDetachedFromWindow() {
        chunks.forEach { it.node.discardDisplayList(); it.dirty = true }
        pendingSelectionEdit=null
        cutOutlines.clear()
        retainedPages.values.forEach { it.chunks.forEach { chunk -> chunk.node.discardDisplayList() } }
        retainedPages.clear()
        super.onDetachedFromWindow()
    }

    private var pdfBackground:android.graphics.Bitmap?=null
    private val pdfPaint=Paint(Paint.FILTER_BITMAP_FLAG)
    fun setPdfBackground(bitmap:android.graphics.Bitmap?) {
        if (pdfBackground !== bitmap) { pdfBackground = bitmap; invalidate() }
    }

    private fun drawPaperBackground(canvas: Canvas, page: NotePage) {
        when (val background = page.background) {
            is PageBackground.XoppPaper -> requireNotNull(nativePaper).draw(canvas)
            is PageBackground.Pdf -> Unit
            PageBackground.Blank -> Unit
            is PageBackground.Ruled -> {
                paperLinePaint.color = background.lineColorArgb.toInt()
                drawHorizontalLines(canvas, page, background.spacingPoints)
            }
            is PageBackground.SquareGrid -> {
                paperLinePaint.color = background.lineColorArgb.toInt()
                drawHorizontalLines(canvas, page, background.spacingPoints)
                var x = background.spacingPoints
                while (x < page.widthPoints) {
                    canvas.drawLine(x, 0f, x, page.heightPoints, paperLinePaint)
                    x += background.spacingPoints
                }
            }
        }
        // PDF pixels or a temporary transparent ink preview above the paper.
        pdfBackground?.let { bitmap ->
            canvas.drawBitmap(bitmap,null,RectF(0f,0f,page.widthPoints,page.heightPoints),pdfPaint)
        }
    }

    private fun drawHorizontalLines(canvas: Canvas, page: NotePage, spacingPoints: Float) {
        var y = spacingPoints
        while (y < page.heightPoints) {
            canvas.drawLine(0f, y, page.widthPoints, y, paperLinePaint)
            y += spacingPoints
        }
    }

    private companion object {
        const val PAPER_LINE_WIDTH_POINTS = 0.65f
    }
}
