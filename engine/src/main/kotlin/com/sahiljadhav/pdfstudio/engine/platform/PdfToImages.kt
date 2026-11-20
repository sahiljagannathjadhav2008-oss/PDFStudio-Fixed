package com.sahiljadhav.pdfstudio.engine.platform

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.sahiljadhav.pdfstudio.engine.api.PdfRenderingEngine
import com.sahiljadhav.pdfstudio.engine.core.CancellationToken
import com.sahiljadhav.pdfstudio.engine.core.FileNames
import com.sahiljadhav.pdfstudio.engine.core.OperationResult
import com.sahiljadhav.pdfstudio.engine.core.OutputFile
import com.sahiljadhav.pdfstudio.engine.core.ProgressInfo
import com.sahiljadhav.pdfstudio.engine.core.ProgressSink
import com.sahiljadhav.pdfstudio.engine.core.throwIfCancelled
import com.sahiljadhav.pdfstudio.engine.pdfutil.PageSelector
import kotlinx.coroutines.runBlocking
import java.io.File
import kotlin.math.roundToInt
import kotlin.math.sqrt

enum class ImageFormat(val ext: String) { JPG("jpg"), PNG("png") }

/** PDF pages to JPG/PNG with the platform renderer at a chosen DPI (not screenshots). Each image is re-read to confirm it decodes. */
class PdfToImages(private val renderer: PdfRenderingEngine) {
    fun convert(input: File, pages: String?, dpi: Int, format: ImageFormat, quality: Int, outDir: File, baseName: String, progress: ProgressSink, cancel: CancellationToken): OperationResult {
        val outputs = ArrayList<OutputFile>()
        val notes = ArrayList<String>()
        renderer.open(input).use { session ->
            val selected = PageSelector.parse(pages, session.pageCount).sorted()
            var reduced = 0
            for ((k, i) in selected.withIndex()) {
                cancel.throwIfCancelled()
                progress.report(ProgressInfo("Rendering pages", k.toFloat() / selected.size, k + 1, selected.size))
                val size = session.pageSize(i)
                var width = (size.widthPt * dpi / 72f)
                val height = (size.heightPt * dpi / 72f)
                val pixels = width.toDouble() * height
                if (pixels > MAX_PIXELS) { width = (width * sqrt(MAX_PIXELS / pixels)).toFloat(); reduced++ }
                val bmp = runBlocking { session.render(i, width.roundToInt().coerceAtLeast(16)) }
                val file = FileNames.uniqueFile(outDir, "${baseName}_page_${"%03d".format(i + 1)}.${format.ext}")
                try {
                    file.outputStream().buffered().use { bmp.compress(if (format == ImageFormat.JPG) Bitmap.CompressFormat.JPEG else Bitmap.CompressFormat.PNG, quality.coerceIn(10, 100), it) }
                } finally { bmp.recycle() }
                val check = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(file.absolutePath, check)
                if (check.outWidth <= 0) { outputs.forEach { it.file.delete() }; file.delete(); throw java.io.IOException("An image could not be verified after writing") }
                outputs.add(OutputFile(file, 1, file.length(), "Page ${i + 1} · ${check.outWidth}×${check.outHeight}px"))
            }
            if (reduced > 0) notes.add("$reduced page(s) were larger than ${MAX_PIXELS / 1_000_000} megapixels at $dpi dpi, so their resolution was reduced to protect memory.")
        }
        if (format == ImageFormat.PNG) notes.add("PNG is lossless; JPG quality $quality was not applied.")
        return OperationResult(outputs, notes)
    }

    private companion object { const val MAX_PIXELS = 36_000_000.0 }
}
