package com.sahiljadhav.pdfstudio

import android.app.Application
import android.content.Context
import com.sahiljadhav.pdfstudio.engine.PdfEngine
import com.sahiljadhav.pdfstudio.engine.PdfEngineFactory
import kotlin.concurrent.thread

class PdfStudioApp : Application() {
    lateinit var engine: PdfEngine
        private set

    override fun onCreate() {
        super.onCreate()
        engine = PdfEngineFactory.create(this)
        // Remove leftovers (crashed sessions, old results) so temp storage never grows unbounded.
        thread(name = "pdfstudio-cleanup") { engine.temp.purgeOlderThan(24L * 60 * 60 * 1000) }
    }
}

val Context.pdfEngine: PdfEngine get() = (applicationContext as PdfStudioApp).engine
