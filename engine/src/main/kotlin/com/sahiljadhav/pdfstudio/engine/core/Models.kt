package com.sahiljadhav.pdfstudio.engine.core

import java.io.File

/** Basic page geometry (PDF points). [rotation] is the page /Rotate value. */
data class PageInfo(val index: Int, val widthPt: Float, val heightPt: Float, val rotation: Int)

data class PdfSummary(
    val pageCount: Int,
    val isEncrypted: Boolean,
    val hasOutline: Boolean,
    val hasForm: Boolean,
    val pdfVersion: Float,
)

/** A source document taking part in an assembly, identified by a caller-chosen id. */
data class SourceFile(val id: Int, val file: File)

/** One output page: page [pageIndex] (0-based) of source [sourceId], rotated by an extra [extraRotation] degrees. */
data class PageRef(val sourceId: Int, val pageIndex: Int, val extraRotation: Int = 0)

data class AssemblyJob(val pages: List<PageRef>, val output: File)

data class WriteReport(val pageCount: Int, val notes: List<String> = emptyList())

data class OutputFile(val file: File, val pageCount: Int, val sizeBytes: Long, val label: String)

data class OperationResult(val outputs: List<OutputFile>, val notes: List<String>)

fun normalizeRotation(degrees: Int): Int = ((degrees % 360) + 360) % 360
