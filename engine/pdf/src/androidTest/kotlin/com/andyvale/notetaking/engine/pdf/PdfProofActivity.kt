package com.andyvale.notetaking.engine.pdf

import android.os.Bundle
import android.widget.ImageView
import androidx.activity.ComponentActivity

/** Disposable proof window. Never opens or changes the user's library. */
class PdfProofActivity : ComponentActivity() {
    lateinit var preview: ImageView
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        preview = ImageView(this).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            contentDescription = "Synthetic PDF backend preview"
            setBackgroundColor(0xffdddddd.toInt())
            setOnApplyWindowInsetsListener { view,insets ->
                val bars=insets.getInsets(android.view.WindowInsets.Type.systemBars())
                view.setPadding(bars.left,bars.top,bars.right,bars.bottom)
                insets
            }
        }
        setContentView(preview)
    }
}
