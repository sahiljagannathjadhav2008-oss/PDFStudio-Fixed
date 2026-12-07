package com.sahiljadhav.pdfstudio.engine

import com.sahiljadhav.pdfstudio.engine.office.DocxToHtml
import com.sahiljadhav.pdfstudio.engine.office.PptxToHtml
import com.sahiljadhav.pdfstudio.engine.office.XlsxToHtml
import java.io.File

/** Dev tool (desktop): runs the Office->HTML converters on files and reports time, size, exceptions. */
object OfficeCli {
    @JvmStatic fun main(a: Array<String>) {
        for (p in a) {
            val f = File(p); val t0 = System.nanoTime()
            try {
                val doc = when (f.extension.lowercase()) { "docx" -> DocxToHtml.convert(f); "xlsx" -> XlsxToHtml.convert(f); "pptx" -> PptxToHtml.convert(f); else -> error("ext") }
                File(f.path + ".html").writeText(doc.html)
                println("${f.name}: OK ${(System.nanoTime() - t0) / 1_000_000} ms, html=${doc.html.length} chars, page=${doc.pageWidthPt}x${doc.pageHeightPt}")
                doc.notes.forEach { println("    note: $it") }
            } catch (t: Throwable) {
                println("${f.name}: FAILED after ${(System.nanoTime() - t0) / 1_000_000} ms: $t")
                t.stackTrace.take(6).forEach { println("      at $it") }
            }
        }
    }
}
