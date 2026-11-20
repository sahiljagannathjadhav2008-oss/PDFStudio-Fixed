package com.sahiljadhav.pdfstudio.engine.features

import com.sahiljadhav.pdfstudio.engine.api.CompressionLevel
import com.sahiljadhav.pdfstudio.engine.api.ImageCodec
import com.sahiljadhav.pdfstudio.engine.api.PdfValidator
import com.sahiljadhav.pdfstudio.engine.core.CancellationToken
import com.sahiljadhav.pdfstudio.engine.core.FileNames
import com.sahiljadhav.pdfstudio.engine.core.OperationResult
import com.sahiljadhav.pdfstudio.engine.core.ProgressSink
import com.sahiljadhav.pdfstudio.engine.api.CompressionReport
import java.io.File

/** Compress tool: runs the compressor and validates the result. */
class OptimizeOperations internal constructor(private val tempDir: File, private val codec: ImageCodec, validator: PdfValidator) {
    private val finisher = ResultFinisher(validator)
    private val compressor = PdfBoxCompressor(tempDir, codec)

    class Outcome(val result: OperationResult, val report: CompressionReport)

    fun compress(input: File, level: CompressionLevel, outDir: File, baseName: String, progress: ProgressSink, cancel: CancellationToken): Outcome {
        val out = FileNames.uniqueFile(outDir, "${baseName}_compressed.pdf")
        val report = compressor.compress(input, out, level, progress, cancel)
        if (!report.produced) return Outcome(OperationResult(emptyList(), report.notes), report)
        val pages = com.sahiljadhav.pdfstudio.engine.impl.loadPdf(input, null, tempDir).use { it.numberOfPages }
        val label = "${formatMb(report.originalBytes)} → ${formatMb(report.outputBytes)} → ${report.percentSmaller}% smaller"
        val notes = buildList {
            add("${report.imagesRecompressed} image(s) re-encoded (${report.imagesDownscaled} downscaled), ${report.duplicatesMerged} duplicate image(s) merged.")
            addAll(report.notes)
        }
        return Outcome(finisher.finish(listOf(ResultFinisher.Item(out, pages, label, notes))), report)
    }

    private fun formatMb(b: Long): String = if (b < 1024 * 1024) "${(b / 1024.0).let { String.format(java.util.Locale.US, "%.0f KB", it) }}" else String.format(java.util.Locale.US, "%.1f MB", b / 1048576.0)
}
