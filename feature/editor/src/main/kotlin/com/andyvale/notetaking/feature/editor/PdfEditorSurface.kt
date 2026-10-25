package com.andyvale.notetaking.feature.editor

import android.content.Context
import android.widget.FrameLayout
import android.widget.TextView
import com.andyvale.notetaking.core.document.NotePage
import com.andyvale.notetaking.core.document.NoteLayer
import com.andyvale.notetaking.core.document.PageBackground
import com.andyvale.notetaking.engine.ink.InkEditorView
import com.andyvale.notetaking.engine.ink.prepareInkPage
import com.andyvale.notetaking.engine.pdf.PdfPageProvider
import kotlinx.coroutines.*

/** Owns derived geometry/pixels/text; all heavy preparation precedes UI publication. */
internal class PdfEditorSurface(context:Context,private val provider:PdfPageProvider?):FrameLayout(context) {
    val ink=InkEditorView(context)
    private val status=TextView(context).apply { gravity=android.view.Gravity.CENTER;setBackgroundColor(0xffeeeeee.toInt()) }
    private var scope=CoroutineScope(SupervisorJob()+Dispatchers.Main.immediate)
    private var loading:Job?=null
    private var key:Pair<String,PageBackground>?=null
    private var requestedLayers:List<NoteLayer>?=null
    private var latestPage:NotePage?=null
    private var latestSelection=emptySet<String>()
    var feedback:(String)->Unit={}
    init { clipChildren=true;addView(ink,LayoutParams(-1,-1));addView(status,LayoutParams(-1,-1));status.visibility=GONE }
    fun showPage(page:NotePage,selection:Set<String>) {
        latestPage=page;latestSelection=selection
        val next=page.id to page.background
        if(key==next && loading?.isActive==true && requestedLayers===page.layers)return
        if(key==next && !ink.needsPagePreparation(page) && ink.visibility==VISIBLE) {
            ink.updatePageSelection(page,selection);return
        }
        loading?.cancel();key=next;requestedLayers=page.layers
        val background=page.background as? PageBackground.Pdf
        val needsGeometry=ink.needsPagePreparation(page)
        if(background==null && !needsGeometry) {
            ink.updatePageSelection(page,selection);ink.visibility=VISIBLE;status.visibility=GONE;return
        }
        val reuse=ink.preparationSnapshot(page)
        status.text=context.getString(if(needsGeometry) R.string.editor_ink_loading else R.string.editor_pdf_loading)
        status.visibility=VISIBLE;ink.visibility=INVISIBLE
        loading=scope.launch {
            try {
                val (prepared,bitmap)=coroutineScope {
                    val meshes=async { prepareInkPage(page,reuse) }
                    val bitmap=if(background==null)null else checkNotNull(provider).render(background)
                    meshes.await() to bitmap
                }
                if(key!=next || requestedLayers!==page.layers)return@launch
                val current=checkNotNull(latestPage)
                ink.publishPreparedPage(current,prepared,latestSelection)
                ink.setPdfBackground(current.id,bitmap)
                ink.visibility=VISIBLE;status.visibility=GONE
                if(background!=null) try {
                    val text=checkNotNull(provider).text(background)
                    if(key==next)ink.setPdfText(page.id,text)
                } catch(cancellation:CancellationException) { throw cancellation }
                catch(_:Exception) { if(key==next)feedback(context.getString(R.string.editor_pdf_text_failed)) }
            } catch(cancellation:CancellationException) { throw cancellation }
            catch(_:Exception) { if(key==next)status.text=context.getString(if(background==null) R.string.editor_ink_loading_failed else R.string.editor_pdf_background_failed) }
        }
    }
    override fun onDetachedFromWindow() { loading?.cancel();key=null;requestedLayers=null;scope.cancel();super.onDetachedFromWindow() }
    override fun onAttachedToWindow() { super.onAttachedToWindow();if(!scope.isActive)scope=CoroutineScope(SupervisorJob()+Dispatchers.Main.immediate) }
}
