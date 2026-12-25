package com.andyvale.notetaking.engine.ink

import android.content.Context
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.text.Editable
import android.text.TextWatcher
import android.util.Log
import android.util.TypedValue
import android.view.MotionEvent
import android.view.View
import android.widget.ImageButton
import android.widget.EditText
import android.widget.FrameLayout
import androidx.core.view.SoftwareKeyboardControllerCompat
import com.andyvale.notetaking.core.document.*
import com.andyvale.notetaking.engine.text.SourceSizeSpan
import com.andyvale.notetaking.engine.text.SourceSizeSpans
import com.andyvale.notetaking.core.document.TextDraft
import com.andyvale.notetaking.core.document.matchesOriginal
import com.andyvale.notetaking.core.document.stepFont
import com.andyvale.notetaking.engine.text.TextTypesetter
import kotlinx.coroutines.*
import kotlin.math.ceil

private const val IME_TRACE_TAG="TextWritingIme"
private const val TEXT_UNITS=64f

/** One native Editable owns the IME throughout a draft; frame gestures remain local until release. */
internal class TextWritingOverlay(context: Context, private val typesetter: TextTypesetter,
    private val changed: (TextDraft) -> Unit) : FrameLayout(context) {
    var penActive=false;private set
    var viewportGestureActive=false
    private var handwritingInset=0f
    var onOutside: (MotionEvent)->Unit = {}
    var onBackground: ()->Unit = {}
    var onReveal: (Float,Float)->Unit = {_,_->}
    private var binding=false
    private var draft:TextDraft?=null
    private val transform=Matrix()
    private val inverse=Matrix()
    private val frame=RectF()
    private val paint=Paint(Paint.ANTI_ALIAS_FLAG).apply { color=0xff245fbd.toInt();style=Paint.Style.STROKE }
    internal var previewMode=false;private set
    private var previewRequested=false
    private var prepared:com.andyvale.notetaking.engine.text.PreparedText?=null
    private var preparedSource:TextDraft?=null
    private var sourceKeyboard=false
    private var sourceScrollX=0;private var sourceScrollY=0
    private var keyboardPending=false
    private var scope=CoroutineScope(SupervisorJob()+Dispatchers.Main.immediate)
    private val layoutDispatcher=Dispatchers.Default.limitedParallelism(1)
    private var layoutJob:Job?=null
    private var fontJob:Job?=null
    private var sizeRepeatJob:Job?=null
    private var generation=0L
    private var contact=false
    private var control:View?=null
    private var drag:Int?=null // -1 moves the border; 0..7 resize clockwise from top-left.
    private var gestureDraft:TextDraft?=null
    private var downX=0f;private var downY=0f
    private var downAt=0L
    private val touchSlop=android.view.ViewConfiguration.get(context).scaledTouchSlop
    private val dp=resources.displayMetrics.density
    private val handleSize=48*dp
    private val buttons=mutableListOf<ImageButton>()
    private val handles=mutableListOf<View>()
    private fun trace(event:String) {
        if(Log.isLoggable(IME_TRACE_TAG,Log.DEBUG))Log.d(IME_TRACE_TAG,
            "$event field=${System.identityHashCode(editor)} draft=${draft!=null} focus=${editor.hasFocus()} window=${editor.hasWindowFocus()} shown=${editor.isShown} attached=${editor.isAttachedToWindow}")
    }
    private val showKeyboard=Runnable {
        if(keyboardPending && draft!=null && editor.isEnabled && editor.isAttachedToWindow &&
            editor.isShown && editor.isLaidOut && editor.hasWindowFocus() && editor.requestFocus()) {
            keyboardPending=false;trace("show");SoftwareKeyboardControllerCompat(editor).show()
        }
    }
    private fun scheduleKeyboard() { if(keyboardPending) { editor.removeCallbacks(showKeyboard);editor.post(showKeyboard) } }
    private val composingWatcher=object:android.text.SpanWatcher {
        override fun onSpanAdded(text:android.text.Spannable,what:Any,start:Int,end:Int) { if(what!==this && what !is SourceSizeSpan)report() }
        override fun onSpanRemoved(text:android.text.Spannable,what:Any,start:Int,end:Int) { if(what!==this && what !is SourceSizeSpan)report() }
        override fun onSpanChanged(text:android.text.Spannable,what:Any,oldStart:Int,oldEnd:Int,newStart:Int,newEnd:Int) { if(what!==this && what !is SourceSizeSpan)report() }
    }
    internal val editor=object:EditText(context) {
        override fun onSelectionChanged(start:Int,end:Int) { super.onSelectionChanged(start,end);report() }
        override fun onFocusChanged(gainFocus:Boolean,direction:Int,previouslyFocusedRect:android.graphics.Rect?) {
            super.onFocusChanged(gainFocus,direction,previouslyFocusedRect);trace("focus=$gainFocus")
        }
        override fun onWindowFocusChanged(hasWindowFocus:Boolean) { super.onWindowFocusChanged(hasWindowFocus);trace("window=$hasWindowFocus");if(hasWindowFocus)scheduleKeyboard() }
        override fun onVisibilityAggregated(isVisible:Boolean) { super.onVisibilityAggregated(isVisible);trace("visible=$isVisible");if(isVisible)scheduleKeyboard() }
    }.apply {
        setPadding(0,0,0,0);includeFontPadding=false;gravity=android.view.Gravity.TOP or android.view.Gravity.START;setBackgroundColor(0)
        setSingleLine(false);setHorizontallyScrolling(false)
        inputType=android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE or android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        imeOptions=android.view.inputmethod.EditorInfo.IME_FLAG_NO_EXTRACT_UI
        breakStrategy=android.graphics.text.LineBreaker.BREAK_STRATEGY_SIMPLE
        hyphenationFrequency=android.text.Layout.HYPHENATION_FREQUENCY_NONE
        isAutoHandwritingEnabled=false;isFocusableInTouchMode=true;showSoftInputOnFocus=true
        fontFeatureSettings="'liga' 0, 'clig' 0"
        // Android 13 smart classification can finish after a field closes and create
        // a floating toolbar with an expired window token. Native word selection,
        // Cut/Copy/Paste remain available without asynchronous entity suggestions.
        setTextClassifier(android.view.textclassifier.TextClassifier.NO_OP)
        contentDescription=context.getString(R.string.ink_writing_field)
        addTextChangedListener(object:TextWatcher {
            override fun beforeTextChanged(s:CharSequence?,start:Int,count:Int,after:Int) {}
            override fun onTextChanged(s:CharSequence?,start:Int,before:Int,count:Int) { report() }
            override fun afterTextChanged(s:Editable?) {}
        })
    }
    init {
        clipChildren=false;clipToPadding=false;setWillNotDraw(false);isAutoHandwritingEnabled=false
        contentDescription=context.getString(R.string.ink_text_move_frame)
        accessibilityDelegate=object:View.AccessibilityDelegate() {
            override fun onInitializeAccessibilityNodeInfo(host:View,info:android.view.accessibility.AccessibilityNodeInfo) {
                super.onInitializeAccessibilityNodeInfo(host,info)
                listOf(android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_LEFT,
                    android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_RIGHT,
                    android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_UP,
                    android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_DOWN).forEach(info::addAction)
            }
            override fun performAccessibilityAction(host:View,action:Int,args:android.os.Bundle?):Boolean {
                val value=draft ?: return false
                val delta=when(action) {
                    android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_LEFT.id -> -12f to 0f
                    android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_RIGHT.id -> 12f to 0f
                    android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_UP.id -> 0f to -12f
                    android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_DOWN.id -> 0f to 12f
                    else -> return super.performAccessibilityAction(host,action,args)
                }
                update(value.copy(xPoints=value.xPoints+delta.first,yPoints=value.yPoints+delta.second));return true
            }
        }
        addView(editor,LayoutParams(1,1))
        fun button(icon:Int,description:Int,action:()->Unit) = ImageButton(context).apply {
            setImageResource(icon);contentDescription=context.getString(description)
            isFocusable=false;isAutoHandwritingEnabled=false
            val padding=(12*dp).toInt();setPadding(padding,padding,padding,padding);minimumWidth=0;minimumHeight=0
            scaleType=android.widget.ImageView.ScaleType.CENTER_INSIDE
            setOnClickListener { action() };addView(this,LayoutParams(handleSize.toInt(),handleSize.toInt()));buttons+=this
        }
        button(R.drawable.ic_text_size_increase,R.string.ink_text_font_increase) { changeSize(true) }
        button(R.drawable.ic_text_size_decrease,R.string.ink_text_font_decrease) { changeSize(false) }
        buttons.take(2).forEachIndexed { index,button ->
            button.tooltipText=context.getString(R.string.ink_text_size_hold)
            button.setOnLongClickListener { startSizeRepeat(button,index==0);true }
            button.setOnTouchListener { _,event ->
                if(event.actionMasked==MotionEvent.ACTION_UP || event.actionMasked==MotionEvent.ACTION_CANCEL ||
                    event.actionMasked==MotionEvent.ACTION_MOVE &&
                    (event.x < -touchSlop || event.y < -touchSlop || event.x>button.width+touchSlop || event.y>button.height+touchSlop))stopSizeRepeat()
                if(event.flags and MotionEvent.FLAG_CANCELED!=0) {
                    stopSizeRepeat();button.isPressed=false;true
                } else false
            }
        }
        button(R.drawable.ic_text_background_color,R.string.ink_text_background) { onBackground() }
        button(android.R.drawable.ic_menu_view,R.string.ink_text_preview) { togglePreview() }
        val labels=intArrayOf(R.string.ink_text_resize_tl,R.string.ink_text_resize_t,R.string.ink_text_resize_tr,R.string.ink_text_resize_r,
            R.string.ink_text_resize_br,R.string.ink_text_resize_b,R.string.ink_text_resize_bl,R.string.ink_text_resize_l)
        labels.forEachIndexed { index,label ->
            val handle=View(context).apply {
                contentDescription=context.getString(label);isFocusable=true;isAutoHandwritingEnabled=false
                setOnClickListener { draft?.let { resizeHandle(it,index,12f) } }
                accessibilityDelegate=object:View.AccessibilityDelegate() {
                    override fun onInitializeAccessibilityNodeInfo(host:View,info:android.view.accessibility.AccessibilityNodeInfo) {
                        super.onInitializeAccessibilityNodeInfo(host,info)
                        info.addAction(android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_BACKWARD)
                    }
                    override fun performAccessibilityAction(host:View,action:Int,args:android.os.Bundle?):Boolean {
                        if(action==android.view.accessibility.AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD) {
                            draft?.let { resizeHandle(it,index,-12f) };return true
                        }
                        return super.performAccessibilityAction(host,action,args)
                    }
                }
            }
            addView(handle,LayoutParams(handleSize.toInt(),handleSize.toInt()));handles+=handle
        }
        visibility=GONE
    }
    private fun widthOf(value:TextDraft)=value.widthPoints ?: value.original?.widthPoints ?: 144f
    private fun minimumOf(value:TextDraft)=value.minimumHeightPoints ?: value.original?.minimumHeightPoints ?: 36f
    private fun heightOf(value:TextDraft)=value.heightPoints ?: value.original?.heightPoints ?: minimumOf(value)
    private fun report() {
        if(binding)return
        val current=draft ?: return
        val body=editor.text.toString()
        val start=android.view.inputmethod.BaseInputConnection.getComposingSpanStart(editor.text)
        val end=android.view.inputmethod.BaseInputConnection.getComposingSpanEnd(editor.text)
        val next=current.copy(text=body,selectionStart=editor.selectionStart.coerceIn(0,body.length),selectionEnd=editor.selectionEnd.coerceIn(0,body.length),
            fontSizes=SourceSizeSpans.read(editor.text,current.style.sizePoints),composingStart=if(start>=0 && end>=start)start else -1,composingEnd=if(start>=0 && end>=start)end else -1)
        if(next==current)return
        draft=next
        changed(gestureDraft?.let { next.atGeometry(it) } ?: next)
        if(next.text!=current.text && gestureDraft==null)requestLayoutForDraft()
    }
    private fun update(value:TextDraft) { draft=value;changed(value);bind(value) }
    private fun TextDraft.atGeometry(source:TextDraft)=copy(xPoints=source.xPoints,yPoints=source.yPoints,
        widthPoints=source.widthPoints,minimumHeightPoints=source.minimumHeightPoints,heightPoints=source.heightPoints)
    fun bind(incoming:TextDraft?) {
        // Incoming IME/style changes must not replace a local manipulation preview.
        val value=if(incoming!=null && gestureDraft?.elementId==incoming.elementId && draft!=null)incoming.atGeometry(requireNotNull(draft)) else incoming
        val previous=draft
        val fresh=previous?.elementId!=value?.elementId
        trace("bind incoming=${value!=null} fresh=$fresh")
        if(value==null || fresh)stopSizeRepeat()
        if(value==null) { keyboardPending=false;cancelContact();editor.removeCallbacks(showKeyboard);generation++;layoutJob?.cancel() }
        else if(fresh) { keyboardPending=true;previewMode=false;previewRequested=false;prepared=null;preparedSource=null }
        if(value==null) { previewMode=false;previewRequested=false;prepared=null;preparedSource=null }
        if(value?.contentType!=TextContentType.MARKDOWN && previewMode)leavePreview()
        draft=value;visibility=if(value==null)GONE else VISIBLE
        if(value==null) { editor.clearFocus();return }
        binding=true
        try {
            if(editor.text.toString()!=value.text) {
                editor.setText(value.text);editor.setSelection(value.selectionStart.coerceIn(0,value.text.length),value.selectionEnd.coerceIn(0,value.text.length))
            } else if(fresh)editor.setSelection(value.selectionStart.coerceIn(0,value.text.length),value.selectionEnd.coerceIn(0,value.text.length))
            if(fresh && value.composingStart>=0)editor.onCreateInputConnection(android.view.inputmethod.EditorInfo())?.setComposingRegion(value.composingStart,value.composingEnd)
            editor.text.setSpan(composingWatcher,0,editor.text.length,android.text.Spanned.SPAN_INCLUSIVE_INCLUSIVE)
            editor.setHorizontallyScrolling(value.original?.layoutVersion==1 && value.matchesOriginal())
            editor.typeface=typesetter.typeface(value.style);editor.setTextColor(value.style.colorArgb.toInt())
            editor.setTextSize(TypedValue.COMPLEX_UNIT_PX,value.style.sizePoints*TEXT_UNITS)
            editor.visibility=if(previewMode)INVISIBLE else VISIBLE
            editor.setBackgroundColor(value.backgroundArgb.toInt())
            SourceSizeSpans.bind(editor.text,value.fontSizes,value.style.sizePoints)
        } finally { binding=false }
        position();scheduleKeyboard()
        if(gestureDraft==null && (fresh || previous?.text!=value.text || previous?.style!=value.style || previous?.widthPoints!=value.widthPoints || previous?.contentType!=value.contentType || previous?.fontSizes!=value.fontSizes))requestLayoutForDraft()
    }
    private fun requestLayoutForDraft() {
        val snapshot=draft ?: return
        val token=++generation;layoutJob?.cancel()
        layoutJob=scope.launch {
            try {
                val native=snapshot.original?.nativeLayout==true && snapshot.contentType==com.andyvale.notetaking.core.document.TextContentType.PLAIN && snapshot.fontSizes.isEmpty()
                val prepared=runInterruptible(layoutDispatcher) { typesetter.prepare(snapshot.text.ifEmpty { "M" },snapshot.style,
                    widthOf(snapshot).takeUnless { native || (snapshot.original?.layoutVersion==1 && snapshot.matchesOriginal()) },snapshot.contentType,snapshot.fontSizes,native) }
                if(token!=generation || draft?.elementId!=snapshot.elementId)return@launch
                val current=draft ?: return@launch
                this@TextWritingOverlay.prepared=prepared;preparedSource=snapshot
                if(previewRequested)enterPreview()
                invalidate()
                val next=current.copy(heightPoints=maxOf(minimumOf(current),prepared.heightPoints),paintedBounds=prepared.paintedBounds,widthPoints=widthOf(current),minimumHeightPoints=minimumOf(current))
                if(next!=current) { draft=next;changed(next);position() }
            } catch(cancelled:CancellationException) { throw cancelled }
            catch(_:IllegalArgumentException) {
                if(previewRequested) {
                    previewRequested=false
                    android.widget.Toast.makeText(context,R.string.ink_text_preview_error,android.widget.Toast.LENGTH_LONG).show()
                }
                // Applying reports invalid content and keeps the recoverable source active.
            }
        }
    }
    private fun stopSizeRepeat() { sizeRepeatJob?.cancel();sizeRepeatJob=null }
    private fun startSizeRepeat(button:ImageButton,increase:Boolean) {
        stopSizeRepeat()
        val identity=draft?.elementId ?: return
        // Accessibility can invoke long-click without a physical held pointer.
        if(!button.isPressed) { changeSize(increase);return }
        sizeRepeatJob=scope.launch {
            while(button.isPressed && button.isEnabled && isAttachedToWindow && draft?.elementId==identity) {
                // Backpressure: at most one pending step, even for a large Markdown source.
                changeSize(increase)?.join()
                layoutJob?.join()
                delay(100)
            }
        }
    }
    private fun changeSize(increase:Boolean):Job? {
        val snapshot=draft ?: return null
        val previous=fontJob
        fontJob=scope.launch {
            try {
                previous?.join()
                val source=draft?.takeIf { it.elementId==snapshot.elementId } ?: return@launch
                val selection=rebaseTextSelection(snapshot.text,source.text,snapshot.selectionStart,snapshot.selectionEnd)
                val atomic=runInterruptible(layoutDispatcher) { typesetter.atomicRanges(source.text,source.contentType) }
                val current=draft?.takeIf { it.elementId==source.elementId && it.text==source.text && it.contentType==source.contentType } ?: return@launch
                update(current.changeFontSize(proportional=true,increase=increase,start=selection.first,end=selection.second,atomic=atomic))
                requestLayoutForDraft()
            } catch(cancelled:CancellationException) { throw cancelled }
            catch(_:IllegalArgumentException) { /* Preserve source; application presents the actionable layout error. */ }
        }
        return fontJob
    }
    private fun resizeHandle(value:TextDraft,index:Int,delta:Float) {
        val width=(widthOf(value)+(if(index in listOf(1,5))0f else delta)).coerceIn(1f,1_000_000f)
        val height=(heightOf(value)+(if(index in listOf(3,7))0f else delta)).coerceIn(1f,1_000_000f)
        resize(value,width,height,index)
    }
    private fun resize(value:TextDraft,width:Float,height:Float,index:Int) {
        val shrinking=width<widthOf(value) || height<heightOf(value)
        val token=++generation;layoutJob?.cancel()
        layoutJob=scope.launch {
            try {
                val fitted=withContext(layoutDispatcher) {
                    if(shrinking)typesetter.fit(value.text,value.style,width,height,value.contentType,value.fontSizes) { ensureActive() }
                    else com.andyvale.notetaking.engine.text.FittedTextBox(width,height,value.style,value.fontSizes)
                }
                if(token!=generation || draft?.elementId!=value.elementId)return@launch
                val current=draft ?: return@launch
                val x=if(index in listOf(0,6,7))value.xPoints+widthOf(value)-fitted.widthPoints else value.xPoints
                val y=if(index in listOf(0,1,2))value.yPoints+heightOf(value)-fitted.heightPoints else value.yPoints
                update(current.copy(xPoints=x,yPoints=y,widthPoints=fitted.widthPoints,
                    minimumHeightPoints=if(index in listOf(3,7))minimumOf(value) else fitted.heightPoints,
                    heightPoints=fitted.heightPoints,style=fitted.style,fontSizes=fitted.fontSizes))
                requestLayoutForDraft()
            } catch(cancelled:CancellationException) { throw cancelled }
            catch(_:IllegalArgumentException) { draft=value;position() }
        }
    }
    override fun onAttachedToWindow() { super.onAttachedToWindow();if(!scope.isActive)scope=CoroutineScope(SupervisorJob()+Dispatchers.Main.immediate);trace("attach");scheduleKeyboard();if(draft!=null)requestLayoutForDraft() }
    override fun onLayout(changed:Boolean,left:Int,top:Int,right:Int,bottom:Int) {
        super.onLayout(changed,left,top,right,bottom);scheduleKeyboard();position()
        val layout=editor.layout
        if(!viewportGestureActive && editor.hasFocus() && layout!=null && editor.selectionStart>=0 && androidx.core.view.ViewCompat.getRootWindowInsets(this)?.isVisible(androidx.core.view.WindowInsetsCompat.Type.ime())==true) {
            val offset=editor.selectionStart.coerceAtMost(editor.length());val line=layout.getLineForOffset(offset)
            onReveal(editor.translationX+layout.getPrimaryHorizontal(offset)*editor.scaleX,
                editor.translationY+layout.getLineBottom(line)*editor.scaleY)
        }
    }
    override fun onDetachedFromWindow() { stopSizeRepeat();trace("detach");editor.removeCallbacks(showKeyboard);scope.cancel();super.onDetachedFromWindow() }
    override fun onWindowFocusChanged(hasWindowFocus:Boolean) {
        super.onWindowFocusChanged(hasWindowFocus)
        if(!hasWindowFocus)stopSizeRepeat()
    }
    fun setTransform(value:Matrix) { transform.set(value);transform.invert(inverse);position() }
    private fun place(view:View,x:Float,y:Float) { view.translationX=x;view.translationY=y }
    private fun position() {
        val current=draft ?: return
        buttons[0].isEnabled=editor.isEnabled
        buttons[1].isEnabled=editor.isEnabled
        buttons[2].isEnabled=editor.isEnabled
        buttons[3].visibility=if(current.contentType==TextContentType.MARKDOWN)VISIBLE else GONE
        buttons[3].isEnabled=editor.isEnabled
        buttons[3].setImageResource(if(previewMode)android.R.drawable.ic_menu_edit else android.R.drawable.ic_menu_view)
        buttons[3].isSelected=previewMode
        buttons[3].contentDescription=context.getString(if(previewMode)R.string.ink_text_source else R.string.ink_text_preview)
        val points=floatArrayOf(current.xPoints,current.yPoints);transform.mapPoints(points)
        val scale=transform.mapRadius(1f).coerceAtLeast(.001f)
        editor.pivotX=0f;editor.pivotY=0f;editor.scaleX=scale/TEXT_UNITS;editor.scaleY=scale/TEXT_UNITS
        place(editor,points[0],points[1])
        val ew=ceil(widthOf(current)*TEXT_UNITS).toInt();val eh=ceil(heightOf(current)*TEXT_UNITS).toInt()
        if(editor.layoutParams.width!=ew || editor.layoutParams.height!=eh)editor.layoutParams=LayoutParams(ew,eh)
        // Android 16 tracks opted-out EditTexts to show an unsupported-handwriting
        // toast and sends CANCEL to their root on a stylus drag. Shrink the public
        // initiation bounds to an empty region; actual editing/handle bounds stay intact.
        val inset=maxOf(ew,eh,width,height,resources.displayMetrics.widthPixels,resources.displayMetrics.heightPixels).toFloat()
        if(android.os.Build.VERSION.SDK_INT>=34 && handwritingInset!=inset) {
            handwritingInset=inset
            editor.setHandwritingBoundsOffsets(-inset,-inset,-inset,-inset)
        }
        frame.set(points[0],points[1],points[0]+widthOf(current)*scale,points[1]+heightOf(current)*scale)
        val controlsLeft=(frame.right-buttons.size*handleSize).coerceIn(0f,(width-buttons.size*handleSize).coerceAtLeast(0f))
        buttons.forEachIndexed { i,b -> place(b,controlsLeft+i*handleSize,(frame.top-handleSize).coerceAtLeast(0f)) }
        val locations=arrayOf(frame.left to frame.top,frame.centerX() to frame.top,frame.right to frame.top,frame.right to frame.centerY(),
            frame.right to frame.bottom,frame.centerX() to frame.bottom,frame.left to frame.bottom,frame.left to frame.centerY())
        handles.forEachIndexed { i,h -> place(h,locations[i].first-handleSize/2,locations[i].second-handleSize/2) }
        invalidate()
    }
    override fun dispatchDraw(canvas:Canvas) {
        if(previewMode) {
            val current=draft
            if(current!=null)prepared?.let { text ->
                val saved=canvas.save();canvas.concat(transform);canvas.translate(current.xPoints,current.yPoints)
                text.drawBox(canvas,widthOf(current),heightOf(current),current.backgroundArgb);canvas.restoreToCount(saved)
            }
        }
        super.dispatchDraw(canvas)
        if(draft==null)return
        paint.strokeWidth=2*dp;canvas.drawRect(frame,paint)
        paint.style=Paint.Style.FILL
        handles.forEach { canvas.drawCircle(it.translationX+handleSize/2,it.translationY+handleSize/2,3*dp,paint) }
        paint.style=Paint.Style.STROKE
    }
    private fun layoutMatches(value:TextDraft,source:TextDraft?):Boolean = source!=null &&
        value.elementId==source.elementId && value.text==source.text && value.style==source.style &&
        value.contentType==source.contentType && value.fontSizes==source.fontSizes && widthOf(value)==widthOf(source)
    private fun togglePreview() {
        if(previewMode) { leavePreview();return }
        val current=draft ?: return
        if(layoutMatches(current,preparedSource))enterPreview()
        else { previewRequested=true;requestLayoutForDraft() }
    }
    private fun enterPreview() {
        if(draft?.contentType!=TextContentType.MARKDOWN)return
        previewRequested=false
        sourceKeyboard=keyboardPending || androidx.core.view.ViewCompat.getRootWindowInsets(this)?.isVisible(androidx.core.view.WindowInsetsCompat.Type.ime())==true
        sourceScrollX=editor.scrollX;sourceScrollY=editor.scrollY
        previewMode=true;keyboardPending=false;editor.removeCallbacks(showKeyboard)
        // Hiding the input may explicitly finish composition. Keep that IME-owned update.
        SoftwareKeyboardControllerCompat(editor).hide();editor.visibility=INVISIBLE;editor.clearFocus()
        position();invalidate()
    }
    private fun leavePreview() {
        previewRequested=false;previewMode=false;editor.visibility=VISIBLE
        editor.scrollTo(sourceScrollX,sourceScrollY)
        if(sourceKeyboard) { keyboardPending=true;scheduleKeyboard() }
        position();invalidate()
    }
    fun cancelContact() {
        stopSizeRepeat()
        if(contact) {
            val now=android.os.SystemClock.uptimeMillis();val e=MotionEvent.obtain(now,now,MotionEvent.ACTION_CANCEL,0f,0f,0)
            try { (control ?: editor).dispatchTouchEvent(e) } finally { e.recycle() }
        }
        val interrupted=gestureDraft
        interrupted?.let { draft=(draft ?: it).atGeometry(it);position() }
        contact=false;control=null;drag=null;gestureDraft=null;penActive=false
        if(interrupted!=null && draft!=null)requestLayoutForDraft()
    }
    private fun hit(view:View,x:Float,y:Float)=view.visibility==VISIBLE && x>=view.translationX && x<=view.translationX+view.width && y>=view.translationY && y<=view.translationY+view.height
    fun owns(event:MotionEvent):Boolean=contact || frame.contains(event.x,event.y) || buttons.any { hit(it,event.x,event.y) } || handles.any { hit(it,event.x,event.y) }
    /** Only receives stylus events or eligible contacts from the shared palm filter. */
    fun handle(event:MotionEvent):Boolean {
        val current=draft ?: return false
        if(!editor.isEnabled)return true
        if(event.pointerCount>1)return false
        val pen=event.getToolType(event.actionIndex)==MotionEvent.TOOL_TYPE_STYLUS
        if(event.actionMasked==MotionEvent.ACTION_DOWN) {
            penActive=pen;downX=event.x;downY=event.y;downAt=event.eventTime
            // The dots are painted over the toolbar. Give the painted center a small
            // margin, then preserve toolbar and caret access in the rest of the target.
            val x=event.x
            val y=event.y
            fun distanceToDot(index:Int):Float {
                val handle=handles[index]
                return kotlin.math.hypot(x-(handle.translationX+handleSize/2),y-(handle.translationY+handleSize/2))
            }
            val nearest=handles.indices.filter { hit(handles[it],x,y) }.minByOrNull(::distanceToDot)
            val onDot=nearest!=null && distanceToDot(nearest)<=6*dp
            control=if(onDot)null else buttons.firstOrNull { hit(it,x,y) }
            val edge=minOf(kotlin.math.abs(x-frame.left),kotlin.math.abs(x-frame.right),
                kotlin.math.abs(y-frame.top),kotlin.math.abs(y-frame.bottom))
            drag=when {
                onDot -> nearest
                control!=null || (frame.contains(x,y) && edge>4*dp) -> null
                nearest!=null -> nearest
                frame.contains(x,y) -> -1
                else -> null
            }
            contact=control!=null || drag!=null || frame.contains(event.x,event.y)
            if(drag!=null) { gestureDraft=current;generation++;layoutJob?.cancel() }
        }
        if(!contact) { onOutside(event);if(event.actionMasked==MotionEvent.ACTION_UP || event.actionMasked==MotionEvent.ACTION_CANCEL)penActive=false;return true }
        if(event.actionMasked==MotionEvent.ACTION_CANCEL) { cancelContact();return true }
        if(drag==null && control==null &&
            (event.actionMasked==MotionEvent.ACTION_MOVE || event.actionMasked==MotionEvent.ACTION_UP) &&
            event.crossedSlop(0,downX,downY,touchSlop.toFloat(),before=downAt+android.view.ViewConfiguration.getLongPressTimeout())) {
            // A quick body drag moves the field; holds remain native caret/text selection.
            val canceled=MotionEvent.obtain(event).apply { action=MotionEvent.ACTION_CANCEL }
            try { dispatchEditor(canceled,current) } finally { canceled.recycle() }
            drag=-1;gestureDraft=current;generation++;layoutJob?.cancel()
        }
        val activeDrag=drag
        if(activeDrag!=null) {
            val source=gestureDraft ?: return true
            val scale=transform.mapRadius(1f).coerceAtLeast(.001f);val dx=(event.x-downX)/scale;val dy=(event.y-downY)/scale
            var x=source.xPoints;var y=source.yPoints;var w=widthOf(source);var h=heightOf(source)
            if(activeDrag == -1) { x+=dx;y+=dy } else {
                if(activeDrag in listOf(0,6,7)) { val delta=dx.coerceAtMost(w-1);x+=delta;w-=delta }
                if(activeDrag in listOf(2,3,4))w=(w+dx).coerceIn(1f,1_000_000f)
                if(activeDrag in listOf(0,1,2)) { val delta=dy.coerceAtMost(h-1);y+=delta;h-=delta }
                if(activeDrag in listOf(4,5,6))h=(h+dy).coerceIn(1f,1_000_000f)
            }
            val preview=(draft ?: source).copy(xPoints=x,yPoints=y,widthPoints=w,minimumHeightPoints=if(activeDrag == -1)minimumOf(source) else h,heightPoints=h)
            draft=preview;position()
            if(event.actionMasked==MotionEvent.ACTION_UP) {
                contact=false;drag=null;gestureDraft=null;penActive=false
                if(activeDrag == -1) { update(preview);requestLayoutForDraft() } else resize(preview.atGeometry(source),w,h,activeDrag)
            }
            return true
        }
        val target=control
        if(target==null) { if(!previewMode)dispatchEditor(event,current) } else {
            val mapped=MotionEvent.obtain(event)
            try { mapped.offsetLocation(-target.translationX,-target.translationY);target.dispatchTouchEvent(mapped) }
            finally { mapped.recycle() }
        }
        if(event.actionMasked==MotionEvent.ACTION_UP) {
            contact=false;control=null;penActive=false
            if(target==null && !previewMode) { keyboardPending=true;scheduleKeyboard() }
        }
        return true
    }
    private fun dispatchEditor(event:MotionEvent,current:TextDraft) {
        val mapped=MotionEvent.obtain(event)
        try {
            mapped.transform(inverse);mapped.offsetLocation(-current.xPoints,-current.yPoints)
            mapped.transform(Matrix().apply { setScale(TEXT_UNITS,TEXT_UNITS) })
            editor.dispatchTouchEvent(mapped)
        } finally { mapped.recycle() }
    }
    /** A blur must accept the completed fit, never the pre-gesture document geometry. */
    fun afterLayout(action:()->Unit) {
        val identity=draft?.elementId
        if(identity==null) { action();return }
        scope.launch {
            while(true) {
                val formatting=fontJob;formatting?.join()
                val job=layoutJob;job?.join()
                if(layoutJob===job && fontJob===formatting)break
            }
            if(draft?.elementId==identity)action()
        }
    }
    fun setCommitting(value:Boolean) {
        if(value)cancelContact()
        editor.isEnabled=!value;handles.forEach { it.isEnabled=!value };position()
    }
    fun requestKeyboard() { if(draft!=null && !previewMode) { keyboardPending=true;scheduleKeyboard() } }
    fun hideKeyboard() { trace("hide: draft closed");keyboardPending=false;editor.removeCallbacks(showKeyboard);SoftwareKeyboardControllerCompat(editor).hide() }
}
