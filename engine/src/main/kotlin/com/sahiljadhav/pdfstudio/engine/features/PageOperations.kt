package com.sahiljadhav.pdfstudio.engine.features

import com.sahiljadhav.pdfstudio.engine.api.PdfParser
import com.sahiljadhav.pdfstudio.engine.api.PdfValidator
import com.sahiljadhav.pdfstudio.engine.api.PdfWriter
import com.sahiljadhav.pdfstudio.engine.core.AssemblyJob
import com.sahiljadhav.pdfstudio.engine.core.CancellationToken
import com.sahiljadhav.pdfstudio.engine.core.OperationResult
import com.sahiljadhav.pdfstudio.engine.core.OutputFile
import com.sahiljadhav.pdfstudio.engine.core.OutputValidationException
import com.sahiljadhav.pdfstudio.engine.core.PageRange
import com.sahiljadhav.pdfstudio.engine.core.PageRef
import com.sahiljadhav.pdfstudio.engine.core.ProgressSink
import com.sahiljadhav.pdfstudio.engine.core.SourceFile
import com.sahiljadhav.pdfstudio.engine.core.SplitPlanner
import com.sahiljadhav.pdfstudio.engine.core.WriteReport
import com.sahiljadhav.pdfstudio.engine.core.FileNames
import java.io.File

/** Round 1 page-level tools. Every output is reopened and validated before success is reported. */
interface PageOperations {
    fun merge(inputs: List<File>, outDir: File, baseName: String, progress: ProgressSink, cancel: CancellationToken): OperationResult

    fun split(input: File, ranges: List<PageRange>, outDir: File, baseName: String, progress: ProgressSink, cancel: CancellationToken): OperationResult

    /** [pagesToRemove] are 0-based indices. */
    fun removePages(input: File, pagesToRemove: Set<Int>, outDir: File, baseName: String, progress: ProgressSink, cancel: CancellationToken): OperationResult

    /** [pages] are 0-based indices, output order = list order. */
    fun extractPages(input: File, pages: List<Int>, outDir: File, baseName: String, progress: ProgressSink, cancel: CancellationToken): OperationResult

    /** Arbitrary order/duplicates/rotation/multi-source. */
    fun organize(sources: List<SourceFile>, pages: List<PageRef>, outDir: File, baseName: String, progress: ProgressSink, cancel: CancellationToken): OperationResult

    /** [rotations]: 0-based page index to extra degrees (multiples of 90). Whole document is kept intact. */
    fun rotate(input: File, rotations: Map<Int, Int>, outDir: File, baseName: String, progress: ProgressSink, cancel: CancellationToken): OperationResult
}

internal class DefaultPageOperations(
    private val parser: PdfParser,
    private val writer: PdfWriter,
    private val validator: PdfValidator,
) : PageOperations {

    private fun pageCount(file: File): Int = parser.open(file, null).use { it.summary.pageCount }

    override fun merge(inputs: List<File>, outDir: File, baseName: String, progress: ProgressSink, cancel: CancellationToken): OperationResult {
        require(inputs.size >= 2) { "Merge needs at least two files" }
        val expected = inputs.sumOf { pageCount(it) }
        val out = FileNames.uniqueFile(outDir, "$baseName.pdf")
        val report = writer.appendDocuments(inputs, out, progress, cancel)
        return finish(listOf(out to report), listOf(expected), listOf("Merged ${inputs.size} files"), extraNotes = emptyList())
    }

    override fun split(input: File, ranges: List<PageRange>, outDir: File, baseName: String, progress: ProgressSink, cancel: CancellationToken): OperationResult {
        require(ranges.isNotEmpty()) { "No ranges" }
        val count = pageCount(input)
        val jobs = ranges.mapIndexed { i, r ->
            require(r.end <= count) { "Range ${r.label} is outside the document" }
            val name = "${baseName}_part${i + 1}_p${r.label}.pdf"
            AssemblyJob(r.toIndices().map { PageRef(0, it) }, FileNames.uniqueFile(outDir, name))
        }
        val reports = writer.assemble(listOf(SourceFile(0, input)), jobs, progress, cancel)
        return finish(jobs.map { it.output }.zip(reports), jobs.map { it.pages.size }, ranges.map { "Pages ${it.label}" }, emptyList())
    }

    override fun removePages(input: File, pagesToRemove: Set<Int>, outDir: File, baseName: String, progress: ProgressSink, cancel: CancellationToken): OperationResult {
        val count = pageCount(input)
        require(pagesToRemove.all { it in 0 until count }) { "Page out of range" }
        val remaining = SplitPlanner.remaining(count, pagesToRemove)
        require(remaining.isNotEmpty()) { "Cannot remove every page" }
        return single(input, remaining, outDir, "${baseName}_removed.pdf", progress, cancel, "Removed ${pagesToRemove.size} page(s)")
    }

    override fun extractPages(input: File, pages: List<Int>, outDir: File, baseName: String, progress: ProgressSink, cancel: CancellationToken): OperationResult {
        val count = pageCount(input)
        require(pages.isNotEmpty() && pages.all { it in 0 until count }) { "Invalid page selection" }
        return single(input, pages, outDir, "${baseName}_extracted.pdf", progress, cancel, "Extracted ${pages.size} page(s)")
    }

    private fun single(input: File, pages: List<Int>, outDir: File, fileName: String, progress: ProgressSink, cancel: CancellationToken, label: String): OperationResult {
        val job = AssemblyJob(pages.map { PageRef(0, it) }, FileNames.uniqueFile(outDir, fileName))
        val reports = writer.assemble(listOf(SourceFile(0, input)), listOf(job), progress, cancel)
        return finish(listOf(job.output to reports[0]), listOf(pages.size), listOf(label), emptyList())
    }

    override fun organize(sources: List<SourceFile>, pages: List<PageRef>, outDir: File, baseName: String, progress: ProgressSink, cancel: CancellationToken): OperationResult {
        require(pages.isNotEmpty()) { "No pages" }
        val job = AssemblyJob(pages, FileNames.uniqueFile(outDir, "${baseName}_organized.pdf"))
        val reports = writer.assemble(sources, listOf(job), progress, cancel)
        return finish(listOf(job.output to reports[0]), listOf(pages.size), listOf("Organized ${pages.size} page(s)"), emptyList())
    }

    override fun rotate(input: File, rotations: Map<Int, Int>, outDir: File, baseName: String, progress: ProgressSink, cancel: CancellationToken): OperationResult {
        val count = pageCount(input)
        require(rotations.keys.all { it in 0 until count }) { "Page out of range" }
        require(rotations.values.all { it % 90 == 0 }) { "Rotation must be a multiple of 90" }
        val out = FileNames.uniqueFile(outDir, "${baseName}_rotated.pdf")
        val report = writer.rotate(input, rotations, out, progress, cancel)
        return finish(listOf(out to report), listOf(count), listOf("Rotated ${rotations.size} page(s)"), emptyList())
    }

    /** Validates every output by reopening it; failure deletes all outputs and throws. */
    private fun finish(
        written: List<Pair<File, WriteReport>>,
        expectedPages: List<Int>,
        labels: List<String>,
        extraNotes: List<String>,
    ): OperationResult {
        val outputs = ArrayList<OutputFile>()
        val notes = LinkedHashSet<String>(extraNotes)
        for ((i, pair) in written.withIndex()) {
            val (file, report) = pair
            val v = validator.validate(file, expectedPages[i])
            if (!v.ok) {
                written.forEach { runCatching { it.first.delete() } }
                throw OutputValidationException(v.problems)
            }
            notes.addAll(report.notes)
            notes.addAll(v.warnings)
            outputs.add(OutputFile(file, v.pageCount, file.length(), labels.getOrElse(i) { file.name }))
        }
        return OperationResult(outputs, notes.toList())
    }
}
