package com.sahiljadhav.pdfstudio.engine.features

import com.sahiljadhav.pdfstudio.engine.api.ImageCodec
import com.sahiljadhav.pdfstudio.engine.api.PdfValidator
import com.sahiljadhav.pdfstudio.engine.api.RawImage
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
import com.sahiljadhav.pdfstudio.engine.pdfutil.PageView
import com.sahiljadhav.pdfstudio.engine.pdfutil.PdfTextFonts
import com.sahiljadhav.pdfstudio.engine.pdfutil.drawEmbedded
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.PDResources
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.common.PDStream
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import com.tom_roush.pdfbox.pdmodel.graphics.blend.BlendMode
import com.tom_roush.pdfbox.pdmodel.graphics.form.PDFormXObject
import com.tom_roush.pdfbox.pdmodel.graphics.state.PDExtendedGraphicsState
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotation
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotationTextMarkup
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAppearanceDictionary
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAppearanceStream
import com.tom_roush.pdfbox.util.Matrix
import java.io.File

/** Normalised rectangle: fractions (0..1) of the visible page as the reader sees it, origin at the top-left. */
data class NRect(val left: Float, val top: Float, val right: Float, val bottom: Float)

enum class ShapeKind { RECTANGLE, ELLIPSE, LINE, ARROW }
enum class MarkupKind { HIGHLIGHT, UNDERLINE, STRIKEOUT }
enum class RedactionMode { COVER_ONLY, SECURE_REMOVE }

sealed interface EditOp {
    val page: Int // 0-based

    data class Text(override val page: Int, val x: Float, val y: Float, val text: String, val fontSize: Float = 14f, val color: Int = 0x000000, val bold: Boolean = false) : EditOp
    class Image(override val page: Int, val bytes: ByteArray, val rect: NRect) : EditOp
    data class Markup(override val page: Int, val kind: MarkupKind, val rects: List<NRect>, val color: Int = 0xFFFF00) : EditOp
    /** [points] are (x, y) fractions in reading orientation. */
    data class Ink(override val page: Int, val points: List<Pair<Float, Float>>, val color: Int = 0xD32F2F, val width: Float = 2f) : EditOp
    data class Shape(override val page: Int, val kind: ShapeKind, val rect: NRect, val stroke: Int = 0xD32F2F, val fill: Int? = null, val width: Float = 2f) : EditOp
    data class Whiteout(override val page: Int, val rect: NRect) : EditOp
    data class Redact(override val page: Int, val rect: NRect, val mode: RedactionMode) : EditOp
}

/** Renders one page to pixels (Android: PdfRenderer; tests: PDFRenderer). Used only for secure redaction. */
fun interface PageRasterizer {
    fun render(file: File, pageIndex: Int, dpi: Float): RawImage
}

/**
 * Overlay editing: text, images, annotations, drawing, shapes, whiteout and redaction. Existing page text is NOT edited in place
 * (PDF text is positioned glyph runs, not reflowable); additions are real objects drawn on top. COVER_ONLY redaction merely paints a box
 * over the content (it stays in the file); SECURE_REMOVE re-creates the page as an image so nothing underneath survives.
 */
class EditOperations internal constructor(
    private val tempDir: File,
    validator: PdfValidator,
    private val fonts: FontProvider,
    private val codec: ImageCodec?,
    private val rasterizer: PageRasterizer?,
) {
    private val finisher = ResultFinisher(validator)

    private fun toViewer(v: PageView, r: NRect) = floatArrayOf(r.left * v.width, (1f - r.bottom) * v.height, r.right * v.width, (1f - r.top) * v.height)
    private fun rgb(c: Int) = intArrayOf((c shr 16) and 0xFF, (c shr 8) and 0xFF, c and 0xFF)

    fun apply(input: File, ops: List<EditOp>, redactionDpi: Float, outDir: File, baseName: String, progress: ProgressSink, cancel: CancellationToken): OperationResult {
        require(ops.isNotEmpty()) { "There is nothing to apply." }
        val out = FileNames.uniqueFile(outDir, "${baseName}_edited.pdf")
        val notes = ArrayList<String>()
        val doc = loadPdf(input, null, tempDir)
        var pageCount = 0
        try {
            pageCount = doc.numberOfPages
            ops.forEach { require(it.page in 0 until pageCount) { "Edit refers to a page that does not exist (${it.page + 1})." } }
            val secure = ops.filterIsInstance<EditOp.Redact>().filter { it.mode == RedactionMode.SECURE_REMOVE }
            val textFonts = PdfTextFonts(doc, PDType1Font.HELVETICA, fonts)
            val boldFonts = PdfTextFonts(doc, PDType1Font.HELVETICA_BOLD, fonts)
            val embedder = ImageEmbedder(doc, codec)
            val byPage = ops.filter { it !is EditOp.Redact || it.mode == RedactionMode.COVER_ONLY }.groupBy { it.page }.toSortedMap()
            var done = 0
            for ((pi, list) in byPage) {
                cancel.throwIfCancelled()
                val page = doc.getPage(pi)
                val view = PageGeometry.view(page)
                val markups = list.filterIsInstance<EditOp.Markup>()
                for (m in markups) addMarkup(doc, page, view, m)
                val drawing = list.filter { it !is EditOp.Markup }
                if (drawing.isNotEmpty()) PDPageContentStream(doc, page, PDPageContentStream.AppendMode.APPEND, true, true).use { cs ->
                    cs.transform(view.matrix())
                    for (op in drawing) draw(cs, view, op, textFonts, boldFonts, embedder)
                }
                done++
                progress.report(ProgressInfo("Applying edits", done.toFloat() / byPage.size.coerceAtLeast(1), done, byPage.size))
            }
            if (textFonts.unsupported + boldFonts.unsupported > 0) notes.add("${textFonts.unsupported + boldFonts.unsupported} character(s) in added text are in a script the app cannot draw and were skipped.")
            if (ops.any { it is EditOp.Redact && it.mode == RedactionMode.COVER_ONLY }) notes.add("Cover-only redaction hides content visually but the text/images underneath are still in the file. Use secure removal to destroy them.")
            if (secure.isNotEmpty()) {
                val r = rasterizer ?: throw IllegalArgumentException("Secure redaction needs a page renderer, which is not available.")
                // first save the non-secure edits, then rebuild the secure pages from pixels
                val tmp = File(tempDir, "edit-${System.nanoTime()}.pdf")
                doc.save(tmp)
                doc.close()
                val result = secureRedact(tmp, secure, r, redactionDpi, out, cancel, progress)
                tmp.delete()
                notes.addAll(result)
                return finisher.finish(listOf(ResultFinisher.Item(out, pageCount, "Edited", notes)))
            }
            doc.documentInformation.producer = PRODUCER
            doc.save(out)
        } catch (t: Throwable) {
            runCatching { out.delete() }
            throw t
        } finally {
            runCatching { doc.close() }
        }
        return finisher.finish(listOf(ResultFinisher.Item(out, pageCount, "Edited", notes)))
    }

    private fun draw(cs: PDPageContentStream, v: PageView, op: EditOp, tf: PdfTextFonts, tfBold: PdfTextFonts, embedder: ImageEmbedder) {
        when (op) {
            is EditOp.Text -> {
                val fonts = if (op.bold) tfBold else tf
                var y = (1f - op.y) * v.height - op.fontSize
                for (line in op.text.split('\n')) {
                    val runs = fonts.runs(line)
                    val c = rgb(op.color)
                    cs.beginText(); cs.setNonStrokingColor(c[0], c[1], c[2]); cs.newLineAtOffset(op.x * v.width, y); fonts.show(cs, runs, op.fontSize); cs.endText()
                    y -= op.fontSize * 1.25f
                }
            }
            is EditOp.Image -> {
                val emb = embedder.embed(op.bytes, ImageQuality.ORIGINAL)
                val r = toViewer(v, op.rect)
                cs.drawEmbedded(emb, r[0], r[1], r[2] - r[0], r[3] - r[1])
            }
            is EditOp.Ink -> if (op.points.size >= 2) {
                val c = rgb(op.color)
                cs.setStrokingColor(c[0], c[1], c[2]); cs.setLineWidth(op.width); cs.setLineCapStyle(1); cs.setLineJoinStyle(1)
                cs.moveTo(op.points[0].first * v.width, (1f - op.points[0].second) * v.height)
                for (p in op.points.drop(1)) cs.lineTo(p.first * v.width, (1f - p.second) * v.height)
                cs.stroke()
            }
            is EditOp.Shape -> {
                val r = toViewer(v, op.rect)
                val s = rgb(op.stroke)
                cs.setStrokingColor(s[0], s[1], s[2]); cs.setLineWidth(op.width)
                when (op.kind) {
                    ShapeKind.RECTANGLE -> {
                        cs.addRect(r[0], r[1], r[2] - r[0], r[3] - r[1])
                        if (op.fill != null) { val f = rgb(op.fill); cs.setNonStrokingColor(f[0], f[1], f[2]); cs.fillAndStroke() } else cs.stroke()
                    }
                    ShapeKind.ELLIPSE -> {
                        ellipse(cs, r)
                        if (op.fill != null) { val f = rgb(op.fill); cs.setNonStrokingColor(f[0], f[1], f[2]); cs.fillAndStroke() } else cs.stroke()
                    }
                    ShapeKind.LINE, ShapeKind.ARROW -> {
                        // line from the rect's top-left to bottom-right in reading orientation
                        val x0 = op.rect.left * v.width; val y0 = (1f - op.rect.top) * v.height
                        val x1 = op.rect.right * v.width; val y1 = (1f - op.rect.bottom) * v.height
                        cs.moveTo(x0, y0); cs.lineTo(x1, y1); cs.stroke()
                        if (op.kind == ShapeKind.ARROW) {
                            val ang = Math.atan2((y1 - y0).toDouble(), (x1 - x0).toDouble()); val len = 12f + op.width * 2
                            for (d in listOf(Math.PI * 0.85, -Math.PI * 0.85)) {
                                cs.moveTo(x1, y1); cs.lineTo(x1 + (len * Math.cos(ang + d)).toFloat(), y1 + (len * Math.sin(ang + d)).toFloat()); cs.stroke()
                            }
                        }
                    }
                }
            }
            is EditOp.Whiteout -> { val r = toViewer(v, op.rect); cs.setNonStrokingColor(255, 255, 255); cs.addRect(r[0], r[1], r[2] - r[0], r[3] - r[1]); cs.fill() }
            is EditOp.Redact -> { val r = toViewer(v, op.rect); cs.setNonStrokingColor(0, 0, 0); cs.addRect(r[0], r[1], r[2] - r[0], r[3] - r[1]); cs.fill() }
            is EditOp.Markup -> {}
        }
    }

    private fun ellipse(cs: PDPageContentStream, r: FloatArray) {
        val cx = (r[0] + r[2]) / 2; val cy = (r[1] + r[3]) / 2; val rx = (r[2] - r[0]) / 2; val ry = (r[3] - r[1]) / 2
        val k = 0.5522848f
        cs.moveTo(cx + rx, cy)
        cs.curveTo(cx + rx, cy + k * ry, cx + k * rx, cy + ry, cx, cy + ry)
        cs.curveTo(cx - k * rx, cy + ry, cx - rx, cy + k * ry, cx - rx, cy)
        cs.curveTo(cx - rx, cy - k * ry, cx - k * rx, cy - ry, cx, cy - ry)
        cs.curveTo(cx + k * rx, cy - ry, cx + rx, cy - k * ry, cx + rx, cy)
        cs.closePath()
    }

    /** Real annotation (QuadPoints + appearance stream) so every viewer shows it and it can still be removed later. */
    private fun addMarkup(doc: PDDocument, page: PDPage, v: PageView, m: EditOp.Markup) {
        val subtype = when (m.kind) {
            MarkupKind.HIGHLIGHT -> PDAnnotationTextMarkup.SUB_TYPE_HIGHLIGHT
            MarkupKind.UNDERLINE -> PDAnnotationTextMarkup.SUB_TYPE_UNDERLINE
            MarkupKind.STRIKEOUT -> PDAnnotationTextMarkup.SUB_TYPE_STRIKEOUT
        }
        val c = rgb(m.color)
        for (n in m.rects) {
            val r = toViewer(v, n)
            val corners = listOf(
                v.toUser(r[0], r[3]), v.toUser(r[2], r[3]), v.toUser(r[0], r[1]), v.toUser(r[2], r[1]),
            ) // TL, TR, BL, BR in user space: PDF quad order
            val xs = corners.map { it.first }; val ys = corners.map { it.second }
            val bbox = PDRectangle(xs.min(), ys.min(), xs.max() - xs.min(), ys.max() - ys.min())
            val a = PDAnnotationTextMarkup(subtype)
            a.rectangle = bbox
            a.setQuadPoints(floatArrayOf(corners[0].first, corners[0].second, corners[1].first, corners[1].second, corners[2].first, corners[2].second, corners[3].first, corners[3].second))
            a.setColor(com.tom_roush.pdfbox.pdmodel.graphics.color.PDColor(floatArrayOf(c[0] / 255f, c[1] / 255f, c[2] / 255f), com.tom_roush.pdfbox.pdmodel.graphics.color.PDDeviceRGB.INSTANCE))
            a.setPrinted(true)
            // appearance in the annotation's own bbox space
            val form = PDAppearanceStream(doc)
            form.bBox = bbox
            val res = PDResources()
            val gs = PDExtendedGraphicsState()
            if (m.kind == MarkupKind.HIGHLIGHT) gs.blendMode = BlendMode.MULTIPLY
            val gsName = res.add(gs)
            form.resources = res
            PDPageContentStream(doc, form).use { cs ->
                cs.setGraphicsStateParameters(gs)
                when (m.kind) {
                    MarkupKind.HIGHLIGHT -> {
                        cs.setNonStrokingColor(c[0], c[1], c[2])
                        cs.moveTo(corners[2].first, corners[2].second); cs.lineTo(corners[3].first, corners[3].second)
                        cs.lineTo(corners[1].first, corners[1].second); cs.lineTo(corners[0].first, corners[0].second); cs.closePath(); cs.fill()
                    }
                    else -> {
                        cs.setStrokingColor(c[0], c[1], c[2]); cs.setLineWidth(1.2f)
                        val y0 = if (m.kind == MarkupKind.UNDERLINE) 0.1f else 0.5f
                        val (ax, ay) = v.toUser(r[0], r[1] + (r[3] - r[1]) * y0)
                        val (bx, by) = v.toUser(r[2], r[1] + (r[3] - r[1]) * y0)
                        cs.moveTo(ax, ay); cs.lineTo(bx, by); cs.stroke()
                    }
                }
            }
            val ap = PDAppearanceDictionary()
            ap.setNormalAppearance(form)
            a.appearance = ap
            val list = page.annotations.toMutableList<PDAnnotation>()
            list.add(a)
            page.annotations = list
        }
    }

    private fun secureRedact(src: File, boxes: List<EditOp.Redact>, r: PageRasterizer, dpi: Float, out: File, cancel: CancellationToken, progress: ProgressSink): List<String> {
        val doc = loadPdf(src, null, tempDir)
        val byPage = boxes.groupBy { it.page }
        try {
            var done = 0
            for ((pi, list) in byPage) {
                cancel.throwIfCancelled()
                val page = doc.getPage(pi)
                val view = PageGeometry.view(page)
                val img = r.render(src, pi, dpi)
                val argb = img.argb.copyOf()
                for (b in list) {
                    val x0 = (b.rect.left * img.width).toInt().coerceIn(0, img.width); val x1 = (b.rect.right * img.width).toInt().coerceIn(0, img.width)
                    val y0 = (b.rect.top * img.height).toInt().coerceIn(0, img.height); val y1 = (b.rect.bottom * img.height).toInt().coerceIn(0, img.height)
                    for (y in y0 until y1) for (x in x0 until x1) argb[y * img.width + x] = 0xFF000000.toInt()
                }
                val burned = RawImage(img.width, img.height, argb)
                val bytes = (codec ?: throw IllegalArgumentException("An image encoder is required for secure redaction.")).encodeJpeg(burned, 90)
                val emb = ImageEmbedder(doc, codec).embed(bytes, ImageQuality.ORIGINAL)
                // wipe the page: new empty content, no resources, no annotations; keep size and boxes as the reader saw them
                val newPage = PDPage(PDRectangle(view.width, view.height))
                page.cosObject.clear()
                page.cosObject.addAll(newPage.cosObject)
                page.cosObject.setItem(COSName.TYPE, COSName.PAGE)
                PDPageContentStream(doc, page, PDPageContentStream.AppendMode.OVERWRITE, true).use { cs -> cs.drawImage(emb.xobject, 0f, 0f, view.width, view.height) }
                done++
                progress.report(ProgressInfo("Securely redacting", done.toFloat() / byPage.size, done, byPage.size))
            }
            doc.documentInformation.producer = PRODUCER
            doc.save(out)
        } finally {
            doc.close()
        }
        return listOf("Page(s) ${byPage.keys.sorted().joinToString { (it + 1).toString() }} were rebuilt as images with the redacted areas burned in: the underlying text and graphics were removed, and these pages are no longer selectable text.")
    }
}
