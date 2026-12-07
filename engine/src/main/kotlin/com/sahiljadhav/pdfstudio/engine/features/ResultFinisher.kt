package com.sahiljadhav.pdfstudio.engine.features

import com.sahiljadhav.pdfstudio.engine.api.PdfValidator
import com.sahiljadhav.pdfstudio.engine.core.OperationResult
import com.sahiljadhav.pdfstudio.engine.core.OutputFile
import com.sahiljadhav.pdfstudio.engine.core.OutputValidationException
import java.io.File

/** Reopens and validates generated PDFs; failures delete the outputs and throw (no silent success). */
internal class ResultFinisher(private val validator: PdfValidator) {
    class Item(val file: File, val expectedPages: Int, val label: String, val notes: List<String> = emptyList())

    fun finish(items: List<Item>, extraNotes: List<String> = emptyList()): OperationResult {
        val outputs = ArrayList<OutputFile>()
        val notes = LinkedHashSet<String>(extraNotes)
        for (it in items) {
            val v = validator.validate(it.file, it.expectedPages)
            if (!v.ok) {
                items.forEach { i -> runCatching { i.file.delete() } }
                throw OutputValidationException(v.problems)
            }
            notes.addAll(it.notes)
            notes.addAll(v.warnings)
            outputs.add(OutputFile(it.file, v.pageCount, it.file.length(), it.label))
        }
        return OperationResult(outputs, notes.toList())
    }
}
