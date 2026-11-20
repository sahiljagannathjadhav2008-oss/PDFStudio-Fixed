package com.sahiljadhav.pdfstudio.engine.api

import com.sahiljadhav.pdfstudio.engine.core.CancellationToken
import com.sahiljadhav.pdfstudio.engine.core.ProgressSink
import com.sahiljadhav.pdfstudio.engine.doctor.DoctorRepairResult
import com.sahiljadhav.pdfstudio.engine.doctor.FontFinding
import com.sahiljadhav.pdfstudio.engine.doctor.HealthReport
import com.sahiljadhav.pdfstudio.engine.doctor.RepairRecommendation
import java.io.File

/*
 * Module contracts. Implemented in the final build: PdfCompressor (features/PdfCompressor), PdfDoctor (doctor/PdfBoxDoctor),
 * OcrEngine-style OCR (features/OcrOperations + platform/TesseractWordOcr), PdfAResources-backed PDF/A conversion
 * (features/PdfAOperations), forms and editing (features/FormOperations, EditOperations), Office conversion
 * (features/PdfToOfficeOperations, platform/OfficeToPdf). The remaining interfaces (FontAnalyzer, UnicodeAnalyzer, PdfAConverter,
 * OfficeConverter, ImageProcessor, ...) are the swap-in points for alternative engines; nothing in the UI depends on them directly.
 */

enum class CompressionLevel { EXTREME, RECOMMENDED, HIGH_QUALITY }
data class CompressionReport(
    val originalBytes: Long,
    val outputBytes: Long,
    /** False when the result was not smaller, in which case no output file is kept. */
    val produced: Boolean,
    val imagesRecompressed: Int,
    val imagesDownscaled: Int,
    val duplicatesMerged: Int,
    val notes: List<String>,
) {
    val percentSmaller: Int get() = if (originalBytes <= 0 || !produced) 0 else (100L - outputBytes * 100L / originalBytes).toInt()
}

interface PdfCompressor {
    fun compress(input: File, output: File, level: CompressionLevel, progress: ProgressSink, cancel: CancellationToken): CompressionReport
}

interface PdfRepairer {
    /** Structural repair (xref/trailer/page-tree/object recovery). Must report partial recovery honestly. */
    fun repair(input: File, output: File, progress: ProgressSink, cancel: CancellationToken): DoctorRepairResult
}

interface FontAnalyzer {
    fun analyze(input: File, password: String?): List<FontFinding>
}

interface UnicodeAnalyzer {
    /** ToUnicode / encoding / Devanagari-script analysis. */
    fun analyze(input: File, password: String?): List<FontFinding>
}

/** PDF Doctor orchestrator: structure -> fonts -> Unicode -> resources -> recommendations. */
interface PdfDoctor {
    fun healthCheck(input: File, password: String?, progress: ProgressSink, cancel: CancellationToken): HealthReport
    fun repair(input: File, output: File, plan: List<RepairRecommendation>, progress: ProgressSink, cancel: CancellationToken): DoctorRepairResult
}

data class OcrLanguage(val code: String, val displayName: String)

interface OcrEngine {
    fun installedLanguages(): List<OcrLanguage>
    fun makeSearchable(input: File, output: File, languages: List<OcrLanguage>, pages: Set<Int>?, progress: ProgressSink, cancel: CancellationToken)
}

interface ImageProcessor {
    fun enhance(source: RawImage, grayscale: Boolean, contrast: Float, brightness: Float): RawImage
}

enum class OfficeFormat { DOC, DOCX, PPT, PPTX, XLS, XLSX, HTML }

interface OfficeConverter {
    fun supportedFormats(): Set<OfficeFormat>
    fun convertToPdf(input: File, format: OfficeFormat, output: File, progress: ProgressSink, cancel: CancellationToken): List<String>
}

enum class PdfALevel { PDFA_1B, PDFA_2B }

interface PdfAConverter {
    fun convert(input: File, output: File, level: PdfALevel, progress: ProgressSink, cancel: CancellationToken): List<String>
    fun validate(input: File, level: PdfALevel): List<String>
}

data class FormFieldInfo(val name: String, val type: String, val value: String?)

interface FormProcessor {
    fun fields(input: File, password: String?): List<FormFieldInfo>
    fun fillAndSave(input: File, values: Map<String, String>, flatten: Boolean, output: File)
}

interface PdfEditor {
    fun applyOverlayEdits(input: File, output: File, edits: List<String>, progress: ProgressSink, cancel: CancellationToken)
}

/** Binary resources needed for PDF/A conversion (sRGB profile and metric-compatible substitute fonts). */
interface PdfAResources {
    fun srgbProfile(): java.io.InputStream

    /** [family] is "Sans", "Serif" or "Mono" (Liberation 2.x, SIL OFL). */
    fun liberation(family: String, bold: Boolean, italic: Boolean): java.io.InputStream?
}
