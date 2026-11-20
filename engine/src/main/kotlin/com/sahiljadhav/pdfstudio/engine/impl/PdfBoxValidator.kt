package com.sahiljadhav.pdfstudio.engine.impl

import com.sahiljadhav.pdfstudio.engine.api.PdfValidator
import com.sahiljadhav.pdfstudio.engine.api.ValidationReport
import java.io.File
import java.io.RandomAccessFile

/**
 * Mandatory post-write check: file exists, non-empty, %PDF header, %%EOF trailer, reopened with the
 * PDF parser, page count and page boxes sane. A first-page render through the platform renderer is
 * attempted as an additional (non-fatal) warning.
 */
internal class PdfBoxValidator(
    private val tempDir: File,
    private val renderCheck: ((File) -> Unit)? = null,
) : PdfValidator {

    override fun validate(file: File, expectedPageCount: Int?): ValidationReport {
        val problems = ArrayList<String>()
        val warnings = ArrayList<String>()
        val checks = ArrayList<String>()
        var pages = 0

        if (!file.exists()) {
            return ValidationReport(false, 0, listOf("Output file does not exist"), warnings, checks)
        }
        checks.add("File exists")
        if (file.length() <= 0L) {
            return ValidationReport(false, 0, listOf("Output file is empty"), warnings, checks)
        }
        checks.add("File size > 0")

        try {
            RandomAccessFile(file, "r").use { raf ->
                val head = ByteArray(minOf(1024L, raf.length()).toInt())
                raf.readFully(head)
                if (String(head, Charsets.ISO_8859_1).contains("%PDF-")) checks.add("PDF header present")
                else problems.add("Missing %PDF header")
                val tailLen = minOf(2048L, raf.length()).toInt()
                val tail = ByteArray(tailLen)
                raf.seek(raf.length() - tailLen)
                raf.readFully(tail)
                if (String(tail, Charsets.ISO_8859_1).contains("%%EOF")) checks.add("%%EOF trailer present")
                else problems.add("Missing %%EOF trailer")
            }
        } catch (t: Throwable) {
            problems.add("Could not read output file")
        }

        if (problems.isEmpty()) {
            try {
                loadPdf(file, null, tempDir).use { doc ->
                    pages = doc.numberOfPages
                    checks.add("Reopened with PDF parser")
                    if (pages <= 0) problems.add("Document has no pages")
                    if (expectedPageCount != null) {
                        if (pages == expectedPageCount) checks.add("Page count matches ($pages)")
                        else problems.add("Expected $expectedPageCount pages but found $pages")
                    }
                    var badBox = 0
                    for (i in 0 until pages) {
                        val box = doc.getPage(i).mediaBox
                        if (box.width <= 0f || box.height <= 0f) badBox++
                    }
                    if (badBox == 0) checks.add("All page boxes valid") else problems.add("$badBox page(s) have an invalid page size")
                }
            } catch (t: Throwable) {
                problems.add("Output could not be reopened by the PDF parser")
            }
        }

        if (problems.isEmpty() && renderCheck != null) {
            try {
                renderCheck.invoke(file)
                checks.add("First page renders")
            } catch (t: Throwable) {
                warnings.add("Platform renderer could not draw the first page (structure itself is valid).")
            }
        }

        return ValidationReport(problems.isEmpty(), pages, problems, warnings, checks)
    }
}
