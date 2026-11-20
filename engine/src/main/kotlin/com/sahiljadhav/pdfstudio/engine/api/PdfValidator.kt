package com.sahiljadhav.pdfstudio.engine.api

import java.io.File

data class ValidationReport(
    val ok: Boolean,
    val pageCount: Int,
    val problems: List<String>,
    val warnings: List<String>,
    val checks: List<String>,
)

interface PdfValidator {
    /** Reopens [file] with the parser and checks structure; [expectedPageCount] null skips that check. */
    fun validate(file: File, expectedPageCount: Int?): ValidationReport
}
