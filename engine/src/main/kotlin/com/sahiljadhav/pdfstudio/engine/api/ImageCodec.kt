package com.sahiljadhav.pdfstudio.engine.api

/** Platform-neutral raster. [argb] is row-major, one Int per pixel (0xAARRGGBB). */
class RawImage(val width: Int, val height: Int, val argb: IntArray) {
    init {
        require(width > 0 && height > 0 && argb.size == width * height) { "Bad raster size" }
    }
}

/**
 * Image decoding/encoding/resampling abstraction. Android implements it with BitmapFactory;
 * unit tests on a desktop JVM use javax.imageio. PDF logic never touches android.graphics directly.
 */
interface ImageCodec {
    /** Decodes [bytes]; if [maxPixels] is set the result may be sub-sampled to stay within roughly that many pixels. */
    fun decode(bytes: ByteArray, maxPixels: Int? = null): RawImage?
    fun encodeJpeg(image: RawImage, quality: Int): ByteArray
    fun scale(image: RawImage, newWidth: Int, newHeight: Int): RawImage
}
