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
    private val clipboard: StrokeClipboard = ApplicationStrokeClipboard.instance,
    private val newIdentity: () -> String = { java.util.UUID.randomUUID().toString() },
) {
    val overlay = SelectionOverlay(context, ::performAction)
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
    var isCommitting = false
        private set(value) { field=value; overlay.setBusy(value) }
    private var awaitingInsertion: SelectionEdit? = null
    private var pastePoint: LassoPoint? = null
    val hasClipboard: Boolean get() = clipboard.snapshot != null
    val penActive: Boolean get() = gesture?.pen == true
    internal val isDragging: Boolean get() = gesture?.action == Action.DRAG

    fun setPage(value: NotePage) {
        if (page === value) return
        val differentPage = page?.id != value.id
        val acceptedInsertion=awaitingInsertion?.takeIf { edit ->
            !differentPage && edit.insertions.values.flatten().all { inserted ->
                value.layers.any { layer -> layer.elements.any { it === inserted } }
            }
        }
        awaitingInsertion=null
        dismissPaste()
        generation++; worker.invalidate()
        gesture = null
        overlay.region=emptyList()
        overlay.press("")
        offsetX = 0f; offsetY = 0f
        isCommitting = false
        page = value
        if (acceptedInsertion != null) select(acceptedInsertion.selectAfter.orEmpty())
        else if (differentPage) select(emptySet()) else {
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
    /** Window changes cancel contacts, not completed button actions awaiting ordered publication. */
    fun cancelActiveGesture() { if(gesture!=null) cancel() }
    fun cancel() {
        generation++; worker.invalidate()
        val wasCommitting=isCommitting
        isCommitting=false
        gesture = null
        offsetX=0f; offsetY=0f
        if (!isCommitting) preview(emptySet(),0f,0f)
        overlay.press("")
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
        dismissPaste()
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

    private fun hit(x: Float,y: Float): Action? {
        if(isCommitting) return null
        overlay.actionAt(x,y)?.let { return Action.valueOf(it.name) }
        if(ids.isNotEmpty() && (overlay.box.contains(x,y) || overlay.grabBounds.contains(x,y))) return Action.DRAG
        return null
    }
    fun canOfferPasteAt(x: Float,y: Float): Boolean = hasClipboard && hit(x,y)==null && !isCommitting
    fun showPaste(x: Float,y: Float) {
        pastePoint=documentPoint(x,y)
        overlay.showPaste(x,y)
    }
    fun dismissPaste() { pastePoint=null; overlay.dismissPaste() }

    private fun begin(event: MotionEvent,pen: Boolean,action: Action) {
        generation++; worker.invalidate()
        val i=event.actionIndex
        val start=LassoPoint(event.getX(i),event.getY(i))
        gesture=Gesture(pen,event.deviceId,event.getPointerId(i),action,start,
            arrayListOf(documentPoint(start.x,start.y)), strokes().filter { it.source.id in ids },settings)
        overlay.press(action.name)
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
                else -> Unit
            }
        }
        if (event.actionMasked==MotionEvent.ACTION_UP || event.actionMasked==MotionEvent.ACTION_POINTER_UP) {
            if (event.flags and MotionEvent.FLAG_CANCELED != 0) { cancel(); return }
            gesture=null
            overlay.press("")
            when(current.action) {
                Action.LASSO -> finishSelection(current)
                Action.DRAG -> if (current.moved && (offsetX!=0f || offsetY!=0f)) finishMove(current) else cancel()
                else -> {
                    val action=SelectionAction.valueOf(current.action.name)
                    if(!current.moved && overlay.actionBounds(action).contains(event.getX(i),event.getY(i))) performAction(action)
                    else cancel()
                }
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
    private fun selected()=strokes().filter { it.source.id in ids }
    private fun selectedBounds(entries: List<SelectionStroke>): RectF? {
        var result:RectF?=null
        entries.forEach { entry -> entry.rendered.shape.computeBoundingBox()?.let {
            val box=RectF(it.xMin,it.yMin,it.xMax,it.yMax)
            if(result==null) result=box else result?.union(box)
        } }
        return result
    }
    private fun performAction(action: SelectionAction) {
        if(isCommitting) return
        if(gesture!=null) cancel()
        when(action) {
            SelectionAction.DELETE -> delete()
            SelectionAction.COPY,SelectionAction.CUT -> {
                val entries=selected(); val bounds=selectedBounds(entries) ?: return
                val source=entries.map { it.source }
                val copy={ clipboard.copy(source,bounds.centerX(),bounds.centerY()); overlay.announceCopied() }
                if(action==SelectionAction.COPY) copy()
                else publish(SelectionEdit(page?.id ?: return,source.associateBy { it.id },source.associate { it.id to null },emptyMap()),copy)
            }
            SelectionAction.DUPLICATE -> duplicate()
            SelectionAction.PASTE -> paste()
        }
    }
    private fun duplicate() {
        val current=page ?: return
        val originals=selected(); if(originals.isEmpty()) return
        var order=current.layers.flatMap { it.elements }.filterIsInstance<DocumentElement.InkStroke>().maxOfOrNull { it.captureOrder } ?: -1
        val destinations=current.layers.associate { layer -> layer.id to layer.elements.filterIsInstance<DocumentElement.InkStroke>()
            .filter { it.id in ids }.map { it.copy(id=newIdentity(),captureOrder=++order) } }.filterValues { it.isNotEmpty() }
        val scale=FloatArray(9).also(transform::getValues)[Matrix.MSCALE_X]
        insert(current.id,originals.associate { it.source.id to it.source },destinations,12*density/scale,12*density/scale)
    }
    private fun paste() {
        val point=pastePoint ?: return
        val snapshot=clipboard.snapshot ?: return
        val current=page ?: return
        val layer=current.layers.firstOrNull() ?: return
        var order=current.layers.flatMap { it.elements }.filterIsInstance<DocumentElement.InkStroke>().maxOfOrNull { it.captureOrder } ?: -1
        val copies=snapshot.strokes.map { it.copy(id=newIdentity(),captureOrder=++order) }
        insert(current.id,emptyMap(),mapOf(layer.id to copies),point.x-snapshot.centerX,point.y-snapshot.centerY)
    }
    private fun insert(pageId:String, expected:Map<String,DocumentElement.InkStroke>,
        destinations:Map<String,List<DocumentElement.InkStroke>>,dx:Float,dy:Float) {
        val token=generation
        isCommitting=true
        worker.insert(pageId,expected,destinations,dx,dy,complete={ edit ->
            if(generation==token) publish(edit)
        },failed={ if(generation==token) { isCommitting=false; cancel(); failed(); ready() } })
    }
    /** Returns false while an earlier edit is awaiting publication, allowing the owner to retry. */
    fun recolor(pageId:String, requestedIds:Set<String>,argb:Int):Boolean {
        if(isCommitting) return false
        if(gesture!=null) cancel()
        if(page?.id!=pageId || ids!=requestedIds || ids.isEmpty()) return true
        val entries=selected()
        if(entries.all { it.source.brush.colorArgb.toInt()==argb }) return true
        val token=generation
        isCommitting=true
        worker.recolor(pageId,entries,argb,complete={ edit -> if(generation==token) publish(edit) },
            failed={ if(generation==token) { isCommitting=false; cancel(); failed(); ready() } })
        return true
    }

    private fun delete() {
        if(isCommitting || ids.isEmpty()) return
        val sources=strokes().filter { it.source.id in ids }.associate { it.source.id to it.source }
        publish(SelectionEdit(page?.id ?: return,sources,sources.mapValues { null },emptyMap()))
    }
    private fun publish(edit: SelectionEdit, onAccepted: () -> Unit = {}) {
        val sourcePage=page
        awaitingInsertion=edit.takeIf { it.insertions.isNotEmpty() }
        prepareEdit(edit)
        if(submit(edit)) {
            onAccepted()
            // Keep a moved preview until publication; deletion has no intermediate geometry.
            if(page===sourcePage) isCommitting=true
        } else {
            awaitingInsertion=null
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
    private enum class Action { LASSO,DRAG,DUPLICATE,DELETE,COPY,CUT,PASTE }
    private data class Gesture(val pen:Boolean,val device:Int,val pointer:Int,val action:Action,val start:LassoPoint,
        val points:ArrayList<LassoPoint>,val sources:List<SelectionStroke>,val settings:LassoSettings,var moved:Boolean=false)
}
