package com.sahiljadhav.pdfstudio.engine.pdfutil

/** Minimal, dependency-free JPEG header reader (size, components, Adobe marker, JFIF density, EXIF orientation). */
internal class JpegInfo(
    val width: Int,
    val height: Int,
    val components: Int,
    val adobeTransform: Int?,
    val orientation: Int,
    val dpiX: Float?,
    val dpiY: Float?,
)

internal object JpegReader {
    private fun u8(b: ByteArray, i: Int) = b[i].toInt() and 0xFF
    private fun u16(b: ByteArray, i: Int) = (u8(b, i) shl 8) or u8(b, i + 1)

    fun isJpeg(b: ByteArray) = b.size > 3 && u8(b, 0) == 0xFF && u8(b, 1) == 0xD8

    /** Returns null when this is not a JPEG that can be embedded as-is (arithmetic/lossless/12-bit/corrupt headers). */
    fun parse(b: ByteArray): JpegInfo? {
        if (!isJpeg(b)) return null
        var pos = 2
        var adobe: Int? = null
        var orientation = 1
        var dpiX: Float? = null
        var dpiY: Float? = null
        while (pos + 4 <= b.size) {
            if (u8(b, pos) != 0xFF) { pos++; continue }
            var marker = u8(b, pos + 1)
            while (marker == 0xFF && pos + 2 < b.size) { pos++; marker = u8(b, pos + 1) }
            pos += 2
            if (marker == 0xD8 || marker == 0x01 || marker in 0xD0..0xD7) continue
            if (marker == 0xD9 || marker == 0xDA) return null // reached scan/end without a frame header
            if (pos + 2 > b.size) return null
            val len = u16(b, pos)
            if (len < 2 || pos + len > b.size) return null
            val seg = pos + 2
            val segLen = len - 2
            when (marker) {
                0xE0 -> if (segLen >= 14 && String(b, seg, 5, Charsets.ISO_8859_1) == "JFIF\u0000") {
                    val units = u8(b, seg + 7)
                    val xd = u16(b, seg + 8)
                    val yd = u16(b, seg + 10)
                    if (xd > 0 && yd > 0) when (units) {
                        1 -> { dpiX = xd.toFloat(); dpiY = yd.toFloat() }
                        2 -> { dpiX = xd * 2.54f; dpiY = yd * 2.54f }
                    }
                }
                0xE1 -> if (segLen >= 14 && String(b, seg, 6, Charsets.ISO_8859_1) == "Exif\u0000\u0000") {
                    orientation = exifOrientation(b, seg + 6, segLen - 6) ?: orientation
                }
                0xEE -> if (segLen >= 12 && String(b, seg, 5, Charsets.ISO_8859_1) == "Adobe") adobe = u8(b, seg + 11)
                0xC0, 0xC1, 0xC2 -> {
                    if (segLen < 6) return null
                    val precision = u8(b, seg)
                    val h = u16(b, seg + 1)
                    val w = u16(b, seg + 3)
                    val n = u8(b, seg + 5)
                    if (precision != 8 || w <= 0 || h <= 0 || n !in setOf(1, 3, 4)) return null
                    return JpegInfo(w, h, n, adobe, orientation, dpiX, dpiY)
                }
                0xC3, 0xC5, 0xC6, 0xC7, 0xC9, 0xCA, 0xCB, 0xCD, 0xCE, 0xCF -> return null
            }
            pos += len
        }
        return null
    }

    private fun exifOrientation(b: ByteArray, tiff: Int, len: Int): Int? {
        if (len < 8) return null
        val little = when (String(b, tiff, 2, Charsets.ISO_8859_1)) { "II" -> true; "MM" -> false; else -> return null }
        fun r16(o: Int): Int = if (little) u8(b, tiff + o) or (u8(b, tiff + o + 1) shl 8) else (u8(b, tiff + o) shl 8) or u8(b, tiff + o + 1)
        fun r32(o: Int): Int = if (little) r16(o) or (r16(o + 2) shl 16) else (r16(o) shl 16) or r16(o + 2)
        if (r16(2) != 42) return null
        val ifd = r32(4)
        if (ifd < 8 || ifd + 2 > len) return null
        val count = r16(ifd)
        for (i in 0 until count) {
            val e = ifd + 2 + i * 12
            if (e + 12 > len) return null
            if (r16(e) == 0x0112) {
                val v = r16(e + 8)
                return if (v in 1..8) v else null
            }
        }
        return null
    }
}
