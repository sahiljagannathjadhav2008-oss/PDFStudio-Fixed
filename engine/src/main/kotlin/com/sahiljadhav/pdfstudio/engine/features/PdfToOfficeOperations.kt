package com.sahiljadhav.pdfstudio.engine.features

import com.sahiljadhav.pdfstudio.engine.api.ImageCodec
import com.sahiljadhav.pdfstudio.engine.convert.DocxWriter
import com.sahiljadhav.pdfstudio.engine.convert.LayoutLine
import com.sahiljadhav.pdfstudio.engine.convert.PageLayout
import com.sahiljadhav.pdfstudio.engine.convert.PdfLayoutExtractor
import com.sahiljadhav.pdfstudio.engine.convert.PptxWriter
import com.sahiljadhav.pdfstudio.engine.convert.SheetData
import com.sahiljadhav.pdfstudio.engine.convert.TableDetector
import com.sahiljadhav.pdfstudio.engine.convert.XlsxWriter
import com.sahiljadhav.pdfstudio.engine.core.CancellationToken
import com.sahiljadhav.pdfstudio.engine.core.FileNames
import com.sahiljadhav.pdfstudio.engine.core.OperationResult
import com.sahiljadhav.pdfstudio.engine.core.OutputFile
import com.sahiljadhav.pdfstudio.engine.core.OutputValidationException
import com.sahiljadhav.pdfstudio.engine.core.ProgressInfo
import com.sahiljadhav.pdfstudio.engine.core.ProgressSink
import com.sahiljadhav.pdfstudio.engine.core.throwIfCancelled
import com.sahiljadhav.pdfstudio.engine.pdfutil.PageSelector
import java.io.File
import java.util.zip.ZipFile
import javax.xml.parsers.SAXParserFactory

/** OCR for image-only pages (Android: Tesseract). Returns positioned lines in page points, origin top-left. */
fun interface PageOcr {
    fun recognize(file: File, pageIndex: Int, pageWidthPt: Float, pageHeightPt: Float): List<LayoutLine>
}

enum class PptMode { EDITABLE, PAGE_IMAGE }

/** Checks an OOXML package: opens as ZIP, required parts exist, every XML part is well-formed. */
internal object OfficeFileValidator {
    fun validate(file: File, required: List<String>): List<String> {
        val problems = ArrayList<String>()
        try {
            ZipFile(file).use { zip ->
                for (r in required) if (zip.getEntry(r) == null) problems.add("missing part $r")
                val f = SAXParserFactory.newInstance()
                for (e in zip.entries()) {
                    if (!(e.name.endsWith(".xml") || e.name.endsWith(".rels"))) continue
                    try { zip.getInputStream(e).use { f.newSAXParser().parse(it, org.xml.sax.helpers.DefaultHandler()) } } catch (ex: Exception) { problems.add("${e.name} is not well-formed XML") }
                }
            }
        } catch (e: Exception) { problems.add("not a valid ZIP package") }
        return problems
    }
}

/**
 * PDF to Word / Excel / PowerPoint. Works from the PDF's real text and image objects: paragraphs, headings (by font size),
 * whitespace-aligned tables, embedded JPEG/PNG-able images. Not reconstructed: vector artwork, multi-column flow, mixed
 * formatting inside one paragraph, ruled-table cell merging. Scanned pages need [PageOcr]; without it they are reported, never faked.
 */
class PdfToOfficeOperations internal constructor(
    private val tempDir: File,
    private val codec: ImageCodec?,
    private val rasterizer: PageRasterizer?,
    private val ocr: PageOcr?,
) {
    private fun layouts(input: File, password: String?, pages: String?, images: Boolean, progress: ProgressSink, cancel: CancellationToken, notes: MutableList<String>): List<PageLayout> {
        val count = com.sahiljadhav.pdfstudio.engine.impl.loadPdf(input, password, tempDir).use { it.numberOfPages }
        val sel = if (pages.isNullOrBlank()) null else PageSelector.parse(pages, count)
        val raw = PdfLayoutExtractor.extract(input, password, tempDir, sel, images, progress, cancel)
        val out = ArrayList<PageLayout>()
        val scanned = ArrayList<Int>()
        for (p in raw) {
            cancel.throwIfCancelled()
            if (p.looksScanned) {
                if (ocr != null) {
                    val lines = ocr.recognize(input, p.index, p.width, p.height)
                    if (lines.isNotEmpty()) { out.add(PageLayout(p.index, p.width, p.height, lines, p.images, p.skippedImages, p.vectors)); scanned.add(p.index + 1); continue }
                }
                notes.add("Page ${p.index + 1} is a scanned image without text${if (ocr == null) ": run OCR first to get editable text" else " and OCR found no text"}.")
            }
            out.add(p)
        }
        if (scanned.isNotEmpty()) notes.add("Text on page(s) ${scanned.joinToString()} comes from OCR and may contain recognition errors; it was not reconstructed perfectly.")
        if (out.none { it.hasText }) throw IllegalArgumentException("No text could be found in the selected pages. For scanned documents run OCR first.")
        return out
    }

    private fun finish(file: File, required: List<String>, pages: Int, label: String, notes: List<String>): OperationResult {
        val problems = OfficeFileValidator.validate(file, required)
        if (problems.isNotEmpty()) { file.delete(); throw OutputValidationException(problems) }
        return OperationResult(listOf(OutputFile(file, pages, file.length(), label)), notes)
    }

    fun toWord(input: File, password: String?, pages: String?, outDir: File, baseName: String, progress: ProgressSink, cancel: CancellationToken): OperationResult {
        val notes = ArrayList<String>()
        val out = FileNames.uniqueFile(outDir, "$baseName.docx")
        try {
            val lay = layouts(input, password, pages, true, progress, cancel, notes)
            progress.report(ProgressInfo("Writing Word document", 0.9f))
            DocxWriter.write(lay, out, baseName)
            notes.add("Paragraphs, headings (by font size), tables aligned by whitespace and embedded images were rebuilt. Vector graphics, multi-column layout and inline formatting changes are not reproduced.")
            if (lay.any { it.skippedImages > 0 }) notes.add("${lay.sumOf { it.skippedImages }} image(s) in an unsupported encoding were left out.")
            return finish(out, listOf("[Content_Types].xml", "word/document.xml", "word/styles.xml"), lay.size, "Word document", notes)
        } catch (t: Throwable) { runCatching { out.delete() }; throw t }
    }

    fun toExcel(input: File, password: String?, pages: String?, outDir: File, baseName: String, progress: ProgressSink, cancel: CancellationToken): OperationResult {
        val notes = ArrayList<String>()
        val out = FileNames.uniqueFile(outDir, "$baseName.xlsx")
        try {
            val lay = layouts(input, password, pages, false, progress, cancel, notes)
            val sheets = ArrayList<SheetData>()
            for (p in lay) {
                val (tables, used) = TableDetector.detect(p.lines, p.vectors)
                tables.forEachIndexed { i, t -> sheets.add(SheetData("P${p.index + 1} Table ${i + 1}", t.rows)) }
                val rest = p.lines.filter { it !in used }
                if (tables.isEmpty() && rest.isNotEmpty()) sheets.add(SheetData("Page ${p.index + 1}", rest.map { l -> l.segments.map { it.text } }))
            }
            if (sheets.isEmpty()) throw IllegalArgumentException("No tables or text rows were found.")
            if (sheets.none { it.name.contains("Table") }) notes.add("No table structure was detected; each text line became a row (columns split at large gaps).")
            progress.report(ProgressInfo("Writing spreadsheet", 0.9f))
            XlsxWriter.write(sheets, out)
            notes.add("Numbers became numeric cells that keep their display (currency symbol, percent, decimals); codes with leading zeros (e.g. 00041) and very long digit strings stay text. Tables are detected from text alignment; merged cells are not recognised.")
            return finish(out, listOf("[Content_Types].xml", "xl/workbook.xml", "xl/worksheets/sheet1.xml"), lay.size, "Excel workbook (${sheets.size} sheet(s))", notes)
        } catch (t: Throwable) { runCatching { out.delete() }; throw t }
    }

    fun toPowerPoint(input: File, password: String?, pages: String?, mode: PptMode, outDir: File, baseName: String, progress: ProgressSink, cancel: CancellationToken): OperationResult {
        val notes = ArrayList<String>()
        val out = FileNames.uniqueFile(outDir, "$baseName.pptx")
        try {
            val lay = layouts(input, password, pages, mode == PptMode.EDITABLE, progress, cancel, notes)
            var images: Map<Int, ByteArray>? = null
            if (mode == PptMode.PAGE_IMAGE) {
                val r = rasterizer ?: throw IllegalArgumentException("A page renderer is required for the page-image mode.")
                val c = codec ?: throw IllegalArgumentException("An image encoder is required for the page-image mode.")
                images = lay.associate { p ->
                    cancel.throwIfCancelled()
                    progress.report(ProgressInfo("Rendering slides", 0.5f, p.index + 1, lay.size))
                    p.index to c.encodeJpeg(r.render(input, p.index, 150f), 88)
                }
                notes.add("Page-image mode: every slide is a picture of the page. It looks identical but its text is not editable.")
            } else notes.add("Editable mode: text lines became individual text boxes at their original positions and embedded images were placed. Vector artwork and backgrounds are not reproduced; use the page-image mode when appearance matters more than editing.")
            progress.report(ProgressInfo("Writing presentation", 0.9f))
            PptxWriter.write(lay, images, out)
            return finish(out, listOf("[Content_Types].xml", "ppt/presentation.xml", "ppt/slides/slide1.xml"), lay.size, "PowerPoint (${lay.size} slide(s))", notes)
        } catch (t: Throwable) { runCatching { out.delete() }; throw t }
    }
}
