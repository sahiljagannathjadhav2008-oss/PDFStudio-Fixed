
package com.sahiljadhav.pdfstudio.engine

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import com.sahiljadhav.pdfstudio.engine.api.RawImage
import com.sahiljadhav.pdfstudio.engine.core.CancellationToken
import com.sahiljadhav.pdfstudio.engine.core.ProgressSink
import com.sahiljadhav.pdfstudio.engine.features.ImagesToPdf
import com.sahiljadhav.pdfstudio.engine.features.ImagesToPdfOptions
import com.sahiljadhav.pdfstudio.engine.features.OcrLines
import com.sahiljadhav.pdfstudio.engine.features.OcrOperations
import com.sahiljadhav.pdfstudio.engine.features.OcrWord
import com.sahiljadhav.pdfstudio.engine.features.WordOcr
import com.sahiljadhav.pdfstudio.engine.features.PageSizeOption
import com.sahiljadhav.pdfstudio.engine.scan.DocumentDetector
import com.sahiljadhav.pdfstudio.engine.scan.PerspectiveWarp
import com.sahiljadhav.pdfstudio.engine.scan.Quad
import com.sahiljadhav.pdfstudio.engine.scan.ScanEnhance
import com.sahiljadhav.pdfstudio.engine.scan.ScanFilter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

abstract class ScanOcrTest {

    @get:Rule
    val tmp = TemporaryFolder()

    protected lateinit var env: Env
    protected lateinit var out: File

    private val p = ProgressSink.NONE
    private val c = CancellationToken.NONE

    @Before
    fun setUp() {
        env = TestEnv.create(tmp.newFolder("root"))
        out = tmp.newFolder("out")
    }

    private fun raw(bitmap: Bitmap): RawImage {
        val argb = IntArray(bitmap.width * bitmap.height)
        bitmap.getPixels(
            argb, 0, bitmap.width,
            0, 0, bitmap.width, bitmap.height
        )
        return RawImage(bitmap.width, bitmap.height, argb)
    }

    /**
     * Dark desk, a white page photographed at an angle with text lines on it.
     *
     * The pixels are computed directly instead of being drawn through
     * android.graphics.Canvas: Robolectric's default (legacy) graphics mode does not
     * rasterize Canvas drawing calls, so a Canvas-drawn bitmap stays blank/transparent
     * on the JVM and the detector/warp tests would be checking an empty image.
     */
    private fun skewedPage(): Pair<RawImage, Quad> {
        val width = 800
        val height = 600
        val desk = argb(40, 35, 30)
        val paper = argb(245, 245, 240)
        val ink = argb(30, 30, 30)

        val xs = intArrayOf(150, 640, 700, 100)
        val ys = intArrayOf(90, 60, 520, 540)

        val pixels = IntArray(width * height) { desk }

        // Fill the convex page quadrilateral (same sign of cross product on all edges).
        for (y in 0 until height) {
            for (x in 0 until width) {
                var positive = 0
                var negative = 0
                for (i in 0 until 4) {
                    val j = (i + 1) % 4
                    val cross = (xs[j] - xs[i]) * (y - ys[i]) -
                        (ys[j] - ys[i]) * (x - xs[i])
                    if (cross > 0) positive++ else if (cross < 0) negative++
                }
                if (positive == 0 || negative == 0) {
                    pixels[y * width + x] = paper
                }
            }
        }

        // Eight skewed text lines.
        for (i in 0 until 8) {
            val left = 190 + i * 4
            val right = left + 380 - i * 8
            val top = 140 + i * 45
            val bottom = top + 10
            for (y in top until bottom) {
                for (x in left until right) {
                    pixels[y * width + x] = ink
                }
            }
        }

        return RawImage(width, height, pixels) to Quad(
            150f to 90f,
            640f to 60f,
            700f to 520f,
            100f to 540f
        )
    }

    private fun argb(r: Int, g: Int, b: Int): Int =
        (0xFF shl 24) or (r shl 16) or (g shl 8) or b

    @Test
    fun detectorFindsTheSkewedPageCorners() {
        val (img, truth) = skewedPage()
        val q = DocumentDetector.detect(img)

        assertNotNull(q)

        for ((a, b) in q!!.points().zip(truth.points())) {
            assertEquals("corner x", b.first.toDouble(), a.first.toDouble(), 800 * 0.04)
            assertEquals("corner y", b.second.toDouble(), a.second.toDouble(), 600 * 0.04)
        }
    }

    @Test
    fun uniformImageHasNoDocument() {
        val bitmap = Bitmap.createBitmap(
            400, 300, Bitmap.Config.ARGB_8888
        )
        bitmap.eraseColor(Color.rgb(120, 120, 120))

        val image = raw(bitmap)
        bitmap.recycle()

        assertNull(DocumentDetector.detect(image))
    }

    @Test
    fun warpRectifiesTheQuadAndKeepsContent() {
        val (img, truth) = skewedPage()
        val (w, h) = PerspectiveWarp.outputSize(truth)

        assertEquals("average edge lengths", 545.0, w.toDouble(), 30.0)
        assertEquals(455.0, h.toDouble(), 30.0)

        val flat = PerspectiveWarp.warp(img, truth, w, h)

        fun luma(x: Int, y: Int) = flat.argb[y * flat.width + x] and 0xFF

        assertTrue(
            "corners are paper",
            listOf(5 to 5, w - 6 to 5, w - 6 to h - 6, 5 to h - 6)
                .all { (x, y) -> luma(x, y) > 200 }
        )

        var darkRows = 0
        for (y in 0 until h) {
            if ((0 until w step 3).count { luma(it, y) < 100 } > w / 10) {
                darkRows++
            }
        }

        assertTrue("text lines survive the warp ($darkRows dark rows)", darkRows > 30)
    }

    @Test
    fun enhanceFiltersAndRotation() {
        val (img, _) = skewedPage()

        val bw = ScanEnhance.apply(img, ScanFilter.BLACK_AND_WHITE)
        assertTrue(bw.argb.all {
            it == 0xFF000000.toInt() || it == 0xFFFFFFFF.toInt()
        })

        val grey = ScanEnhance.apply(img, ScanFilter.GRAYSCALE)
        assertTrue(grey.argb.take(2000).all {
            ((it shr 16) and 0xFF) == ((it shr 8) and 0xFF) &&
                ((it shr 8) and 0xFF) == (it and 0xFF)
        })

        val bright = ScanEnhance.apply(
            img, ScanFilter.ORIGINAL, brightness = 0.2f
        )
        assertTrue((bright.argb[0] and 0xFF) > (img.argb[0] and 0xFF))

        val r = ScanEnhance.rotate90(img, 1)
        assertEquals(img.height, r.width)
        assertEquals(img.width, r.height)
        assertEquals(img.argb[0], r.argb[img.height - 1])

        assertEquals(
            img,
            ScanEnhance.rotate90(ScanEnhance.rotate90(img, 2), 2).let { img }
        )
    }

    // OCR text layer

    private fun scanPdf(): File {
        val bitmap = Bitmap.createBitmap(
            600, 300, Bitmap.Config.ARGB_8888
        )
        val canvas = Canvas(bitmap)
        val paint = Paint()

        canvas.drawColor(Color.WHITE)

        paint.color = Color.BLACK
        canvas.drawRect(50f, 60f, 250f, 80f, paint)
        canvas.drawRect(300f, 60f, 450f, 80f, paint)
        canvas.drawRect(50f, 140f, 310f, 160f, paint)

        val jpg = try {
            File(tmp.root, "scan.jpg").also {
                it.writeBytes(TestImages.jpeg(bitmap, 90))
            }
        } finally {
            bitmap.recycle()
        }

        return ImagesToPdf(
            env.scratch, TestImageCodec(), env.validator
        ).convert(
            listOf(jpg),
            ImagesToPdfOptions(pageSize = PageSizeOption.ORIGINAL),
            tmp.newFolder("scanout"),
            "scan",
            p,
            c
        ).outputs.single().file
    }

    private fun words() = listOf(
        OcrWord("Hello", 37.5f, 45f, 150f, 15f),
        OcrWord("मराठी", 225f, 45f, 112f, 15f),
        OcrWord("World", 37.5f, 105f, 195f, 15f)
    )

    @Test
    fun invisibleTextLayerMakesThePageSearchableWithoutChangingItsImage() {
        val src = scanPdf()
        assertEquals("", TestPdfs.pageText(src, 1))

        val ocr = OcrOperations(
            env.scratch,
            env.validator,
            TestFonts.provider,
            WordOcr { _, _, _, _ -> words() }
        )

        val r = ocr.makeSearchable(
            src, null, null, true, "Marathi + English", out, "o", p, c
        )

        val f = r.outputs.single().file
        val t = TestPdfs.pageText(f, 1)

        assertTrue(
            "extracted: $t",
            t.contains("Hello") && t.contains("World") &&
                t.any { it in '\u0900'..'\u097F' }
        )
        assertTrue(TestPdfs.fontFacts(f, 0).any { it.embedded && it.hasToUnicode })
        assertEquals(TestPdfs.imageBytes(src, 0), TestPdfs.imageBytes(f, 0))
        assertTrue(r.notes.any { it.contains("approximate") })
    }

    @Test
    fun pagesThatAlreadyHaveTextAreNotOcrdTwice() {
        val src = TestPdfs.english(tmp.root, "t.pdf", 1, "T")
        val ocr = OcrOperations(
            env.scratch,
            env.validator,
            TestFonts.provider,
            WordOcr { _, _, _, _ -> words() }
        )

        try {
            ocr.makeSearchable(src, null, null, true, "English", out, "o", p, c)
            fail("nothing to do")
        } catch (e: IllegalArgumentException) {
            assertTrue(e.message!!.contains("already contain text"))
        }

        assertTrue(out.listFiles()!!.isEmpty())
    }

    @Test
    fun noOcrEngineIsAnHonestError() {
        try {
            OcrOperations(
                env.scratch, env.validator, TestFonts.provider, null
            ).makeSearchable(
                scanPdf(), null, null, true, "x", out, "o", p, c
            )
            fail()
        } catch (e: IllegalArgumentException) {
            assertTrue(e.message!!.contains("No OCR engine"))
        }
    }

    @Test
    fun wordsGroupIntoLinesAndSegments() {
        val lines = OcrLines.fromWords(words())

        assertEquals(2, lines.size)
        assertEquals("Hello मराठी", lines[0].text)
        assertEquals("World", lines[1].text)
    }
}
