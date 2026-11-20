package com.sahiljadhav.pdfstudio.engine.platform

import com.sahiljadhav.pdfstudio.engine.api.PdfRenderingEngine
import com.sahiljadhav.pdfstudio.engine.api.RawImage
import com.sahiljadhav.pdfstudio.engine.features.PageRasterizer
import kotlinx.coroutines.runBlocking
import kotlin.math.roundToInt

/** Renders one page at a DPI through the rendering abstraction (used for secure redaction and "page image" slides). Call off the main thread. */
class RendererRasterizer(private val renderer: PdfRenderingEngine) : PageRasterizer {
    override fun render(file: java.io.File, pageIndex: Int, dpi: Float): RawImage {
        renderer.open(file).use { s ->
            val size = s.pageSize(pageIndex)
            val maxPx = 4096f
            val width = (size.widthPt * dpi / 72f).coerceAtMost(maxPx).roundToInt().coerceAtLeast(16)
            val bmp = runBlocking { s.render(pageIndex, width) }
            return bmp.toRawImage().also { bmp.recycle() }
        }
    }
}
