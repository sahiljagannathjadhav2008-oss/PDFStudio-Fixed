package com.sahiljadhav.pdfstudio

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.sahiljadhav.pdfstudio.ui.AppNav
import com.sahiljadhav.pdfstudio.ui.theme.PdfStudioTheme
import com.sahiljadhav.pdfstudio.ui.theme.ThemeStore

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val store = ThemeStore(this)
        setContent {
            var mode by remember { mutableStateOf(store.load()) }
            PdfStudioTheme(mode) {
                AppNav(mode = mode, onMode = {
                    mode = it
                    store.save(it)
                })
            }
        }
    }
}
