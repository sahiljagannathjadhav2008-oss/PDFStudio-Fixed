
package com.sahiljadhav.pdfstudio.engine

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import com.sahiljadhav.pdfstudio.engine.api.CompressionLevel
import com.sahiljadhav.pdfstudio.engine.core.CancellationToken
import com.sahiljadhav.pdfstudio.engine.core.ProgressSink
import com.sahiljadhav.pdfstudio.engine.features.CropOptions
import com.sahiljadhav.pdfstudio.engine.features.CropSpec
import com.sahiljadhav.pdfstudio.engine.features.HAlign
import com.sahiljadhav.pdfstudio.engine.features.ImagesToPdf
import com.sahiljadhav.pdfstudio.engine.features.ImagesToPdfOptions
import com.sahiljadhav.pdfstudio.engine.features.Numerals
import com.sahiljadhav.pdfstudio.engine.features.OptimizeOperations
import com.sahiljadhav.pdfstudio.engine.features.OrientationOption
import com.sahiljadhav.pdfstudio.engine.features.PageNumberOptions
import com.sahiljadhav.pdfstudio.engine.features.PageSizeOption
import com.sahiljadhav.pdfstudio.engine.features.StampOperations
import com.sahiljadhav.pdfstudio.engine.features.VPos
import com.sahiljadhav.pdfstudio.engine.features.WatermarkContent
import com.sahiljadhav.pdfstudio.engine.features.WatermarkOptions
import com.sahiljadhav.pdfstudio.engine.features.WatermarkPosition
import com.sahiljadhav.pdfstudio.engine.pdfutil.ImageQuality
import com.sahiljadhav.pdfstudio.engine.pdfutil.JpegReader
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.graphics.image.PDImageXObject
import com.tom_roush.pdfbox.text.PDFTextStripper
import com.tom_roush.pdfbox.text.TextPosition
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

abstract class Round2Test {
    @get:Rule val tmp = TemporaryFolder()
    private lateinit var env: Env
    private lateinit var out: File
    private val p = ProgressSink.NONE
    private val c = CancellationToken.NONE
    private val codec = TestImageCodec()
    private lateinit var images: ImagesToPdf
    private lateinit var stamps: StampOperations
    private lateinit var optimize: OptimizeOperations

    @Before fun setUp() {
        env = TestEnv.create(tmp.newFolder("root"))
        out = tmp.newFolder("out")
        images = ImagesToPdf(env.scratch, codec, env.validator)
        stamps = StampOperations(env.scratch, env.validator, TestFonts.provider, codec)
        optimize = OptimizeOperations(env.scratch, codec, env.validator)
    }

    private fun img(name: String, bytes: ByteArray) =
        File(tmp.root, name).also { it.writeBytes(bytes) }

    // ---------------------------------------------------------------- JPG to PDF

    @Test fun jpegIsEmbeddedByteForByteWithoutRecompression() {
        val jpg = TestImages.noiseJpeg(300, 200, 90)
        val r = images.convert(
            listOf(img("a.jpg", jpg)),
            ImagesToPdfOptions(), out, "x", p, c
        )
        val f = r.outputs.single().file
        PDDocument.load(f).use { doc ->
            val res = doc.getPage(0).resources
            val x = res.getXObject(res.xObjectNames.first()) as PDImageXObject
            assertEquals(COSName.DCT_DECODE, x.stream.filters.single())
            assertTrue(
                jpg.contentEquals(
                    x.cosObject.createRawInputStream().use { it.readBytes() }
                )
            )
        }
    }

    @Test fun pageSizeAndAutoOrientation() {
        val portrait = img("p.jpg", TestImages.noiseJpeg(200, 400))
        val landscape = img("l.jpg", TestImages.noiseJpeg(400, 200))
        val png = img("a.png", TestImages.alphaPng(120, 90))
        val f = images.convert(
            listOf(portrait, landscape, png),
            ImagesToPdfOptions(orientation = OrientationOption.AUTO),
            out, "x", p, c
        ).outputs.single().file

        val s = TestPdfs.sizes(f)
        assertEquals(PDRectangle.A4.width, s[0].first, 0.5f)
        assertEquals(PDRectangle.A4.height, s[0].second, 0.5f)
        assertEquals(PDRectangle.A4.height, s[1].first, 0.5f)
        assertEquals(
            PDRectangle.A4.width,
            s[2].second.coerceAtMost(s[2].first).let { s[2].second },
            0.5f
        )

        PDDocument.load(f).use { doc ->
            val res = doc.getPage(2).resources
            val x = res.getXObject(res.xObjectNames.first()) as PDImageXObject
            assertNotNull(
                "transparent PNG must keep an SMask",
                x.cosObject.getDictionaryObject(COSName.SMASK)
            )
        }
    }

    @Test fun originalSizeUses96DpiWhenNoDensity() {
        val f = images.convert(
            listOf(img("a.jpg", TestImages.noiseJpeg(480, 240))),
            ImagesToPdfOptions(pageSize = PageSizeOption.ORIGINAL),
            out, "x", p, c
        ).outputs.single().file

        assertEquals(360f, TestPdfs.sizes(f)[0].first, 0.5f)
        assertEquals(180f, TestPdfs.sizes(f)[0].second, 0.5f)
    }

    @Test fun lowerQualityReallyShrinksAndKeepsPageCount() {
        val jpg = img("n.jpg", TestImages.noiseJpeg(900, 900, 95))
        val orig = images.convert(
            listOf(jpg), ImagesToPdfOptions(), out, "orig", p, c
        ).outputs.single()
        val med = images.convert(
            listOf(jpg),
            ImagesToPdfOptions(quality = ImageQuality.MEDIUM),
            out, "med", p, c
        ).outputs.single()

        assertTrue(med.sizeBytes < orig.sizeBytes * 0.8)
        assertEquals(1, med.pageCount)
    }

    @Test fun exifOrientationSwapsDisplayAxes() {
        val bytes = TestImages.withExifOrientation(
            TestImages.noiseJpeg(400, 200), 6
        )
        val info = JpegReader.parse(bytes)!!
        assertEquals(6, info.orientation)
        assertEquals(400, info.width)

        val f = images.convert(
            listOf(img("o.jpg", bytes)),
            ImagesToPdfOptions(orientation = OrientationOption.AUTO),
            out, "x", p, c
        ).outputs.single().file

        assertEquals(PDRectangle.A4.width, TestPdfs.sizes(f)[0].first, 0.5f)
    }

    @Test fun undecodableImageGivesReadableError() {
        try {
            images.convert(
                listOf(img("bad.png", ByteArray(100) { 7 })),
                ImagesToPdfOptions(), out, "x", p, c
            )
            fail("expected failure")
        } catch (e: IllegalArgumentException) {
            assertTrue(e.message!!.contains("bad.png"))
        }
        assertTrue(out.listFiles()!!.isEmpty())
    }

    // ---------------------------------------------------------------- text position helper

    private class Pos(
        val text: String,
        val x: Float,
        val y: Float,
        val dir: Float,
        val pageW: Float,
        val pageH: Float
    )

    private fun positions(file: File, pageIndex: Int): List<Pos> {
        val res = ArrayList<Pos>()
        PDDocument.load(file).use { doc ->
            val s = object : PDFTextStripper() {
                override fun writeString(
                    text: String,
                    textPositions: MutableList<TextPosition>
                ) {
                    for (t in textPositions) {
                        res.add(
                            Pos(
                                t.unicode, t.xDirAdj, t.yDirAdj,
                                t.dir, t.pageWidth, t.pageHeight
                            )
                        )
                    }
                }
            }
            s.startPage = pageIndex + 1
            s.endPage = pageIndex + 1
            s.getText(doc)
        }
        return res
    }

    private fun mixedRotationDoc(): File {
        val f = File(tmp.root, "rot.pdf")
        PDDocument().use { doc ->
            for (rot in listOf(0, 90, 180, 270)) {
                val page = PDPage(PDRectangle.A4)
                page.rotation = rot
                doc.addPage(page)
                PDPageContentStream(doc, page).use { cs ->
                    cs.beginText()
                    cs.setFont(
                        com.tom_roush.pdfbox.pdmodel.font.PDType1Font.HELVETICA,
                        12f
                    )
                    cs.newLineAtOffset(100f, 700f)
                    cs.showText("BODY-$rot")
                    cs.endText()
                }
            }
            doc.save(f)
        }
        return f
    }

    // ---------------------------------------------------------------- watermark

    @Test fun watermarkOnlyOnSelectedPagesAndOriginalTextIntact() {
        val src = TestPdfs.english(tmp.root, "s.pdf", 4, "S")
        val f = stamps.watermark(
            src,
            WatermarkOptions(
                WatermarkContent.Text("CONFIDENTIAL"),
                pages = "2-3"
            ),
            out, "w", p, c
        ).outputs.single().file

        assertTrue(TestPdfs.pageText(f, 2).contains("CONFIDENTIAL"))
        assertTrue(TestPdfs.pageText(f, 3).contains("CONFIDENTIAL"))
        assertFalse(TestPdfs.pageText(f, 1).contains("CONFIDENTIAL"))
        assertFalse(TestPdfs.pageText(f, 4).contains("CONFIDENTIAL"))
        assertTrue(TestPdfs.pageText(f, 2).contains("S-P2"))

        PDDocument.load(f).use { doc ->
            val gs = doc.getPage(1).resources.extGStateNames.map {
                doc.getPage(1).resources.getExtGState(it)
            }
            assertTrue(
                gs.any {
                    Math.abs((it.nonStrokingAlphaConstant ?: 1f) - 0.3f) < 0.001f
                }
            )
        }
    }

    /** Geometry (upright + centred on rotated pages) is verified by rendering in tools/jvm-verify/extra/RenderChecksTest. */
    @Test fun watermarkAppearsOnEveryRotatedPage() {
        val f = stamps.watermark(
            mixedRotationDoc(),
            WatermarkOptions(
                WatermarkContent.Text("WM", fontSize = 60f),
                rotationDeg = 0f
            ),
            out, "w", p, c
        ).outputs.single().file

        for (i in 0 until 4) {
            assertEquals(
                "page ${i + 1} should have both watermark letters",
                2,
                positions(f, i).count { it.text == "W" || it.text == "M" }
            )
            assertTrue(
                TestPdfs.pageText(f, i + 1)
                    .contains("BODY-${listOf(0, 90, 180, 270)[i]}")
            )
        }
    }

    @Test fun devanagariWatermarkStaysRealTextWithEmbeddedFont() {
        val src = TestPdfs.english(tmp.root, "s.pdf", 1, "S")
        val r = stamps.watermark(
            src,
            WatermarkOptions(WatermarkContent.Text("गोपनीय CONFIDENTIAL")),
            out, "w", p, c
        )
        val f = r.outputs.single().file
        val t = TestPdfs.pageText(f, 1)

        assertTrue("Latin part extracts", t.contains("CONFIDENTIAL"))
        assertTrue("Devanagari part extracts", t.any { it in '\u0900'..'\u097F' })
        assertTrue(
            TestPdfs.fontFacts(f, 0).any {
                it.embedded && it.hasToUnicode && it.fontFileBytes > 0
            }
        )
    }

    @Test fun imageWatermarkAddsImageXObject() {
        val src = TestPdfs.english(tmp.root, "s.pdf", 2, "S")
        val f = stamps.watermark(
            src,
            WatermarkOptions(
                WatermarkContent.Image(TestImages.alphaPng(80, 40), 0.3f),
                rotationDeg = 0f,
                position = WatermarkPosition.BOTTOM_RIGHT
            ),
            out, "w", p, c
        ).outputs.single().file

        assertEquals(1, TestPdfs.imageBytes(f, 0).size)
        assertEquals(1, TestPdfs.imageBytes(f, 1).size)
    }

    @Test fun tiledWatermarkAndBehindContentWork() {
        val src = TestPdfs.english(tmp.root, "s.pdf", 1, "S")
        val f = stamps.watermark(
            src,
            WatermarkOptions(
                WatermarkContent.Text("DRAFT", fontSize = 30f),
                position = WatermarkPosition.TILED,
                behindContent = true
            ),
            out, "w", p, c
        ).outputs.single().file

        assertTrue(positions(f, 0).count { it.text == "D" } > 4)
        assertTrue(TestPdfs.pageText(f, 1).contains("S-P1"))
    }

    // ---------------------------------------------------------------- page numbers

    @Test fun pageNumbersWithStartPrefixSuffixAndSelection() {
        val src = TestPdfs.english(tmp.root, "s.pdf", 5, "S")
        val f = stamps.pageNumbers(
            src,
            PageNumberOptions(
                startNumber = 10,
                prefix = "Page ",
                suffix = " of {total}",
                pages = "2-4"
            ),
            out, "n", p, c
        ).outputs.single().file

        assertTrue(TestPdfs.pageText(f, 2).contains("Page10of5"))
        assertTrue(TestPdfs.pageText(f, 3).contains("Page11of5"))
        assertTrue(TestPdfs.pageText(f, 4).contains("Page12of5"))
        assertFalse(TestPdfs.pageText(f, 1).contains("Page"))
        assertFalse(TestPdfs.pageText(f, 5).contains("Page"))
    }

    @Test fun pageNumbersAppearOnEveryRotatedPage() {
        val f = stamps.pageNumbers(
            mixedRotationDoc(),
            PageNumberOptions(vertical = VPos.BOTTOM, horizontal = HAlign.RIGHT),
            out, "n", p, c
        ).outputs.single().file

        for (i in 0 until 4) {
            assertEquals(
                1,
                positions(f, i).count { it.text == (i + 1).toString() }
            )
        }
    }

    @Test fun devanagariNumeralsAreRealUnicodeText() {
        val src = TestPdfs.english(tmp.root, "s.pdf", 2, "S")
        val f = stamps.pageNumbers(
            src,
            PageNumberOptions(numerals = Numerals.DEVANAGARI, startNumber = 12),
            out, "n", p, c
        ).outputs.single().file

        val t = TestPdfs.pageText(f, 1)
        assertTrue(t.contains("१२"))
        assertTrue(TestPdfs.fontFacts(f, 0).any { it.embedded && it.hasToUnicode })
    }

    // ---------------------------------------------------------------- crop

    private fun userRect(file: File, pageIndex: Int) =
        PDDocument.load(file).use {
            it.getPage(pageIndex).cropBox.let { b ->
                floatArrayOf(
                    b.lowerLeftX, b.lowerLeftY,
                    b.upperRightX, b.upperRightY
                )
            }
        }

    @Test fun cropFractionsMapCorrectlyForEveryRotation() {
        val f = stamps.crop(
            mixedRotationDoc(),
            CropOptions(CropSpec.Fractions(0.1f, 0.2f, 0.9f, 0.8f)),
            out, "c", p, c
        ).outputs.single().file

        val w = 595.27563f
        val h = 841.8898f
        fun near(a: Float, b: Float) = assertEquals(b, a, 0.6f)

        // rotation 0: viewer == user
        userRect(f, 0).let {
            near(it[0], 0.1f * w)
            near(it[2], 0.9f * w)
            near(it[1], 0.2f * h)
            near(it[3], 0.8f * h)
        }

        // rotation 90: viewer is h x w; user x = w - y', user y = x'
        userRect(f, 1).let {
            val vw = h
            val vh = w
            val x0 = 0.1f * vw
            val x1 = 0.9f * vw
            val y0 = (1 - 0.8f) * vh
            val y1 = (1 - 0.2f) * vh
            near(it[0], w - y1)
            near(it[2], w - y0)
            near(it[1], x0)
            near(it[3], x1)
        }

        // rotation 180: user x = w - x', user y = h - y'
        userRect(f, 2).let {
            val x0 = 0.1f * w
            val x1 = 0.9f * w
            val y0 = (1 - 0.8f) * h
            val y1 = (1 - 0.2f) * h
            near(it[0], w - x1)
            near(it[2], w - x0)
            near(it[1], h - y1)
            near(it[3], h - y0)
        }

        // rotation 270: user x = y', user y = h - x'
        userRect(f, 3).let {
            val vw = h
            val vh = w
            val x0 = 0.1f * vw
            val x1 = 0.9f * vw
            val y0 = (1 - 0.8f) * vh
            val y1 = (1 - 0.2f) * vh
            near(it[0], y0)
            near(it[2], y1)
            near(it[1], h - x1)
            near(it[3], h - x0)
        }

        assertTrue(TestPdfs.pageText(f, 1).contains("BODY-0"))
    }

    @Test fun cropMarginsAspectAndSelection() {
        val src = TestPdfs.english(
            tmp.root, "s.pdf", 3, "S", size = PDRectangle.LETTER
        )
        val m = stamps.crop(
            src,
            CropOptions(CropSpec.Margins(10f, 20f, 30f, 40f), pages = "2"),
            out, "m", p, c
        ).outputs.single().file

        assertEquals(PDRectangle.LETTER.width, userRect(m, 0)[2], 0.1f)
        userRect(m, 1).let {
            assertEquals(10f, it[0], 0.1f)
            assertEquals(40f, it[1], 0.1f)
            assertEquals(PDRectangle.LETTER.width - 30f, it[2], 0.1f)
            assertEquals(PDRectangle.LETTER.height - 20f, it[3], 0.1f)
        }

        val a = stamps.crop(
            src,
            CropOptions(CropSpec.Aspect(210f, 297f)),
            out, "a", p, c
        ).outputs.single().file

        userRect(a, 0).let {
            assertEquals(
                210f / 297f,
                (it[2] - it[0]) / (it[3] - it[1]),
                0.01f
            )
        }
    }

    @Test fun cropTooSmallIsRejectedWithoutOutput() {
        val src = TestPdfs.english(tmp.root, "s.pdf", 1, "S")
        try {
            stamps.crop(
                src,
                CropOptions(CropSpec.Fractions(0.5f, 0.5f, 0.505f, 0.505f)),
                out, "c", p, c
            )
            fail("expected rejection")
        } catch (e: IllegalArgumentException) {
            assertTrue(out.listFiles()!!.isEmpty())
        }
    }

    // ---------------------------------------------------------------- compress

    private fun docWithImages(
        name: String,
        vararg jpgs: ByteArray,
        displayPt: Float = 200f
    ): File {
        val f = File(tmp.root, name)
        PDDocument().use { doc ->
            for ((i, b) in jpgs.withIndex()) {
                val page = PDPage(PDRectangle.A4)
                doc.addPage(page)
                val emb = com.sahiljadhav.pdfstudio.engine.pdfutil.ImageEmbedder(
                    doc, null
                ).embed(b, ImageQuality.ORIGINAL)

                PDPageContentStream(doc, page).use { cs ->
                    cs.beginText()
                    cs.setFont(
                        com.tom_roush.pdfbox.pdmodel.font.PDType1Font.HELVETICA,
                        12f
                    )
                    cs.newLineAtOffset(50f, 780f)
                    cs.showText("DOC-P${i + 1}")
                    cs.endText()
                    cs.drawImage(emb.xobject, 50f, 400f, displayPt, displayPt)
                }
            }
            doc.save(f)
        }
        return f
    }

    @Test fun oversizedJpegIsDownsampledAndReencoded() {
        val src = docWithImages(
            "big.pdf", TestImages.noiseJpeg(1600, 1600, 95)
        )
        val o = optimize.compress(
            src, CompressionLevel.RECOMMENDED, out, "big", p, c
        )

        assertTrue(o.report.produced)
        assertTrue(
            "expected a large reduction, got ${o.report.percentSmaller}%",
            o.report.percentSmaller > 60
        )
        assertEquals(1, o.report.imagesDownscaled)

        val f = o.result.outputs.single().file
        PDDocument.load(f).use { doc ->
            val res = doc.getPage(0).resources
            val x = res.getXObject(res.xObjectNames.first()) as PDImageXObject
            assertTrue("image should be near 144 dpi (<= 450px)", x.width < 450)
        }

        assertTrue(TestPdfs.pageText(f, 1).contains("DOC-P1"))
        assertTrue(o.result.outputs.single().label.contains("% smaller"))
    }

    @Test fun extremeIsSmallerThanHighQuality() {
        val src = docWithImages(
            "lvl.pdf", TestImages.noiseJpeg(1200, 1200, 95)
        )
        val ex = optimize.compress(
            src, CompressionLevel.EXTREME, out, "e", p, c
        ).report
        val hi = optimize.compress(
            src, CompressionLevel.HIGH_QUALITY, out, "h", p, c
        ).report

        assertTrue(ex.produced && hi.produced)
        assertTrue(ex.outputBytes < hi.outputBytes)
    }

    @Test fun duplicateImagesAreMerged() {
        val same = TestImages.noiseJpeg(300, 300, 90)
        val src = docWithImages(
            "dup.pdf", same, same, same, displayPt = 300f
        )
        val o = optimize.compress(
            src, CompressionLevel.HIGH_QUALITY, out, "d", p, c
        )

        assertTrue(o.report.produced)
        assertEquals(2, o.report.duplicatesMerged)
        assertTrue(o.report.outputBytes < src.length() * 0.6)
        assertEquals(3, TestPdfs.pageCount(o.result.outputs.single().file))
    }

    @Test fun alreadyOptimizedFileProducesNoFakeOutput() {
        val src = TestPdfs.english(tmp.root, "tiny.pdf", 1, "T")
        val o = optimize.compress(
            src, CompressionLevel.RECOMMENDED, out, "t", p, c
        )

        assertFalse(o.report.produced)
        assertTrue(o.result.outputs.isEmpty())
        assertTrue(out.listFiles()!!.isEmpty())
        assertTrue(o.result.notes.any { it.contains("already") })
    }

    @Test fun textAndFontsSurviveCompression() {
        val src = TestPdfs.devanagari(
            tmp.root, "dev.pdf",
            listOf(TestPdfs.MARATHI, TestPdfs.HINDI),
            "D", includeEnglish = true
        )
        val withImg = File(tmp.root, "devimg.pdf")

        PDDocument.load(src).use { doc ->
            val emb = com.sahiljadhav.pdfstudio.engine.pdfutil.ImageEmbedder(
                doc, null
            ).embed(
                TestImages.noiseJpeg(1400, 1400, 95),
                ImageQuality.ORIGINAL
            )

            PDPageContentStream(
                doc, doc.getPage(0),
                PDPageContentStream.AppendMode.APPEND, true, true
            ).use {
                it.drawImage(emb.xobject, 50f, 300f, 150f, 150f)
            }
            doc.save(withImg)
        }

        val o = optimize.compress(
            withImg, CompressionLevel.EXTREME, out, "dv", p, c
        )
        assertTrue(o.report.produced)

        val f = o.result.outputs.single().file
        for (pg in 1..2) {
            assertEquals(
                TestPdfs.pageText(withImg, pg),
                TestPdfs.pageText(f, pg)
            )
        }
        assertEquals(TestPdfs.fontFacts(withImg, 0), TestPdfs.fontFacts(f, 0))
    }

    // ---------------------------------------------------------------- line art

    @Test fun lineArtStaysLosslessWhileDownscaled() {
        // Pixels are computed directly (opaque white page, one-pixel black diagonal
        // lines). Drawing through android.graphics.Canvas would leave the bitmap
        // blank/transparent under Robolectric's legacy graphics mode, and a
        // transparent image is embedded with an SMask, which the compressor
        // deliberately leaves untouched.
        val size = 1500
        val white = 0xFFFFFFFF.toInt()
        val black = 0xFF000000.toInt()
        val pixels = IntArray(size * size) { white }

        for (i in 0 until size step 20) {
            val y0 = i
            val y1 = size - i
            for (x in 0 until size) {
                val y = y0 + ((y1 - y0).toLong() * x / (size - 1)).toInt()
                if (y in 0 until size) pixels[y * size + x] = black
            }
        }

        val bitmap = Bitmap.createBitmap(
            pixels, size, size, Bitmap.Config.ARGB_8888
        )
        val pngBytes = try {
            TestImages.png(bitmap)
        } finally {
            bitmap.recycle()
        }

        val f0 = File(tmp.root, "line.pdf")
        PDDocument().use { doc ->
            val page = PDPage(PDRectangle.A4)
            doc.addPage(page)

            val emb = com.sahiljadhav.pdfstudio.engine.pdfutil.ImageEmbedder(
                doc, codec
            ).embed(pngBytes, ImageQuality.ORIGINAL)

            PDPageContentStream(doc, page).use {
                it.drawImage(emb.xobject, 50f, 300f, 200f, 200f)
            }
            doc.save(f0)
        }

        val o = optimize.compress(
            f0, CompressionLevel.RECOMMENDED, out, "l", p, c
        )

        if (o.report.produced) {
            PDDocument.load(o.result.outputs.single().file).use { doc ->
                val res = doc.getPage(0).resources
                val x = res.getXObject(
                    res.xObjectNames.first()
                ) as PDImageXObject

                assertEquals(
                    "line art must not become JPEG",
                    COSName.FLATE_DECODE,
                    x.stream.filters.single()
                )
                assertTrue(x.width < 1500)
            }
        } else {
            fail("a 1500px image drawn at 200pt should be reducible")
        }
    }

    @Test fun cancellationDuringCompressLeavesNothing() {
        val src = docWithImages(
            "cx.pdf",
            TestImages.noiseJpeg(800, 800),
            TestImages.noiseJpeg(800, 800, seed = 2),
            TestImages.noiseJpeg(800, 800, seed = 3)
        )
        var n = 0

        try {
            optimize.compress(
                src,
                CompressionLevel.RECOMMENDED,
                out,
                "x",
                ProgressSink { n++ },
                CancellationToken { n >= 2 }
            )
            fail("expected cancellation")
        } catch (e: com.sahiljadhav.pdfstudio.engine.core.OperationCancelledException) {
            assertTrue(out.listFiles()!!.isEmpty())
        }
    }
}
