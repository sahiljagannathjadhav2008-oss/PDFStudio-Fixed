package com.sahiljadhav.pdfstudio.engine.api

import com.sahiljadhav.pdfstudio.engine.core.AssemblyJob
import com.sahiljadhav.pdfstudio.engine.core.CancellationToken
import com.sahiljadhav.pdfstudio.engine.core.ProgressSink
import com.sahiljadhav.pdfstudio.engine.core.SourceFile
import com.sahiljadhav.pdfstudio.engine.core.WriteReport
import java.io.File

/** Object-level PDF writing. No operation may rasterize pages. */
interface PdfWriter {
    /**
     * Builds one new PDF per [AssemblyJob] by importing the referenced pages (with their fonts,
     * images and content streams intact) from [sources]. Covers split, extract, remove, reorder,
     * duplicate and insert. Sources must be unencrypted.
     */
    fun assemble(
        sources: List<SourceFile>,
        jobs: List<AssemblyJob>,
        progress: ProgressSink,
        cancel: CancellationToken,
    ): List<WriteReport>

    /** Whole-document append (keeps bookmarks/named destinations where the engine supports it). */
    fun appendDocuments(
        inputs: List<File>,
        output: File,
        progress: ProgressSink,
        cancel: CancellationToken,
    ): WriteReport

    /** In-place page rotation on the full document. [rotations] maps 0-based page index to extra degrees. */
    fun rotate(
        input: File,
        rotations: Map<Int, Int>,
        output: File,
        progress: ProgressSink,
        cancel: CancellationToken,
    ): WriteReport
}
