package com.sahiljadhav.pdfstudio.engine.features

import com.sahiljadhav.pdfstudio.engine.api.PdfValidator
import com.sahiljadhav.pdfstudio.engine.convert.LayoutLine
import com.sahiljadhav.pdfstudio.engine.convert.Seg
import com.sahiljadhav.pdfstudio.engine.core.CancellationToken
import com.sahiljadhav.pdfstudio.engine.core.FileNames
import com.sahiljadhav.pdfstudio.engine.core.OperationResult
import com.sahiljadhav.pdfstudio.engine.core.ProgressInfo
import com.sahiljadhav.pdfstudio.engine.core.ProgressSink
import com.sahiljadhav.pdfstudio.engine.core.throwIfCancelled
import com.sahiljadhav.pdfstudio.engine.impl.PRODUCER
import com.sahiljadhav.pdfstudio.engine.impl.loadPdf
import com.sahiljadhav.pdfstudio.engine.pdfutil.FontProvider
import com.sahiljadhav.pdfstudio.engine.pdfutil.PageGeometry
import com.sahiljadhav.pdfstudio.engine.pdfutil.PageSelector
import com.sahiljadhav.pdfstudio.engine.pdfutil.PdfTextFonts
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import com.tom_roush.pdfbox.pdmodel.graphics.state.RenderingMode
import com.tom_roush.pdfbox.text.PDFTextStripper
import java.io.File

/** One recognised word: box in page points, origin top-left of the page as the reader sees it. */
class OcrWord(val text: String, val x: Float, val y: Float, val w: Float, val h: Float)

/** Recognises text in a page. Android: renders the page and runs Tesseract. */
fun interface WordOcr {
    fun recognize(file: File, pageIndex: Int, pageWidthPt: Float, pageHeightPt: Float): List<OcrWord>
}

object OcrLines {
    /** Groups words into lines (same baseline) and segments (large gaps), for PDF-to-Word/Excel on scanned pages. */
    fun fromWords(words: List<OcrWord>): List<LayoutLine> {
        val rows = ArrayList<MutableList<OcrWord>>()
        for (w in words.sortedWith(compareBy({ it.y + it.h }, { it.x }))) {
            val r = rows.lastOrNull()
            if (r != null && kotlin.math.abs((r.last().y + r.last().h) - (w.y + w.h)) <= maxOf(2f, w.h * 0.5f)) r.add(w) else rows.add(mutableListOf(w))
        }
        return rows.map { row ->
            val sorted = row.sortedBy { it.x }
            val segs = ArrayList<Seg>()
            var text = StringBuilder(); var start = sorted.first().x; var end = start
            for (w in sorted) {
                if (text.isNotEmpty() && w.x - end > w.h * 1.8f) { segs.add(Seg(text.toString(), start, end - start)); text = StringBuilder(); start = w.x }
                if (text.isNotEmpty()) text.append(' ')
                text.append(w.text); end = w.x + w.w
            }
            segs.add(Seg(text.toString(), start, end - start))
            LayoutLine(segs, sorted.first().y + sorted.first().h, sorted.map { it.h }.average().toFloat() * 0.9f, false, false)
        }
    }
}

/**
 * Makes scanned PDFs searchable: the original page (image) is untouched and an invisible text layer (render mode 3) is laid over
 * each recognised word. Text is embedded Unicode (Devanagari via an embedded font with ToUnicode), so copy/search/extraction work.
 * Recognition accuracy depends on the OCR engine and scan quality; errors are not corrected.
 */
class OcrOperations internal constructor(
    private val tempDir: File,
    validator: PdfValidator,
    private val fonts: FontProvider,
    private val ocr: WordOcr?,
) {
    private val finisher = ResultFinisher(validator)

    fun makeSearchable(input: File, password: String?, pages: String?, skipPagesWithText: Boolean, languageLabel: String, outDir: File, baseName: String, progress: ProgressSink, cancel: CancellationToken): OperationResult {
        val engine = ocr ?: throw IllegalArgumentException("No OCR engine is available in this build.")
        val out = FileNames.uniqueFile(outDir, "${baseName}_searchable.pdf")
        val doc = loadPdf(input, password, tempDir)
        var pageCount = 0
        val notes = ArrayList<String>()
        try {
            pageCount = doc.numberOfPages
            val selected = PageSelector.parse(pages, pageCount).sorted()
            val tf = PdfTextFonts(doc, PDType1Font.HELVETICA, fonts)
            var processed = 0; var skipped = 0; var words = 0; var empty = 0
            for ((k, i) in selected.withIndex()) {
                cancel.throwIfCancelled()
                progress.report(ProgressInfo("Recognising text ($languageLabel)", k.toFloat() / selected.size.coerceAtLeast(1), k + 1, selected.size))
                val page = doc.getPage(i)
                if (skipPagesWithText) {
                    val s = PDFTextStripper(); s.startPage = i + 1; s.endPage = i + 1
                    if (runCatching { s.getText(doc) }.getOrDefault("").isNotBlank()) { skipped++; continue }
                }
                val view = PageGeometry.view(page)
                val found = engine.recognize(input, i, view.width, view.height).filter { it.text.isNotBlank() }
                if (found.isEmpty()) { empty++; continue }
                PDPageContentStream(doc, page, PDPageContentStream.AppendMode.APPEND, true, true).use { cs ->
                    cs.transform(view.matrix())
                    cs.setRenderingMode(RenderingMode.NEITHER)
                    for (w in found) {
                        val runs = tf.runs(w.text)
                        if (runs.isEmpty()) continue
                        val size = (w.h * 0.85f).coerceIn(2f, 200f)
                        val natural = tf.width(runs, size).coerceAtLeast(0.01f)
                        cs.beginText()
                        cs.setHorizontalScaling((w.w / natural * 100f).coerceIn(10f, 1000f))
                        cs.newLineAtOffset(w.x, view.height - (w.y + w.h * 0.82f))
                        tf.show(cs, runs, size)
                        cs.endText()
                        words++
                    }
                }
                processed++
            }
            if (processed == 0) throw IllegalArgumentException(if (skipped > 0 && empty == 0) "All selected pages already contain text." else "No text could be recognised on the selected pages.")
            doc.documentInformation.producer = PRODUCER
            doc.save(out)
            notes.add("Searchable text layer added to $processed page(s) ($words words, language: $languageLabel). The page images are unchanged.")
            if (skipped > 0) notes.add("$skipped page(s) already had text and were left as they are.")
            if (empty > 0) notes.add("$empty page(s) produced no recognised text.")
            if (tf.unsupported > 0) notes.add("${tf.unsupported} character(s) in scripts other than Latin/Devanagari could not be embedded and were skipped.")
            notes.add("OCR is approximate: recognition mistakes are possible, especially on conjuncts and low-quality scans.")
        } catch (t: Throwable) {
            runCatching { out.delete() }
            throw t
        } finally {
            doc.close()
        }
        return finisher.finish(listOf(ResultFinisher.Item(out, pageCount, "Searchable PDF", notes)))
    }
}
