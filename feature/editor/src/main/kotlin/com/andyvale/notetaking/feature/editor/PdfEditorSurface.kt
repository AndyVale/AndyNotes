package com.andyvale.notetaking.feature.editor

import android.content.Context
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView
import com.andyvale.notetaking.core.document.NotePage
import com.andyvale.notetaking.core.document.PageBackground
import com.andyvale.notetaking.engine.ink.InkEditorView
import com.andyvale.notetaking.engine.pdf.PdfPageProvider
import kotlinx.coroutines.*

/** Owns derived page pixels/text only; the document session remains the sole edit owner. */
internal class PdfEditorSurface(context:Context,private val provider:PdfPageProvider?):FrameLayout(context) {
    val ink=InkEditorView(context)
    private val status=TextView(context).apply { gravity=android.view.Gravity.CENTER;setBackgroundColor(0xffeeeeee.toInt()) }
    private var scope=CoroutineScope(SupervisorJob()+Dispatchers.Main.immediate)
    private var loading:Job?=null
    private var key:Pair<String,PageBackground>?=null
    var feedback:(String)->Unit={}
    init { clipChildren=true;addView(ink,LayoutParams(-1,-1));addView(status,LayoutParams(-1,-1));status.visibility=GONE }
    fun showPage(page:NotePage) {
        val next=page.id to page.background
        if(key==next)return
        key=next;loading?.cancel()
        val background=page.background as? PageBackground.Pdf
        if(background==null) { ink.visibility=VISIBLE;status.visibility=GONE;return }
        status.text=context.getString(R.string.editor_pdf_loading);status.visibility=VISIBLE;ink.visibility=INVISIBLE
        loading=scope.launch {
            try {
                val bitmap=checkNotNull(provider).render(background)
                if(key!=next)return@launch
                ink.setPdfBackground(page.id,bitmap)
                ink.visibility=VISIBLE;status.visibility=GONE
                try {
                    val text=provider.text(background)
                    if(key==next) ink.setPdfText(page.id,text)
                } catch(cancellation:CancellationException) { throw cancellation }
                catch(_:Exception) { if(key==next) feedback(context.getString(R.string.editor_pdf_text_failed)) }
            } catch(cancellation:CancellationException) { throw cancellation }
            catch(_:Exception) { if(key==next) status.text=context.getString(R.string.editor_pdf_background_failed) }
        }
    }
    override fun onDetachedFromWindow() { loading?.cancel();key=null;scope.cancel();super.onDetachedFromWindow() }
    override fun onAttachedToWindow() { super.onAttachedToWindow();if(!scope.isActive)scope=CoroutineScope(SupervisorJob()+Dispatchers.Main.immediate) }
}
