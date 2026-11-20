package com.sahiljadhav.pdfstudio.engine

import com.sahiljadhav.pdfstudio.engine.api.ImageCodec
import com.sahiljadhav.pdfstudio.engine.api.PdfParser
import com.sahiljadhav.pdfstudio.engine.api.PdfRenderingEngine
import com.sahiljadhav.pdfstudio.engine.api.PdfValidator
import com.sahiljadhav.pdfstudio.engine.api.PdfWriter
import com.sahiljadhav.pdfstudio.engine.features.DoctorOperations
import com.sahiljadhav.pdfstudio.engine.features.EditOperations
import com.sahiljadhav.pdfstudio.engine.features.FormOperations
import com.sahiljadhav.pdfstudio.engine.features.ImagesToPdf
import com.sahiljadhav.pdfstudio.engine.features.OcrOperations
import com.sahiljadhav.pdfstudio.engine.features.OptimizeOperations
import com.sahiljadhav.pdfstudio.engine.features.PageOperations
import com.sahiljadhav.pdfstudio.engine.features.PdfAOperations
import com.sahiljadhav.pdfstudio.engine.features.PdfToOfficeOperations
import com.sahiljadhav.pdfstudio.engine.features.SourcePreparer
import com.sahiljadhav.pdfstudio.engine.features.StampOperations
import com.sahiljadhav.pdfstudio.engine.platform.HtmlToPdf
import com.sahiljadhav.pdfstudio.engine.platform.OfficeToPdf
import com.sahiljadhav.pdfstudio.engine.platform.PdfToImages
import com.sahiljadhav.pdfstudio.engine.storage.DocumentImporter
import com.sahiljadhav.pdfstudio.engine.storage.TempFileManager
import com.sahiljadhav.pdfstudio.engine.features.PageRasterizer

enum class EngineModule {
    PARSING, WRITING, RENDERING, VALIDATION,
    COMPRESSION, REPAIR, FONT_ANALYSIS, UNICODE_ANALYSIS, PDF_DOCTOR,
    OCR, IMAGE_PROCESSING, OFFICE_CONVERSION, PDFA, FORMS, EDITING,
}

/** User-selectable OCR language codes joined with '+', e.g. "mar+eng". Shared by the OCR tool, scan-to-PDF and PDF-to-Word. */
class OcrSettings(@Volatile var languages: String = "eng")

/**
 * Facade handed to the UI layer (no UI code inside). Every capability is an interface-backed module; the renderer, image codec,
 * OCR and HTML engines are platform implementations that can be swapped without touching the feature layer.
 */
class PdfEngine(
    val parser: PdfParser,
    val writer: PdfWriter,
    val renderer: PdfRenderingEngine,
    val validator: PdfValidator,
    val operations: PageOperations,
    val sourcePreparer: SourcePreparer,
    val importer: DocumentImporter,
    val temp: TempFileManager,
    val codec: ImageCodec,
    val rasterizer: PageRasterizer,
    val stamps: StampOperations,
    val imagesToPdf: ImagesToPdf,
    val optimize: OptimizeOperations,
    val doctor: DoctorOperations,
    val forms: FormOperations,
    val edits: EditOperations,
    val pdfa: PdfAOperations,
    val toOffice: PdfToOfficeOperations,
    val ocr: OcrOperations,
    val ocrSettings: OcrSettings,
    val pdfToImages: PdfToImages,
    val htmlToPdf: HtmlToPdf,
    val officeToPdf: OfficeToPdf,
)
