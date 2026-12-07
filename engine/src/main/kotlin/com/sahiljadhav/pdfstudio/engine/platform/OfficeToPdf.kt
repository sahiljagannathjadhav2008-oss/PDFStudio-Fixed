package com.sahiljadhav.pdfstudio.engine.platform

import com.sahiljadhav.pdfstudio.engine.api.PdfValidator
import com.sahiljadhav.pdfstudio.engine.core.FileNames
import com.sahiljadhav.pdfstudio.engine.core.OperationResult
import com.sahiljadhav.pdfstudio.engine.core.OutputFile
import com.sahiljadhav.pdfstudio.engine.core.OutputValidationException
import com.sahiljadhav.pdfstudio.engine.core.ProgressInfo
import com.sahiljadhav.pdfstudio.engine.core.ProgressSink
import com.sahiljadhav.pdfstudio.engine.office.DocxToHtml
import com.sahiljadhav.pdfstudio.engine.office.HtmlDoc
import com.sahiljadhav.pdfstudio.engine.office.PptxToHtml
import com.sahiljadhav.pdfstudio.engine.office.UnsupportedOfficeFileException
import com.sahiljadhav.pdfstudio.engine.office.XlsxToHtml
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

enum class OfficeKind(val label: String, val extensions: List<String>) {
    WORD("Word", listOf("docx")), POWERPOINT("PowerPoint", listOf("pptx")), EXCEL("Excel", listOf("xlsx")), HTML("HTML", listOf("html", "htm")),
}

/** Word/PowerPoint/Excel/HTML to PDF: parse the OOXML/HTML into printable HTML, then let the WebView print pipeline produce real PDF text. */
class OfficeToPdf(private val htmlToPdf: HtmlToPdf, private val validator: PdfValidator) {

    private fun legacyCheck(file: File, kind: OfficeKind) {
        val head = ByteArray(8)
        file.inputStream().use { it.read(head) }
        val ole = head[0] == 0xD0.toByte() && head[1] == 0xCF.toByte() && head[2] == 0x11.toByte() && head[3] == 0xE0.toByte()
        if (ole) throw UnsupportedOfficeFileException(when (kind) {
            OfficeKind.WORD -> "This is an old binary .doc file. Only .docx is supported offline. Open it in Word or LibreOffice and save it as .docx."
            OfficeKind.EXCEL -> "This is an old binary .xls file. Only .xlsx is supported offline. Save it as .xlsx first."
            OfficeKind.POWERPOINT -> "This is an old binary .ppt file. Only .pptx is supported offline. Save it as .pptx first."
            OfficeKind.HTML -> "This file is not HTML."
        })
    }

    fun toHtml(file: File, kind: OfficeKind): HtmlDoc {
        legacyCheck(file, kind)
        return when (kind) {
            OfficeKind.WORD -> DocxToHtml.convert(file)
            OfficeKind.EXCEL -> XlsxToHtml.convert(file)
            OfficeKind.POWERPOINT -> PptxToHtml.convert(file)
            OfficeKind.HTML -> {
                if (file.length() > 20L * 1024 * 1024) throw UnsupportedOfficeFileException("This HTML file is larger than 20 MB.")
                val raw = file.readText(Charsets.UTF_8)
                val doc = if (raw.contains("<meta", ignoreCase = true) && raw.contains("charset", ignoreCase = true)) raw else "<meta charset=\"utf-8\">$raw"
                val css = "<style>@page{size:595.3pt 841.9pt;margin:0}body{margin:0;font-family:'Noto Sans Devanagari',sans-serif}</style>"
                HtmlDoc(doc.replaceFirst(Regex("(?i)</head>"), "$css</head>").let { if (it == doc) css + doc else it }, 595.3f, 841.9f,
                    listOf("Scripts and online resources are disabled. Images and styles must be inside the HTML file itself (data: URIs, inline CSS); linked local files cannot be read."),
                    floatArrayOf(36f, 36f, 36f, 36f))
            }
        }
    }

    suspend fun convert(file: File, kind: OfficeKind, displayName: String, outDir: File, progress: ProgressSink): OperationResult {
        progress.report(ProgressInfo("Reading ${kind.label} file", 0.1f))
        // Parsing can be heavy for big workbooks/decks: never on the main thread.
        val doc = withContext(Dispatchers.Default) { toHtml(file, kind) }
        val out = FileNames.uniqueFile(outDir, FileNames.baseName(displayName) + ".pdf")
        progress.report(ProgressInfo("Laying out pages", 0.4f))
        try {
            htmlToPdf.render(doc.html, doc.pageWidthPt, doc.pageHeightPt, doc.marginsPt, out) { stage -> progress.report(ProgressInfo(stage, 0.5f)) }
        } catch (t: Throwable) { out.delete(); throw t }
        progress.report(ProgressInfo("Verifying the PDF", 0.9f))
        val v = validator.validate(out, null)
        if (!v.ok) { out.delete(); throw OutputValidationException(v.problems) }
        val notes = ArrayList(doc.notes)
        notes.add("Converted offline by laying the document out with the system text engine. Fidelity is good for text, tables and pictures but not identical to Microsoft Office; check the result.")
        return OperationResult(listOf(OutputFile(out, v.pageCount, out.length(), "${kind.label} to PDF")), notes + v.warnings)
    }
}
