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
import com.andyvale.notetaking.core.document.intersectsEraser

/**
 * Owns the high-frequency MotionEvent and wet-ink path. Only completed edits leave this view.
 * Coordinates passed to the app are physical document points.
 */
class InkEditorView(context: Context) : FrameLayout(context), InProgressStrokesFinishedListener {
    var tool: InkTool = InkTool.PEN
        set(value) {
            if (field == value) return
            field = value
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
    var onStrokeCompleted: (CapturedStroke) -> Boolean = { false }
    var onStrokesErased: (Set<String>) -> Boolean = { false }

    private val committedView = CommittedInkView(context)
    private val inProgressView = InProgressStrokesView(context)
    private val hoverPreviewView = HoverPreviewView(context)
    private val motionPredictor = MotionEventPredictor.newInstance(this)
    private val documentToView = Matrix()
    private val viewToDocument = Matrix()
    private val mappedPoint = FloatArray(2)
    private val eraserStrokeIds = LinkedHashSet<String>()
    private var activePointerId = MotionEvent.INVALID_POINTER_ID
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
    )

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
        clipChildren = false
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
        inProgressView.addFinishedStrokesListener(this)
        inProgressView.eagerInit()
    }

    fun setPage(page: NotePage) {
        if (this.page?.id != page.id) resetViewport()
        this.page = page
        contentDescription = context.getString(
            when (page.background) {
                PageBackground.Blank -> R.string.ink_surface_blank_description
                is PageBackground.Ruled -> R.string.ink_surface_ruled_description
                is PageBackground.SquareGrid -> R.string.ink_surface_grid_description
            },
        )
        committedView.setPage(page)
        updateTransforms(width, height)
    }

    override fun onSizeChanged(width: Int, height: Int, oldWidth: Int, oldHeight: Int) {
        super.onSizeChanged(width, height, oldWidth, oldHeight)
        updateTransforms(width, height)
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) clearHoverPreview()
        val actionToolType = event.getToolType(event.actionIndex)
        if (activeMode == null &&
            (event.actionMasked == MotionEvent.ACTION_DOWN ||
                event.actionMasked == MotionEvent.ACTION_POINTER_DOWN) &&
            (actionToolType == MotionEvent.TOOL_TYPE_STYLUS ||
                actionToolType == MotionEvent.TOOL_TYPE_ERASER)
        ) {
            cancelFingerNavigation(event)
            motionPredictor.record(event)
            return startInteraction(event)
        }
        if (activeMode == null && event.containsOnlyFingerPointers()) {
            if (event.pointerCount > 2) {
                if (event.actionMasked == MotionEvent.ACTION_POINTER_DOWN) {
                    cancelFingerNavigation(event)
                }
                return true
            }
            scaleGestureDetector.onTouchEvent(event)
            twoFingerPanTracker.onTouchEvent(
                event = event,
                scalingInProgress = scaleGestureDetector.isInProgress,
            )
            return true
        }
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
            -> clearHoverPreview()
        }
        return true
    }

    override fun onStrokesFinished(strokes: Map<InProgressStrokeId, Stroke>) {
        strokes.forEach { (_, stroke) ->
            if (onStrokeCompleted(stroke.toCapturedStroke())) {
                committedView.addPendingStroke(stroke)
            }
        }
        inProgressView.removeFinishedStrokes(strokes.keys)
    }

    override fun onDetachedFromWindow() {
        cancelInteraction(null)
        clearHoverPreview()
        twoFingerPanTracker.cancel()
        inProgressView.removeFinishedStrokesListener(this)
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

        activePointerId = event.getPointerId(pointerIndex)
        clearHoverPreview()
        requestUnbufferedDispatch(event)
        return if (tool == InkTool.STROKE_ERASER || toolType == MotionEvent.TOOL_TYPE_ERASER) {
            activeMode = ActiveMode.ERASER
            previousEraserX = mappedPoint[0]
            previousEraserY = mappedPoint[1]
            eraseSegment(previousEraserX, previousEraserY, previousEraserX, previousEraserY)
            true
        } else {
            activeMode = ActiveMode.PEN
            activeStrokeId = inProgressView.startStroke(
                event,
                activePointerId,
                penBrush,
                Matrix(viewToDocument),
                Matrix(),
            )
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
        when (mode) {
            ActiveMode.PEN -> activeStrokeId?.let { strokeId ->
                inProgressView.finishStroke(event, activePointerId, strokeId)
            }
            ActiveMode.ERASER -> {
                val pointerIndex = event.findPointerIndex(activePointerId)
                if (pointerIndex >= 0) updateEraser(event, pointerIndex)
                val erased = eraserStrokeIds.toSet()
                if (erased.isNotEmpty() && !onStrokesErased(erased)) {
                    committedView.setHiddenStrokeIds(emptySet())
                }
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
        activeStrokeId?.let { strokeId -> inProgressView.cancelStroke(strokeId, event) }
        committedView.setHiddenStrokeIds(emptySet())
        clearInteractionState()
    }

    private fun clearInteractionState() {
        activePointerId = MotionEvent.INVALID_POINTER_ID
        activeStrokeId = null
        activeMode = null
        eraserStrokeIds.clear()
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
        committedView.domainStrokes.forEach { stroke ->
            if (stroke.id !in eraserStrokeIds && stroke.intersectsEraser(
                    fromXPoints = fromX,
                    fromYPoints = fromY,
                    toXPoints = toX,
                    toYPoints = toY,
                    eraserRadiusPoints = eraserSize.radiusPoints,
                )
            ) {
                eraserStrokeIds += stroke.id
            }
        }
        committedView.setHiddenStrokeIds(eraserStrokeIds)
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

    private fun cancelFingerNavigation(event: MotionEvent) {
        val cancelEvent = MotionEvent.obtain(event)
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
        colorArgb = PEN_COLOR_ARGB,
        epsilonPoints = PEN_EPSILON_POINTS,
    )

    private fun refreshHoverPreview() {
        if (!isStylusHoverActive || !mapToDocument(hoverX, hoverY)) {
            hoverPreviewView.hide()
            return
        }
        val documentScale = baseScale * viewportScale
        if (hoverToolType == MotionEvent.TOOL_TYPE_ERASER || tool == InkTool.STROKE_ERASER) {
            hoverPreviewView.showEraser(
                x = hoverX,
                y = hoverY,
                radius = eraserSize.radiusPoints * documentScale,
            )
        } else {
            hoverPreviewView.showPen(
                x = hoverX,
                y = hoverY,
                radius = penSize.points * documentScale / 2f,
                color = PEN_COLOR_ARGB,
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
        const val PEN_EPSILON_POINTS = 0.1f
        const val PAGE_MARGIN_DP = 12f
        const val MIN_VIEWPORT_SCALE = 1f
        const val MAX_VIEWPORT_SCALE = 5f
        const val PEN_COLOR_ARGB = Color.BLACK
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
        super.onDraw(canvas)
        if (isPreviewVisible) canvas.drawCircle(centerX, centerY, radius, previewPaint)
    }
}

private fun MotionEvent.containsOnlyFingerPointers(): Boolean =
    (0 until pointerCount).all { getToolType(it) == MotionEvent.TOOL_TYPE_FINGER }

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
    private var pendingStrokes: List<Stroke> = emptyList()
    private var hiddenStrokeIds: Set<String> = emptySet()
    private var page: NotePage? = null

    val domainStrokes: List<DocumentElement.InkStroke>
        get() = renderedStrokes.map { it.domain }

    init {
        setBackgroundColor(Color.rgb(238, 238, 238))
        setLayerType(LAYER_TYPE_HARDWARE, null)
    }

    fun setPage(page: NotePage) {
        this.page = page
        val domainStrokes = page.layers.flatMap { layer ->
            layer.elements.filterIsInstance<DocumentElement.InkStroke>()
        }
        renderedStrokes = domainStrokes.map { domain ->
            cache[domain.id]
                ?.takeIf { it.domain === domain }
                ?: CachedStroke(domain, domain.toSdkStroke()).also { cache[domain.id] = it }
        }
        val liveIds = domainStrokes.mapTo(HashSet()) { it.id }
        cache.keys.retainAll(liveIds)
        pendingStrokes = emptyList()
        hiddenStrokeIds = emptySet()
        invalidate()
    }

    fun setTransform(page: NotePage, transform: Matrix) {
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

    fun setHiddenStrokeIds(strokeIds: Set<String>) {
        hiddenStrokeIds = strokeIds.toSet()
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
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
            viewRenderer.drawWithStrokes(this) { drawCanvas, scope ->
                drawCanvas.concat(documentToView)
                renderedStrokes.forEach { rendered ->
                    if (rendered.domain.id !in hiddenStrokeIds) scope.drawStroke(rendered.sdk)
                }
                pendingStrokes.forEach(scope::drawStroke)
            }
        }
    }

    private data class CachedStroke(
        val domain: DocumentElement.InkStroke,
        val sdk: Stroke,
    )

    private fun drawPaperBackground(canvas: Canvas, page: NotePage) {
        when (val background = page.background) {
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
