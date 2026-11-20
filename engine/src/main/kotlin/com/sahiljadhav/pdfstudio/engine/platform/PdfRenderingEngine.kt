package com.sahiljadhav.pdfstudio.engine.api

import android.graphics.Bitmap
import java.io.Closeable
import java.io.File

data class PageSize(val widthPt: Float, val heightPt: Float)

/**
 * Rendering abstraction. Android's PdfRenderer is only the first implementation; a Pdfium-based
 * engine can be dropped in (via [com.sahiljadhav.pdfstudio.engine.PdfEngine]) without touching UI
 * or feature code.
 */
interface PdfRenderingEngine {
    val name: String

    /** @throws java.io.IOException / SecurityException if the file cannot be rendered (e.g. encrypted). */
    fun open(file: File): RenderSession
}

interface RenderSession : Closeable {
    val pageCount: Int
    fun pageSize(index: Int): PageSize

    /** Renders page [index] scaled to [targetWidthPx]; implementations serialize access internally. */
    suspend fun render(index: Int, targetWidthPx: Int): Bitmap
}
