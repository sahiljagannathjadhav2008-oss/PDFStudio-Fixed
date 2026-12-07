package com.sahiljadhav.pdfstudio.engine.api

import com.sahiljadhav.pdfstudio.engine.core.PageInfo
import com.sahiljadhav.pdfstudio.engine.core.PdfSummary
import java.io.Closeable
import java.io.File

/** Opens PDFs for inspection. Implementations must be file-backed (never read whole files into RAM). */
interface PdfParser {
    /** @throws com.sahiljadhav.pdfstudio.engine.core.PdfPasswordException if a password is needed/wrong. */
    fun open(file: File, password: String? = null): ParsedPdf
}

interface ParsedPdf : Closeable {
    val summary: PdfSummary
    fun pageInfo(index: Int): PageInfo
}
