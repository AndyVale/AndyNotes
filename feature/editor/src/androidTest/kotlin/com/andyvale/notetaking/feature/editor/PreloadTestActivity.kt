package com.andyvale.notetaking.feature.editor

import android.os.Bundle
import androidx.activity.ComponentActivity

class PreloadTestActivity : ComponentActivity() {
    internal lateinit var surface: PdfEditorSurface
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        surface=PdfEditorSurface(this,provider)
        setContentView(surface)
    }
    companion object { internal var provider:com.andyvale.notetaking.engine.pdf.PdfPageProvider?=null }
}
