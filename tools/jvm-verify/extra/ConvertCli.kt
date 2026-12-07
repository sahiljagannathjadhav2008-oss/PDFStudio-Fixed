package com.sahiljadhav.pdfstudio.engine

import com.sahiljadhav.pdfstudio.engine.api.RawImage
import com.sahiljadhav.pdfstudio.engine.core.CancellationToken
import com.sahiljadhav.pdfstudio.engine.core.ProgressSink
import com.sahiljadhav.pdfstudio.engine.features.PageRasterizer
import com.sahiljadhav.pdfstudio.engine.features.PdfToOfficeOperations
import com.sahiljadhav.pdfstudio.engine.features.PptMode
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.rendering.PDFRenderer
import java.io.File

/** Dev tool (desktop): java ... com.sahiljadhav.pdfstudio.engine.ConvertCli in.pdf outDir  -> runs PDF->Word/Excel/PPT(editable+image). */
object ConvertCli {
    @JvmStatic fun main(a: Array<String>) {
        val input = File(a[0]); val out = File(a[1]).also { it.mkdirs() }
        val scratch = File(out, "scratch").also { it.mkdirs() }
        val raster = PageRasterizer { f, i, dpi ->
            PDDocument.load(f).use { d ->
                val img = PDFRenderer(d).renderImageWithDPI(i, dpi)
                val px = IntArray(img.width * img.height); img.getRGB(0, 0, img.width, img.height, px, 0, img.width)
                RawImage(img.width, img.height, px)
            }
        }
        val ops = PdfToOfficeOperations(scratch, TestImageCodec(), raster, null)
        val base = input.nameWithoutExtension
        for ((name, run) in listOf<Pair<String, () -> com.sahiljadhav.pdfstudio.engine.core.OperationResult>>(
            "word" to { ops.toWord(input, null, null, out, base, ProgressSink.NONE, CancellationToken.NONE) },
            "excel" to { ops.toExcel(input, null, null, out, base, ProgressSink.NONE, CancellationToken.NONE) },
            "ppt-editable" to { ops.toPowerPoint(input, null, null, PptMode.EDITABLE, out, base + "_edit", ProgressSink.NONE, CancellationToken.NONE) },
            "ppt-image" to { ops.toPowerPoint(input, null, null, PptMode.PAGE_IMAGE, out, base + "_img", ProgressSink.NONE, CancellationToken.NONE) },
        )) {
            try { val r = run(); println("$name OK -> ${r.outputs.single().file.name} (${r.outputs.single().sizeBytes} B)"); r.notes.forEach { println("   note: $it") } }
            catch (t: Throwable) { println("$name FAILED: $t") }
        }
    }
}
