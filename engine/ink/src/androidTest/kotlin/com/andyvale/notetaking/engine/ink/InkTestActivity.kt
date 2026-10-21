package com.andyvale.notetaking.engine.ink

import android.os.Bundle
import androidx.activity.ComponentActivity

class InkTestActivity : ComponentActivity() {
    lateinit var inkView: InkEditorView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        inkView = InkEditorView(this)
        setContentView(inkView)
    }
}
