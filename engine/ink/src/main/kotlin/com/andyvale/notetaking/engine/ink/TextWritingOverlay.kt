package com.andyvale.notetaking.engine.ink

import android.content.Context
import android.graphics.Matrix
import android.text.Editable
import android.text.TextWatcher
import android.util.TypedValue
import android.view.MotionEvent
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import com.andyvale.notetaking.core.document.TextDraft
import com.andyvale.notetaking.engine.text.TextTypesetter

/** Native on-page IME owner. Never replaces matching Editable text during recomposition. */
internal class TextWritingOverlay(context: Context, private val typesetter: TextTypesetter,
    private val changed: (TextDraft) -> Unit) : FrameLayout(context) {
    var penActive=false;private set
    private var binding=false
    private var draft:TextDraft?=null
    private val transform=Matrix()
    private val inverse=Matrix()
    private val composingWatcher=object:android.text.SpanWatcher {
        override fun onSpanAdded(text:android.text.Spannable,what:Any,start:Int,end:Int) { if(what!==this)report() }
        override fun onSpanRemoved(text:android.text.Spannable,what:Any,start:Int,end:Int) { if(what!==this)report() }
        override fun onSpanChanged(text:android.text.Spannable,what:Any,oldStart:Int,oldEnd:Int,newStart:Int,newEnd:Int) { if(what!==this)report() }
    }
    internal val editor=object:EditText(context) {
        override fun onSelectionChanged(start:Int,end:Int) { super.onSelectionChanged(start,end);report() }
    }.apply {
        setPadding(0,0,0,0);includeFontPadding=false;setBackgroundColor(0x18ffffff)
        setTextIsSelectable(true);setSingleLine(false);setHorizontallyScrolling(true)
        inputType=android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE or android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        imeOptions=android.view.inputmethod.EditorInfo.IME_FLAG_NO_EXTRACT_UI
        isAutoHandwritingEnabled=false
        fontFeatureSettings="'liga' 0, 'clig' 0"
        contentDescription=context.getString(R.string.ink_writing_field)
        addTextChangedListener(object:TextWatcher {
            override fun beforeTextChanged(s:CharSequence?,start:Int,count:Int,after:Int) {}
            override fun onTextChanged(s:CharSequence?,start:Int,before:Int,count:Int) { report() }
            override fun afterTextChanged(s:Editable?) {}
        })
    }
    init { clipChildren=true;clipToPadding=true;addView(editor,LayoutParams(-2,-2));visibility=GONE }
    private fun report() {
        if(binding)return
        val current=draft ?: return
        val body=editor.text.toString()
        val start=android.view.inputmethod.BaseInputConnection.getComposingSpanStart(editor.text)
        val end=android.view.inputmethod.BaseInputConnection.getComposingSpanEnd(editor.text)
        val next=current.copy(text=body,selectionStart=editor.selectionStart.coerceIn(0,body.length),selectionEnd=editor.selectionEnd.coerceIn(0,body.length),
            composingStart=if(start>=0 && end>=start)start else -1,composingEnd=if(start>=0 && end>=start)end else -1)
        if(next==current)return
        draft=next;changed(next)
    }
    fun bind(value:TextDraft?) {
        val fresh=draft?.elementId!=value?.elementId
        draft=value;visibility=if(value==null)GONE else VISIBLE
        if(value==null) { penActive=false;editor.clearFocus();return }
        binding=true
        try {
            if(editor.text.toString()!=value.text) {
                editor.setText(value.text);editor.setSelection(value.selectionStart.coerceIn(0,value.text.length),value.selectionEnd.coerceIn(0,value.text.length))
            } else if(fresh)editor.setSelection(value.selectionStart,value.selectionEnd)
            if(fresh && value.composingStart>=0)editor.onCreateInputConnection(android.view.inputmethod.EditorInfo())
                ?.setComposingRegion(value.composingStart,value.composingEnd)
            editor.text.setSpan(composingWatcher,0,editor.text.length,android.text.Spanned.SPAN_INCLUSIVE_INCLUSIVE)
            editor.typeface=typesetter.typeface(value.style)
            editor.setTextColor(value.style.colorArgb.toInt())
            editor.setTextSize(TypedValue.COMPLEX_UNIT_PX,value.style.sizePoints)
        } finally { binding=false }
        position()
        if(fresh)editor.post { if(draft?.elementId==value.elementId && isAttachedToWindow) {
            editor.requestFocus();(context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager).showSoftInput(editor,InputMethodManager.SHOW_IMPLICIT)
        } }
    }
    fun setTransform(value:Matrix) { transform.set(value);transform.invert(inverse);position() }
    private fun position() {
        val current=draft ?: return
        val points=floatArrayOf(current.xPoints,current.yPoints);transform.mapPoints(points)
        val scale=transform.mapRadius(1f).coerceAtLeast(.001f)
        editor.pivotX=0f;editor.pivotY=0f;editor.scaleX=scale;editor.scaleY=scale
        editor.translationX=points[0];editor.translationY=points[1]
        editor.minWidth=(48*resources.displayMetrics.density/scale).toInt().coerceAtLeast(1)
        editor.minHeight=(48*resources.displayMetrics.density/scale).toInt().coerceAtLeast(1)
    }
    /** Receives stylus input or the existing filtered finger stream, never raw palm contacts. */
    fun handle(event:MotionEvent):Boolean {
        val current=draft ?: return false
        val pen=event.getToolType(event.actionIndex)==MotionEvent.TOOL_TYPE_STYLUS
        if(pen && (event.actionMasked==MotionEvent.ACTION_DOWN || event.actionMasked==MotionEvent.ACTION_POINTER_DOWN))penActive=true
        if((pen && (event.actionMasked==MotionEvent.ACTION_UP || event.actionMasked==MotionEvent.ACTION_POINTER_UP)) || event.actionMasked==MotionEvent.ACTION_CANCEL)penActive=false
        if(event.pointerCount>1)return false
        val mapped=MotionEvent.obtain(event)
        try {
            mapped.transform(inverse);mapped.offsetLocation(-current.xPoints,-current.yPoints)
            // Contacts outside the field do not finish or discard a draft.
            if(event.actionMasked==MotionEvent.ACTION_DOWN && (mapped.x<0 || mapped.y<0 || mapped.x>editor.width || mapped.y>editor.height))return true
            return editor.dispatchTouchEvent(mapped)
        } finally { mapped.recycle() }
    }
    fun hideKeyboard() { (context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager).hideSoftInputFromWindow(editor.windowToken,0) }
}
