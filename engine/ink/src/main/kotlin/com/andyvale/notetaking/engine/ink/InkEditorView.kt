package com.andyvale.notetaking.engine.ink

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
    var tool: InkTool = InkTool.PEN
        set(value) {
            if (field == value) return
            field = value
            pdfText.enabled=value==InkTool.TEXT
            pasteHold.cancel()
            if(value==InkTool.STROKE_ERASER || value==InkTool.REGULAR_ERASER) selection.dismissPaste()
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
    private fun waitingForPen()=pendingPenCompletion.any { strokePages[it]==page?.id } || pendingPenPublication.any { it.first==page?.id }
    private fun pageContainsCapture(value:NotePage,samples:List<com.andyvale.notetaking.core.document.StrokeSample>)=value.layers.any { layer ->
        layer.elements.any { it is DocumentElement.InkStroke && it.samples===samples }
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
    internal val committedChunkCountForTesting: Int get() = committedView.chunkCount
    private fun scheduleEraserFrame() {
        if (!eraserFrameScheduled) { eraserFrameScheduled = true; postOnAnimation(eraserFrame) }
    }
    private fun recycleDeferredInput() { while (deferredInput.isNotEmpty()) deferredInput.removeFirst().event.recycle() }
    private fun resumeDeferredInput() {
        post {
            while (deferredInput.isNotEmpty() && eraserGesture?.finished != true && awaitingEraserPage == null && !selection.isCommitting) {
                val front=deferredInput.peekFirst()
                if(front.config.tool!=InkTool.PEN && waitingForPen())break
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
    private val menuTapDetector = SingleFingerTapDetector(ViewConfiguration.get(context),
        isInBounds = { x, y -> x >= 0f && y >= 0f && x < width && y < height },
        onTap = { onMenuDismissRequested() })
    /** True only when Undo applied; blocked/no-op requests must break rolling taps. */
    var onUndo: () -> Boolean = { false }
    private val undoDetector = TwoFingerUndoDetector(
        ViewConfiguration.get(context),
        isOnCanvas = { x, y -> mapToDocument(x, y) },
        onUndo = { onUndo() },
    )
    var onStrokeCompleted: (CapturedStroke) -> Boolean = { false }
    private val strokePages = mutableMapOf<InProgressStrokeId, String>()
    /** Explicit history navigation invalidates provisional ink, including queued completions. */
    var inputResetToken: Long = 0
        set(value) {
            if (field == value) return
            field = value
            strokePages.clear()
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

    var onPdfFeedback: (String)->Unit = {}
    private val pdfText=PdfTextSelection(context) { onPdfFeedback(it) }
    fun setPdfText(pageId:String, text:com.andyvale.notetaking.core.contracts.PdfTextPage) {
        if(page?.id==pageId) pdfText.setText(text)
    }
    fun setPdfBackground(pageId:String, bitmap:android.graphics.Bitmap?) {
        if(page?.id==pageId) committedView.setPdfBackground(bitmap)
    }
    val textTypesetter = com.andyvale.notetaking.engine.text.TextTypesetter(context)
    private val committedView = CommittedInkView(context)
    var onTextPlacementRequested:(Float,Float)->Unit={_,_->}
    var onTextDraftChanged:(com.andyvale.notetaking.core.document.TextDraft)->Unit={}
    private val writingOverlay=TextWritingOverlay(context,textTypesetter) { onTextDraftChanged(it) }
    var textDraft:com.andyvale.notetaking.core.document.TextDraft?=null
        set(value) {
            if(field==value)return
            if(field!=null && value==null)writingOverlay.hideKeyboard()
            field=value;committedView.editingTextId=value?.original?.id;writingOverlay.bind(value);committedView.invalidate();reportInputActivity()
        }
    internal val textEditorForTesting:android.widget.EditText get()=writingOverlay.editor
    /** Freeze the accepted draft while its immutable layout is being prepared. */
    var textCommitting: Boolean = false
        set(value) { field = value; writingOverlay.editor.isEnabled = !value }
    private val writingPenTap=WritingTap(ViewConfiguration.get(context),true,::requestWriting)
    private val writingFingerTap=WritingTap(ViewConfiguration.get(context),false,::requestWriting)
    private fun textAt(x:Float,y:Float):DocumentElement.TextElement? {
        if(!mapToDocument(x,y))return null
        val px=mappedPoint[0];val py=mappedPoint[1]
        return page?.layers?.flatMap { it.elements }?.asReversed()?.filterIsInstance<DocumentElement.TextElement>()?.firstOrNull {
            px>=it.xPoints && py>=it.yPoints && px<=it.xPoints+it.widthPoints && py<=it.yPoints+it.heightPoints
        }
    }
    private fun requestWriting(x:Float,y:Float) {
        if(textDraft!=null)return
        val text=textAt(x,y)
        if(text!=null)onEditTextRequested(text)
        else if(mapToDocument(x,y))onTextPlacementRequested(mappedPoint[0],mappedPoint[1])
    }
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
    var onSelectionError: () -> Unit = {}
    private val selection = LassoController(context,
        strokes = { committedView.selectionStrokes },
        preview = committedView::setSelectionPreview,
        meshPreview = { committedView.setSelectionMeshPreview(it);onSelectionMeshPreviewReadyForTesting?.invoke() },
        prepareEdit = committedView::prepareSelectionEdit,
        submit = { edit ->
            onElementSelectionEdit?.invoke(edit.pageId,edit.expected,edit.replacements,edit.insertions) ?: run {
                if(edit.expected.values.any { it !is DocumentElement.InkStroke } || edit.replacements.values.any { it!=null && it !is DocumentElement.InkStroke } || edit.insertions.values.flatten().any { it !is DocumentElement.InkStroke }) false
                else onSelectionEdit(edit.pageId,edit.expected.mapValues { it.value as DocumentElement.InkStroke },
                    edit.replacements.mapValues { it.value as? DocumentElement.InkStroke },edit.insertions.mapValues { it.value.filterIsInstance<DocumentElement.InkStroke>() })
            }
        }, editText = { onEditTextRequested(it) },
        changed = { onSelectionChanged(it) }, ready = { resumeDeferredInput() },
        failed = { onSelectionError() }, newIdentity = { newStrokeIdentity() })
    private val pasteHold = PenPasteHold(this,selection::canOfferPasteAt,
        activated = { x,y ->
            activeStrokeId?.let { strokePages.remove(it); inProgressView.cancelStroke(it,null) }
            clearInteractionState()
            selection.cancel()
            selection.showPaste(x,y)
        },canceled = selection::dismissPaste)
    fun updatePageSelection(page:NotePage,ids:Set<String>) {
        val before=selection.ids
        setPage(page)
        // Accepted insertion publication selects its new IDs and already notifies the owner.
        // Do not overwrite those with the owner's pre-publication selection in this UI update.
        if(selection.ids==before) selection.restoreSelection(ids)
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
    private var previousEraserX = 0f
    private var previousEraserY = 0f
    private var page: NotePage? = null
    private var viewportScale = 1f
    private var viewportPanX = 0f
    private var viewportPanY = 0f
    private var baseScale = 1f
    private var baseLeft = 0f
    private var baseTop = 0f
    private var lastScaleFocusX = 0f
    private var lastScaleFocusY = 0f
    private var gestureViewport: FloatArray? = null
    private val palmProfiles = PalmSizeProfiles(context)
    private val fingerFilter = FingerContactFilter(
        onEvent = ::handleFingerEvent,
        onCancel = { event, rollback ->
            pdfText.cancel()
            selection.cancelFinger()
            menuTapDetector.reset()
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
        return PenInputConfiguration(selected,override?.lasso ?: lassoSettings,penBrush,
            if(selected==InkTool.REGULAR_ERASER)regularEraserSize.radiusPoints else eraserSize.radiusPoints,
            if(eraserTool==InkTool.REGULAR_ERASER)regularEraserSize.radiusPoints else eraserSize.radiusPoints,
            override!=null,override==null && !shortcutRouter.configuredHeldSignal && !shortcutRouter.eraserSignalConfigured)
    }
    private fun publishShortcut() {
        pdfText.enabled=(shortcutRouter.effective?.tool ?: tool)==InkTool.TEXT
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
                viewportPanX += deltaX
                viewportPanY += deltaY
                constrainViewport(currentPage, width, height)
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
                mappedPoint[0] = lastScaleFocusX
                mappedPoint[1] = lastScaleFocusY
                viewToDocument.mapPoints(mappedPoint)
                viewportScale = (viewportScale * detector.scaleFactor)
                    .coerceIn(MIN_VIEWPORT_SCALE, MAX_VIEWPORT_SCALE)
                viewportPanX = detector.focusX - baseLeft -
                    mappedPoint[0] * baseScale * viewportScale
                viewportPanY = detector.focusY - baseTop -
                    mappedPoint[1] * baseScale * viewportScale
                constrainViewport(currentPage, width, height)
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
        // The page transform can extend beyond the viewport, but no child may cover UI.
        isFocusableInTouchMode=true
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
        addView(
            hoverPreviewView,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT),
        )
        addView(selection.overlay, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        addView(pdfText.overlay, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        addView(writingOverlay, LayoutParams(LayoutParams.MATCH_PARENT,LayoutParams.MATCH_PARENT))
        committedView.onLayerMemoryChanged={ onRenderMemoryChanged(it) }
        inProgressView.addFinishedStrokesListener(this)
        inProgressView.eagerInit()
    }

    /** Snapshot on the UI thread; immutable SDK geometry can be reused by background preparation. */
    fun preparationSnapshot(page:NotePage):PreparedInkPage=committedView.preparationSnapshot(page)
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
            penContacts.reset();shortcutRouter.releaseHolds();publishShortcut()
            committedView.setPdfBackground(null)
            pdfText.setPage(page.widthPoints,page.heightPoints)
            if(page.background !is PageBackground.Pdf) pdfText.setText(com.andyvale.notetaking.core.contracts.PdfTextPage(emptyList()))
            undoDetector.reset()
            menuTapDetector.reset()
            fingerFilter.reset()
            cancelFingerNavigation()
            gestureViewport = null
            resetViewport()
        }
        this.page = page
        pendingPenPublication.removeAll { it.first!=page.id || pageContainsCapture(page,it.second) }
        contentDescription = context.getString(
            when (page.background) {
                is PageBackground.Pdf -> R.string.ink_surface_pdf_description
                PageBackground.Blank -> R.string.ink_surface_blank_description
                is PageBackground.Ruled -> R.string.ink_surface_ruled_description
                is PageBackground.SquareGrid -> R.string.ink_surface_grid_description
            },
        )
        if (!workerDetached) eraserWorker.prepare(page)
        committedView.setPage(page)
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
        resetInputForWindowTransition()
        updateTransforms(width, height)
    }

    override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
        super.onWindowFocusChanged(hasWindowFocus)
        if (!hasWindowFocus) resetInputForWindowTransition()
    }

    private fun resetInputForWindowTransition(preserveUndoSequence: Boolean = false) {
        writingPenTap.cancel();writingFingerTap.cancel()
        penContacts.reset();pendingPenCompletion.clear();pendingPenPublication.clear();shortcutRouter.releaseHolds();penButtons.reset();publishShortcut()
        if (!preserveUndoSequence) undoDetector.reset()
        menuTapDetector.reset()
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
        val active=activeMode!=null || selection.penActive || pdfText.penActive || pasteHold.isActive ||
            fingerFilter.hasEligibleContacts || deferredInput.isNotEmpty() || selection.isCommitting ||
            eraserGesture?.finished==true || awaitingEraserPage!=null || textDraft!=null
        if(active!=inputReportedActive) { inputReportedActive=active;onInputActivityChanged(active) }
    }
    override fun dispatchTouchEvent(event: MotionEvent):Boolean {
        signalTime=event.eventTime
        penContacts.beginObservation()
        try { penButtons.motion(event) } finally { penContacts.endObservation() }
        return try { penContacts.touch(event) } finally { reportInputActivity() }
    }
    private fun dispatchLogicalInput(event:MotionEvent,config:PenInputConfiguration,continuation:Boolean):Boolean {
        if(eraserGesture?.finished==true || awaitingEraserPage!=null || selection.isCommitting ||
            (!replayingInput && deferredInput.isNotEmpty()) || (config.tool!=InkTool.PEN && waitingForPen())) {
            deferredInput.addLast(QueuedInput(MotionEvent.obtain(event),config,continuation));return true
        }
        val previous=processingInput;val oldContinuation=continuingInput
        processingInput=config;continuingInput=continuation
        selection.settings=config.lasso;pdfText.enabled=config.tool==InkTool.TEXT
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
        fingerFilter.onTouchEvent(event, penActive = activeMode != null || selection.penActive || pasteHold.isActive || pdfText.penActive || writingPenTap.isActive || writingOverlay.penActive)
        if(textDraft!=null) {
            if((0 until event.pointerCount).any { event.getToolType(it)==MotionEvent.TOOL_TYPE_STYLUS || event.getToolType(it)==MotionEvent.TOOL_TYPE_ERASER })writingOverlay.handle(event)
            return true
        }
        if(effectiveTool==InkTool.TEXT) {
            val containsPen=(0 until event.pointerCount).any { index ->
                event.getToolType(index)==MotionEvent.TOOL_TYPE_STYLUS || event.getToolType(index)==MotionEvent.TOOL_TYPE_ERASER
            }
            if(containsPen || pdfText.penActive) {
                if((event.actionMasked==MotionEvent.ACTION_DOWN || event.actionMasked==MotionEvent.ACTION_POINTER_DOWN) &&
                    (actionToolType==MotionEvent.TOOL_TYPE_STYLUS || actionToolType==MotionEvent.TOOL_TYPE_ERASER)) {
                    onMenuDismissRequested();undoDetector.reset();cancelFingerNavigation(event)
                }
                pdfText.handle(event,true)
            }
            return true
        }
        if(!continuingInput && pasteHold.onEvent(event,effectiveTool==InkTool.PEN || effectiveTool==InkTool.LASSO || effectiveTool==InkTool.WRITING)) return true
        val writeOnText=effectiveTool==InkTool.WRITING && textAt(event.getX(event.actionIndex),event.getY(event.actionIndex))!=null && selection.overlay.actionAt(event.getX(event.actionIndex),event.getY(event.actionIndex))==null
        if (activeMode == null && !writeOnText && (!continuingInput || effectiveTool==InkTool.LASSO) &&
            !(processingInput?.shortcut==true && (effectiveTool==InkTool.STROKE_ERASER || effectiveTool==InkTool.REGULAR_ERASER)) &&
            selection.handlePen(event, effectiveTool == InkTool.LASSO, allowEraser=processingInput?.nativeEraser==false,
                forceLasso=(continuingInput || processingInput?.shortcut==true) && effectiveTool==InkTool.LASSO)) {
            if (actionToolType == MotionEvent.TOOL_TYPE_STYLUS &&
                (event.actionMasked == MotionEvent.ACTION_DOWN || event.actionMasked == MotionEvent.ACTION_POINTER_DOWN)) {
                onMenuDismissRequested(); undoDetector.reset(); cancelFingerNavigation(event)
            }
            return true
        }
        if(effectiveTool==InkTool.WRITING) {
            if((event.actionMasked==MotionEvent.ACTION_DOWN || event.actionMasked==MotionEvent.ACTION_POINTER_DOWN) && actionToolType==MotionEvent.TOOL_TYPE_STYLUS) {
                onMenuDismissRequested();undoDetector.reset();cancelFingerNavigation(event)
            }
            writingPenTap.handle(event);return true
        }
        if (activeMode == null &&
            (event.actionMasked == MotionEvent.ACTION_DOWN ||
                event.actionMasked == MotionEvent.ACTION_POINTER_DOWN) &&
            (actionToolType == MotionEvent.TOOL_TYPE_STYLUS ||
                actionToolType == MotionEvent.TOOL_TYPE_ERASER)
        ) {
            menuTapDetector.reset()
            undoDetector.reset()
            cancelFingerNavigation(event)
            onMenuDismissRequested()
            motionPredictor.record(event)
            return startInteraction(event)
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
        if(hasWindowFocus() && textDraft==null)requestFocus()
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
            if(!accepted || page?.let { it.id!=sourcePageId || pageContainsCapture(it,captured.samples) }==true)
                pendingPenPublication.removeAll { it.second===captured.samples }
            if (accepted && page?.id == sourcePageId) committedView.addPendingStroke(stroke)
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
        penContacts.reset();shortcutRouter.releaseHolds();penButtons.reset();publishShortcut()
        undoDetector.reset()
        menuTapDetector.reset()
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

    private fun startInteraction(event: MotionEvent): Boolean {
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
                                preview.replacements.isNotEmpty() -> onStrokePartsErased(preview.replacements)
                                preview.hidden.isNotEmpty() -> onStrokesErased(preview.hidden)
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
            ActiveMode.PEN -> activeStrokeId?.let { strokeId ->
                pendingPenCompletion+=strokeId
                inProgressView.finishStroke(event, activePointerId, strokeId)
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

    private fun cancelInteraction(event: MotionEvent?) {
        activeStrokeId?.let { strokeId ->
            strokePages.remove(strokeId)
            inProgressView.cancelStroke(strokeId, event)
        }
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
        val currentPage = page ?: return
        if (width <= 0 || height <= 0) return
        val margin = PAGE_MARGIN_DP * resources.displayMetrics.density
        val availableWidth = (width - margin * 2f).coerceAtLeast(1f)
        val availableHeight = (height - margin * 2f).coerceAtLeast(1f)
        baseScale = minOf(
            availableWidth / currentPage.widthPoints,
            availableHeight / currentPage.heightPoints,
        )
        val fittedWidth = currentPage.widthPoints * baseScale
        val fittedHeight = currentPage.heightPoints * baseScale
        baseLeft = (width - fittedWidth) / 2f
        baseTop = (height - fittedHeight) / 2f
        constrainViewport(currentPage, width, height)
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
        check(documentToView.invert(viewToDocument)) { "Page transform must be invertible." }
        inProgressView.motionEventToViewTransform = Matrix()
        committedView.setTransform(currentPage, documentToView)
        selection.setTransform(documentToView)
        pdfText.setTransform(documentToView)
        writingOverlay.setTransform(documentToView)
        refreshHoverPreview()
    }

    private fun constrainViewport(page: NotePage, width: Int, height: Int) {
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

    private fun handleFingerEvent(event: MotionEvent, allowUndo: Boolean) {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            gestureViewport = floatArrayOf(viewportScale, viewportPanX, viewportPanY)
        }
        if(textDraft!=null && event.pointerCount<=1) { writingOverlay.handle(event);return }
        if(effectiveTool==InkTool.WRITING && event.pointerCount>1)writingFingerTap.cancel()
        if (effectiveTool==InkTool.TEXT && pdfText.handle(event,false)) {
            menuTapDetector.reset();return
        }
        val writingOnText=effectiveTool==InkTool.WRITING && textAt(event.x,event.y)!=null && selection.overlay.actionAt(event.x,event.y)==null
        if (!writingOnText && selection.handleFinger(event)) {
            menuTapDetector.reset(); undoDetector.reset(); cancelFingerNavigation(event)
            return
        }
        if(effectiveTool==InkTool.WRITING)writingFingerTap.handle(event)
        if (allowUndo) menuTapDetector.onTouchEvent(event) else menuTapDetector.reset()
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
        if (event.actionMasked == MotionEvent.ACTION_UP) gestureViewport = null
    }

    private fun restoreGestureViewport() {
        val previous = gestureViewport ?: return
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
        viewportPanX = 0f
        viewportPanY = 0f
    }

    private fun createPenBrush(size: PenSize): Brush = PressurePenBrush.create(
        sizePoints = size.points,
        colorArgb = penColorArgb,
        epsilonPoints = PEN_EPSILON_POINTS,
    )

    private fun refreshHoverPreview() {
        if (!isStylusHoverActive || (effectiveTool == InkTool.LASSO || effectiveTool==InkTool.TEXT || effectiveTool==InkTool.WRITING) || !mapToDocument(hoverX, hoverY)) {
            hoverPreviewView.hide()
            return
        }
        val documentScale = baseScale * viewportScale
        if ((hoverToolType == MotionEvent.TOOL_TYPE_ERASER && inputConfiguration().nativeEraser) || effectiveTool == InkTool.STROKE_ERASER || effectiveTool == InkTool.REGULAR_ERASER) {
            hoverPreviewView.showEraser(
                x = hoverX,
                y = hoverY,
                radius = (if (effectiveTool == InkTool.REGULAR_ERASER || (effectiveTool == InkTool.PEN && eraserTool == InkTool.REGULAR_ERASER)) regularEraserSize else eraserSize).radiusPoints * documentScale,
            )
        } else {
            hoverPreviewView.showPen(
                x = hoverX,
                y = hoverY,
                radius = penSize.points * documentScale / 2f,
                color = penColorArgb,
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
        // strokes reconstruct with their own saved epsilon, including legacy 0.1 pt.
        const val PEN_EPSILON_POINTS = 0.01f
        const val PAGE_MARGIN_DP = 12f
        const val MIN_VIEWPORT_SCALE = 1f
        const val MAX_VIEWPORT_SCALE = 5f
    }
}

private class HoverPreviewView(context: Context) : View(context) {
    private val previewPaint = Paint(Paint.ANTI_ALIAS_FLAG)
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

    fun showPen(x: Float, y: Float, radius: Float, color: Int) {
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
        if (isPreviewVisible) canvas.drawCircle(centerX, centerY, radius, previewPaint)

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

private class CommittedInkView(context: Context) : View(context) {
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
    private data class CachedText(val source:DocumentElement.TextElement,val prepared:com.andyvale.notetaking.engine.text.PreparedText):RenderItem
    private val textCache=mutableMapOf<String,CachedText>()
    private var orderedItems:List<RenderItem> = emptyList()
    var editingTextId:String?=null
    val chunkCount: Int get() = chunks.size
    val selectionStrokes: List<SelectionStroke> get() = selectionSnapshot
    private var selectionSnapshot: List<SelectionStroke> = emptyList()
    private var selectionIds: Set<String> = emptySet()
    private var selectionTransform = com.andyvale.notetaking.core.document.StrokeTransform()
    private var selectionMatrix = Matrix()
    private var selectionMeshes: Map<String,Stroke> = emptyMap()
    val selectionPreviewMeshes get()=selectionMeshes
    fun prepareSelectionEdit(edit: SelectionEdit) {
        edit.replacements.forEach { (id, stroke) -> if(stroke is DocumentElement.InkStroke) {
            edit.meshes[id]?.let { preparedFragments[stroke.samples] = it to (cache[id]?.group ?: nextGroup++) }
        } }
        edit.texts.forEach { (id,value) -> textCache[id]=CachedText(value.first,value.second) }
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
        val affected = (selectionIds + ids).mapNotNullTo(HashSet()) { cache[it]?.group }
        selectionIds = ids; selectionTransform = value; selectionMatrix = value.toMatrix(); selectionMeshes=emptyMap()
        chunks.forEach { if(it.strokes.first().group in affected) it.dirty = true }
        invalidate()
    }
    fun setSelectionMeshPreview(meshes:Map<String,Stroke>) {
        val affected=(selectionIds+meshes.keys).mapNotNullTo(HashSet()) { cache[it]?.group }
        selectionMeshes=meshes;selectionIds=meshes.keys;selectionMatrix.reset()
        selectionTransform=com.andyvale.notetaking.core.document.StrokeTransform()
        chunks.forEach { if(it.strokes.first().group in affected) it.dirty=true }
        invalidate()
    }
    private var nextGroup = 0
    private var pendingStrokes: List<Stroke> = emptyList()
    private var partialPreview: Map<String, List<Stroke>> = emptyMap()
    private var hiddenStrokeIds: Set<String> = emptySet()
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
        retainedPages[current.id] = RetainedPage(cache.toMap(), chunks, nextGroup, Matrix(documentToView),textCache.toMap())
    }

    var preparedPage:PreparedInkPage?=null
    fun needsPreparation(page:NotePage):Boolean {
        val available = retainedStrokes(page)
        val availableText=if(this.page?.id==page.id)textCache else retainedPages[page.id]?.texts.orEmpty()
        if(page.layers.any { layer -> layer.elements.any { it is DocumentElement.TextElement && availableText[it.id]?.source!==it } })return true
        var strokes=0;var samples=0L
        page.layers.forEach { layer -> layer.elements.forEach { element ->
            if(element is DocumentElement.InkStroke && available[element.id]?.domain !== element) {
                strokes++;samples+=element.samples.size
                if(strokes>32 || samples>4096)return true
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
            available.mapValues { it.value.estimatedBytes },texts=(if(this.page?.id==page.id)textCache else retainedPages[page.id]?.texts.orEmpty()).mapValues { it.value.source to it.value.prepared })
    }

    fun setPage(page: NotePage) {
        if (this.page?.id != page.id) {
            val restored = retainedPages.remove(page.id)
            retainCurrentPage()
            pdfBackground = null
            cache.clear()
            cache.putAll(restored?.cache.orEmpty())
            textCache.clear();textCache.putAll(restored?.texts.orEmpty())
            chunks = restored?.chunks.orEmpty()
            nextGroup = restored?.nextGroup ?: 0
            documentToView.set(restored?.transform ?: Matrix())
        }
        this.page = page
        val oldChunks = java.util.IdentityHashMap<CachedStroke, RenderChunk>()
        chunks.forEach { oldChunks[it.strokes.first()] = it }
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
                CachedStroke(domain, prepared?.first ?: preparedPage?.strokes?.get(domain.id)?.takeIf { it.first===domain }?.second ?: domain.toSdkStroke(), requireNotNull(group), preparedPage?.outlines?.get(domain.id),
                    preparedPage?.strokeBytes?.get(domain.id) ?: (2048L+domain.samples.size*256L))
                    .also { cache[domain.id] = it }
            }
            if (rendered.group == previousGroup) groupCount++ else { previousGroup = rendered.group; groupCount = 1 }
            updatedStrokes += rendered
        }
        renderedStrokes = updatedStrokes
        val allElements=page.layers.flatMap { it.elements }
        allElements.filterIsInstance<DocumentElement.TextElement>().forEach { source ->
            if(textCache[source.id]?.source!==source) {
                val value=preparedPage?.texts?.get(source.id)?.takeIf { it.first===source }
                    ?: error("Text layout must be prepared before publication.")
                textCache[source.id]=CachedText(source,value.second)
            }
        }
        textCache.keys.retainAll(allElements.mapTo(hashSetOf()) { it.id })
        selectionSnapshot = allElements.mapNotNull { source -> when(source) {
            is DocumentElement.InkStroke -> cache[source.id]?.let { SelectionStroke(source,it.sdk) }
            is DocumentElement.TextElement -> textCache[source.id]?.let { SelectionStroke(source,text=it.prepared) }
        } }
        val positions=allElements.mapIndexed { index,e -> e.id to index }.toMap()
        val updatedChunks = ArrayList<RenderChunk>()
        var first = 0
        while (first < renderedStrokes.size) {
            var end = first + 1
            while (end < renderedStrokes.size && end-first < 32 && renderedStrokes[end].group == renderedStrokes[first].group && positions.getValue(renderedStrokes[end].domain.id)==positions.getValue(renderedStrokes[end-1].domain.id)+1) end++
            val strokes = renderedStrokes.subList(first, end).toList()
            val previous = oldChunks[strokes.first()]
            updatedChunks += previous?.takeIf { old -> old.strokes.size == strokes.size && strokes.indices.all { old.strokes[it] === strokes[it] } }
                ?: RenderChunk(strokes)
            first = end
        }
        val retainedChunks = java.util.Collections.newSetFromMap(java.util.IdentityHashMap<RenderChunk, Boolean>())
        retainedChunks.addAll(updatedChunks)
        chunks.filterNot { it in retainedChunks }.forEach { it.node.discardDisplayList() }
        chunks = updatedChunks
        val firstChunks=chunks.associateBy { it.strokes.first().domain.id }
        orderedItems=allElements.mapNotNull { element -> if(element is DocumentElement.TextElement)textCache[element.id] else firstChunks[element.id] }
        val liveIds = domainStrokes.mapTo(HashSet()) { it.id }
        cache.keys.retainAll(liveIds)
        pendingStrokes = emptyList()
        hiddenStrokeIds = emptySet()
        selectionIds = emptySet(); selectionTransform = com.andyvale.notetaking.core.document.StrokeTransform(); selectionMatrix.reset(); selectionMeshes=emptyMap()
        partialPreview = emptyMap()
        preparedFragments.clear()
        invalidate()
    }

    fun setTransform(page: NotePage, transform: Matrix) {
        if (documentToView != transform) chunks.forEach { it.dirty = true }
        documentToView.set(transform)
        val corners = floatArrayOf(0f, 0f, page.widthPoints, page.heightPoints)
        documentToView.mapPoints(corners)
        pageRect.set(corners[0], corners[1], corners[2], corners[3])
        invalidate()
    }

    fun addPendingStroke(stroke: Stroke) {
        pendingStrokes = pendingStrokes + stroke
        invalidate()
    }

    fun setEraserPreview(preview: EraserPreview) {
        if (hiddenStrokeIds == preview.hidden && partialPreview === preview.meshes) return
        val changedIds = HashSet<String>()
        hiddenStrokeIds.forEach { if (it !in preview.hidden) changedIds += it }
        preview.hidden.forEach { if (it !in hiddenStrokeIds) changedIds += it }
        partialPreview.forEach { (id, pieces) -> if (preview.meshes[id] !== pieces) changedIds += id }
        preview.meshes.forEach { (id, pieces) -> if (partialPreview[id] !== pieces) changedIds += id }
        val changedGroups = changedIds.mapNotNullTo(HashSet()) { cache[it]?.group }
        chunks.forEach { if (it.strokes.first().group in changedGroups) it.dirty = true }
        hiddenStrokeIds = preview.hidden
        partialPreview = preview.meshes
        preparedFragments.clear()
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
                    val viewportArea = width.toLong()*height
                    var remainingLayerPixels = viewportArea*2
                    orderedItems.forEach { item ->
                        if(item is CachedText) { drawText(this,item);return@forEach }
                        val chunk=item as RenderChunk
                        val bounds = RectF(chunk.documentBounds)
                        if(chunk.strokes.any { it.domain.id in selectionIds }) {
                            bounds.union(RectF(chunk.documentBounds).apply { selectionMatrix.mapRect(this) })
                            chunk.strokes.forEach { entry -> selectionMeshes[entry.domain.id]?.shape?.computeBoundingBox()?.let {
                                bounds.union(it.xMin,it.yMin,it.xMax,it.yMax)
                            } }
                        }
                        documentToView.mapRect(bounds)
                        bounds.inset(-1f,-1f)
                        if (!bounds.intersect(0f,0f,width.toFloat(),height.toFloat())) {
                            if (chunk.layer) {
                                chunk.node.setUseCompositingLayer(false,null)
                                chunk.layer = false
                            }
                            chunk.node.discardDisplayList()
                            chunk.dirty = true
                            return@forEach
                        }
                        val left = kotlin.math.floor(bounds.left).toInt()
                        val top = kotlin.math.floor(bounds.top).toInt()
                        val right = kotlin.math.ceil(bounds.right).toInt()
                        val bottom = kotlin.math.ceil(bounds.bottom).toInt()
                        val area = (right-left).toLong()*(bottom-top)
                        val cacheLayer = area <= viewportArea/8 && area <= remainingLayerPixels
                        if (cacheLayer) remainingLayerPixels -= area
                        if (chunk.layer != cacheLayer) {
                            chunk.node.setUseCompositingLayer(cacheLayer,null)
                            chunk.layer = cacheLayer
                        }
                        if (chunk.dirty || !chunk.node.hasDisplayList() || chunk.node.left != left || chunk.node.top != top ||
                            chunk.node.right != right || chunk.node.bottom != bottom) {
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
                    orderedItems.forEach { item -> when(item) { is CachedText -> drawText(this,item);is RenderChunk -> drawStrokes(this,item.strokes) } }
                    if(pendingStrokes.isNotEmpty())drawStrokes(this,emptyList())
                }
            }
        } finally { android.os.Trace.endSection() }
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
                        drawCanvas.withSave { concat(selectionMatrix); scope.drawStroke(selectionMeshes[rendered.domain.id] ?: rendered.sdk) }
                    } else if (pieces == null) {
                        val outline=rendered.outline
                        if(outline!=null) {
                            outlinePaint.color=rendered.domain.brush.colorArgb.toInt()
                            drawCanvas.drawPath(outline,outlinePaint)
                        } else scope.drawStroke(rendered.sdk)
                    } else pieces.forEach(scope::drawStroke)
                }
            }
            // Pending wet-to-dry handoff is drawn once, outside the cached committed chunks.
            if (strokes === renderedStrokes || strokes.isEmpty()) pendingStrokes.forEach(scope::drawStroke)
        }
    }
    private fun drawText(canvas:Canvas,item:CachedText) {
        if(item.source.id==editingTextId)return
        canvas.withSave {
            concat(documentToView)
            if(item.source.id in selectionIds)concat(selectionMatrix)
            translate(item.source.xPoints,item.source.yPoints);item.prepared.draw(this)
        }
    }
    private class RenderChunk(val strokes: List<CachedStroke>):RenderItem {
        val node = android.graphics.RenderNode("ink-chunk")
        var dirty = true
        var layer = false
        val documentBounds = RectF().apply {
            var initialized = false
            strokes.forEach { stroke ->
                // The prepared mesh already owns exact pressure-aware bounds. Do not
                // walk mapped samples and allocate point objects on the publication thread.
                stroke.sdk.shape.computeBoundingBox()?.let { bounds ->
                    if (!initialized) {
                        set(bounds.xMin,bounds.yMin,bounds.xMax,bounds.yMax)
                        initialized = true
                    } else union(bounds.xMin,bounds.yMin,bounds.xMax,bounds.yMax)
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
    )
    override fun onDetachedFromWindow() {
        chunks.forEach { it.node.discardDisplayList(); it.dirty = true }
        retainedPages.values.forEach { it.chunks.forEach { chunk -> chunk.node.discardDisplayList() } }
        retainedPages.clear()
        super.onDetachedFromWindow()
    }

    private var pdfBackground:android.graphics.Bitmap?=null
    private val pdfPaint=Paint(Paint.FILTER_BITMAP_FLAG)
    fun setPdfBackground(bitmap:android.graphics.Bitmap?) { pdfBackground=bitmap;invalidate() }

    private fun drawPaperBackground(canvas: Canvas, page: NotePage) {
        when (val background = page.background) {
            is PageBackground.Pdf -> pdfBackground?.let { bitmap ->
                canvas.drawBitmap(bitmap,null,RectF(0f,0f,page.widthPoints,page.heightPoints),pdfPaint)
            }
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
