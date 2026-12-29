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
import kotlin.math.atan2
import kotlin.math.PI

/** Owns provisional gestures and worker generations; nothing here changes document truth. */
internal class LassoController(
    private val context: Context,
    private val strokes: () -> List<SelectionStroke>,
    private val preview: (Set<String>, StrokeTransform) -> Unit,
    private val meshPreview: (Map<String,androidx.ink.strokes.Stroke>) -> Unit,
    private val prepareEdit: (SelectionEdit) -> Unit,
    private val submit: (SelectionEdit) -> Boolean,
    private val changed: (Set<String>) -> Unit,
    private val ready: () -> Unit,
    private val failed: () -> Unit,
    private val editText: (DocumentElement.TextElement) -> Unit = {},
    private val convertFormula:(DocumentElement.NativeGraphic)->Unit = {},
    private val clipboard: StrokeClipboard = ApplicationStrokeClipboard.instance,
    private val newIdentity: () -> String = { java.util.UUID.randomUUID().toString() },
) {
    var onTranslationFinished: (List<SelectionStroke>,LassoPoint,Float,Float)->Boolean = { _,_,_,_ -> false }
    var onDragPosition:(Float,Float)->Unit={_,_->}
    var onDragStopped:()->Unit={}
    val translationDragging get()=gesture?.action==Action.DRAG
    fun updateDragAfterViewport(x:Float,y:Float) {
        val current=gesture?.takeIf { it.action==Action.DRAG } ?: return
        val start=current.points.first();val end=documentPoint(x,y)
        current.moved=true
        editTransform=StrokeTransform(dx=end.x-start.x,dy=end.y-start.y)
        retainedFrame?.let { liveFrame=RectF(it).apply { editTransform.toMatrix().mapRect(this) } }
        preview(ids,editTransform);refresh()
    }
    val overlay = SelectionOverlay(context, ::performAction)
    var settings = LassoSettings()
    var ids: Set<String> = emptySet(); private set
    private var page: NotePage? = null
    private var worker = LassoWorker(context)
    private var generation = 0
    private val transform = Matrix()
    private val inverse = Matrix()
    private val density = context.resources.displayMetrics.density
    private val slop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()
    private var gesture: Gesture? = null
    private var editTransform = StrokeTransform()
    private var retainedFrame:RectF?=null
    private var liveFrame:RectF?=null
    private var awaitingFrame:Pair<SelectionEdit,RectF>?=null
    private var sideRequest:SidePreview?=null
    private var sideBusy=false
    private var sideScheduled=false
    private val sideFrame=Runnable { runSidePreview() }
    var isCommitting = false
        private set(value) { field=value; overlay.setBusy(value) }
    private var awaitingInsertion: SelectionEdit? = null
    private var pastePoint: LassoPoint? = null
    val hasClipboard: Boolean get() = clipboard.snapshot != null
    val penActive: Boolean get() = gesture?.pen == true
    internal val isDragging: Boolean get() = gesture?.action?.isTransform == true

    fun setPage(value: NotePage) {
        if (page === value) return
        onDragStopped()
        val differentPage = page?.id != value.id
        val acceptedInsertion=awaitingInsertion?.takeIf { edit ->
            !differentPage && edit.insertions.values.flatten().all { inserted ->
                value.layers.any { layer -> layer.elements.any { it === inserted } }
            }
        }
        val acceptedFrame=awaitingFrame?.takeIf { (edit,_) -> !differentPage && edit.replacements.all { (id,replacement) ->
            value.layers.any { layer -> layer.elements.any { it.id==id && it===replacement } }
        } }?.second
        awaitingFrame=null
        stopSidePreview()
        retainedFrame=acceptedFrame
        liveFrame=null
        awaitingInsertion=null
        dismissPaste()
        generation++; worker.invalidate()
        gesture = null
        overlay.region=emptyList()
        overlay.press("")
        editTransform = StrokeTransform()
        isCommitting = false
        page = value
        if (acceptedInsertion != null) select(acceptedInsertion.selectAfter.orEmpty())
        else if (differentPage) select(emptySet()) else {
            val surviving = value.layers.flatMap { it.elements }.mapTo(HashSet()) { it.id }
            select(ids.intersect(surviving))
        }
        preview(emptySet(),StrokeTransform())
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
        onDragStopped()
        generation++; worker.invalidate()
        val wasCommitting=isCommitting
        isCommitting=false
        gesture = null
        editTransform=StrokeTransform()
        awaitingFrame=null;liveFrame=null;stopSidePreview()
        if (!isCommitting) preview(emptySet(),StrokeTransform())
        overlay.press("")
        overlay.region = emptyList(); refresh()
        if(wasCommitting) ready()
    }

    fun handlePen(event: MotionEvent, lasso: Boolean, allowEraser:Boolean=false, forceLasso:Boolean=false,editOnTap:Boolean=false): Boolean {
        val active = gesture
        if (active?.pen == true) {
            if (event.deviceId != active.device) return false
            val i=event.findPointerIndex(active.pointer)
            if(event.actionMasked != MotionEvent.ACTION_CANCEL && i>=0 && event.getToolType(i)!=MotionEvent.TOOL_TYPE_STYLUS && !(allowEraser && event.getToolType(i)==MotionEvent.TOOL_TYPE_ERASER)) return false
            handle(event)
            return true
        }
        if (event.actionMasked != MotionEvent.ACTION_DOWN && event.actionMasked != MotionEvent.ACTION_POINTER_DOWN) return false
        if (event.getToolType(event.actionIndex) != MotionEvent.TOOL_TYPE_STYLUS && !(allowEraser && event.getToolType(event.actionIndex)==MotionEvent.TOOL_TYPE_ERASER)) return false
        val x=event.getX(event.actionIndex); val y=event.getY(event.actionIndex)
        val action = if(forceLasso)null else hit(x,y)
        if (action != null) { begin(event,true,action,editOnTap); return true }
        dismissPaste()
        select(emptySet())
        if (!lasso) return false
        begin(event,true,Action.LASSO)
        return true
    }

    /** Called only with the shared filter's eligible contacts, never raw fingers. */
    fun handleFinger(event: MotionEvent,editOnTap:Boolean=false): Boolean {
        if (event.pointerCount > 1) { cancelFinger(); return false }
        if (gesture?.pen == true) return false
        if (gesture != null) { handle(event); return true }
        if (event.actionMasked != MotionEvent.ACTION_DOWN) return false
        val action = hit(event.x,event.y) ?: return false
        begin(event,false,action,editOnTap)
        return true
    }

    fun dismissSelection() {
        if (!isCommitting && gesture==null && ids.isNotEmpty()) select(emptySet())
    }

    fun owns(x:Float,y:Float)=hit(x,y)!=null
    /** Direct field contact uses the same local transform/atomic command path as lasso. */
    fun beginBody(event:MotionEvent,pen:Boolean,id:String,editOnTap:Boolean=true) {
        if(isCommitting)return
        select(setOf(id));begin(event,pen,Action.DRAG,editOnTap=editOnTap)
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

    private fun begin(event: MotionEvent,pen: Boolean,action: Action,editOnTap:Boolean=false) {
        generation++; worker.invalidate()
        val i=event.actionIndex
        val start=LassoPoint(event.getX(i),event.getY(i))
        val frame=RectF(overlay.handleFrame).apply { inverse.mapRect(this) }
        val sources=selected()
        val sourceBounds=selectedBounds(sources)
        if (overlay.imageFrame && sourceBounds != null) frame.set(sourceBounds)
        val resize=if(action.isResize) AnchoredResize(frame,SelectionAction.valueOf(action.name),documentPoint(start.x,start.y)) else null
        gesture=Gesture(pen,event.deviceId,event.getPointerId(i),action,start,
            arrayListOf(documentPoint(start.x,start.y)), sources,settings,sourceBounds,
            pivot=sourceBounds?.let { LassoPoint(it.centerX(),it.centerY()) } ?: LassoPoint(0f,0f),
            interactionCenter=LassoPoint(overlay.dockBounds.centerX(),overlay.dockBounds.centerY()),resize=resize,editOnTap=editOnTap)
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
            current.moved = current.moved || event.crossedSlop(i,current.start.x,current.start.y,slop)
            when(current.action) {
                Action.LASSO -> {
                    for (h in 0 until event.historySize) current.points += documentPoint(event.getHistoricalX(i,h),event.getHistoricalY(i,h))
                    current.points += documentPoint(x,y)
                    overlay.region=region(current)
                    overlay.invalidate()
                }
                Action.DRAG -> if (current.moved) {
                    val start=current.points.first(); val end=documentPoint(x,y)
                    editTransform=StrokeTransform(dx=end.x-start.x,dy=end.y-start.y)
                    retainedFrame?.let { liveFrame=RectF(it).apply { editTransform.toMatrix().mapRect(this) } }
                    preview(ids,editTransform); refresh();onDragPosition(x,y)
                }
                Action.SCALE_TL,Action.SCALE_TR,Action.SCALE_BL,Action.SCALE_BR,Action.RESIZE_L,Action.RESIZE_R,Action.RESIZE_T,Action.RESIZE_B,Action.ROTATE -> if(current.moved) {
                    if(current.action==Action.ROTATE) {
                        // Accumulate observed angles across +/-pi and multiple turns.
                        for(h in 0 until event.historySize) current.rotate(event.getHistoricalX(i,h),event.getHistoricalY(i,h))
                        current.rotate(x,y)
                        editTransform=StrokeTransform(current.pivot.x,current.pivot.y,radians=current.rotation)
                        retainedFrame?.let { liveFrame=RectF(it).apply { editTransform.toMatrix().mapRect(this) } }
                    } else {
                        val resize=requireNotNull(current.resize)
                        editTransform=resize.at(documentPoint(x,y),allowFlip=current.sources.all { it.source.supportsInkTransforms }).let { constrainTextScale(it,current.sources) }
                        liveFrame=RectF(resize.frame).apply { editTransform.toMatrix().mapRect(this) }
                    }
                    if(current.action.isSide && !overlay.imageFrame) requestSidePreview(current) else preview(ids,editTransform)
                    refresh()
                }
                else -> Unit
            }
        }
        if (event.actionMasked==MotionEvent.ACTION_UP || event.actionMasked==MotionEvent.ACTION_POINTER_UP) {
            if (event.flags and MotionEvent.FLAG_CANCELED != 0) { cancel(); return }
            gesture=null
            onDragStopped()
            stopSidePreview()
            overlay.press("")
            when(current.action) {
                Action.LASSO -> finishSelection(current)
                Action.DRAG -> if (current.moved && editTransform!=StrokeTransform()) {
                    if(!onTranslationFinished(current.sources,current.points.first(),event.getX(i),event.getY(i)))finishTransform(current.sources)
                } else {
                    cancel()
                    if(!current.moved && current.editOnTap)(current.sources.singleOrNull()?.source as? DocumentElement.TextElement)?.let(editText)
                }
                Action.SCALE_TL,Action.SCALE_TR,Action.SCALE_BL,Action.SCALE_BR,Action.RESIZE_L,Action.RESIZE_R,Action.RESIZE_T,Action.RESIZE_B,Action.ROTATE -> {
                    if(current.moved && editTransform!=StrokeTransform()) finishTransform(current.sources) else cancel()
                }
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
    private fun requestSidePreview(current:Gesture) {
        sideRequest=SidePreview(current,editTransform,generation)
        if(!sideBusy && !sideScheduled) { sideScheduled=true;overlay.postOnAnimation(sideFrame) }
    }
    private fun runSidePreview() {
        sideScheduled=false
        val request=sideRequest ?: return
        sideRequest=null;sideBusy=true
        val pageId=page?.id ?: return
        worker.transform(pageId,request.gesture.sources,request.transform,complete={ edit ->
            if(generation==request.generation) {
                sideBusy=false
                if(gesture===request.gesture) meshPreview(edit.meshes)
                if(sideRequest!=null && !sideScheduled) { sideScheduled=true;overlay.postOnAnimation(sideFrame) }
            }
        },failed={ if(generation==request.generation && gesture===request.gesture) { cancel();failed() } })
    }
    private fun stopSidePreview() {
        overlay.removeCallbacks(sideFrame);sideRequest=null;sideBusy=false;sideScheduled=false
    }
    private data class SidePreview(val gesture:Gesture,val transform:StrokeTransform,val generation:Int)

    private fun finishTransform(sources: List<SelectionStroke>) {
        val pageId=page?.id ?: return
        val token=generation
        isCommitting=true
        worker.transform(pageId,sources,editTransform,complete={ edit ->
            if(generation==token) publish(edit)
        },failed={ if(generation==token) { isCommitting=false; cancel(); failed(); ready() } })
    }
    fun preparePageTransfer(sources:Map<String,DocumentElement>,dx:Float,dy:Float,submit:(PreparedElementTranslation)->Boolean) {
        val token=generation
        isCommitting=true
        worker.translateForTransfer(sources,dx,dy,complete={ translated ->
            if(generation==token && !submit(translated)) { cancel();ready() }
        },failed={ if(generation==token) { cancel();failed();ready() } })
    }
    private fun constrainTextScale(value:StrokeTransform,entries:List<SelectionStroke>):StrokeTransform {
        val sizes=entries.flatMap { (it.source as? DocumentElement.TextElement)?.let { text -> listOf(text.style.sizePoints)+text.fontSizes.map { range -> range.sizePoints } } ?: emptyList() }
        return if(sizes.isEmpty())value else value.copy(scale=value.scale.coerceIn(sizes.maxOf { 1f/it },sizes.minOf { 512f/it }),mirrorX=false,mirrorY=false)
    }
    private fun selected()=strokes().filter { it.source.id in ids }
    private fun selectedBounds(entries: List<SelectionStroke>): RectF? {
        var result:RectF?=null
        entries.forEach { entry -> entry.bounds()?.let {
            val box=RectF(it)
            if(result==null) result=box else result?.union(box)
        } }
        return result
    }
    private fun performAction(action: SelectionAction) {
        if(isCommitting) return
        if(gesture!=null) cancel()
        when(action) {
            SelectionAction.EDIT -> (selected().singleOrNull()?.source as? DocumentElement.TextElement)?.let(editText)
            SelectionAction.CONVERT_FORMULA -> (selected().singleOrNull()?.source as? DocumentElement.NativeGraphic)?.let(convertFormula)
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
            SelectionAction.MIRROR_H,SelectionAction.MIRROR_V,SelectionAction.ROTATE,
            SelectionAction.SCALE_TL,SelectionAction.SCALE_TR,SelectionAction.SCALE_BL,SelectionAction.SCALE_BR,
            SelectionAction.RESIZE_L,SelectionAction.RESIZE_R,SelectionAction.RESIZE_T,SelectionAction.RESIZE_B -> {
                val entries=selected();val bounds=selectedBounds(entries) ?: return
                if(action.name.startsWith("SCALE_") || action.name.startsWith("RESIZE_")) {
                    val frame=RectF(overlay.handleFrame).apply { inverse.mapRect(this) }
                    if (overlay.imageFrame) frame.set(bounds)
                    val resize=AnchoredResize(frame,action,LassoPoint(0f,0f))
                    val horizontal=action==SelectionAction.RESIZE_L || action==SelectionAction.RESIZE_R
                    val vertical=action==SelectionAction.RESIZE_T || action==SelectionAction.RESIZE_B
                    val x=if(vertical) 0f else (if(action==SelectionAction.SCALE_TL || action==SelectionAction.SCALE_BL || action==SelectionAction.RESIZE_L) -1 else 1)*frame.width()*0.1f
                    val y=if(horizontal) 0f else (if(action==SelectionAction.SCALE_TL || action==SelectionAction.SCALE_TR || action==SelectionAction.RESIZE_T) -1 else 1)*frame.height()*0.1f
                    editTransform=constrainTextScale(resize.at(LassoPoint(x,y),allowFlip=entries.all { it.source.supportsInkTransforms }),entries)
                    liveFrame=RectF(frame).apply { editTransform.toMatrix().mapRect(this) }
                } else editTransform=StrokeTransform(bounds.centerX(),bounds.centerY(),
                    scale=if(action.name.startsWith("SCALE_")) 1.1f else 1f,
                    radians=if(action==SelectionAction.ROTATE) (PI/12).toFloat() else 0f,
                    mirrorX=action==SelectionAction.MIRROR_H,mirrorY=action==SelectionAction.MIRROR_V)
                if(!action.name.startsWith("SCALE_") && !action.name.startsWith("RESIZE_")) {
                    retainedFrame?.let { liveFrame=RectF(it).apply { editTransform.toMatrix().mapRect(this) } }
                }
                if(!action.name.startsWith("RESIZE_")) preview(ids,editTransform)
                refresh();finishTransform(entries)
            }
        }
    }
    private fun duplicate() {
        val current=page ?: return
        val originals=selected(); if(originals.isEmpty()) return
        var order=current.layers.flatMap { it.elements }.mapNotNull { it.captureOrderOrNull }.maxOrNull() ?: -1
        val destinations=current.layers.associate { layer -> layer.id to layer.elements.filter { it.id in ids }.map { it.withIdentity(newIdentity(),++order) } }.filterValues { it.isNotEmpty() }
        val scale=FloatArray(9).also(transform::getValues)[Matrix.MSCALE_X]
        insert(current.id,originals.associate { it.source.id to it.source },destinations,12*density/scale,12*density/scale)
    }
    private fun paste() {
        val point=pastePoint ?: return
        val snapshot=clipboard.snapshot ?: return
        val current=page ?: return
        val layer=current.layers.firstOrNull() ?: return
        var order=current.layers.flatMap { it.elements }.mapNotNull { it.captureOrderOrNull }.maxOrNull() ?: -1
        val copies=snapshot.strokes.map { it.withIdentity(newIdentity(),++order) }
        insert(current.id,emptyMap(),mapOf(layer.id to copies),point.x-snapshot.centerX,point.y-snapshot.centerY)
    }
    private fun insert(pageId:String, expected:Map<String,DocumentElement>,
        destinations:Map<String,List<DocumentElement>>,dx:Float,dy:Float) {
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
        if(entries.all { entry -> when(val source=entry.source) {
            is DocumentElement.NativeGraphic -> true
            is DocumentElement.NativeStroke -> if(source.highlighter)(source.colorArgb.toInt() and 0xffffff)==(argb and 0xffffff) else source.colorArgb.toInt()==argb
            else -> source.colorArgb.toInt()==argb
        } }) return true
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
        awaitingFrame=liveFrame?.let { edit to RectF(it) }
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
        if(ids!=value) { retainedFrame=null;liveFrame=null;ids=value.toSet(); changed(ids) }
        refresh()
    }
    private fun documentPoint(x: Float,y: Float): LassoPoint {
        val p=floatArrayOf(x,y); inverse.mapPoints(p); return LassoPoint(p[0],p[1])
    }
    private fun refresh() {
        val selected=gesture?.sources ?: strokes().filter { it.source.id in ids }
        val previewMatrix=editTransform.toMatrix()
        val box=RectF()
        var initialized=false
        val drag=gesture?.takeIf { it.action==Action.DRAG }?.sourceBounds
        if(drag!=null) {
            box.set(drag)
            previewMatrix.mapRect(box)
            transform.mapRect(box)
            initialized=true
        } else selected.forEach { entry -> entry.bounds()?.let { bounds ->
            val r=RectF(bounds)
            previewMatrix.mapRect(r); transform.mapRect(r)
            if(!initialized) { box.set(r); initialized=true } else box.union(r)
        } }
        val frame=(liveFrame ?: retainedFrame)?.let { RectF(it).apply { transform.mapRect(this) } }
        overlay.compatibleOnly=selected.any { !it.source.supportsInkTransforms }
        overlay.canEditText=selected.singleOrNull()?.source is DocumentElement.TextElement
        overlay.canConvertFormula=(selected.singleOrNull()?.source as? DocumentElement.NativeGraphic)?.kind==NativeGraphicKind.PDF_FORMULA
        val image = selected.singleOrNull()?.source as? DocumentElement.NativeGraphic
        val imageFrame = if (initialized && image?.kind?.isImage == true) box else null
        overlay.imageFrame = imageFrame != null
        overlay.update(if(initialized) box else null, transform, imageFrame ?: frame)
    }
    fun detach() { cancel(); generation++; isCommitting=false; worker.close() }
    fun attach() { worker=LassoWorker(context); worker.prepare(strokes()); refresh() }
    private enum class Action { LASSO,DRAG,EDIT,DUPLICATE,DELETE,COPY,CUT,PASTE,SCALE_TL,SCALE_TR,SCALE_BL,SCALE_BR,RESIZE_L,RESIZE_R,RESIZE_T,RESIZE_B,ROTATE,MIRROR_H,MIRROR_V;
        val isSide get()=name.startsWith("RESIZE_")
        val isResize get()=isSide || name.startsWith("SCALE_")
        val isTransform get()=this==DRAG || this==ROTATE || isResize
    }
    private data class Gesture(val pen:Boolean,val device:Int,val pointer:Int,val action:Action,val start:LassoPoint,
        val points:ArrayList<LassoPoint>,val sources:List<SelectionStroke>,val settings:LassoSettings,val sourceBounds:RectF?,
        val pivot:LassoPoint,val interactionCenter:LassoPoint,val resize:AnchoredResize?,var moved:Boolean=false,val editOnTap:Boolean=false) {
        var rotation=0f
        private var lastAngle=atan2(start.y-interactionCenter.y,start.x-interactionCenter.x)
        fun rotate(x:Float,y:Float) {
            if(hypot(x-interactionCenter.x,y-interactionCenter.y)<1f) return
            val angle=atan2(y-interactionCenter.y,x-interactionCenter.x)
            var delta=angle-lastAngle
            while(delta>PI) delta-=(2*PI).toFloat()
            while(delta< -PI) delta+=(2*PI).toFloat()
            rotation+=delta;lastAngle=angle
        }
    }
}
