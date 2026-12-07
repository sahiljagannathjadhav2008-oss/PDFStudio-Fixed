package com.sahiljadhav.pdfstudio.engine.pdfutil

import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.util.Matrix

/**
 * "Viewer space": origin at the bottom-left of the page exactly as a person sees it (after /Rotate and CropBox),
 * x to the right, y up. Stamps (watermarks, page numbers, edits) are drawn in viewer space so they come out upright
 * on rotated pages. [matrix] maps viewer space to the page's user space.
 */
internal class PageView(val width: Float, val height: Float, val a: Float, val b: Float, val c: Float, val d: Float, val e: Float, val f: Float) {
    fun matrix(): Matrix = Matrix(a, b, c, d, e, f)

    /** Viewer point -> user-space point. */
    fun toUser(x: Float, y: Float): Pair<Float, Float> = Pair(a * x + c * y + e, b * x + d * y + f)
}

internal object PageGeometry {
    fun rotation(page: PDPage): Int = ((page.rotation % 360) + 360) % 360

    fun visibleBox(page: PDPage): PDRectangle = page.cropBox

    fun view(page: PDPage): PageView {
        val box = visibleBox(page)
        val llx = box.lowerLeftX
        val lly = box.lowerLeftY
        val w = box.width
        val h = box.height
        return when (rotation(page)) {
            90 -> PageView(h, w, 0f, 1f, -1f, 0f, llx + w, lly)
            180 -> PageView(w, h, -1f, 0f, 0f, -1f, llx + w, lly + h)
            270 -> PageView(h, w, 0f, -1f, 1f, 0f, llx, lly + h)
            else -> PageView(w, h, 1f, 0f, 0f, 1f, llx, lly)
        }
    }
}
