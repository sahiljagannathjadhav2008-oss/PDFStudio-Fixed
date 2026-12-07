package com.sahiljadhav.pdfstudio.engine.convert

import com.sahiljadhav.pdfstudio.engine.core.CancellationToken
import com.sahiljadhav.pdfstudio.engine.core.ProgressInfo
import com.sahiljadhav.pdfstudio.engine.core.ProgressSink
import com.sahiljadhav.pdfstudio.engine.core.throwIfCancelled
import com.sahiljadhav.pdfstudio.engine.impl.loadPdf
import com.sahiljadhav.pdfstudio.engine.pdfutil.PageGeometry
import com.tom_roush.pdfbox.contentstream.PDFStreamEngine
import com.tom_roush.pdfbox.contentstream.operator.Operator
import com.tom_roush.pdfbox.contentstream.operator.state.Concatenate
import com.tom_roush.pdfbox.contentstream.operator.state.Restore
import com.tom_roush.pdfbox.contentstream.operator.state.Save
import com.tom_roush.pdfbox.contentstream.operator.state.SetGraphicsStateParameters
import com.tom_roush.pdfbox.contentstream.operator.state.SetMatrix
import com.tom_roush.pdfbox.cos.COSBase
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.graphics.form.PDFormXObject
import com.tom_roush.pdfbox.pdmodel.graphics.image.PDImageXObject
import com.tom_roush.pdfbox.text.PDFTextStripper
import com.tom_roush.pdfbox.text.TextPosition
import java.io.File
import kotlin.math.abs
import kotlin.math.max

class Seg(val text: String, val x: Float, val width: Float)

/** One visual line of text. Coordinates are in points, origin top-left of the page as the reader sees it. */
class LayoutLine(val segments: List<Seg>, val y: Float, val size: Float, val bold: Boolean, val italic: Boolean) {
    val text: String get() = segments.joinToString(" ") { it.text }
    val x: Float get() = segments.first().x
    val right: Float get() = segments.last().x + segments.last().width
}

class LayoutImage(val x: Float, val y: Float, val w: Float, val h: Float, val bytes: ByteArray, val ext: String)

class PageLayout(val index: Int, val width: Float, val height: Float, val lines: List<LayoutLine>, val images: List<LayoutImage>, val skippedImages: Int, val vectors: PageVectors = PageVectors.EMPTY) {
    val hasText: Boolean get() = lines.isNotEmpty()
    /** Image-only page (typically a scan): needs OCR for editable text. */
    val looksScanned: Boolean get() = lines.isEmpty() && (images.isNotEmpty() || skippedImages > 0)
}

/** Extracts positioned text lines and embedded images from real PDF text/image objects (no OCR, no rendering). */
object PdfLayoutExtractor {
    private class Raw(val ch: String, val x: Float, val y: Float, val w: Float, val size: Float, val bold: Boolean, val italic: Boolean)

    private class Collector : PDFTextStripper() {
        val raw = ArrayList<Raw>()
        init { sortByPosition = false }
        override fun processTextPosition(text: TextPosition) {
            val u = text.unicode ?: return
            if (u.isBlank()) { raw.add(Raw(" ", text.xDirAdj, text.yDirAdj, text.widthDirAdj, text.fontSizeInPt, false, false)); return }
            val f = text.font
            val name = (f?.name ?: "").lowercase()
            val desc = f?.fontDescriptor
            val bold = name.contains("bold") || name.contains("black") || name.contains("heavy") || (desc?.isForceBold == true) || (desc?.fontWeight ?: 0f) >= 600f
            val italic = name.contains("italic") || name.contains("oblique") || (desc?.isItalic == true)
            raw.add(Raw(u, text.xDirAdj, text.yDirAdj, text.widthDirAdj, text.fontSizeInPt, bold, italic))
        }
    }

    fun extract(input: File, password: String?, tempDir: File, pages: Set<Int>?, includeImages: Boolean, progress: ProgressSink, cancel: CancellationToken): List<PageLayout> {
        val doc = loadPdf(input, password, tempDir)
        doc.use { d ->
            val total = d.numberOfPages
            val list = (0 until total).filter { pages == null || it in pages }
            val out = ArrayList<PageLayout>()
            for ((k, i) in list.withIndex()) {
                cancel.throwIfCancelled()
                progress.report(ProgressInfo("Reading page layout", k.toFloat() / list.size.coerceAtLeast(1), k + 1, list.size))
                val page = d.getPage(i)
                val view = PageGeometry.view(page)
                val c = Collector()
                c.startPage = i + 1; c.endPage = i + 1
                runCatching { c.getText(d) }
                val lines = buildLines(c.raw)
                val imgs = ArrayList<LayoutImage>()
                var skipped = 0
                if (includeImages) {
                    val scanner = ImageScanner(page, view.width, view.height)
                    runCatching { scanner.processPage(page) }
                    imgs.addAll(scanner.found); skipped = scanner.skipped
                }
                val vec = runCatching { VectorExtractor.extract(page) }.getOrDefault(PageVectors.EMPTY)
                out.add(PageLayout(i, view.width, view.height, lines, imgs, skipped, vec))
            }
            return out
        }
    }

    private fun buildLines(raw: List<Raw>): List<LayoutLine> {
        if (raw.isEmpty()) return emptyList()
        val byBaseline = ArrayList<MutableList<Raw>>()
        for (r in raw.sortedWith(compareBy({ it.y }, { it.x }))) {
            val line = byBaseline.lastOrNull()
            if (line != null && abs(line.last().y - r.y) <= max(1.5f, r.size * 0.4f)) line.add(r) else byBaseline.add(mutableListOf(r))
        }
        val result = ArrayList<LayoutLine>()
        for (line in byBaseline) {
            val chars = line.sortedBy { it.x }
            val segs = ArrayList<Seg>()
            val sb = StringBuilder()
            var segStart = chars.first().x
            var lastEnd = segStart
            var size = 0f; var n = 0; var bold = 0; var ital = 0
            for (ch in chars) {
                val gap = ch.x - lastEnd
                val big = gap > max(ch.size * 1.2f, 8f)
                if (big && sb.isNotBlank()) { segs.add(Seg(sb.toString().trim(), segStart, lastEnd - segStart)); sb.setLength(0); segStart = ch.x }
                else if (gap > ch.size * 0.2f && sb.isNotEmpty() && !sb.endsWith(" ") && ch.ch != " ") sb.append(' ')
                if (sb.isEmpty() && ch.ch == " ") { lastEnd = ch.x + ch.w; continue }
                if (sb.isEmpty()) segStart = ch.x
                sb.append(ch.ch)
                lastEnd = ch.x + ch.w
                if (ch.ch.isNotBlank()) { size += ch.size; n++; if (ch.bold) bold++; if (ch.italic) ital++ }
            }
            if (sb.isNotBlank()) segs.add(Seg(sb.toString().trim(), segStart, lastEnd - segStart))
            if (segs.isEmpty() || n == 0) continue
            result.add(LayoutLine(segs, chars.first().y, size / n, bold * 2 > n, ital * 2 > n))
        }
        return result.sortedBy { it.y }
    }

    private class ImageScanner(private val page: PDPage, private val vw: Float, private val vh: Float) : PDFStreamEngine() {
        val found = ArrayList<LayoutImage>()
        var skipped = 0
        private val view = PageGeometry.view(page)
        init {
            addOperator(Concatenate()); addOperator(SetGraphicsStateParameters()); addOperator(Save()); addOperator(Restore()); addOperator(SetMatrix())
        }
        override fun processOperator(operator: Operator, operands: MutableList<COSBase>) {
            if (operator.name == "Do" && operands.isNotEmpty() && operands[0] is COSName) {
                val x = resources?.getXObject(operands[0] as COSName)
                if (x is PDImageXObject) record(x) else if (x is PDFormXObject) showForm(x)
            } else super.processOperator(operator, operands)
        }
        private fun record(img: PDImageXObject) {
            val ctm = graphicsState.currentTransformationMatrix
            val box = page.cropBox
            val pts = listOf(0f to 0f, 1f to 1f, 1f to 0f, 0f to 1f).map { (u, v) ->
                val ux = ctm.getValue(0, 0) * u + ctm.getValue(1, 0) * v + ctm.getValue(2, 0)
                val uy = ctm.getValue(0, 1) * u + ctm.getValue(1, 1) * v + ctm.getValue(2, 1)
                toViewerTop(ux, uy, box.lowerLeftX, box.lowerLeftY, box.width, box.height)
            }
            val x0 = pts.minOf { it.first }; val x1 = pts.maxOf { it.first }; val y0 = pts.minOf { it.second }; val y1 = pts.maxOf { it.second }
            val data = ImageExport.export(img)
            if (data == null) { skipped++; return }
            found.add(LayoutImage(x0, y0, x1 - x0, y1 - y0, data.first, data.second))
        }
        private fun toViewerTop(x: Float, y: Float, llx: Float, lly: Float, w: Float, h: Float): Pair<Float, Float> {
            val (xv, yv) = when (PageGeometry.rotation(page)) {
                90 -> (y - lly) to (llx + w - x)
                180 -> (llx + w - x) to (lly + h - y)
                270 -> (lly + h - y) to (x - llx)
                else -> (x - llx) to (y - lly)
            }
            return xv to (vh - yv)
        }
    }
}

internal object ImageExport {
    /** JPEG data is exported untouched; 8-bit Gray/RGB raster images are re-encoded as PNG; other encodings are skipped. */
    fun export(img: PDImageXObject): Pair<ByteArray, String>? = try {
        val filters = img.stream.filters
        if (filters.size == 1 && filters[0] == COSName.DCT_DECODE && !img.cosObject.containsKey(COSName.DECODE) && runCatching { img.colorSpace.numberOfComponents }.getOrDefault(0) in setOf(1, 3)) {
            img.stream.createInputStream(listOf(COSName.DCT_DECODE.name)).use { it.readBytes() } to "jpg"
        } else {
            val comps = img.colorSpace.numberOfComponents
            val name = img.colorSpace.name
            if (img.bitsPerComponent == 8 && comps in setOf(1, 3) && name != "Indexed" && !filters.any { it == COSName.JPX_DECODE || it == COSName.CCITTFAX_DECODE || it == COSName.JBIG2_DECODE || it == COSName.DCT_DECODE }) {
                val samples = img.stream.createInputStream().use { it.readBytes() }
                if (samples.size >= img.width.toLong() * img.height * comps) PngWriter.encode(img.width, img.height, comps, samples) to "png" else null
            } else null
        }
    } catch (e: Exception) { null }
}

internal object PngWriter {
    fun encode(w: Int, h: Int, comps: Int, samples: ByteArray): ByteArray {
        val bos = java.io.ByteArrayOutputStream()
        fun chunk(type: String, data: ByteArray) {
            val len = data.size
            bos.write(byteArrayOf((len ushr 24).toByte(), (len ushr 16).toByte(), (len ushr 8).toByte(), len.toByte()))
            val td = type.toByteArray(Charsets.ISO_8859_1) + data
            bos.write(td)
            val crc = java.util.zip.CRC32().also { it.update(td) }.value
            bos.write(byteArrayOf((crc ushr 24).toByte(), (crc ushr 16).toByte(), (crc ushr 8).toByte(), crc.toByte()))
        }
        bos.write(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A))
        val ihdr = java.nio.ByteBuffer.allocate(13).putInt(w).putInt(h).put(8).put(if (comps == 1) 0 else 2).put(0).put(0).put(0).array()
        chunk("IHDR", ihdr)
        val raw = java.io.ByteArrayOutputStream()
        java.util.zip.DeflaterOutputStream(raw, java.util.zip.Deflater(6)).use { out ->
            val stride = w * comps
            for (y in 0 until h) { out.write(0); out.write(samples, y * stride, stride) }
        }
        chunk("IDAT", raw.toByteArray())
        chunk("IEND", ByteArray(0))
        return bos.toByteArray()
    }
}
