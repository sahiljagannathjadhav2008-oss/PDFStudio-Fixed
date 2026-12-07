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
import com.sahiljadhav.pdfstudio.engine.impl.pdfBoxMemory
import com.sahiljadhav.pdfstudio.engine.pdfutil.ImageEmbedException
import com.sahiljadhav.pdfstudio.engine.pdfutil.ImageEmbedder
import com.sahiljadhav.pdfstudio.engine.pdfutil.ImageQuality
import com.sahiljadhav.pdfstudio.engine.pdfutil.drawEmbedded
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.pdmodel.graphics.image.PDImageXObject
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import java.io.File
import java.util.Calendar

enum class PageSizeOption { A4, LETTER, ORIGINAL }
enum class OrientationOption { AUTO, PORTRAIT, LANDSCAPE }
enum class FitOption { FIT, FILL }

data class ImagesToPdfOptions(
    val pageSize: PageSizeOption = PageSizeOption.A4,
    val orientation: OrientationOption = OrientationOption.AUTO,
    val marginPt: Float = 0f,
    val fit: FitOption = FitOption.FIT,
    val quality: ImageQuality = ImageQuality.ORIGINAL,
)

/** JPG/PNG/WebP/... to PDF. JPEG data is embedded byte-for-byte unless a lower quality is requested. */
class ImagesToPdf internal constructor(
    private val tempDir: File,
    private val codec: ImageCodec?,
    validator: PdfValidator,
) {
    private val finisher = ResultFinisher(validator)

    fun convert(images: List<File>, options: ImagesToPdfOptions, outDir: File, baseName: String, progress: ProgressSink, cancel: CancellationToken): OperationResult {
        require(images.isNotEmpty()) { "No images" }
        val out = FileNames.uniqueFile(outDir, "$baseName.pdf")
        val doc = PDDocument(pdfBoxMemory(tempDir))
        val notes = ArrayList<String>()
        try {
            val embedder = ImageEmbedder(doc, codec)
            images.forEachIndexed { i, file ->
                cancel.throwIfCancelled()
                progress.report(ProgressInfo("Adding images", i.toFloat() / images.size, i + 1, images.size))
                val emb = try {
                    embedder.embed(file.readBytes(), options.quality)
                } catch (e: ImageEmbedException) {
                    throw IllegalArgumentException("${file.name}: ${e.message}")
                }
                val m = options.marginPt.coerceAtLeast(0f)
                val dw = emb.displayWidthPx.toFloat()
                val dh = emb.displayHeightPx.toFloat()
                val pageW: Float
                val pageH: Float
                if (options.pageSize == PageSizeOption.ORIGINAL) {
                    val dpi = (emb.dpiX ?: 96f).coerceIn(36f, 1200f)
                    val k = 72f / dpi
                    pageW = (dw * k + 2 * m).coerceAtMost(14400f)
                    pageH = (dh * k + 2 * m).coerceAtMost(14400f)
                } else {
                    val base = if (options.pageSize == PageSizeOption.A4) PDRectangle.A4 else PDRectangle.LETTER
                    val landscape = when (options.orientation) {
                        OrientationOption.LANDSCAPE -> true
                        OrientationOption.PORTRAIT -> false
                        OrientationOption.AUTO -> dw > dh
                    }
                    pageW = if (landscape) base.height else base.width
                    pageH = if (landscape) base.width else base.height
                }
                val page = PDPage(PDRectangle(pageW, pageH))
                doc.addPage(page)
                val availW = pageW - 2 * m
                val availH = pageH - 2 * m
                val s = when {
                    options.pageSize == PageSizeOption.ORIGINAL -> minOf(availW / dw, availH / dh)
                    options.fit == FitOption.FILL -> maxOf(availW / dw, availH / dh)
                    else -> minOf(availW / dw, availH / dh)
                }
                val drawW = dw * s
                val drawH = dh * s
                PDPageContentStream(doc, page).use { cs ->
                    if (options.fit == FitOption.FILL && options.pageSize != PageSizeOption.ORIGINAL) {
                        cs.addRect(m, m, availW, availH)
                        cs.clip()
                    }
                    cs.drawEmbedded(emb, (pageW - drawW) / 2f, (pageH - drawH) / 2f, drawW, drawH)
                }
            }
            val info = doc.documentInformation
            info.producer = PRODUCER
            info.creationDate = Calendar.getInstance()
            cancel.throwIfCancelled()
            progress.report(ProgressInfo("Writing PDF", 0.95f))
            doc.save(out)
        } catch (t: Throwable) {
            runCatching { out.delete() }
            throw t
        } finally {
            doc.close()
        }
        if (options.quality == ImageQuality.ORIGINAL) notes.add(verifyOriginals(out, images))
        return finisher.finish(listOf(ResultFinisher.Item(out, images.size, "${images.size} image(s)")), notes)
    }

    /** Re-opens the written PDF and compares every embedded JPEG stream with its source file, so "no recompression" is proven, not assumed. */
    private fun verifyOriginals(pdf: File, images: List<File>): String {
        return try {
            var jpegs = 0; var identical = 0; var other = 0
            PDDocument.load(pdf).use { d ->
                images.forEachIndexed { i, f ->
                    val bytes = f.readBytes()
                    val isJpeg = bytes.size > 3 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte()
                    if (!isJpeg) { other++; return@forEachIndexed }
                    jpegs++
                    val res = d.getPage(i).resources
                    val x = res.xObjectNames.mapNotNull { res.getXObject(it) as? PDImageXObject }.firstOrNull() ?: return@forEachIndexed
                    val embedded = runCatching { x.stream.createInputStream(listOf(COSName.DCT_DECODE.name)).use { it.readBytes() } }.getOrNull()
                    if (embedded != null && embedded.contentEquals(bytes)) identical++
                }
            }
            when {
                jpegs == 0 -> "No JPEG files in this batch; other image types are stored losslessly."
                identical == jpegs -> "Verified: all $jpegs JPEG image(s) are stored byte-for-byte identical to your original files (no recompression)." + if (other > 0) " $other other image(s) are stored losslessly." else ""
                else -> "$identical of $jpegs JPEG image(s) are stored byte-for-byte identical; the rest were re-encoded because they could not be embedded directly."
            }
        } catch (e: Exception) {
            "Could not re-check the embedded JPEG data (${e.javaClass.simpleName})."
        }
    }
}
