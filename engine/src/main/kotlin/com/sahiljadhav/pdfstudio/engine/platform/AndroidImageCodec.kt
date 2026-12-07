package com.sahiljadhav.pdfstudio.engine.platform

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.sahiljadhav.pdfstudio.engine.api.ImageCodec
import com.sahiljadhav.pdfstudio.engine.api.RawImage
import java.io.ByteArrayOutputStream

/** BitmapFactory based [ImageCodec]. JPEG/PNG/WebP/GIF/BMP always; HEIC/AVIF where the device supports them. */
class AndroidImageCodec : ImageCodec {
    override fun decode(bytes: ByteArray, maxPixels: Int?): RawImage? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        if (maxPixels != null) while ((bounds.outWidth.toLong() / sample) * (bounds.outHeight.toLong() / sample) > maxPixels) sample *= 2
        val opts = BitmapFactory.Options().apply { inSampleSize = sample; inPreferredConfig = Bitmap.Config.ARGB_8888 }
        val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts) ?: return null
        return toRaw(bmp)
    }

    override fun encodeJpeg(image: RawImage, quality: Int): ByteArray {
        val bmp = Bitmap.createBitmap(image.argb, image.width, image.height, Bitmap.Config.ARGB_8888)
        try {
            val out = ByteArrayOutputStream()
            bmp.compress(Bitmap.CompressFormat.JPEG, quality.coerceIn(1, 100), out)
            return out.toByteArray()
        } finally {
            bmp.recycle()
        }
    }

    override fun scale(image: RawImage, newWidth: Int, newHeight: Int): RawImage {
        val src = Bitmap.createBitmap(image.argb, image.width, image.height, Bitmap.Config.ARGB_8888)
        val dst = Bitmap.createScaledBitmap(src, newWidth.coerceAtLeast(1), newHeight.coerceAtLeast(1), true)
        if (dst !== src) src.recycle()
        return toRaw(dst)
    }

    private fun toRaw(bmp: Bitmap): RawImage {
        val px = IntArray(bmp.width * bmp.height)
        bmp.getPixels(px, 0, bmp.width, 0, 0, bmp.width, bmp.height)
        val r = RawImage(bmp.width, bmp.height, px)
        bmp.recycle()
        return r
    }
}

/** Bitmap helpers shared by the app layer. */
fun RawImage.toBitmap(): Bitmap = Bitmap.createBitmap(argb, width, height, Bitmap.Config.ARGB_8888)
fun Bitmap.toRawImage(): RawImage {
    val px = IntArray(width * height)
    getPixels(px, 0, width, 0, 0, width, height)
    return RawImage(width, height, px)
}
