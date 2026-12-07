package com.sahiljadhav.pdfstudio.engine

import com.sahiljadhav.pdfstudio.engine.api.PdfAResources
import java.io.File
import java.io.InputStream

/** Reads the app's bundled PDF/A assets straight from the source tree (unit tests run with the module as working directory). */
object TestPdfAResources : PdfAResources {
    private val dir get() = File(System.getProperty("pdfa.assets") ?: "../app/src/main/assets/pdfa")
    override fun srgbProfile(): InputStream = File(dir, "sRGB.icc").inputStream()
    override fun liberation(family: String, bold: Boolean, italic: Boolean): InputStream? {
        val style = when { bold && italic -> "BoldItalic"; bold -> "Bold"; italic -> "Italic"; else -> "Regular" }
        return File(dir, "fonts/Liberation$family-$style.ttf").takeIf { it.exists() }?.inputStream()
    }
}
