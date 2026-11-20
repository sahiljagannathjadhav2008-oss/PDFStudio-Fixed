package com.sahiljadhav.pdfstudio.engine

import android.content.Context
import com.sahiljadhav.pdfstudio.engine.features.DefaultPageOperations
import com.sahiljadhav.pdfstudio.engine.features.DoctorOperations
import com.sahiljadhav.pdfstudio.engine.features.EditOperations
import com.sahiljadhav.pdfstudio.engine.features.FormOperations
import com.sahiljadhav.pdfstudio.engine.features.ImagesToPdf
import com.sahiljadhav.pdfstudio.engine.features.OcrLines
import com.sahiljadhav.pdfstudio.engine.features.OcrOperations
import com.sahiljadhav.pdfstudio.engine.features.OptimizeOperations
import com.sahiljadhav.pdfstudio.engine.features.PageOcr
import com.sahiljadhav.pdfstudio.engine.features.PdfAOperations
import com.sahiljadhav.pdfstudio.engine.features.PdfToOfficeOperations
import com.sahiljadhav.pdfstudio.engine.features.SourcePreparer
import com.sahiljadhav.pdfstudio.engine.features.StampOperations
import com.sahiljadhav.pdfstudio.engine.impl.PdfBoxParser
import com.sahiljadhav.pdfstudio.engine.impl.PdfBoxValidator
import com.sahiljadhav.pdfstudio.engine.impl.PdfBoxWriter
import com.sahiljadhav.pdfstudio.engine.platform.AndroidImageCodec
import com.sahiljadhav.pdfstudio.engine.impl.AndroidPdfRenderingEngine
import com.sahiljadhav.pdfstudio.engine.platform.AssetFontProvider
import com.sahiljadhav.pdfstudio.engine.platform.AssetPdfAResources
import com.sahiljadhav.pdfstudio.engine.storage.DocumentImporter
import com.sahiljadhav.pdfstudio.engine.platform.HtmlToPdf
import com.sahiljadhav.pdfstudio.engine.platform.OfficeToPdf
import com.sahiljadhav.pdfstudio.engine.platform.PdfToImages
import com.sahiljadhav.pdfstudio.engine.platform.RendererRasterizer
import com.sahiljadhav.pdfstudio.engine.platform.TesseractWordOcr
import com.sahiljadhav.pdfstudio.engine.storage.TempFileManager
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import kotlinx.coroutines.runBlocking
import java.io.File

object PdfEngineFactory {
    fun create(context: Context, root: File = File(context.cacheDir, "pdfstudio")): PdfEngine {
        PDFBoxResourceLoader.init(context.applicationContext)
        val temp = TempFileManager(root)
        val scratch = temp.scratchDir
        val parser = PdfBoxParser(scratch)
        val writer = PdfBoxWriter(scratch)
        val renderer = AndroidPdfRenderingEngine()
        val validator = PdfBoxValidator(scratch) { f -> renderer.open(f).use { sess -> runBlocking { sess.render(0, 48) } } }
        val codec = AndroidImageCodec()
        val fonts = AssetFontProvider(context)
        val rasterizer = RendererRasterizer(renderer)
        val settings = OcrSettings()
        val wordOcr = TesseractWordOcr(context, renderer) { settings.languages }
        val pageOcr = PageOcr { file, i, w, h -> OcrLines.fromWords(wordOcr.recognize(file, i, w, h)) }
        val htmlToPdf = HtmlToPdf(context)
        return PdfEngine(
            parser = parser, writer = writer, renderer = renderer, validator = validator,
            operations = DefaultPageOperations(parser, writer, validator),
            sourcePreparer = SourcePreparer(parser, scratch),
            importer = DocumentImporter(context.contentResolver),
            temp = temp, codec = codec, rasterizer = rasterizer,
            stamps = StampOperations(scratch, validator, fonts, codec),
            imagesToPdf = ImagesToPdf(scratch, codec, validator),
            optimize = OptimizeOperations(scratch, codec, validator),
            doctor = DoctorOperations(scratch, validator),
            forms = FormOperations(scratch, validator, fonts),
            edits = EditOperations(scratch, validator, fonts, codec, rasterizer),
            pdfa = PdfAOperations(scratch, validator, AssetPdfAResources(context)),
            toOffice = PdfToOfficeOperations(scratch, codec, rasterizer, pageOcr),
            ocr = OcrOperations(scratch, validator, fonts, wordOcr),
            ocrSettings = settings,
            pdfToImages = PdfToImages(renderer),
            htmlToPdf = htmlToPdf,
            officeToPdf = OfficeToPdf(htmlToPdf, validator),
        )
    }
}
