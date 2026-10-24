package com.andyvale.notetaking.engine.ink

import android.content.Context
import android.graphics.*
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.widget.FrameLayout
import android.widget.ImageButton
import com.andyvale.notetaking.core.document.*
import kotlin.math.hypot

/** Owns provisional gestures and worker generations; nothing here changes document truth. */
internal class LassoController(
    context: Context,
    private val strokes: () -> List<SelectionStroke>,
    private val preview: (Set<String>, Float, Float) -> Unit,
    private val prepareEdit: (SelectionEdit) -> Unit,
    private val submit: (SelectionEdit) -> Boolean,
    private val changed: (Set<String>) -> Unit,
    private val ready: () -> Unit,
    private val failed: () -> Unit,
) {
    val overlay = SelectionOverlay(context) { delete() }
    var settings = LassoSettings()
    var ids: Set<String> = emptySet(); private set
    private var page: NotePage? = null
    private var worker = LassoWorker()
    private var generation = 0
    private val transform = Matrix()
    private val inverse = Matrix()
    private val density = context.resources.displayMetrics.density
    private val slop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()
    private var gesture: Gesture? = null
    private var offsetX = 0f
    private var offsetY = 0f
    var isCommitting = false; private set
    val penActive: Boolean get() = gesture?.pen == true
    internal val isDragging: Boolean get() = gesture?.action == Action.DRAG

    fun setPage(value: NotePage) {
        if (page === value) return
        val differentPage = page?.id != value.id
        generation++; worker.invalidate()
        gesture = null
        overlay.region=emptyList()
        overlay.deleteButton.isPressed=false
        offsetX = 0f; offsetY = 0f
        isCommitting = false
        page = value
        if (differentPage) select(emptySet()) else {
            val surviving = value.layers.flatMap { it.elements }.mapTo(HashSet()) { it.id }
            select(ids.intersect(surviving))
        }
        preview(emptySet(),0f,0f)
        worker.prepare(strokes())
        refresh()
        ready()
    }

    fun restoreSelection(value: Set<String>) {
        val live = strokes().mapTo(HashSet()) { it.source.id }
        if (ids != value.intersect(live)) select(value.intersect(live))
    }

    fun setTransform(matrix: Matrix) {
        transform.set(matrix); check(transform.invert(inverse)); refresh()
    }

    fun cancelFinger() { if (gesture?.pen == false) cancel() }
    fun cancel() {
        generation++; worker.invalidate()
        val wasCommitting=isCommitting
        isCommitting=false
        gesture = null
        offsetX=0f; offsetY=0f
        if (!isCommitting) preview(emptySet(),0f,0f)
        overlay.deleteButton.isPressed=false
        overlay.region = emptyList(); refresh()
        if(wasCommitting) ready()
    }

    fun handlePen(event: MotionEvent, lasso: Boolean): Boolean {
        val active = gesture
        if (active?.pen == true) {
            if (event.deviceId != active.device) return false
            val i=event.findPointerIndex(active.pointer)
            if(event.actionMasked != MotionEvent.ACTION_CANCEL && i>=0 && event.getToolType(i)!=MotionEvent.TOOL_TYPE_STYLUS) return false
            handle(event)
            return true
        }
        if (event.actionMasked != MotionEvent.ACTION_DOWN && event.actionMasked != MotionEvent.ACTION_POINTER_DOWN) return false
        if (event.getToolType(event.actionIndex) != MotionEvent.TOOL_TYPE_STYLUS) return false
        val x=event.getX(event.actionIndex); val y=event.getY(event.actionIndex)
        val action = hit(x,y)
        if (action != null) { begin(event,true,action); return true }
        select(emptySet())
        if (!lasso) return false
        begin(event,true,Action.LASSO)
        return true
    }

    /** Called only with the shared filter's eligible contacts, never raw fingers. */
    fun handleFinger(event: MotionEvent): Boolean {
        if (event.pointerCount > 1) { cancelFinger(); return false }
        if (gesture?.pen == true) return false
        if (gesture != null) { handle(event); return true }
        if (event.actionMasked != MotionEvent.ACTION_DOWN) return false
        val action = hit(event.x,event.y) ?: return false
        begin(event,false,action)
        return true
    }

    private fun hit(x: Float,y: Float): Action? = when {
        isCommitting || ids.isEmpty() -> null
        overlay.deleteBounds.contains(x,y) -> Action.DELETE
        overlay.box.contains(x,y) || overlay.grabBounds.contains(x,y) -> Action.DRAG
        else -> null
    }
    private fun begin(event: MotionEvent,pen: Boolean,action: Action) {
        generation++; worker.invalidate()
        val i=event.actionIndex
        val start=LassoPoint(event.getX(i),event.getY(i))
        gesture=Gesture(pen,event.deviceId,event.getPointerId(i),action,start,
            arrayListOf(documentPoint(start.x,start.y)), strokes().filter { it.source.id in ids },settings)
        overlay.deleteButton.isPressed=action==Action.DELETE
        if(action==Action.LASSO) overlay.region=emptyList()
    }
    private fun handle(event: MotionEvent) {
        val current=gesture ?: return
        val i=event.findPointerIndex(current.pointer)
        if (event.actionMasked==MotionEvent.ACTION_CANCEL || i<0) { cancel(); return }
        if ((event.actionMasked==MotionEvent.ACTION_POINTER_UP || event.actionMasked==MotionEvent.ACTION_UP) &&
            event.getPointerId(event.actionIndex)!=current.pointer) return
        if (event.actionMasked==MotionEvent.ACTION_MOVE || event.actionMasked==MotionEvent.ACTION_UP || event.actionMasked==MotionEvent.ACTION_POINTER_UP) {
            val x=event.getX(i); val y=event.getY(i)
            current.moved = current.moved || hypot(x-current.start.x,y-current.start.y)>slop ||
                (0 until event.historySize).any { h ->
                    hypot(event.getHistoricalX(i,h)-current.start.x,event.getHistoricalY(i,h)-current.start.y)>slop
                }
            when(current.action) {
                Action.LASSO -> {
                    for (h in 0 until event.historySize) current.points += documentPoint(event.getHistoricalX(i,h),event.getHistoricalY(i,h))
                    current.points += documentPoint(x,y)
                    overlay.region=region(current)
                    overlay.invalidate()
                }
                Action.DRAG -> if (current.moved) {
                    val start=documentPoint(current.start.x,current.start.y); val end=documentPoint(x,y)
                    offsetX=end.x-start.x; offsetY=end.y-start.y
                    preview(ids,offsetX,offsetY); refresh()
                }
                Action.DELETE -> Unit
            }
        }
        if (event.actionMasked==MotionEvent.ACTION_UP || event.actionMasked==MotionEvent.ACTION_POINTER_UP) {
            if (event.flags and MotionEvent.FLAG_CANCELED != 0) { cancel(); return }
            gesture=null
            overlay.deleteButton.isPressed=false
            when(current.action) {
                Action.LASSO -> finishSelection(current)
                Action.DRAG -> if (current.moved && (offsetX!=0f || offsetY!=0f)) finishMove(current) else cancel()
                Action.DELETE -> if (!current.moved && overlay.deleteBounds.contains(event.getX(i),event.getY(i))) delete() else cancel()
            }
        }
    }
    private fun region(current: Gesture): List<LassoPoint> {
        val points=if(current.settings.shape==LassoShape.RECTANGLE) {
            val a=current.points.first(); val b=current.points.last()
            listOf(a,LassoPoint(b.x,a.y),b,LassoPoint(a.x,b.y))
        } else current.points.toList()
        return points
    }
    private fun finishSelection(current: Gesture) {
        overlay.region=emptyList(); overlay.invalidate()
        if (!current.moved && current.settings.inclusion==LassoInclusion.EXCLUSIVE) { select(emptySet()); return }
        val points=if(!current.moved) {
            val center=current.points.first()
            val scale=FloatArray(9).also(transform::getValues)[Matrix.MSCALE_X]
            val r=6f*density/scale
            listOf(LassoPoint(center.x-r,center.y-r),LassoPoint(center.x+r,center.y-r),
                LassoPoint(center.x+r,center.y+r),LassoPoint(center.x-r,center.y+r))
        } else region(current)
        if (points.size<3) { select(emptySet()); return }
        val token=generation
        worker.select(strokes(),points,current.settings.inclusion,!current.moved,
            complete={ if(generation==token) select(it) }, failed={ if(generation==token) failed() })
    }
    private fun finishMove(current: Gesture) {
        val pageId=page?.id ?: return
        val token=generation
        isCommitting=true
        worker.move(pageId,current.sources,offsetX,offsetY,complete={ edit ->
            if(generation==token) publish(edit)
        },failed={ if(generation==token) { isCommitting=false; cancel(); failed(); ready() } })
    }
    private fun delete() {
        if(isCommitting || ids.isEmpty()) return
        val sources=strokes().filter { it.source.id in ids }.associate { it.source.id to it.source }
        publish(SelectionEdit(page?.id ?: return,sources,sources.mapValues { null },emptyMap()))
    }
    private fun publish(edit: SelectionEdit) {
        val sourcePage=page
        prepareEdit(edit)
        if(submit(edit)) {
            // Keep a moved preview until publication; deletion has no intermediate geometry.
            if(page===sourcePage) isCommitting=true
        } else {
            isCommitting=false; cancel(); ready()
        }
    }
    private fun select(value: Set<String>) {
        if(ids!=value) { ids=value.toSet(); changed(ids) }
        refresh()
    }
    private fun documentPoint(x: Float,y: Float): LassoPoint {
        val p=floatArrayOf(x,y); inverse.mapPoints(p); return LassoPoint(p[0],p[1])
    }
    private fun refresh() {
        val selected=strokes().filter { it.source.id in ids }
        val box=RectF()
        var initialized=false
        selected.forEach { entry -> entry.rendered.shape.computeBoundingBox()?.let { bounds ->
            val r=RectF(bounds.xMin,bounds.yMin,bounds.xMax,bounds.yMax)
            r.offset(offsetX,offsetY); transform.mapRect(r)
            if(!initialized) { box.set(r); initialized=true } else box.union(r)
        } }
        overlay.update(if(initialized) box else null,transform)
    }
    fun detach() { cancel(); generation++; isCommitting=false; worker.close() }
    fun attach() { worker=LassoWorker(); worker.prepare(strokes()); refresh() }
    private enum class Action { LASSO,DRAG,DELETE }
    private data class Gesture(val pen:Boolean,val device:Int,val pointer:Int,val action:Action,val start:LassoPoint,
        val points:ArrayList<LassoPoint>,val sources:List<SelectionStroke>,val settings:LassoSettings,var moved:Boolean=false)
}

/** Screen-space controls remain reachable even when selected ink lies outside the physical page. */
internal class SelectionOverlay(context: Context,onDelete:()->Unit):FrameLayout(context) {
    private val density=resources.displayMetrics.density
    val box=RectF()
    val deleteBounds=RectF()
    val dockBounds=RectF()
    val grabBounds=RectF()
    private var inkBounds:RectF?=null
    private val transform=Matrix()
    var region:List<LassoPoint> = emptyList()
    private val line=Paint(Paint.ANTI_ALIAS_FLAG).apply { color=Color.rgb(38,92,180); style=Paint.Style.STROKE; strokeWidth=2*density }
    private val fill=Paint(Paint.ANTI_ALIAS_FLAG).apply { color=0x18265CB4 }
    val deleteButton=ImageButton(context).apply {
        setImageResource(R.drawable.ic_selection_delete)
        contentDescription=context.getString(R.string.ink_selection_delete)
        setBackgroundResource(android.R.drawable.btn_default)
        setOnClickListener { onDelete() }
        visibility=GONE
    }
    init { setWillNotDraw(false); importantForAccessibility=IMPORTANT_FOR_ACCESSIBILITY_NO; addView(deleteButton,LayoutParams((48*density).toInt(),(48*density).toInt())) }
    fun update(bounds:RectF?,matrix:Matrix) { inkBounds=bounds?.let(::RectF); transform.set(matrix); positionControls(); invalidate() }
    private fun positionControls() {
        val ink=inkBounds
        if(ink==null || width<=0 || height<=0) { box.setEmpty(); dockBounds.setEmpty(); grabBounds.setEmpty(); deleteBounds.setEmpty(); deleteButton.visibility=GONE; return }
        val w=maxOf(240*density,ink.width()+16*density)
        val h=maxOf(160*density,ink.height()+16*density)
        box.set(ink.centerX()-w/2,ink.centerY()-h/2,ink.centerX()+w/2,ink.centerY()+h/2)
        val dockWidth=w.coerceAtMost(width.toFloat())
        val dockHeight=h.coerceAtMost(height.toFloat())
        val x=ink.centerX().coerceIn(dockWidth/2,width-dockWidth/2)
        val y=ink.centerY().coerceIn(dockHeight/2,height-dockHeight/2)
        dockBounds.set(x-dockWidth/2,y-dockHeight/2,x+dockWidth/2,y+dockHeight/2)
        val target=48*density
        grabBounds.set(x-target/2,y-target/2,x+target/2,y+target/2)
        deleteBounds.set(dockBounds.left,dockBounds.bottom-target,dockBounds.left+target,dockBounds.bottom)
        deleteButton.visibility=VISIBLE
        deleteButton.translationX=deleteBounds.left
        deleteButton.translationY=deleteBounds.top
    }
    override fun onSizeChanged(w:Int,h:Int,oldw:Int,oldh:Int) { super.onSizeChanged(w,h,oldw,oldh); positionControls() }
    override fun onDraw(canvas:Canvas) {
        super.onDraw(canvas)
        if(!box.isEmpty) {
            canvas.drawRect(box,line)
            if(box.centerX()!=dockBounds.centerX() || box.centerY()!=dockBounds.centerY()) {
                // A docked grab pad reaches off-page selections without changing their geometry or pivot.
                canvas.drawLine(box.centerX(),box.centerY(),grabBounds.centerX(),grabBounds.centerY(),line)
                canvas.drawRect(grabBounds,fill); canvas.drawRect(grabBounds,line)
                val x=grabBounds.centerX(); val y=grabBounds.centerY(); val r=8*density
                canvas.drawLine(x-r,y,x+r,y,line); canvas.drawLine(x,y-r,x,y+r,line)
            }
        }
        if(region.size>=2) {
            val path=Path().apply {
                fillType=Path.FillType.EVEN_ODD
                moveTo(region.first().x,region.first().y)
                region.drop(1).forEach { lineTo(it.x,it.y) }; close(); transform(transform)
            }
            canvas.drawPath(path,fill); canvas.drawPath(path,line)
        }
    }
}
