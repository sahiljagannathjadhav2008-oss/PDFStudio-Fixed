
package com.sahiljadhav.pdfstudio.engine

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import com.sahiljadhav.pdfstudio.engine.api.ImageCodec
import com.sahiljadhav.pdfstudio.engine.api.RawImage
import com.sahiljadhav.pdfstudio.engine.pdfutil.FontProvider
import java.io.ByteArrayOutputStream
import java.io.ByteArrayInputStream
import java.util.Random

class TestImageCodec : ImageCodec {

    override fun decode(bytes: ByteArray, maxPixels: Int?): RawImage? {
        // Robolectric's BitmapFactory may accept arbitrary byte data that is not
        // actually an image. Require a recognized file signature before decoding.
        if (!hasSupportedImageHeader(bytes)) return null

        val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
            ?: return null

        val width = bitmap.width
        val height = bitmap.height

        if (maxPixels != null && width.toLong() * height > maxPixels) {
            bitmap.recycle()
            return null
        }

        val argb = IntArray(width * height)
        bitmap.getPixels(argb, 0, width, 0, 0, width, height)
        bitmap.recycle()

        return RawImage(width, height, argb)
    }

    private fun hasSupportedImageHeader(bytes: ByteArray): Boolean {
        fun matches(vararg values: Int): Boolean =
            bytes.size >= values.size && values.indices.all { (bytes[it].toInt() and 0xFF) == values[it] }

        return matches(0xFF, 0xD8, 0xFF) ||
            matches(0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A) ||
            matches(0x47, 0x49, 0x46, 0x38, 0x37, 0x61) ||
            matches(0x47, 0x49, 0x46, 0x38, 0x39, 0x61) ||
            matches(0x42, 0x4D) ||
            (bytes.size >= 12 && matches(0x52, 0x49, 0x46, 0x46) &&
                bytes.copyOfRange(8, 12).contentEquals(byteArrayOf(0x57, 0x45, 0x42, 0x50)))
    }

    override fun encodeJpeg(image: RawImage, quality: Int): ByteArray {
        return TestImages.jpeg(toBitmap(image, false), quality)
    }

    override fun scale(
        image: RawImage,
        newWidth: Int,
        newHeight: Int
    ): RawImage {
        val src = toBitmap(image, true)
        val dst = Bitmap.createScaledBitmap(src, newWidth, newHeight, true)

        val argb = IntArray(newWidth * newHeight)
        dst.getPixels(argb, 0, newWidth, 0, 0, newWidth, newHeight)

        if (dst !== src) dst.recycle()
        src.recycle()

        return RawImage(newWidth, newHeight, argb)
    }

    private fun toBitmap(img: RawImage, alpha: Boolean): Bitmap {
        val bitmap = Bitmap.createBitmap(
            img.width,
            img.height,
            if (alpha) Bitmap.Config.ARGB_8888 else Bitmap.Config.ARGB_8888
        )
        bitmap.setPixels(img.argb, 0, img.width, 0, 0, img.width, img.height)
        return bitmap
    }
}

object TestFonts {
    val provider = FontProvider {
        TestFonts::class.java.getResourceAsStream(
            "/fonts/NotoSansDevanagari-Regular.ttf"
        )
    }
}

object TestImages {

    fun jpeg(img: Bitmap, quality: Int): ByteArray {
        val rgb = Bitmap.createBitmap(
            img.width,
            img.height,
            Bitmap.Config.ARGB_8888
        )
        val canvas = Canvas(rgb)
        canvas.drawColor(Color.WHITE)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        canvas.drawBitmap(img, 0f, 0f, paint)

        val output = ByteArrayOutputStream()
        rgb.compress(
            Bitmap.CompressFormat.JPEG,
            quality.coerceIn(0, 100),
            output
        )
        rgb.recycle()

        return output.toByteArray()
    }

    fun noise(
        w: Int,
        h: Int,
        seed: Long = 1
    ): Bitmap {
        val random = Random(seed)
        val pixels = IntArray(w * h)

        for (i in pixels.indices) {
            pixels[i] = Color.rgb(
                random.nextInt(256),
                random.nextInt(256),
                random.nextInt(256)
            )
        }

        return Bitmap.createBitmap(
            pixels,
            w,
            h,
            Bitmap.Config.ARGB_8888
        )
    }

    fun noiseJpeg(
        w: Int,
        h: Int,
        quality: Int = 95,
        seed: Long = 1
    ): ByteArray {
        val bitmap = noise(w, h, seed)
        return try {
            jpeg(bitmap, quality)
        } finally {
            bitmap.recycle()
        }
    }

    /** Four solid quadrants: TL red, TR green, BL blue, BR yellow. */
    fun quadrants(w: Int, h: Int): Bitmap {
        val bitmap = Bitmap.createBitmap(
            w,
            h,
            Bitmap.Config.ARGB_8888
        )
        val canvas = Canvas(bitmap)
        val paint = Paint()

        paint.color = Color.RED
        canvas.drawRect(0f, 0f, (w / 2).toFloat(), (h / 2).toFloat(), paint)

        paint.color = Color.GREEN
        canvas.drawRect((w / 2).toFloat(), 0f, w.toFloat(), (h / 2).toFloat(), paint)

        paint.color = Color.BLUE
        canvas.drawRect(0f, (h / 2).toFloat(), (w / 2).toFloat(), h.toFloat(), paint)

        paint.color = Color.YELLOW
        canvas.drawRect((w / 2).toFloat(), (h / 2).toFloat(), w.toFloat(), h.toFloat(), paint)

        return bitmap
    }

    fun png(img: Bitmap): ByteArray {
        val output = ByteArrayOutputStream()
        img.compress(Bitmap.CompressFormat.PNG, 100, output)
        return output.toByteArray()
    }

    fun alphaPng(w: Int, h: Int): ByteArray {
        val bitmap = Bitmap.createBitmap(
            w,
            h,
            Bitmap.Config.ARGB_8888
        )
        val pixels = IntArray(w * h)

        for (y in 0 until h) {
            for (x in 0 until w) {
                pixels[y * w + x] =
                    if (x < w / 2) 0x80FF0000.toInt()
                    else 0xFF0000FF.toInt()
            }
        }

        bitmap.setPixels(pixels, 0, w, 0, 0, w, h)
        return try {
            png(bitmap)
        } finally {
            bitmap.recycle()
        }
    }

    /** Inserts an EXIF APP1 segment carrying the requested orientation. */
    fun withExifOrientation(
        jpeg: ByteArray,
        orientation: Int
    ): ByteArray {
        val tiff = byteArrayOf(
            'M'.code.toByte(), 'M'.code.toByte(), 0, 42,
            0, 0, 0, 8,
            0, 1,
            0x01, 0x12, 0, 3, 0, 0, 0, 1,
            0, orientation.toByte(), 0, 0,
            0, 0, 0, 0
        )

        val body = "Exif\u0000\u0000".toByteArray(Charsets.ISO_8859_1) + tiff
        val length = body.size + 2

        val segment = byteArrayOf(
            0xFF.toByte(),
            0xE1.toByte(),
            (length shr 8).toByte(),
            length.toByte()
        ) + body

        return jpeg.copyOfRange(0, 2) +
            segment +
            jpeg.copyOfRange(2, jpeg.size)
    }
}
