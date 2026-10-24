package com.andyvale.notetaking.engine.ink

import android.content.Context
import android.graphics.*
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.Toast
import com.andyvale.notetaking.core.document.LassoPoint
import kotlin.math.ceil

internal enum class SelectionAction { DUPLICATE, DELETE, COPY, CUT, PASTE }

/** Screen-space controls remain reachable when selected ink is outside the physical page. */
internal class SelectionOverlay(context: Context,onAction:(SelectionAction)->Unit):FrameLayout(context) {
    private val density=resources.displayMetrics.density
    val box=RectF()
    val dockBounds=RectF()
    val grabBounds=RectF()
    private val bounds=SelectionAction.entries.associateWith { RectF() }
    val deleteBounds:RectF get()=bounds.getValue(SelectionAction.DELETE)
    private var inkBounds:RectF?=null
    private var pastePosition:LassoPoint?=null
    private val transform=Matrix()
    var region:List<LassoPoint> = emptyList()
    private val line=Paint(Paint.ANTI_ALIAS_FLAG).apply { color=Color.rgb(38,92,180); style=Paint.Style.STROKE; strokeWidth=2*density }
    private val fill=Paint(Paint.ANTI_ALIAS_FLAG).apply { color=0x18265CB4 }
    private val buttons=SelectionAction.entries.associateWith { action -> ImageButton(context).apply {
        val (icon,label)=when(action) {
            SelectionAction.DUPLICATE -> R.drawable.ic_selection_duplicate to R.string.ink_selection_duplicate
            SelectionAction.DELETE -> R.drawable.ic_selection_delete to R.string.ink_selection_delete
            SelectionAction.COPY -> R.drawable.ic_selection_copy to R.string.ink_selection_copy
            SelectionAction.CUT -> R.drawable.ic_selection_cut to R.string.ink_selection_cut
            SelectionAction.PASTE -> R.drawable.ic_selection_paste to R.string.ink_selection_paste
        }
        setImageResource(icon);contentDescription=context.getString(label)
        setBackgroundResource(android.R.drawable.btn_default)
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
    fun actionAt(x:Float,y:Float):SelectionAction?=SelectionAction.entries.firstOrNull {
        buttons.getValue(it).visibility==VISIBLE && bounds.getValue(it).contains(x,y)
    }
    fun showPaste(x:Float,y:Float) { pastePosition=LassoPoint(x,y);positionControls();invalidate() }
    fun dismissPaste() { pastePosition=null;positionControls();invalidate() }
    fun update(value:RectF?,matrix:Matrix) { inkBounds=value?.let(::RectF);transform.set(matrix);positionControls();invalidate() }
    private fun place(action:SelectionAction,rect:RectF?) {
        val button=buttons.getValue(action)
        if(rect==null) { bounds.getValue(action).setEmpty();button.visibility=GONE;button.isPressed=false;return }
        bounds.getValue(action).set(rect);button.visibility=VISIBLE
        button.translationX=rect.left;button.translationY=rect.top
    }
    private fun positionControls() {
        val target=48*density
        val ink=inkBounds
        if(ink==null || width<=0 || height<=0) {
            box.setEmpty();dockBounds.setEmpty();grabBounds.setEmpty()
            SelectionAction.entries.filter { it!=SelectionAction.PASTE }.forEach { place(it,null) }
        } else {
            val columns=(width/target).toInt().coerceIn(1,4)
            val rows=ceil(4f/columns).toInt()
            val w=maxOf(240*density,ink.width()+16*density)
            val h=maxOf(160*density,96*density+rows*target,ink.height()+16*density)
            box.set(ink.centerX()-w/2,ink.centerY()-h/2,ink.centerX()+w/2,ink.centerY()+h/2)
            val dw=w.coerceAtMost(width.toFloat());val dh=h.coerceAtMost(height.toFloat())
            val x=ink.centerX().coerceIn(dw/2,width-dw/2);val y=ink.centerY().coerceIn(dh/2,height-dh/2)
            dockBounds.set(x-dw/2,y-dh/2,x+dw/2,y+dh/2)
            grabBounds.set(x-target/2,y-target/2,x+target/2,y+target/2)
            SelectionAction.entries.filter { it!=SelectionAction.PASTE }.forEachIndexed { i,action ->
                val left=dockBounds.left+(i%columns)*target
                val top=dockBounds.bottom-rows*target+(i/columns)*target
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
            canvas.drawRect(box,line)
            if(box.centerX()!=dockBounds.centerX() || box.centerY()!=dockBounds.centerY()) {
                canvas.drawLine(box.centerX(),box.centerY(),grabBounds.centerX(),grabBounds.centerY(),line)
                canvas.drawRect(grabBounds,fill);canvas.drawRect(grabBounds,line)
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
