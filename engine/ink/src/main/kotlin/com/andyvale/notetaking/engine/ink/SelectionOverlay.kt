package com.andyvale.notetaking.engine.ink

import android.content.Context
import android.graphics.*
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.Toast
import com.andyvale.notetaking.core.document.LassoPoint
import kotlin.math.ceil

internal enum class SelectionAction { EDIT, CONVERT_FORMULA, DUPLICATE, COPY, CUT, DELETE, PASTE, SCALE_TL, SCALE_TR, SCALE_BL, SCALE_BR, RESIZE_L, RESIZE_R, RESIZE_T, RESIZE_B, ROTATE, MIRROR_H, MIRROR_V }

/** Screen-space controls remain reachable when selected ink is outside the physical page. */
internal class SelectionOverlay(context: Context,onAction:(SelectionAction)->Unit):FrameLayout(context) {
    var compatibleOnly=false
    var imageFrame=false
    var canEditText=false
    var canConvertFormula=false
    private val density=resources.displayMetrics.density
    val box=RectF()
    val dockBounds=RectF()
    val grabBounds=RectF()
    val handleFrame=RectF()
    private var explicitFrame:RectF?=null
    private val bounds=SelectionAction.entries.associateWith { RectF() }
    val deleteBounds:RectF get()=bounds.getValue(SelectionAction.DELETE)
    private var inkBounds:RectF?=null
    private var pastePosition:LassoPoint?=null
    private val transform=Matrix()
    var region:List<LassoPoint> = emptyList()
    private val line=Paint(Paint.ANTI_ALIAS_FLAG).apply { color=Color.rgb(38,92,180); style=Paint.Style.STROKE; strokeWidth=2*density }
    private val border=Paint(line).apply {
        strokeWidth=density
        strokeCap=Paint.Cap.ROUND
        pathEffect=DashPathEffect(floatArrayOf(density,3*density),0f)
    }
    private val fill=Paint(Paint.ANTI_ALIAS_FLAG).apply { color=0x18265CB4 }
    private val buttons=SelectionAction.entries.associateWith { action -> ImageButton(context).apply {
        val (icon,label)=when(action) {
            SelectionAction.EDIT -> R.drawable.ic_selection_edit to R.string.ink_selection_edit_text
            SelectionAction.CONVERT_FORMULA -> R.drawable.ic_selection_edit to R.string.ink_convert_formula
            SelectionAction.DUPLICATE -> R.drawable.ic_selection_duplicate to R.string.ink_selection_duplicate
            SelectionAction.DELETE -> R.drawable.ic_selection_delete to R.string.ink_selection_delete
            SelectionAction.COPY -> R.drawable.ic_selection_copy to R.string.ink_selection_copy
            SelectionAction.CUT -> R.drawable.ic_selection_cut to R.string.ink_selection_cut
            SelectionAction.PASTE -> R.drawable.ic_selection_paste to R.string.ink_selection_paste
            SelectionAction.SCALE_TL,SelectionAction.SCALE_BR,SelectionAction.SCALE_TR,SelectionAction.SCALE_BL ->
                R.drawable.ic_selection_scale_dot to R.string.ink_selection_scale
            SelectionAction.RESIZE_L,SelectionAction.RESIZE_R -> R.drawable.ic_selection_scale_dot to R.string.ink_selection_resize_width
            SelectionAction.RESIZE_T,SelectionAction.RESIZE_B -> R.drawable.ic_selection_scale_dot to R.string.ink_selection_resize_height
            SelectionAction.ROTATE -> R.drawable.ic_selection_rotate to R.string.ink_selection_rotate
            SelectionAction.MIRROR_H -> R.drawable.ic_selection_mirror_h to R.string.ink_selection_mirror_h
            SelectionAction.MIRROR_V -> R.drawable.ic_selection_mirror_v to R.string.ink_selection_mirror_v
        }
        if(!action.name.startsWith("RESIZE_")) setImageResource(icon)
        contentDescription=context.getString(label)
        if(action.name.startsWith("SCALE_") || action.name.startsWith("RESIZE_")) setBackgroundColor(Color.TRANSPARENT)
        else setBackgroundResource(android.R.drawable.btn_default)
        setOnClickListener { onAction(action) }
        visibility=GONE
    } }
    val deleteButton:ImageButton get()=buttons.getValue(SelectionAction.DELETE)
    init {
        setWillNotDraw(false);importantForAccessibility=IMPORTANT_FOR_ACCESSIBILITY_NO
        buttons.values.forEach { addView(it,LayoutParams((48*density).toInt(),(48*density).toInt())) }
    }
    fun announceCopied() { Toast.makeText(context,R.string.ink_selection_copied,Toast.LENGTH_SHORT).show() }
    fun press(name:String) { buttons.forEach { (action,button)->button.isPressed=action.name==name } }
    fun setBusy(value:Boolean) { buttons.values.forEach { it.isEnabled=!value } }
    fun actionBounds(action:SelectionAction):RectF=bounds.getValue(action)
    fun actionAt(x:Float,y:Float):SelectionAction? {
        val hits=SelectionAction.entries.filter { buttons.getValue(it).visibility==VISIBLE && bounds.getValue(it).contains(x,y) }
        // Named actions beat edge bands; nearest handles remain usable when a frame is tiny.
        return hits.filter { !it.name.startsWith("RESIZE_") }.minByOrNull {
            val r=bounds.getValue(it);kotlin.math.hypot(x-r.centerX(),y-r.centerY())
        } ?: hits.firstOrNull() ?: edgeAt(x,y)
    }
    private fun edgeAt(x:Float,y:Float):SelectionAction? {
        if((compatibleOnly && !imageFrame) || handleFrame.isEmpty || grabBounds.contains(x,y)) return null
        val f=handleFrame;val r=24*density
        val candidates=listOf(SelectionAction.RESIZE_L to kotlin.math.abs(x-f.left),SelectionAction.RESIZE_R to kotlin.math.abs(x-f.right),
            SelectionAction.RESIZE_T to kotlin.math.abs(y-f.top),SelectionAction.RESIZE_B to kotlin.math.abs(y-f.bottom))
        return candidates.filter { (a,d) -> d<=r && if(a==SelectionAction.RESIZE_L || a==SelectionAction.RESIZE_R) y in f.top..f.bottom else x in f.left..f.right }
            .minByOrNull { it.second }?.first
    }
    fun showPaste(x:Float,y:Float) { pastePosition=LassoPoint(x,y);positionControls();invalidate() }
    fun dismissPaste() { pastePosition=null;positionControls();invalidate() }
    fun update(value:RectF?,matrix:Matrix,frame:RectF?=null) {
        inkBounds=value?.let(::RectF);explicitFrame=frame?.let(::RectF);transform.set(matrix);positionControls();invalidate()
    }
    private fun place(action:SelectionAction,rect:RectF?) {
        val button=buttons.getValue(action)
        if(rect==null || (action==SelectionAction.EDIT && !canEditText) || (action==SelectionAction.CONVERT_FORMULA && !canConvertFormula) || (compatibleOnly && ((!imageFrame && action.name.startsWith("RESIZE_")) || action in listOf(SelectionAction.ROTATE,SelectionAction.MIRROR_H,SelectionAction.MIRROR_V)))) { bounds.getValue(action).setEmpty();button.visibility=GONE;button.isPressed=false;return }
        if (action.name.startsWith("RESIZE_") && imageFrame != (button.drawable != null)) {
            button.setImageResource(if (imageFrame) R.drawable.ic_selection_scale_dot else 0)
        }
        bounds.getValue(action).set(rect);button.visibility=VISIBLE
        button.translationX=rect.left;button.translationY=rect.top
    }
    private fun positionControls() {
        val target=48*density
        val ink=inkBounds
        if(ink==null || width<=0 || height<=0) {
            box.setEmpty();dockBounds.setEmpty();grabBounds.setEmpty();handleFrame.setEmpty()
            SelectionAction.entries.filter { it!=SelectionAction.PASTE }.forEach { place(it,null) }
        } else {
            val columns=(width/target).toInt().coerceIn(1,4)
            val rows=ceil(4f/columns).toInt()
            val w=maxOf(288*density,ink.width()+16*density)
            val transformRow=0f
            val h=maxOf(192*density,2*maxOf(target+transformRow,rows*target)+target,ink.height()+16*density)
            box.set(ink.centerX()-w/2,ink.centerY()-h/2,ink.centerX()+w/2,ink.centerY()+h/2)
            explicitFrame?.let { box.set(it);box.inset(-target/2,-target/2) }
            val dw=maxOf(w,box.width()).coerceAtMost(width.toFloat())
            val availableHeight=(height-target-rows*target).coerceAtLeast(target)
            val dh=maxOf(h,box.height()).coerceAtMost(availableHeight)
            val x=box.centerX().coerceIn(dw/2,width-dw/2)
            val y=box.centerY().coerceIn(target+dh/2,maxOf(target+dh/2,height-rows*target-dh/2))
            dockBounds.set(x-dw/2,y-dh/2,x+dw/2,y+dh/2)
            handleFrame.set(if(explicitFrame==null) RectF(dockBounds).apply { inset(target/2,target/2) } else requireNotNull(explicitFrame))
            // Native targets dock individually; the actual dotted frame can leave the page.
            handleFrame.set(handleFrame.left.coerceIn(target/2,width-target/2),handleFrame.top.coerceIn(target*1.5f,maxOf(target*1.5f,height-target*1.5f)),
                handleFrame.right.coerceIn(target/2,width-target/2),handleFrame.bottom.coerceIn(target*1.5f,maxOf(target*1.5f,height-target*1.5f)))
            val grabY=if(handleFrame.width()<2*target || handleFrame.height()<2*target) dockBounds.bottom-target/2 else y
            grabBounds.set(x-target/2,grabY-target/2,x+target/2,grabY+target/2)
            listOf(SelectionAction.DUPLICATE,SelectionAction.COPY,SelectionAction.CUT,SelectionAction.DELETE).forEachIndexed { i,action ->
                val left=dockBounds.centerX()-columns*target/2+(i%columns)*target
                val top=(dockBounds.bottom+(i/columns)*target).coerceAtMost(height-target)
                place(action,RectF(left,top,left+target,top+target))
            }
            fun handle(action:SelectionAction,cx:Float,cy:Float) = place(action,RectF(cx-target/2,cy-target/2,cx+target/2,cy+target/2))
            handle(SelectionAction.SCALE_TL,handleFrame.left,handleFrame.top)
            handle(SelectionAction.SCALE_TR,handleFrame.right,handleFrame.top)
            handle(SelectionAction.SCALE_BL,handleFrame.left,handleFrame.bottom)
            handle(SelectionAction.SCALE_BR,handleFrame.right,handleFrame.bottom)
            handle(SelectionAction.RESIZE_L,handleFrame.left,handleFrame.centerY())
            handle(SelectionAction.RESIZE_R,handleFrame.right,handleFrame.centerY())
            handle(SelectionAction.RESIZE_T,handleFrame.centerX(),handleFrame.top)
            handle(SelectionAction.RESIZE_B,handleFrame.centerX(),handleFrame.bottom)
            place(SelectionAction.EDIT,RectF(dockBounds.centerX()-target/2,(dockBounds.top-target).coerceAtLeast(0f),dockBounds.centerX()+target/2,dockBounds.top.coerceAtLeast(target)))
            place(SelectionAction.CONVERT_FORMULA,RectF(dockBounds.centerX()-target/2,(dockBounds.top-target).coerceAtLeast(0f),dockBounds.centerX()+target/2,dockBounds.top.coerceAtLeast(target)))
            listOf(SelectionAction.MIRROR_H,SelectionAction.ROTATE,SelectionAction.MIRROR_V).forEachIndexed { i,action ->
                val left=dockBounds.centerX()+(i-1.5f)*target
                val top=(dockBounds.top-target-transformRow).coerceAtLeast(0f)
                place(action,RectF(left,top,left+target,top+target))
            }
        }
        val paste=pastePosition
        if(paste==null || width<target || height<target) place(SelectionAction.PASTE,null)
        else {
            val x=paste.x.coerceIn(target/2,width-target/2);val y=paste.y.coerceIn(target/2,height-target/2)
            place(SelectionAction.PASTE,RectF(x-target/2,y-target/2,x+target/2,y+target/2))
        }
    }
    override fun onSizeChanged(w:Int,h:Int,oldw:Int,oldh:Int) { super.onSizeChanged(w,h,oldw,oldh);positionControls() }
    override fun onDraw(canvas:Canvas) {
        super.onDraw(canvas)
        if(!box.isEmpty) {
            // Dots are centered in generous invisible corner targets, on the thin frame.
            canvas.drawRect(RectF(box).apply { inset(24*density,24*density) },border)
            if(kotlin.math.hypot(box.centerX()-grabBounds.centerX(),box.centerY()-grabBounds.centerY())>density) {
                canvas.drawLine(box.centerX(),box.centerY(),grabBounds.centerX(),grabBounds.centerY(),line)
                canvas.drawRect(grabBounds,fill);canvas.drawRect(grabBounds,border)
                val x=grabBounds.centerX();val y=grabBounds.centerY();val r=8*density
                canvas.drawLine(x-r,y,x+r,y,line);canvas.drawLine(x,y-r,x,y+r,line)
            }
        }
        if(region.size>=2) {
            val path=Path().apply {
                fillType=Path.FillType.EVEN_ODD;moveTo(region.first().x,region.first().y)
                region.drop(1).forEach { lineTo(it.x,it.y) };close();transform(transform)
            }
            canvas.drawPath(path,fill);canvas.drawPath(path,line)
        }
    }
}
