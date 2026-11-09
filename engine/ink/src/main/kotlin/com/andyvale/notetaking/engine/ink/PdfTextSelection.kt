package com.andyvale.notetaking.engine.ink

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.widget.Button
import android.widget.FrameLayout
import com.andyvale.notetaking.core.contracts.PdfGlyph
import com.andyvale.notetaking.core.contracts.PdfTextPage
import kotlin.math.abs

/** Page-local derived text interaction; fed only stylus or the shared eligible-finger stream. */
internal class PdfTextSelection(private val context:Context) : DerivedTextTargets {
    private val density=context.resources.displayMetrics.density
    private val matrix=Matrix();private val inverse=Matrix()
    private val point=FloatArray(2)
    private val paint=Paint(Paint.ANTI_ALIAS_FLAG)
    private var glyphs=emptyList<PdfGlyph>()
    private var navigating=false
    private var start=-1;private var end=-1
    private var before= -1 to -1
    private var anchor=-1
    private var pointer=-1;private var device=-1
    private var downX=0f;private var downY=0f;private var moved=false
    private var handle=0;private var copying=false
    private var heldWord=false
    private var wordStart=-1;private var wordEnd=-1
    private var pageWidth=0f;private var pageHeight=0f
    private val leftHandle=RectF();private val rightHandle=RectF();private val copyBounds=RectF()
    var penActive=false;private set
    var enabled=false
        set(value) { if(field!=value) { field=value;clear();overlay.visibility=if(value) View.VISIBLE else View.GONE } }
    val overlay=FrameLayout(context).apply { clipChildren=true;visibility=View.GONE }
    private val drawing=object:View(context) {
        override fun onDraw(canvas:Canvas) {
            if(start<0 || end<0)return
            val save=canvas.save();canvas.concat(this@PdfTextSelection.matrix);canvas.clipRect(0f,0f,pageWidth,pageHeight)
            paint.color=0x663B82F6
            for(i in minOf(start,end)..maxOf(start,end)) {
                val g=glyphs.getOrNull(i) ?: continue
                canvas.drawRect(g.left,g.top,g.right,g.bottom,paint)
            }
            canvas.restoreToCount(save)
            paint.color=0xff2563eb.toInt()
            canvas.drawCircle(leftHandle.centerX(),leftHandle.centerY(),6*density,paint)
            canvas.drawCircle(rightHandle.centerX(),rightHandle.centerY(),6*density,paint)
        }
    }
    private val copyButton=Button(context).apply {
        text=context.getString(R.string.ink_copy_pdf_text)
        contentDescription=text
        setOnClickListener {
            if(start>=0 && end>=0) {
                val text=buildString {
                    for(i in minOf(start,end)..maxOf(start,end)) {
                        val scalar=glyphs[i].codePoint
                        if(Character.isValidCodePoint(scalar) && scalar !in 0xD800..0xDFFF && scalar!=0) appendCodePoint(scalar)
                    }
                }
                if(text.isNotEmpty()) (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager)
                    .setPrimaryClip(ClipData.newPlainText(context.getString(R.string.ink_pdf_text_label),text))
            }
        }
    }
    init {
        overlay.addView(drawing,FrameLayout.LayoutParams(-1,-1))
        overlay.addView(copyButton,FrameLayout.LayoutParams((96*density).toInt(),(48*density).toInt()))
        copyButton.visibility=View.GONE
        overlay.addOnLayoutChangeListener { _,_,_,_,_,_,_,_,_->refresh() }
    }
    fun setPage(width:Float,height:Float) { pageWidth=width;pageHeight=height;glyphs=emptyList();clear() }
    fun setText(text:PdfTextPage) { glyphs=text.glyphs;clear() }
    fun setTransform(value:Matrix) { matrix.set(value);matrix.invert(inverse);refresh() }
    fun clear() { start=-1;end=-1;pointer=-1;penActive=false;copying=false;navigating=false;refresh() }
    fun cancel() { if(pointer>=0) { start=before.first;end=before.second };pointer=-1;penActive=false;copying=false;navigating=false;refresh() }
    private fun hit(x:Float,y:Float):Int {
        point[0]=x;point[1]=y;inverse.mapPoints(point)
        if(point[0]<0 || point[1]<0 || point[0]>pageWidth || point[1]>pageHeight)return -1
        var best=-1;var distance=Float.MAX_VALUE
        val allowance=14*density/(matrix.mapRadius(1f).coerceAtLeast(0.01f))
        glyphs.forEachIndexed { index,g ->
            if(g.right<=g.left || g.bottom<=g.top)return@forEachIndexed
            val dx=maxOf(g.left-point[0],0f,point[0]-g.right)
            val dy=maxOf(g.top-point[1],0f,point[1]-g.bottom)
            val d=dx*dx+dy*dy
            if(dx<=allowance && dy<=allowance && d<distance) { best=index;distance=d }
        }
        return best
    }
    override fun wordAt(x:Float,y:Float):Int? {
        point[0]=x;point[1]=y;inverse.mapPoints(point)
        if(point[0]<0 || point[1]<0 || point[0]>pageWidth || point[1]>pageHeight)return null
        return glyphs.indexOfFirst { g -> point[0]>=g.left && point[0]<=g.right && point[1]>=g.top && point[1]<=g.bottom &&
            !Character.isWhitespace(g.codePoint) && !Character.isSpaceChar(g.codePoint) }.takeIf { it>=0 }
    }
    override fun ownsControls(x:Float,y:Float)=enabled && start>=0 && (leftHandle.contains(x,y) || rightHandle.contains(x,y) || copyBounds.contains(x,y))
    fun beginWord(event:MotionEvent,index:Int) {
        handle(event,event.getToolType(0)==MotionEvent.TOOL_TYPE_STYLUS)
        heldWord=true;anchor=index;start=index;end=index
        fun word(i:Int)=glyphs.getOrNull(i)?.codePoint?.let { Character.isLetterOrDigit(it) || Character.getType(it) in listOf(Character.NON_SPACING_MARK.toInt(),Character.COMBINING_SPACING_MARK.toInt(),Character.ENCLOSING_MARK.toInt()) } ?: false
        while(start>0 && word(start-1))start--
        while(end<glyphs.lastIndex && word(end+1))end++
        wordStart=start;wordEnd=end;anchor=start;refresh()
    }
    fun handle(event:MotionEvent,pen:Boolean):Boolean {
        if(!enabled)return false
        val action=event.actionMasked
        if(!pen) {
            if(penActive)return true
            if(action==MotionEvent.ACTION_DOWN)navigating=false
            if(event.pointerCount>1) { cancel();navigating=true;return false }
            if(navigating) {
                if(action==MotionEvent.ACTION_UP || action==MotionEvent.ACTION_CANCEL)navigating=false
                return false
            }
        }
        if(action==MotionEvent.ACTION_CANCEL) {
            if(!pen || device==event.deviceId)cancel()
            return true
        }
        val actionType=event.getToolType(event.actionIndex)
        val penAction=actionType==MotionEvent.TOOL_TYPE_STYLUS || actionType==MotionEvent.TOOL_TYPE_ERASER
        val at=event.findPointerIndex(pointer)
        val starting=action==MotionEvent.ACTION_DOWN || action==MotionEvent.ACTION_POINTER_DOWN
        if(pen && starting && !penAction)return true
        if(starting) {
            heldWord=false;before=start to end
            pointer=event.getPointerId(event.actionIndex);device=event.deviceId;penActive=pen
            downX=event.getX(event.actionIndex);downY=event.getY(event.actionIndex);moved=false
            copying=start>=0 && copyBounds.contains(downX,downY)
            handle=when { start>=0 && leftHandle.contains(downX,downY)->-1;start>=0 && rightHandle.contains(downX,downY)->1;else->0 }
            anchor=when(handle) { -1->end;1->start;else->hit(downX,downY) }
            if(!copying && handle==0) { start=anchor;end=anchor }

            refresh();return true
        }
        if(at<0 || device!=event.deviceId)return true
        val x=event.getX(at);val y=event.getY(at)
        if(abs(x-downX)>ViewConfiguration.get(context).scaledTouchSlop || abs(y-downY)>ViewConfiguration.get(context).scaledTouchSlop) moved=true
        val ending=action==MotionEvent.ACTION_UP || action==MotionEvent.ACTION_POINTER_UP
        if(ending && event.getPointerId(event.actionIndex)!=pointer)return true
        if(event.flags and MotionEvent.FLAG_CANCELED!=0 && ending) { cancel();return true }
        if(action==MotionEvent.ACTION_MOVE && !copying && anchor>=0) {
            val glyph=hit(x,y)
            if(glyph>=0) { start=if(heldWord && glyph<wordStart)wordEnd else anchor;end=if(heldWord && glyph in wordStart..wordEnd)wordEnd else glyph }
            refresh()
        }
        if(action==MotionEvent.ACTION_UP || action==MotionEvent.ACTION_POINTER_UP) {
            if(copying && !moved && copyBounds.contains(x,y)) copyButton.performClick()
            else if(!heldWord && !moved && handle==0 && anchor>=0) {
                start=anchor;end=anchor
                fun word(i:Int)=glyphs.getOrNull(i)?.codePoint?.let { Character.isLetterOrDigit(it) || Character.getType(it) in listOf(Character.NON_SPACING_MARK.toInt(),Character.COMBINING_SPACING_MARK.toInt(),Character.ENCLOSING_MARK.toInt()) } ?: false
                if(word(anchor)) { while(start>0 && word(start-1))start--;while(end<glyphs.lastIndex && word(end+1))end++ }
            }
            pointer=-1;penActive=false;copying=false;refresh()
        }
        return true
    }
    private fun refresh() {
        drawing.invalidate()
        if(start<0 || end<0 || !enabled) { copyButton.visibility=View.GONE;return }
        val a=glyphs.getOrNull(minOf(start,end)) ?: return
        val b=glyphs.getOrNull(maxOf(start,end)) ?: return
        val pad=24*density
        fun handle(rect:RectF,x:Float,y:Float) {
            point[0]=x;point[1]=y;matrix.mapPoints(point)
            val cx=point[0].coerceIn(pad,maxOf(pad,overlay.width-pad))
            val cy=point[1].coerceIn(pad,maxOf(pad,overlay.height-pad))
            rect.set(cx-pad,cy-pad,cx+pad,cy+pad)
        }
        handle(leftHandle,a.left,a.bottom);handle(rightHandle,b.right,b.bottom)
        val width=96*density;val height=48*density
        val x=((leftHandle.centerX()+rightHandle.centerX()-width)/2).coerceIn(0f,maxOf(0f,overlay.width-width))
        val y=(minOf(leftHandle.top,rightHandle.top)-height).coerceIn(0f,maxOf(0f,overlay.height-height))
        copyBounds.set(x,y,x+width,y+height)
        copyButton.x=x;copyButton.y=y;copyButton.visibility=View.VISIBLE
    }
}
