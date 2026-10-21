package com.andyvale.notetaking.engine.ink

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import androidx.core.graphics.withSave
import androidx.ink.authoring.InProgressStrokeId
import androidx.ink.authoring.InProgressStrokesFinishedListener
import androidx.ink.authoring.InProgressStrokesView
import androidx.ink.brush.Brush
import androidx.ink.brush.StockBrushes
import androidx.ink.rendering.android.canvas.CanvasStrokeRenderer
import androidx.ink.rendering.android.view.ViewStrokeRenderer
import androidx.ink.strokes.Stroke
import androidx.input.motionprediction.MotionEventPredictor
import com.andyvale.notetaking.core.document.DocumentElement
import com.andyvale.notetaking.core.document.NotePage
import com.andyvale.notetaking.core.document.intersectsEraser

/**
 * Owns the high-frequency MotionEvent and wet-ink path. Only completed edits leave this view.
 * Coordinates passed to the app are physical document points.
 */
class InkEditorView(context: Context) : FrameLayout(context), InProgressStrokesFinishedListener {
    var tool: InkTool = InkTool.PEN
    var onStrokeCompleted: (CapturedStroke) -> Boolean = { false }
    var onStrokesErased: (Set<String>) -> Boolean = { false }

    private val committedView = CommittedInkView(context)
    private val inProgressView = InProgressStrokesView(context)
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

    private val penBrush: Brush = Brush.createWithColorIntArgb(
        family = StockBrushes.pressurePen(),
        colorIntArgb = Color.BLACK,
        size = PEN_SIZE_POINTS,
        epsilon = PEN_EPSILON_POINTS,
    )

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
        inProgressView.addFinishedStrokesListener(this)
        inProgressView.eagerInit()
    }

    fun setPage(page: NotePage) {
        this.page = page
        updateTransforms(width, height)
        committedView.setPage(page, documentToView)
    }

    override fun onSizeChanged(width: Int, height: Int, oldWidth: Int, oldHeight: Int) {
        super.onSizeChanged(width, height, oldWidth, oldHeight)
        updateTransforms(width, height)
        page?.let { committedView.setPage(it, documentToView) }
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        motionPredictor.record(event)
        return when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> startInteraction(event)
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
                    eraserRadiusPoints = ERASER_RADIUS_POINTS,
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
        val destination = RectF(margin, margin, width - margin, height - margin)
        documentToView.setRectToRect(
            RectF(0f, 0f, currentPage.widthPoints, currentPage.heightPoints),
            destination,
            Matrix.ScaleToFit.CENTER,
        )
        check(documentToView.invert(viewToDocument)) { "Page transform must be invertible." }
        inProgressView.motionEventToViewTransform = Matrix()
    }

    private enum class ActiveMode {
        PEN,
        ERASER,
    }

    private companion object {
        const val PEN_SIZE_POINTS = 2.4f
        const val PEN_EPSILON_POINTS = 0.1f
        const val ERASER_RADIUS_POINTS = 10f
        const val PAGE_MARGIN_DP = 12f
    }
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
    private val pageRect = RectF()
    private val documentToView = Matrix()
    private val cache = mutableMapOf<String, CachedStroke>()
    private var renderedStrokes: List<CachedStroke> = emptyList()
    private var pendingStrokes: List<Stroke> = emptyList()
    private var hiddenStrokeIds: Set<String> = emptySet()

    val domainStrokes: List<DocumentElement.InkStroke>
        get() = renderedStrokes.map { it.domain }

    init {
        setBackgroundColor(Color.rgb(238, 238, 238))
        setLayerType(LAYER_TYPE_HARDWARE, null)
    }

    fun setPage(page: NotePage, transform: Matrix) {
        documentToView.set(transform)
        val corners = floatArrayOf(0f, 0f, page.widthPoints, page.heightPoints)
        documentToView.mapPoints(corners)
        pageRect.set(corners[0], corners[1], corners[2], corners[3])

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
}
