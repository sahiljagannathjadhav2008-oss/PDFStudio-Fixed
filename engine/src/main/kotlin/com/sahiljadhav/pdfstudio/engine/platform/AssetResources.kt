package com.sahiljadhav.pdfstudio.engine.platform

import android.content.Context
import com.sahiljadhav.pdfstudio.engine.api.PdfAResources
import com.sahiljadhav.pdfstudio.engine.pdfutil.FontProvider
import java.io.InputStream

/** Noto Sans Devanagari (SIL OFL 1.1) bundled in the APK for Unicode text drawn by watermark, page numbers, edits, forms and OCR layers. */
class AssetFontProvider(private val context: Context) : FontProvider {
    override fun devanagariRegular(): InputStream? = runCatching { context.assets.open("fonts/NotoSansDevanagari-Regular.ttf") }.getOrNull()
}

/** sRGB ICC v2 profile and Liberation fonts (SIL OFL 1.1) used only by PDF/A conversion. */
class AssetPdfAResources(private val context: Context) : PdfAResources {
    override fun srgbProfile(): InputStream = context.assets.open("pdfa/sRGB.icc")
    override fun liberation(family: String, bold: Boolean, italic: Boolean): InputStream? {
        val style = when { bold && italic -> "BoldItalic"; bold -> "Bold"; italic -> "Italic"; else -> "Regular" }
        return runCatching { context.assets.open("pdfa/fonts/Liberation$family-$style.ttf") }.getOrNull()
    }
}
