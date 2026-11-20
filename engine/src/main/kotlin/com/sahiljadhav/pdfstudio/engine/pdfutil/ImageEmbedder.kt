package com.sahiljadhav.pdfstudio.engine.pdfutil

import com.sahiljadhav.pdfstudio.engine.api.ImageCodec
import com.sahiljadhav.pdfstudio.engine.api.RawImage
import com.tom_roush.pdfbox.cos.COSArray
import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.cos.COSFloat
import com.tom_roush.pdfbox.cos.COSInteger
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.graphics.color.PDColorSpace
import com.tom_roush.pdfbox.pdmodel.graphics.color.PDDeviceGray
import com.tom_roush.pdfbox.pdmodel.graphics.color.PDDeviceRGB
import com.tom_roush.pdfbox.pdmodel.graphics.image.PDImageXObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.Deflater
import java.util.zip.DeflaterOutputStream

enum class ImageQuality(val jpegQuality: Int?) { ORIGINAL(null), HIGH(90), MEDIUM(75) }

/** An image embedded in a document plus the facts layout needs. [orientation] is the EXIF value 1..8 still to be applied when drawing. */
internal class EmbeddedImage(
    val xobject: PDImageXObject,
    val widthPx: Int,
    val heightPx: Int,
    val orientation: Int,
    val dpiX: Float?,
    val dpiY: Float?,
) {
    val swapsAxes: Boolean get() = orientation in 5..8
    val displayWidthPx: Int get() = if (swapsAxes) heightPx else widthPx
    val displayHeightPx: Int get() = if (swapsAxes) widthPx else heightPx
}

internal class ImageEmbedException(message: String) : Exception(message)

/**
 * Embeds image files without unnecessary recompression: JPEG bytes are copied into the PDF untouched (DCTDecode) unless the
 * caller asks for a quality reduction; everything else is decoded through [ImageCodec] and stored losslessly (Flate), with
 * an SMask when the image has transparency.
 */
internal class ImageEmbedder(private val doc: PDDocument, private val codec: ImageCodec?) {

    fun embed(bytes: ByteArray, quality: ImageQuality, maxPixels: Int = DEFAULT_MAX_PIXELS): EmbeddedImage {
        val jpeg = JpegReader.parse(bytes)
        if (jpeg == null && !hasRecognizedImageHeader(bytes)) {
            throw ImageEmbedException("The image format is invalid or unsupported")
        }
        if (jpeg != null && (quality == ImageQuality.ORIGINAL || codec == null)) {
            return EmbeddedImage(embedJpeg(bytes, jpeg), jpeg.width, jpeg.height, jpeg.orientation, jpeg.dpiX, jpeg.dpiY)
        }
        val c = codec ?: throw ImageEmbedException("This image format needs an image decoder")
        val raw = c.decode(bytes, maxPixels) ?: throw ImageEmbedException("The image could not be decoded")
        val q = quality.jpegQuality
        val orientation = jpeg?.orientation ?: 1
        if (q != null && !hasAlpha(raw)) {
            val encoded = c.encodeJpeg(raw, q)
            val x = PDImageXObject(doc, ByteArrayInputStream(encoded), COSName.DCT_DECODE, raw.width, raw.height, 8, PDDeviceRGB.INSTANCE)
            return EmbeddedImage(x, raw.width, raw.height, orientation, jpeg?.dpiX, jpeg?.dpiY)
        }
        return EmbeddedImage(embedLossless(raw), raw.width, raw.height, orientation, jpeg?.dpiX, jpeg?.dpiY)
    }

    private fun embedJpeg(bytes: ByteArray, info: JpegInfo): PDImageXObject {
        val cs: PDColorSpace = if (info.components == 1) PDDeviceGray.INSTANCE else PDDeviceRGB.INSTANCE
        val x = PDImageXObject(doc, ByteArrayInputStream(bytes), COSName.DCT_DECODE, info.width, info.height, 8, cs)
        if (info.components == 4) x.cosObject.setItem(COSName.COLORSPACE, COSName.DEVICECMYK)
        if (info.components == 4 && info.adobeTransform != null) {
            // Adobe CMYK JPEGs store inverted values.
            val decode = COSArray()
            repeat(4) { decode.add(COSInteger.ONE); decode.add(COSInteger.ZERO) }
            x.cosObject.setItem(COSName.DECODE, decode)
        }
        if (info.components == 3 && info.adobeTransform == 0) {
            val parms = COSDictionary()
            parms.setInt(COSName.getPDFName("ColorTransform"), 0)
            x.cosObject.setItem(COSName.DECODE_PARMS, parms)
        }
        return x
    }

    /** Reject arbitrary byte arrays before platform decoders can misidentify them as images. */
    private fun hasRecognizedImageHeader(bytes: ByteArray): Boolean {
        if (bytes.size >= 8 &&
            bytes[0] == 0x89.toByte() && bytes[1] == 0x50.toByte() &&
            bytes[2] == 0x4E.toByte() && bytes[3] == 0x47.toByte() &&
            bytes[4] == 0x0D.toByte() && bytes[5] == 0x0A.toByte() &&
            bytes[6] == 0x1A.toByte() && bytes[7] == 0x0A.toByte()
        ) return true

        if (bytes.size >= 6) {
            val gif = String(bytes, 0, 6, Charsets.US_ASCII)
            if (gif == "GIF87a" || gif == "GIF89a") return true
        }

        if (bytes.size >= 2 && bytes[0] == 0x42.toByte() && bytes[1] == 0x4D.toByte()) return true

        if (bytes.size >= 12 &&
            String(bytes, 0, 4, Charsets.US_ASCII) == "RIFF" &&
            String(bytes, 8, 4, Charsets.US_ASCII) == "WEBP"
        ) return true

        // JPEGs normally reach this method only when the parser cannot fully read their metadata.
        return bytes.size >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte()
    }

    private fun hasAlpha(img: RawImage): Boolean {
        for (p in img.argb) if ((p ushr 24) != 0xFF) return true
        return false
    }

    private fun embedLossless(img: RawImage): PDImageXObject {
        val w = img.width
        val h = img.height
        val rgb = ByteArrayOutputStream()
        DeflaterOutputStream(rgb, Deflater(6)).use { out ->
            val row = ByteArray(w * 3)
            for (y in 0 until h) {
                var o = 0
                val base = y * w
                for (x in 0 until w) {
                    val p = img.argb[base + x]
                    row[o++] = (p shr 16).toByte()
                    row[o++] = (p shr 8).toByte()
                    row[o++] = p.toByte()
                }
                out.write(row)
            }
        }
        val x = PDImageXObject(doc, ByteArrayInputStream(rgb.toByteArray()), COSName.FLATE_DECODE, w, h, 8, PDDeviceRGB.INSTANCE)
        if (hasAlpha(img)) {
            val alpha = ByteArrayOutputStream()
            DeflaterOutputStream(alpha, Deflater(6)).use { out ->
                val row = ByteArray(w)
                for (y in 0 until h) {
                    for (xx in 0 until w) row[xx] = (img.argb[y * w + xx] ushr 24).toByte()
                    out.write(row)
                }
            }
            val mask = PDImageXObject(doc, ByteArrayInputStream(alpha.toByteArray()), COSName.FLATE_DECODE, w, h, 8, PDDeviceGray.INSTANCE)
            x.cosObject.setItem(COSName.SMASK, mask)
        }
        return x
    }

    companion object {
        const val DEFAULT_MAX_PIXELS = 12_000_000

        /**
         * PDF matrix [a b c d e f] mapping the image's unit square (stored pixels, y up) onto the upright unit square for EXIF [orientation].
         * Apply after scaling to the display size: `cm W 0 0 H tx ty` then `cm` these six numbers, then `Do`.
         */
        fun orientationMatrix(orientation: Int): FloatArray = when (orientation) {
            2 -> floatArrayOf(-1f, 0f, 0f, 1f, 1f, 0f)
            3 -> floatArrayOf(-1f, 0f, 0f, -1f, 1f, 1f)
            4 -> floatArrayOf(1f, 0f, 0f, -1f, 0f, 1f)
            5 -> floatArrayOf(0f, -1f, -1f, 0f, 1f, 1f)
            6 -> floatArrayOf(0f, -1f, 1f, 0f, 0f, 1f)
            7 -> floatArrayOf(0f, 1f, 1f, 0f, 0f, 0f)
            8 -> floatArrayOf(0f, 1f, -1f, 0f, 1f, 0f)
            else -> floatArrayOf(1f, 0f, 0f, 1f, 0f, 0f)
        }
    }
}

/** Draws [emb] upright into the viewer-space rectangle (x, y, w, h), honouring its EXIF orientation. */
internal fun com.tom_roush.pdfbox.pdmodel.PDPageContentStream.drawEmbedded(emb: EmbeddedImage, x: Float, y: Float, w: Float, h: Float) {
    saveGraphicsState()
    transform(com.tom_roush.pdfbox.util.Matrix(w, 0f, 0f, h, x, y))
    val m = ImageEmbedder.orientationMatrix(emb.orientation)
    if (emb.orientation != 1) transform(com.tom_roush.pdfbox.util.Matrix(m[0], m[1], m[2], m[3], m[4], m[5]))
    drawImage(emb.xobject, 0f, 0f, 1f, 1f)
    restoreGraphicsState()
}
