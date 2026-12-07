package com.sahiljadhav.pdfstudio.engine.features

import com.sahiljadhav.pdfstudio.engine.api.ImageCodec
import com.sahiljadhav.pdfstudio.engine.api.PdfValidator
import com.sahiljadhav.pdfstudio.engine.core.CancellationToken
import com.sahiljadhav.pdfstudio.engine.core.FileNames
import com.sahiljadhav.pdfstudio.engine.core.OperationResult
import com.sahiljadhav.pdfstudio.engine.core.ProgressInfo
import com.sahiljadhav.pdfstudio.engine.core.ProgressSink
import com.sahiljadhav.pdfstudio.engine.core.throwIfCancelled
import com.sahiljadhav.pdfstudio.engine.impl.PRODUCER
import com.sahiljadhav.pdfstudio.engine.impl.loadPdf
import com.sahiljadhav.pdfstudio.engine.pdfutil.FontProvider
import com.sahiljadhav.pdfstudio.engine.pdfutil.ImageEmbedder
import com.sahiljadhav.pdfstudio.engine.pdfutil.ImageQuality
import com.sahiljadhav.pdfstudio.engine.pdfutil.PageGeometry
import com.sahiljadhav.pdfstudio.engine.pdfutil.PageSelector
import com.sahiljadhav.pdfstudio.engine.pdfutil.PdfTextFonts
import com.sahiljadhav.pdfstudio.engine.pdfutil.drawEmbedded
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.font.PDFont
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import com.tom_roush.pdfbox.pdmodel.graphics.state.PDExtendedGraphicsState
import com.tom_roush.pdfbox.util.Matrix
import java.io.File
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

enum class WatermarkPosition { CENTER, TOP_LEFT, TOP_CENTER, TOP_RIGHT, MIDDLE_LEFT, MIDDLE_RIGHT, BOTTOM_LEFT, BOTTOM_CENTER, BOTTOM_RIGHT, TILED }

sealed interface WatermarkContent {
    /** [color] is 0xRRGGBB. */
    data class Text(val text: String, val fontSize: Float = 64f, val color: Int = 0x808080, val bold: Boolean = true) : WatermarkContent

    /** [widthFraction] is the watermark width as a fraction of the visible page width. */
    class Image(val bytes: ByteArray, val widthFraction: Float = 0.4f) : WatermarkContent
}

data class WatermarkOptions(
    val content: WatermarkContent,
    val opacity: Float = 0.3f,
    val rotationDeg: Float = 45f,
    val position: WatermarkPosition = WatermarkPosition.CENTER,
    val pages: String? = null,
    val behindContent: Boolean = false,
    val margin: Float = 24f,
)

enum class VPos { TOP, BOTTOM }
enum class HAlign { LEFT, CENTER, RIGHT }
enum class NumberFont { HELVETICA, TIMES, COURIER }
enum class Numerals { LATIN, DEVANAGARI }

/** Prefix/suffix may contain {total}, replaced by the document page count. */
data class PageNumberOptions(
    val vertical: VPos = VPos.BOTTOM,
    val horizontal: HAlign = HAlign.CENTER,
    val startNumber: Int = 1,
    val prefix: String = "",
    val suffix: String = "",
    val font: NumberFont = NumberFont.HELVETICA,
    val fontSize: Float = 11f,
    val margin: Float = 28f,
    val pages: String? = null,
    val numerals: Numerals = Numerals.LATIN,
    val color: Int = 0x000000,
)

sealed interface CropSpec {
    /** Keep this rectangle; all values are fractions (0..1) of the visible page measured from the top-left as the reader sees it. */
    data class Fractions(val left: Float, val top: Float, val right: Float, val bottom: Float) : CropSpec

    /** Remove these amounts (PDF points) from each side. */
    data class Margins(val left: Float, val top: Float, val right: Float, val bottom: Float) : CropSpec

    /** Largest centered rectangle with the given aspect ratio. */
    data class Aspect(val w: Float, val h: Float) : CropSpec
}

data class CropOptions(val spec: CropSpec, val pages: String? = null)

/** Watermark, page numbers and crop. All three draw real vector/text/image objects; nothing is rasterized. */
class StampOperations internal constructor(
    private val tempDir: File,
    validator: PdfValidator,
    private val fonts: FontProvider,
    private val codec: ImageCodec?,
) {
    private val finisher = ResultFinisher(validator)

    private inline fun withDoc(input: File, out: File, body: (PDDocument) -> List<String>): List<String> {
        val doc = loadPdf(input, null, tempDir)
        try {
            val notes = body(doc)
            doc.documentInformation.producer = PRODUCER
            doc.save(out)
            return notes
        } catch (t: Throwable) {
            runCatching { out.delete() }
            throw t
        } finally {
            doc.close()
        }
    }

    // ------------------------------------------------------------------ watermark

    fun watermark(input: File, o: WatermarkOptions, outDir: File, baseName: String, progress: ProgressSink, cancel: CancellationToken): OperationResult {
        require(o.opacity in 0.02f..1f) { "Opacity must be between 2% and 100%" }
        val out = FileNames.uniqueFile(outDir, "${baseName}_watermarked.pdf")
        var pageCount = 0
        val notes = withDoc(input, out) { doc ->
            pageCount = doc.numberOfPages
            val selected = PageSelector.parse(o.pages, pageCount)
            val gs = PDExtendedGraphicsState().also {
                it.setNonStrokingAlphaConstant(o.opacity)
                it.setStrokingAlphaConstant(o.opacity)
            }
            val content = o.content
            val textFonts = (content as? WatermarkContent.Text)?.let { PdfTextFonts(doc, if (it.bold) PDType1Font.HELVETICA_BOLD else PDType1Font.HELVETICA, fonts) }
            val textRuns = (content as? WatermarkContent.Text)?.let { textFonts!!.runs(it.text) }
            if (content is WatermarkContent.Text) require(!textRuns.isNullOrEmpty()) { "The watermark text has no characters that can be drawn." }
            val image = (content as? WatermarkContent.Image)?.let { ImageEmbedder(doc, codec).embed(it.bytes, ImageQuality.ORIGINAL) }
            var done = 0
            for (i in selected.sorted()) {
                cancel.throwIfCancelled()
                val page = doc.getPage(i)
                val view = PageGeometry.view(page)
                val mode = if (o.behindContent) PDPageContentStream.AppendMode.PREPEND else PDPageContentStream.AppendMode.APPEND
                PDPageContentStream(doc, page, mode, true, true).use { cs ->
                    cs.setGraphicsStateParameters(gs)
                    cs.transform(view.matrix())
                    val rad = Math.toRadians(o.rotationDeg.toDouble())
                    val cr = cos(rad).toFloat()
                    val sr = sin(rad).toFloat()
                    val w: Float
                    val h: Float
                    when (content) {
                        is WatermarkContent.Text -> { w = textFonts!!.width(textRuns!!, content.fontSize); h = content.fontSize }
                        is WatermarkContent.Image -> {
                            w = (content.widthFraction.coerceIn(0.05f, 1f) * view.width)
                            h = w * image!!.displayHeightPx / image.displayWidthPx
                        }
                    }
                    val bw = (abs(w * cr) + abs(h * sr)) / 2f
                    val bh = (abs(w * sr) + abs(h * cr)) / 2f
                    val centers = ArrayList<Pair<Float, Float>>()
                    val mg = o.margin
                    fun xAt(p: Int) = when (p) { 0 -> mg + bw; 1 -> view.width / 2f; else -> view.width - mg - bw }
                    fun yAt(p: Int) = when (p) { 0 -> view.height - mg - bh; 1 -> view.height / 2f; else -> mg + bh }
                    when (o.position) {
                        WatermarkPosition.CENTER -> centers.add(xAt(1) to yAt(1))
                        WatermarkPosition.TOP_LEFT -> centers.add(xAt(0) to yAt(0))
                        WatermarkPosition.TOP_CENTER -> centers.add(xAt(1) to yAt(0))
                        WatermarkPosition.TOP_RIGHT -> centers.add(xAt(2) to yAt(0))
                        WatermarkPosition.MIDDLE_LEFT -> centers.add(xAt(0) to yAt(1))
                        WatermarkPosition.MIDDLE_RIGHT -> centers.add(xAt(2) to yAt(1))
                        WatermarkPosition.BOTTOM_LEFT -> centers.add(xAt(0) to yAt(2))
                        WatermarkPosition.BOTTOM_CENTER -> centers.add(xAt(1) to yAt(2))
                        WatermarkPosition.BOTTOM_RIGHT -> centers.add(xAt(2) to yAt(2))
                        WatermarkPosition.TILED -> {
                            val stepX = (bw * 2f * 1.5f).coerceAtLeast(40f)
                            val stepY = (bh * 2f * 2.0f).coerceAtLeast(40f)
                            var row = 0
                            var y = -stepY / 2f
                            while (y < view.height + stepY && centers.size < 400) {
                                var x = if (row % 2 == 0) 0f else stepX / 2f
                                while (x < view.width + stepX && centers.size < 400) { centers.add(x to y); x += stepX }
                                y += stepY
                                row++
                            }
                        }
                    }
                    for ((cx, cy) in centers) {
                        when (content) {
                            is WatermarkContent.Text -> {
                                val lx = -w / 2f
                                val ly = -0.3f * h
                                val ox = cx + lx * cr - ly * sr
                                val oy = cy + lx * sr + ly * cr
                                cs.beginText()
                                cs.setNonStrokingColor((content.color shr 16) and 0xFF, (content.color shr 8) and 0xFF, content.color and 0xFF)
                                cs.setTextMatrix(Matrix(cr, sr, -sr, cr, ox, oy))
                                textFonts!!.show(cs, textRuns!!, content.fontSize)
                                cs.endText()
                            }
                            is WatermarkContent.Image -> {
                                cs.saveGraphicsState()
                                cs.transform(Matrix(cr, sr, -sr, cr, cx, cy))
                                cs.drawEmbedded(image!!, -w / 2f, -h / 2f, w, h)
                                cs.restoreGraphicsState()
                            }
                        }
                    }
                }
                done++
                progress.report(ProgressInfo("Adding watermark", done.toFloat() / selected.size, done, selected.size))
            }
            buildList {
                add("Watermark added to ${selected.size} page(s).")
                if ((textFonts?.unsupported ?: 0) > 0) add("${textFonts!!.unsupported} character(s) could not be drawn (unsupported script) and were skipped.")
            }
        }
        return finisher.finish(listOf(ResultFinisher.Item(out, pageCount, "Watermark", notes)))
    }

    // ------------------------------------------------------------------ page numbers

    fun pageNumbers(input: File, o: PageNumberOptions, outDir: File, baseName: String, progress: ProgressSink, cancel: CancellationToken): OperationResult {
        require(o.fontSize in 4f..72f) { "Font size must be between 4 and 72" }
        val out = FileNames.uniqueFile(outDir, "${baseName}_numbered.pdf")
        var pageCount = 0
        val notes = withDoc(input, out) { doc ->
            pageCount = doc.numberOfPages
            val selected = PageSelector.parse(o.pages, pageCount).sorted()
            val latin: PDFont = when (o.font) {
                NumberFont.HELVETICA -> PDType1Font.HELVETICA
                NumberFont.TIMES -> PDType1Font.TIMES_ROMAN
                NumberFont.COURIER -> PDType1Font.COURIER
            }
            val textFonts = PdfTextFonts(doc, latin, fonts)
            fun digits(n: Int): String = if (o.numerals == Numerals.DEVANAGARI) n.toString().map { if (it.isDigit()) ('\u0966' + (it - '0')) else it }.joinToString("") else n.toString()
            selected.forEachIndexed { k, i ->
                cancel.throwIfCancelled()
                val page = doc.getPage(i)
                val view = PageGeometry.view(page)
                val total = digits(pageCount)
                val label = o.prefix.replace("{total}", total) + digits(o.startNumber + k) + o.suffix.replace("{total}", total)
                val runs = textFonts.runs(label)
                val tw = textFonts.width(runs, o.fontSize)
                val x = when (o.horizontal) { HAlign.LEFT -> o.margin; HAlign.CENTER -> (view.width - tw) / 2f; HAlign.RIGHT -> view.width - o.margin - tw }
                val y = if (o.vertical == VPos.BOTTOM) o.margin else view.height - o.margin - o.fontSize * 0.8f
                PDPageContentStream(doc, page, PDPageContentStream.AppendMode.APPEND, true, true).use { cs ->
                    cs.transform(view.matrix())
                    cs.beginText()
                    cs.setNonStrokingColor((o.color shr 16) and 0xFF, (o.color shr 8) and 0xFF, o.color and 0xFF)
                    cs.newLineAtOffset(x, y)
                    textFonts.show(cs, runs, o.fontSize)
                    cs.endText()
                }
                progress.report(ProgressInfo("Adding page numbers", (k + 1f) / selected.size, k + 1, selected.size))
            }
            buildList {
                add("Numbered ${selected.size} page(s), starting at ${o.startNumber}.")
                if (textFonts.unsupported > 0) add("${textFonts.unsupported} character(s) could not be drawn and were skipped.")
            }
        }
        return finisher.finish(listOf(ResultFinisher.Item(out, pageCount, "Page numbers", notes)))
    }

    // ------------------------------------------------------------------ crop

    fun crop(input: File, o: CropOptions, outDir: File, baseName: String, progress: ProgressSink, cancel: CancellationToken): OperationResult {
        val out = FileNames.uniqueFile(outDir, "${baseName}_cropped.pdf")
        var pageCount = 0
        val notes = withDoc(input, out) { doc ->
            pageCount = doc.numberOfPages
            val selected = PageSelector.parse(o.pages, pageCount).sorted()
            selected.forEachIndexed { k, i ->
                cancel.throwIfCancelled()
                val page = doc.getPage(i)
                val view = PageGeometry.view(page)
                val vw = view.width
                val vh = view.height
                // keep rectangle in viewer space (y up)
                val x0: Float
                val x1: Float
                val y0: Float
                val y1: Float
                when (val s = o.spec) {
                    is CropSpec.Fractions -> { x0 = s.left * vw; x1 = s.right * vw; y1 = (1f - s.top) * vh; y0 = (1f - s.bottom) * vh }
                    is CropSpec.Margins -> { x0 = s.left; x1 = vw - s.right; y1 = vh - s.top; y0 = s.bottom }
                    is CropSpec.Aspect -> {
                        val target = s.w / s.h
                        var kw = vw
                        var kh = vw / target
                        if (kh > vh) { kh = vh; kw = vh * target }
                        x0 = (vw - kw) / 2f; x1 = x0 + kw; y0 = (vh - kh) / 2f; y1 = y0 + kh
                    }
                }
                require(x1 - x0 >= 10f && y1 - y0 >= 10f) { "The crop area is too small on page ${i + 1}." }
                val (ax, ay) = view.toUser(x0, y0)
                val (bx, by) = view.toUser(x1, y1)
                val media = page.mediaBox
                val minX = maxOf(minOf(ax, bx), media.lowerLeftX)
                val minY = maxOf(minOf(ay, by), media.lowerLeftY)
                val maxX = minOf(maxOf(ax, bx), media.upperRightX)
                val maxY = minOf(maxOf(ay, by), media.upperRightY)
                require(maxX - minX >= 10f && maxY - minY >= 10f) { "The crop area is outside page ${i + 1}." }
                page.cropBox = PDRectangle(minX, minY, maxX - minX, maxY - minY)
                progress.report(ProgressInfo("Cropping pages", (k + 1f) / selected.size, k + 1, selected.size))
            }
            listOf(
                "Cropped ${selected.size} page(s) using the CropBox (no rasterizing).",
                "Cropping hides the outside area but does not delete it from the file.",
            )
        }
        return finisher.finish(listOf(ResultFinisher.Item(out, pageCount, "Crop", notes)))
    }
}
