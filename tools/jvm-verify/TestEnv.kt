package com.sahiljadhav.pdfstudio.engine

import com.sahiljadhav.pdfstudio.engine.api.PdfParser
import com.sahiljadhav.pdfstudio.engine.api.PdfValidator
import com.sahiljadhav.pdfstudio.engine.api.PdfWriter
import com.sahiljadhav.pdfstudio.engine.features.DefaultPageOperations
import com.sahiljadhav.pdfstudio.engine.features.PageOperations
import com.sahiljadhav.pdfstudio.engine.features.SourcePreparer
import com.sahiljadhav.pdfstudio.engine.impl.PdfBoxParser
import com.sahiljadhav.pdfstudio.engine.impl.PdfBoxValidator
import com.sahiljadhav.pdfstudio.engine.impl.PdfBoxWriter
import java.io.File

class Env(
    val parser: PdfParser,
    val writer: PdfWriter,
    val validator: PdfValidator,
    val operations: PageOperations,
    val preparer: SourcePreparer,
    val scratch: File,
)

object TestEnv {
    fun create(root: File): Env {
        val scratch = File(root, "scratch").also { it.mkdirs() }
        val parser = PdfBoxParser(scratch)
        val writer = PdfBoxWriter(scratch)
        val validator = PdfBoxValidator(scratch, null)
        return Env(parser, writer, validator, DefaultPageOperations(parser, writer, validator), SourcePreparer(parser, scratch), scratch)
    }
}
