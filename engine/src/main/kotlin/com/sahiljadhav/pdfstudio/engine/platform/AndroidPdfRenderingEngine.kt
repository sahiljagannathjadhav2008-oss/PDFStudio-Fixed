package com.sahiljadhav.pdfstudio.engine.impl

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import com.sahiljadhav.pdfstudio.engine.api.PageSize
import com.sahiljadhav.pdfstudio.engine.api.PdfRenderingEngine
import com.sahiljadhav.pdfstudio.engine.api.RenderSession
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.roundToInt

/** First [PdfRenderingEngine] implementation, backed by android.graphics.pdf.PdfRenderer. */
class AndroidPdfRenderingEngine : PdfRenderingEngine {
    override val name: String = "Android PdfRenderer"

    override fun open(file: File): RenderSession {
        val pfd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
        try {
            return Session(pfd, PdfRenderer(pfd))
        } catch (t: Throwable) {
            runCatching { pfd.close() }
            throw t
        }
    }

    private class Session(
        private val pfd: ParcelFileDescriptor,
        private val renderer: PdfRenderer,
    ) : RenderSession {
        // PdfRenderer allows only one open page at a time and is not thread-safe.
        private val lock = Any()

        override val pageCount: Int = renderer.pageCount

        override fun pageSize(index: Int): PageSize = synchronized(lock) {
            renderer.openPage(index).use { PageSize(it.width.toFloat(), it.height.toFloat()) }
        }

        override suspend fun render(index: Int, targetWidthPx: Int): Bitmap = withContext(Dispatchers.Default) {
            synchronized(lock) {
                renderer.openPage(index).use { page ->
                    val width = targetWidthPx.coerceIn(16, 4096)
                    val height = (page.height.toFloat() * width / page.width).roundToInt().coerceIn(1, 8192)
                    val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                    bitmap.eraseColor(Color.WHITE)
                    page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    bitmap
                }
            }
        }

        override fun close() {
            synchronized(lock) {
                runCatching { renderer.close() }
                runCatching { pfd.close() }
            }
        }
    }
}
