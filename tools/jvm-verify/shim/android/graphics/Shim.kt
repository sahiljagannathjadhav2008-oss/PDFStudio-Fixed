// Desktop-JVM stand-ins for the few android.graphics classes the shared engine tests use.
// Backed by java.awt so Canvas drawing really rasterises (unlike Robolectric legacy graphics). Dev-time only, never shipped.
package android.graphics

import java.awt.AlphaComposite
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.OutputStream
import javax.imageio.IIOImage
import javax.imageio.ImageIO
import javax.imageio.ImageWriteParam

object Color {
    const val BLACK = 0xFF000000.toInt(); const val WHITE = 0xFFFFFFFF.toInt()
    const val RED = 0xFFFF0000.toInt(); const val GREEN = 0xFF00FF00.toInt()
    const val BLUE = 0xFF0000FF.toInt(); const val YELLOW = 0xFFFFFF00.toInt()
    const val GRAY = 0xFF888888.toInt(); const val TRANSPARENT = 0
    @JvmStatic fun rgb(r: Int, g: Int, b: Int) = (0xFF shl 24) or ((r and 255) shl 16) or ((g and 255) shl 8) or (b and 255)
    @JvmStatic fun argb(a: Int, r: Int, g: Int, b: Int) = ((a and 255) shl 24) or ((r and 255) shl 16) or ((g and 255) shl 8) or (b and 255)
    @JvmStatic fun alpha(c: Int) = c ushr 24
    @JvmStatic fun red(c: Int) = (c shr 16) and 255
    @JvmStatic fun green(c: Int) = (c shr 8) and 255
    @JvmStatic fun blue(c: Int) = c and 255
}

class Paint(var flags: Int = 0) {
    var color: Int = Color.BLACK
    companion object { const val ANTI_ALIAS_FLAG = 1 }
}

class Bitmap internal constructor(internal val img: BufferedImage) {
    enum class Config { ARGB_8888, RGB_565, ALPHA_8 }
    enum class CompressFormat { JPEG, PNG, WEBP }
    val width: Int get() = img.width
    val height: Int get() = img.height
    fun getPixel(x: Int, y: Int) = img.getRGB(x, y)
    fun setPixel(x: Int, y: Int, c: Int) = img.setRGB(x, y, c)
    fun getPixels(out: IntArray, offset: Int, stride: Int, x: Int, y: Int, w: Int, h: Int) {
        for (j in 0 until h) for (i in 0 until w) out[offset + j * stride + i] = img.getRGB(x + i, y + j)
    }
    fun setPixels(px: IntArray, offset: Int, stride: Int, x: Int, y: Int, w: Int, h: Int) {
        for (j in 0 until h) for (i in 0 until w) img.setRGB(x + i, y + j, px[offset + j * stride + i])
    }
    fun eraseColor(c: Int) { for (y in 0 until height) for (x in 0 until width) img.setRGB(x, y, c) }
    fun recycle() {}
    fun compress(format: CompressFormat, quality: Int, out: OutputStream): Boolean {
        return when (format) {
            CompressFormat.PNG -> ImageIO.write(img, "png", out)
            else -> {
                val rgb = BufferedImage(width, height, BufferedImage.TYPE_INT_RGB)
                rgb.createGraphics().apply { color = java.awt.Color.WHITE; fillRect(0, 0, width, height); drawImage(img, 0, 0, null); dispose() }
                val w = ImageIO.getImageWritersByFormatName("jpeg").next()
                val p = w.defaultWriteParam.apply { compressionMode = ImageWriteParam.MODE_EXPLICIT; compressionQuality = quality / 100f }
                val ios = ImageIO.createImageOutputStream(out)
                w.output = ios; w.write(null, IIOImage(rgb, null, null), p); ios.flush(); w.dispose(); true
            }
        }
    }
    companion object {
        @JvmStatic fun createBitmap(w: Int, h: Int, c: Config) = Bitmap(BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB))
        @JvmStatic fun createBitmap(px: IntArray, w: Int, h: Int, c: Config) =
            Bitmap(BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB)).also { it.setPixels(px, 0, w, 0, 0, w, h) }
        @JvmStatic fun createScaledBitmap(src: Bitmap, w: Int, h: Int, filter: Boolean): Bitmap {
            val d = BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB)
            d.createGraphics().apply {
                if (filter) setRenderingHint(java.awt.RenderingHints.KEY_INTERPOLATION, java.awt.RenderingHints.VALUE_INTERPOLATION_BILINEAR)
                drawImage(src.img, 0, 0, w, h, null); dispose()
            }
            return Bitmap(d)
        }
    }
}

object BitmapFactory {
    @JvmStatic fun decodeByteArray(b: ByteArray, off: Int, len: Int): Bitmap? {
        val src = ImageIO.read(ByteArrayInputStream(b, off, len)) ?: return null
        val d = BufferedImage(src.width, src.height, BufferedImage.TYPE_INT_ARGB)
        d.createGraphics().apply { drawImage(src, 0, 0, null); dispose() }
        return Bitmap(d)
    }
}

class Canvas(private val bmp: Bitmap) {
    private fun g() = bmp.img.createGraphics()
    fun drawColor(c: Int) { g().apply { composite = AlphaComposite.Src; color = java.awt.Color(c, true); fillRect(0, 0, bmp.width, bmp.height); dispose() } }
    fun drawRect(l: Float, t: Float, r: Float, b: Float, p: Paint) {
        g().apply { color = java.awt.Color(p.color, true); fillRect(Math.round(l), Math.round(t), Math.round(r - l), Math.round(b - t)); dispose() }
    }
    fun drawBitmap(src: Bitmap, x: Float, y: Float, p: Paint?) { g().apply { drawImage(src.img, Math.round(x), Math.round(y), null); dispose() } }
}
