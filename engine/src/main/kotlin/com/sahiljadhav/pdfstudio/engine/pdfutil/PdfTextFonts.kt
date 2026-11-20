package com.sahiljadhav.pdfstudio.engine.pdfutil

import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.font.PDFont
import com.tom_roush.pdfbox.pdmodel.font.PDType0Font
import java.io.InputStream

/** Supplies font programs the app bundles (never relies on system fonts so output is reproducible). */
fun interface FontProvider {
    /** Noto Sans Devanagari Regular (SIL OFL 1.1) or null when unavailable. */
    fun devanagariRegular(): InputStream?

    companion object {
        val NONE = FontProvider { null }
    }
}

/**
 * Draws Unicode text with per-character font fallback: [latin] (a standard-14 font) when it can encode the character,
 * else the embedded Noto Sans Devanagari subset. Characters neither font can encode are counted in [unsupported]
 * and skipped. Text stays real, selectable text with a ToUnicode map (embedded font), never an image.
 */
internal class PdfTextFonts(
    private val doc: PDDocument,
    private val latin: PDFont,
    private val provider: FontProvider,
) {
    class Run(val font: PDFont, val text: String)

    private var dev: PDType0Font? = null
    private var devTried = false
    var unsupported = 0
        private set
    private val latinOk = HashMap<Int, Boolean>()
    private val devOk = HashMap<Int, Boolean>()

    private fun devFont(): PDType0Font? {
        if (!devTried) {
            devTried = true
            dev = provider.devanagariRegular()?.use { PDType0Font.load(doc, it, true) }
        }
        return dev
    }

    private fun canEncode(font: PDFont, cp: Int, cache: HashMap<Int, Boolean>): Boolean = cache.getOrPut(cp) {
        try {
            font.encode(String(Character.toChars(cp)))
            true
        } catch (e: Exception) {
            false
        }
    }

    fun runs(text: String): List<Run> {
        val out = ArrayList<Run>()
        var curFont: PDFont? = null
        val sb = StringBuilder()
        fun flush() {
            if (curFont != null && sb.isNotEmpty()) out.add(Run(curFont!!, sb.toString()))
            sb.setLength(0)
        }
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            i += Character.charCount(cp)
            if (cp == '\n'.code || cp == '\r'.code) continue
            val chosen: PDFont? = when {
                canEncode(latin, cp, latinOk) -> latin
                devFont()?.let { canEncode(it, cp, devOk) } == true -> dev
                else -> null
            }
            if (chosen == null) {
                unsupported++
                continue
            }
            if (chosen !== curFont) {
                flush()
                curFont = chosen
            }
            sb.appendCodePoint(cp)
        }
        flush()
        return out
    }

    fun width(runs: List<Run>, size: Float): Float = runs.sumOf { (it.font.getStringWidth(it.text) / 1000f * size).toDouble() }.toFloat()

    /** Must be called between beginText/endText with the text matrix already set. */
    fun show(cs: PDPageContentStream, runs: List<Run>, size: Float) {
        for (r in runs) {
            cs.setFont(r.font, size)
            cs.showText(r.text)
        }
    }
}
