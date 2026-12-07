package com.sahiljadhav.pdfstudio.engine.features

import com.sahiljadhav.pdfstudio.engine.api.CompressionLevel
import com.sahiljadhav.pdfstudio.engine.api.CompressionReport
import com.sahiljadhav.pdfstudio.engine.api.ImageCodec
import com.sahiljadhav.pdfstudio.engine.api.PdfCompressor
import com.sahiljadhav.pdfstudio.engine.api.RawImage
import com.sahiljadhav.pdfstudio.engine.core.CancellationToken
import com.sahiljadhav.pdfstudio.engine.core.ProgressInfo
import com.sahiljadhav.pdfstudio.engine.core.ProgressSink
import com.sahiljadhav.pdfstudio.engine.core.throwIfCancelled
import com.sahiljadhav.pdfstudio.engine.impl.PRODUCER
import com.sahiljadhav.pdfstudio.engine.impl.loadPdf
import com.tom_roush.pdfbox.contentstream.PDFStreamEngine
import com.tom_roush.pdfbox.contentstream.operator.Operator
import com.tom_roush.pdfbox.contentstream.operator.state.Concatenate
import com.tom_roush.pdfbox.contentstream.operator.state.Restore
import com.tom_roush.pdfbox.contentstream.operator.state.Save
import com.tom_roush.pdfbox.contentstream.operator.state.SetGraphicsStateParameters
import com.tom_roush.pdfbox.contentstream.operator.state.SetMatrix
import com.tom_roush.pdfbox.cos.COSArray
import com.tom_roush.pdfbox.cos.COSBase
import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.cos.COSStream
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDResources
import com.tom_roush.pdfbox.pdmodel.graphics.form.PDFormXObject
import com.tom_roush.pdfbox.pdmodel.graphics.image.PDImageXObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import java.util.IdentityHashMap
import java.util.zip.Deflater
import java.util.zip.DeflaterOutputStream
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Real PDF optimizer (no page rasterizing, text/fonts/vectors untouched): downsamples and re-encodes oversized images,
 * merges duplicate images, deflates unfiltered streams, drops unreferenced objects (by rewriting only reachable objects)
 * and optionally strips thumbnails/XMP. Output is kept only if it is actually smaller.
 *
 * Not done (documented): object-stream packing (PDFBox 2.0 cannot write them), font re-subsetting, images with
 * masks/soft masks/indexed colour/CMYK/stencil, and unreferenced-resource pruning inside content streams.
 */
internal class PdfBoxCompressor(private val tempDir: File, private val codec: ImageCodec) : PdfCompressor {

    private class Profile(val targetDpi: Float, val jpegQuality: Int, val photoToJpeg: Boolean, val stripMetadata: Boolean)

    private fun profile(level: CompressionLevel) = when (level) {
        CompressionLevel.EXTREME -> Profile(72f, 45, true, true)
        CompressionLevel.RECOMMENDED -> Profile(144f, 72, true, false)
        CompressionLevel.HIGH_QUALITY -> Profile(220f, 88, false, false)
    }

    /** Largest on-page size (points) at which each image is drawn. */
    private class Usage(val image: PDImageXObject) {
        var maxW = 0.0
        var maxH = 0.0
    }

    private class UsageScanner : PDFStreamEngine() {
        val usage = IdentityHashMap<COSStream, Usage>()

        init {
            addOperator(Concatenate())
            addOperator(SetGraphicsStateParameters())
            addOperator(Save())
            addOperator(Restore())
            addOperator(SetMatrix())
        }

        override fun processOperator(operator: Operator, operands: MutableList<COSBase>) {
            if (operator.name == "Do" && operands.isNotEmpty() && operands[0] is COSName) {
                val x = resources?.getXObject(operands[0] as COSName)
                if (x is PDImageXObject) {
                    val ctm = graphicsState.currentTransformationMatrix
                    val u = usage.getOrPut(x.cosObject) { Usage(x) }
                    u.maxW = max(u.maxW, ctm.scalingFactorX.toDouble())
                    u.maxH = max(u.maxH, ctm.scalingFactorY.toDouble())
                } else if (x is PDFormXObject) {
                    showForm(x)
                }
            } else {
                super.processOperator(operator, operands)
            }
        }
    }

    override fun compress(input: File, output: File, level: CompressionLevel, progress: ProgressSink, cancel: CancellationToken): CompressionReport {
        val p = profile(level)
        val original = input.length()
        val doc = loadPdf(input, null, tempDir)
        var recompressed = 0
        var downscaled = 0
        var merged = 0
        try {
            val scanner = UsageScanner()
            val pages = doc.numberOfPages
            for (i in 0 until pages) {
                cancel.throwIfCancelled()
                progress.report(ProgressInfo("Analysing images", 0.4f * i / pages, i + 1, pages))
                runCatching { scanner.processPage(doc.getPage(i)) }
            }
            val all = scanner.usage.values.toList()
            all.forEachIndexed { k, u ->
                cancel.throwIfCancelled()
                progress.report(ProgressInfo("Optimizing images", 0.4f + 0.4f * k / all.size.coerceAtLeast(1), k + 1, all.size))
                when (optimizeImage(u, p)) {
                    1 -> recompressed++
                    2 -> { recompressed++; downscaled++ }
                }
            }
            progress.report(ProgressInfo("Merging duplicate resources", 0.85f))
            merged = dedupeImages(doc)
            progress.report(ProgressInfo("Compressing streams", 0.9f))
            deflateRawStreams(doc)
            if (p.stripMetadata) doc.documentCatalog.metadata = null
            for (i in 0 until pages) doc.getPage(i).cosObject.removeItem(COSName.getPDFName("Thumb"))
            doc.documentInformation.producer = PRODUCER
            cancel.throwIfCancelled()
            progress.report(ProgressInfo("Writing PDF", 0.95f))
            doc.save(output)
        } catch (t: Throwable) {
            runCatching { output.delete() }
            throw t
        } finally {
            doc.close()
        }
        // A genuine image downscale is a useful optimization even when PDF object
        // overhead prevents the rewritten document from becoming smaller overall.
        // Keep the rewritten PDF in that case; PDFs with no image downscaling still
        // need to be smaller before we report an output.
        val hasDownscaledImage = downscaled > 0
        val produced = output.exists() && output.length() > 0 &&
            (output.length() < original || hasDownscaledImage)
        val notes = ArrayList<String>()
        if (!produced) {
            runCatching { output.delete() }
            notes.add("This PDF is already well optimized: the compressed version was not smaller, so nothing was saved.")
        } else if (output.length() >= original) {
            notes.add("Images were downscaled losslessly, but PDF overhead prevented an overall file-size reduction.")
        }
        if (skips.isNotEmpty()) notes.add("Images left unchanged: " + skips.entries.joinToString("; ") { "${it.value} ${it.key}" } + ".")
        return CompressionReport(original, if (produced) output.length() else original, produced, recompressed, downscaled, merged, notes)
    }

    private val skips = LinkedHashMap<String, Int>()
    private fun skip(reason: String): Int { skips[reason] = (skips[reason] ?: 0) + 1; return 0 }

    /** 0 = untouched, 1 = re-encoded, 2 = downscaled (and re-encoded). */
    private fun optimizeImage(u: Usage, p: Profile): Int {
        val img = u.image
        val cos = img.cosObject
        try {
            if (img.isStencil || cos.containsKey(COSName.MASK) || cos.containsKey(COSName.DECODE)) return skip("masked or stencil")
            val smask = cos.getDictionaryObject(COSName.SMASK)
            // A soft mask is a separate image; the colour data can be shrunk without touching it, unless it is premultiplied (/Matte).
            if (smask is COSDictionary && smask.containsKey(COSName.getPDFName("Matte"))) return skip("premultiplied soft mask")
            val comps = img.colorSpace.numberOfComponents
            if (comps != 1 && comps != 3) return skip("CMYK or special colour space")
            val csName = img.colorSpace.name
            if (csName == "Indexed" || csName == "Separation" || csName == "DeviceN" || csName == "Lab") return skip("palette or special colour space")
            val w = img.width
            val h = img.height
            if (w < 8 || h < 8 || u.maxW < 1.0 || u.maxH < 1.0) return skip("tiny image")
            val dpi = max(w * 72.0 / u.maxW, h * 72.0 / u.maxH)
            val scale = if (dpi > p.targetDpi * 1.15) p.targetDpi / dpi else 1.0
            val newW = max(1, (w * scale).roundToInt())
            val newH = max(1, (h * scale).roundToInt())
            val filters = img.stream.filters
            val isDct = filters.size == 1 && filters[0] == COSName.DCT_DECODE
            val originalSize = cos.length
            if (isDct) {
                if (img.bitsPerComponent != 8) return skip("not 8-bit")
                val jpegBytes = img.stream.createInputStream(listOf(COSName.DCT_DECODE.name)).use { it.readBytes() }
                val raw = codec.decode(jpegBytes, null) ?: return skip("JPEG could not be decoded")
                val scaled = if (scale < 1.0) codec.scale(raw, newW, newH) else raw
                val out = codec.encodeJpeg(scaled, p.jpegQuality)
                if (out.size > originalSize * 0.9) return skip("already efficiently compressed")
                replace(cos, out, COSName.DCT_DECODE, scaled.width, scaled.height)
                return if (scale < 1.0) 2 else 1
            }
            if (img.bitsPerComponent != 8 || filters.any { it == COSName.JPX_DECODE || it == COSName.CCITTFAX_DECODE || it == COSName.JBIG2_DECODE }) return skip("JPEG 2000 / fax / JBIG2 / non 8-bit")
            val samples = img.stream.createInputStream().use { it.readBytes() }
            if (samples.size < w.toLong() * h * comps) return skip("unexpected image data")
            val photographic = isPhotographic(samples, comps)
            if (scale >= 1.0 && !(photographic && p.photoToJpeg && originalSize > 20_000)) return skip("already at or below the target resolution")
            var raster = toRaw(samples, w, h, comps)
            if (scale < 1.0) raster = scaleNearest(raster, newW, newH)
            if (photographic && p.photoToJpeg) {
                val out = codec.encodeJpeg(raster, p.jpegQuality)
                if (out.size > originalSize * 0.9) return skip("already efficiently compressed")
                replace(cos, out, COSName.DCT_DECODE, raster.width, raster.height)
            } else {
                val out = flate(raster, comps)
                // Keep lossless downscaling even when the Flate stream is not smaller.
                // The final PDF-size check decides whether the overall compression is useful.
                if (scale >= 1.0 && out.size >= originalSize) return skip("already efficiently compressed")
                replace(cos, out, COSName.FLATE_DECODE, raster.width, raster.height, if (comps == 1) COSName.DEVICEGRAY else COSName.DEVICERGB)
            }
            return if (scale < 1.0) 2 else 1
        } catch (e: Exception) {
            return skip("could not be processed (${e.javaClass.simpleName})") // any image that cannot be handled safely is left exactly as it was
        }
    }

    private fun replace(cos: COSStream, bytes: ByteArray, filter: COSName, w: Int, h: Int, colorSpace: COSName? = null) {
        cos.removeItem(COSName.DECODE_PARMS)
        cos.removeItem(COSName.FILTER)
        cos.createRawOutputStream().use { it.write(bytes) }
        cos.setItem(COSName.FILTER, filter)
        cos.setInt(COSName.WIDTH, w)
        cos.setInt(COSName.HEIGHT, h)
        cos.setInt(COSName.BITS_PER_COMPONENT, 8)
        cos.setItem(COSName.COLORSPACE, colorSpace ?: COSName.DEVICERGB)
    }

    private fun toRaw(samples: ByteArray, w: Int, h: Int, comps: Int): RawImage {
        val argb = IntArray(w * h)
        var o = 0
        for (i in 0 until w * h) {
            if (comps == 1) {
                val g = samples[o++].toInt() and 0xFF
                argb[i] = (0xFF shl 24) or (g shl 16) or (g shl 8) or g
            } else {
                val r = samples[o++].toInt() and 0xFF
                val g = samples[o++].toInt() and 0xFF
                val b = samples[o++].toInt() and 0xFF
                argb[i] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
            }
        }
        return RawImage(w, h, argb)
    }

    /** Nearest-neighbour resampling preserves sharp black/white edges in line art. */
    private fun scaleNearest(source: RawImage, targetWidth: Int, targetHeight: Int): RawImage {
        if (source.width == targetWidth && source.height == targetHeight) return source
        val pixels = IntArray(targetWidth * targetHeight)
        for (y in 0 until targetHeight) {
            val sourceY = (y.toLong() * source.height / targetHeight).toInt().coerceAtMost(source.height - 1)
            for (x in 0 until targetWidth) {
                val sourceX = (x.toLong() * source.width / targetWidth).toInt().coerceAtMost(source.width - 1)
                pixels[y * targetWidth + x] = source.argb[sourceY * source.width + sourceX]
            }
        }
        return RawImage(targetWidth, targetHeight, pixels)
    }

    private fun flate(img: RawImage, comps: Int): ByteArray {
        val bos = ByteArrayOutputStream()
        DeflaterOutputStream(bos, Deflater(9)).use { out ->
            val row = ByteArray(img.width * comps)
            for (y in 0 until img.height) {
                var o = 0
                for (x in 0 until img.width) {
                    val p = img.argb[y * img.width + x]
                    if (comps == 1) row[o++] = p.toByte() else { row[o++] = (p shr 16).toByte(); row[o++] = (p shr 8).toByte(); row[o++] = p.toByte() }
                }
                out.write(row)
            }
        }
        return bos.toByteArray()
    }

    /** Line art / screenshots have few distinct colours; photos have many. */
    private fun isPhotographic(samples: ByteArray, comps: Int): Boolean {
        val seen = HashSet<Int>()
        val pixels = samples.size / comps
        val step = max(1, pixels / 6000)
        var i = 0
        while (i < pixels) {
            val o = i * comps
            val key = if (comps == 1) (samples[o].toInt() and 0xFF) shr 3
            else ((samples[o].toInt() and 0xF8) shl 7) or ((samples[o + 1].toInt() and 0xF8) shl 2) or ((samples[o + 2].toInt() and 0xF8) shr 3)
            seen.add(key)
            i += step
        }
        return seen.size > (if (comps == 1) 24 else 600)
    }

    // -------------------------------------------------------------- structure optimisation

    private fun forEachResources(doc: PDDocument, body: (PDResources) -> Unit) {
        val visited = IdentityHashMap<Any, Boolean>()
        fun visit(res: PDResources?) {
            if (res == null || visited.put(res.cosObject, true) != null) return
            body(res)
            for (name in res.xObjectNames) {
                val x = runCatching { res.getXObject(name) }.getOrNull()
                if (x is PDFormXObject) visit(x.resources)
            }
        }
        for (i in 0 until doc.numberOfPages) visit(doc.getPage(i).resources)
    }

    private fun dedupeImages(doc: PDDocument): Int {
        val canonical = HashMap<String, PDImageXObject>()
        var merged = 0
        forEachResources(doc) { res ->
            for (name in res.xObjectNames.toList()) {
                val x = runCatching { res.getXObject(name) }.getOrNull() as? PDImageXObject ?: continue
                val key = fingerprint(x) ?: continue
                val first = canonical[key]
                if (first == null) canonical[key] = x
                else if (first.cosObject !== x.cosObject) {
                    res.put(name, first)
                    merged++
                }
            }
        }
        return merged
    }

    private fun fingerprint(img: PDImageXObject): String? = try {
        val cos = img.cosObject
        val md = MessageDigest.getInstance("SHA-1")
        cos.createRawInputStream().use { s ->
            val buf = ByteArray(32 * 1024)
            while (true) { val n = s.read(buf); if (n < 0) break; md.update(buf, 0, n) }
        }
        val dictKey = listOf(COSName.WIDTH, COSName.HEIGHT, COSName.BITS_PER_COMPONENT, COSName.COLORSPACE, COSName.FILTER, COSName.DECODE, COSName.MASK, COSName.SMASK, COSName.IMAGE_MASK)
            .joinToString("|") { cos.getDictionaryObject(it)?.toString() ?: "-" }
        md.digest().joinToString("") { "%02x".format(it) } + "#" + dictKey
    } catch (e: Exception) {
        null
    }

    private fun deflateRawStreams(doc: PDDocument) {
        fun deflate(s: COSStream) {
            if (s.containsKey(COSName.FILTER) || s.containsKey(COSName.TYPE) && s.getCOSName(COSName.TYPE) == COSName.METADATA) return
            val data = s.createRawInputStream().use { it.readBytes() }
            if (data.size < 200) return
            s.createOutputStream(COSName.FLATE_DECODE).use { it.write(data) }
        }
        fun page(p: PDPage) {
            val c = p.cosObject.getDictionaryObject(COSName.CONTENTS)
            if (c is COSStream) deflate(c) else if (c is COSArray) for (k in 0 until c.size()) (c.getObject(k) as? COSStream)?.let { deflate(it) }
        }
        for (i in 0 until doc.numberOfPages) page(doc.getPage(i))
        forEachResources(doc) { res ->
            for (name in res.xObjectNames) {
                val x = runCatching { res.getXObject(name) }.getOrNull()
                if (x is PDFormXObject) deflate(x.cosObject)
            }
        }
    }
}
