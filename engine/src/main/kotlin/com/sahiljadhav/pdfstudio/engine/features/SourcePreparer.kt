package com.sahiljadhav.pdfstudio.engine.features

import com.sahiljadhav.pdfstudio.engine.api.PdfParser
import com.sahiljadhav.pdfstudio.engine.core.PdfPasswordException
import com.sahiljadhav.pdfstudio.engine.core.PdfSummary
import com.sahiljadhav.pdfstudio.engine.impl.PdfBoxParsedPdf
import java.io.File

data class PreparedSource(val file: File, val summary: PdfSummary, val wasDecrypted: Boolean)

/**
 * Makes an imported PDF usable by every tool: opens it (asking for a password via
 * [PdfPasswordException] when needed) and, if it is encrypted, writes an unencrypted working copy so
 * that previews and all operations work uniformly. Outputs of such files are therefore unencrypted.
 */
class SourcePreparer internal constructor(private val parser: PdfParser, private val tempDir: File) {

    /** @throws PdfPasswordException when a password is needed or wrong. */
    fun prepare(file: File, password: String?): PreparedSource {
        val parsed = parser.open(file, password)
        parsed.use { p ->
            val summary = p.summary
            if (!summary.isEncrypted) return PreparedSource(file, summary, wasDecrypted = false)
            val doc = (p as PdfBoxParsedPdf).document
            val copy = File(file.parentFile, file.nameWithoutExtension + ".unlocked.pdf")
            doc.isAllSecurityToBeRemoved = true
            doc.save(copy)
            val decryptedSummary = parser.open(copy, null).use { it.summary }
            runCatching { file.delete() }
            return PreparedSource(copy, decryptedSummary, wasDecrypted = true)
        }
    }
}
