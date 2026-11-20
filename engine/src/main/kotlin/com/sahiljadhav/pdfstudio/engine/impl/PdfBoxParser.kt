package com.sahiljadhav.pdfstudio.engine.impl

import com.sahiljadhav.pdfstudio.engine.api.ParsedPdf
import com.sahiljadhav.pdfstudio.engine.api.PdfParser
import com.sahiljadhav.pdfstudio.engine.core.PageInfo
import com.sahiljadhav.pdfstudio.engine.core.PdfPasswordException
import com.sahiljadhav.pdfstudio.engine.core.PdfSummary
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException
import java.io.File

/** Temp-file-backed memory policy shared by all PDFBox-based components. */
internal fun pdfBoxMemory(tempDir: File): MemoryUsageSetting {
    tempDir.mkdirs()
    return MemoryUsageSetting.setupTempFileOnly().setTempDir(tempDir)
}

internal fun loadPdf(file: File, password: String?, tempDir: File): PDDocument =
    try {
        PDDocument.load(file, password ?: "", pdfBoxMemory(tempDir))
    } catch (e: InvalidPasswordException) {
        throw PdfPasswordException(wrongPassword = !password.isNullOrEmpty())
    }

internal class PdfBoxParser(private val tempDir: File) : PdfParser {
    override fun open(file: File, password: String?): ParsedPdf = PdfBoxParsedPdf(loadPdf(file, password, tempDir))
}

internal class PdfBoxParsedPdf(val document: PDDocument) : ParsedPdf {
    override val summary: PdfSummary = PdfSummary(
        pageCount = document.numberOfPages,
        isEncrypted = document.isEncrypted,
        hasOutline = runCatching { document.documentCatalog.documentOutline != null }.getOrDefault(false),
        hasForm = runCatching { document.documentCatalog.acroForm != null }.getOrDefault(false),
        pdfVersion = document.version,
    )

    override fun pageInfo(index: Int): PageInfo {
        val page = document.getPage(index)
        val box = page.mediaBox
        return PageInfo(index, box.width, box.height, page.rotation)
    }

    override fun close() {
        document.close()
    }
}
