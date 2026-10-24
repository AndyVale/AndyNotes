package com.andyvale.notetaking

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.andyvale.notetaking.navigation.NoteTakingApp
import com.andyvale.notetaking.ui.theme.NoteTakingTheme
import dagger.hilt.android.AndroidEntryPoint

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    @javax.inject.Inject lateinit var pdfPages:com.andyvale.notetaking.engine.pdf.PdfPageProvider
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            NoteTakingTheme {
                NoteTakingApp(pdfPages=pdfPages)
            }
        }
    }
}
