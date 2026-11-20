package com.sahiljadhav.pdfstudio.engine

import com.sahiljadhav.pdfstudio.engine.core.CancellationToken
import com.sahiljadhav.pdfstudio.engine.core.ProgressSink
import com.sahiljadhav.pdfstudio.engine.features.CropOptions
import com.sahiljadhav.pdfstudio.engine.features.CropSpec
import com.sahiljadhav.pdfstudio.engine.features.HAlign
import com.sahiljadhav.pdfstudio.engine.features.ImagesToPdf
import com.sahiljadhav.pdfstudio.engine.features.ImagesToPdfOptions
import com.sahiljadhav.pdfstudio.engine.features.PageNumberOptions
import com.sahiljadhav.pdfstudio.engine.features.PageSizeOption
import com.sahiljadhav.pdfstudio.engine.features.StampOperations
import com.sahiljadhav.pdfstudio.engine.features.VPos
import com.sahiljadhav.pdfstudio.engine.features.WatermarkContent
import com.sahiljadhav.pdfstudio.engine.features.WatermarkOptions
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.pdmodel.PDPage
import org.apache.pdfbox.pdmodel.PDPageContentStream
import org.apache.pdfbox.pdmodel.common.PDRectangle
import org.apache.pdfbox.rendering.PDFRenderer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.awt.image.BufferedImage
import java.io.File

/** Desktop-only: renders output with PDFBox's AWT renderer and inspects pixels (geometry on rotated pages, EXIF, crop). */
class RenderChecksTest {
    @get:Rule val tmp = TemporaryFolder()
    private lateinit var env: Env
    private lateinit var out: File
    private val p = ProgressSink.NONE
    private val c = CancellationToken.NONE
    private lateinit var stamps: StampOperations

    @Before fun setUp() {
        env = TestEnv.create(tmp.newFolder("root"))
        out = tmp.newFolder("out")
        stamps = StampOperations(env.scratch, env.validator, TestFonts.provider, TestImageCodec())
    }

    private fun render(f: File, page: Int, dpi: Float = 36f): BufferedImage = PDDocument.load(f).use { PDFRenderer(it).renderImageWithDPI(page, dpi) }
    private fun dark(img: BufferedImage, x: Int, y: Int): Boolean { val v = img.getRGB(x, y); return ((v shr 16) and 0xFF) + ((v shr 8) and 0xFF) + (v and 0xFF) < 300 }
    private class Box(val x0: Int, val y0: Int, val x1: Int, val y1: Int) { val w get() = x1 - x0 + 1; val h get() = y1 - y0 + 1 }
    private fun bbox(img: BufferedImage, region: (Int, Int) -> Boolean = { _, _ -> true }): Box? {
        var x0 = Int.MAX_VALUE; var y0 = Int.MAX_VALUE; var x1 = -1; var y1 = -1
        for (y in 0 until img.height) for (x in 0 until img.width) if (region(x, y) && dark(img, x, y)) { x0 = minOf(x0, x); y0 = minOf(y0, y); x1 = maxOf(x1, x); y1 = maxOf(y1, y) }
        return if (x1 < 0) null else Box(x0, y0, x1, y1)
    }

    private fun blankRotated(): File {
        val f = File(tmp.root, "blank.pdf")
        PDDocument().use { doc -> for (r in listOf(0, 90, 180, 270)) doc.addPage(PDPage(PDRectangle.A4).also { it.rotation = r }); doc.save(f) }
        return f
    }

    @Test fun watermarkIsUprightAndCentredOnEveryRotation() {
        val f = stamps.watermark(blankRotated(), WatermarkOptions(WatermarkContent.Text("L", fontSize = 220f, color = 0x000000), opacity = 1f, rotationDeg = 0f), out, "w", p, c).outputs.single().file
        for (i in 0 until 4) {
            val img = render(f, i)
            val b = bbox(img)!!
            val cx = (b.x0 + b.x1) / 2.0; val cy = (b.y0 + b.y1) / 2.0
            assertEquals("x centre, page ${i + 1}", img.width / 2.0, cx, img.width * 0.12)
            assertEquals("y centre, page ${i + 1}", img.height / 2.0, cy, img.height * 0.12)
            // an upright 'L': tall stem on the left, foot along the bottom, empty top-right
            fun frac(x0: Int, y0: Int, x1: Int, y1: Int): Double { var d = 0; var t = 0; for (y in y0..y1) for (x in x0..x1) { t++; if (dark(img, x, y)) d++ }; return d.toDouble() / t }
            assertTrue("stem on page ${i + 1}", frac(b.x0, b.y0, b.x0 + b.w / 6, b.y1) > 0.7)
            assertTrue("foot on page ${i + 1}", frac(b.x0, b.y1 - b.h / 8, b.x1, b.y1) > 0.7)
            assertTrue("empty top-right on page ${i + 1}", frac(b.x0 + b.w / 2, b.y0, b.x1, b.y0 + b.h / 2) < 0.05)
        }
    }

    @Test fun pageNumberSitsBottomRightAndReadsHorizontallyOnEveryRotation() {
        val f = stamps.pageNumbers(blankRotated(), PageNumberOptions(vertical = VPos.BOTTOM, horizontal = HAlign.RIGHT, margin = 30f, fontSize = 24f, prefix = "L"), out, "n", p, c).outputs.single().file
        for (i in 0 until 4) {
            val img = render(f, i)
            val b = bbox(img)!!
            assertTrue("bottom-right x on page ${i + 1}: ${b.x1}/${img.width}", b.x1 >= img.width - 30 && b.x0 > img.width / 2)
            assertTrue("bottom-right y on page ${i + 1}: ${b.y1}/${img.height}", b.y1 >= img.height - 30 && b.y0 > img.height * 0.8)
            assertTrue("label reads horizontally on page ${i + 1}", b.w > b.h)
        }
        val top = stamps.pageNumbers(blankRotated(), PageNumberOptions(vertical = VPos.TOP, horizontal = HAlign.LEFT, margin = 30f, fontSize = 24f, prefix = "L"), out, "t", p, c).outputs.single().file
        for (i in 0 until 4) {
            val img = render(top, i); val b = bbox(img)!!
            assertTrue("top-left on page ${i + 1}", b.x0 < 30 && b.y0 < 30 && b.w > b.h)
        }
    }

    private fun colorOf(img: BufferedImage, fx: Double, fy: Double): Char {
        val v = img.getRGB((img.width * fx).toInt(), (img.height * fy).toInt())
        val r = (v shr 16) and 0xFF; val g = (v shr 8) and 0xFF; val b = v and 0xFF
        return when { r > 150 && g > 150 && b < 100 -> 'Y'; r > 150 && g < 100 && b < 100 -> 'R'; g > 150 && r < 100 -> 'G'; b > 150 && r < 100 -> 'B'; else -> '?' }
    }

    @Test fun exifOrientationRendersExactlyAsTheEightExifCases() {
        // stored picture: TL red, TR green, BL blue, BR yellow; expected displayed TL,TR,BL,BR per EXIF definition
        val expected = mapOf(1 to "RGBY", 2 to "GRYB", 3 to "YBGR", 4 to "BYRG", 5 to "RBGY", 6 to "BRYG", 7 to "YGBR", 8 to "GYRB")
        val images = ImagesToPdf(env.scratch, TestImageCodec(), env.validator)
        for ((o, exp) in expected) {
            val jpg = TestImages.withExifOrientation(TestImages.jpeg(TestImages.quadrants(240, 160), 95), o)
            val src = File(tmp.root, "o$o.jpg").also { it.writeBytes(jpg) }
            val pdf = images.convert(listOf(src), ImagesToPdfOptions(pageSize = PageSizeOption.ORIGINAL), out, "o$o", p, c).outputs.single().file
            val img = render(pdf, 0, 72f)
            val got = "" + colorOf(img, 0.25, 0.25) + colorOf(img, 0.75, 0.25) + colorOf(img, 0.25, 0.75) + colorOf(img, 0.75, 0.75)
            assertEquals("EXIF orientation $o", exp, got)
            if (o in 5..8) assertTrue("axes swapped for $o", img.height > img.width) else assertTrue("axes kept for $o", img.width > img.height)
        }
    }

    @Test fun cropKeepsTheViewerTopLeftQuarterOnEveryRotation() {
        val f = File(tmp.root, "quad.pdf")
        PDDocument().use { doc ->
            for (r in listOf(0, 90, 180, 270)) {
                val page = PDPage(PDRectangle.A4); page.rotation = r; doc.addPage(page)
                PDPageContentStream(doc, page).use { cs ->
                    val w = page.mediaBox.width; val h = page.mediaBox.height
                    cs.setNonStrokingColor(255, 0, 0); cs.addRect(0f, 0f, w / 2, h / 2); cs.fill()
                    cs.setNonStrokingColor(0, 255, 0); cs.addRect(w / 2, 0f, w / 2, h / 2); cs.fill()
                    cs.setNonStrokingColor(0, 0, 255); cs.addRect(0f, h / 2, w / 2, h / 2); cs.fill()
                    cs.setNonStrokingColor(255, 255, 0); cs.addRect(w / 2, h / 2, w / 2, h / 2); cs.fill()
                }
            }
            doc.save(f)
        }
        for ((name, spec, fx, fy) in listOf(
            Quad("TL", CropSpec.Fractions(0f, 0f, 0.45f, 0.45f), 0.25, 0.25),
            Quad("BR", CropSpec.Fractions(0.55f, 0.55f, 1f, 1f), 0.75, 0.75),
        )) {
            val cropped = stamps.crop(f, CropOptions(spec), out, "c$name", p, c).outputs.single().file
            for (i in 0 until 4) {
                val want = colorOf(render(f, i), fx, fy)
                val img = render(cropped, i)
                val centre = colorOf(img, 0.5, 0.5)
                assertEquals("$name quarter, rotation ${i * 90}", want, centre)
                assertEquals("$name corner uniform", want, colorOf(img, 0.1, 0.1))
                assertEquals("$name corner uniform", want, colorOf(img, 0.9, 0.9))
                assertTrue("cropped image is smaller than the original", img.width < render(f, i).width * 0.6 || img.height < render(f, i).height * 0.6)
            }
        }
    }
    private data class Quad(val name: String, val spec: CropSpec, val fx: Double, val fy: Double)

    // ------------------------------------------------------------ editing (render based)
    private fun edits() = com.sahiljadhav.pdfstudio.engine.features.EditOperations(env.scratch, env.validator, TestFonts.provider, TestImageCodec(),
        com.sahiljadhav.pdfstudio.engine.features.PageRasterizer { file, page, dpi ->
            val img = render(file, page, dpi)
            val argb = IntArray(img.width * img.height); img.getRGB(0, 0, img.width, img.height, argb, 0, img.width)
            com.sahiljadhav.pdfstudio.engine.api.RawImage(img.width, img.height, argb)
        })

    @Test fun addedTextIsUprightAtTheRequestedSpotOnEveryRotation() {
        val f = edits().apply(blankRotated(), (0 until 4).map { com.sahiljadhav.pdfstudio.engine.features.EditOp.Text(it, 0.1f, 0.1f, "LOREM", 28f) }, 150f, out, "t", p, c).outputs.single().file
        for (i in 0 until 4) {
            val img = render(f, i); val b = bbox(img)!!
            assertTrue("top-left on page ${i + 1}: ${b.x0},${b.y0}", b.x0 < img.width * 0.3 && b.y0 < img.height * 0.25)
            assertTrue("reads horizontally on page ${i + 1}", b.w > b.h * 2)
        }
    }

    @Test fun whiteoutHidesContentAndShapesAndInkAppearWhereAsked() {
        val src = File(tmp.root, "block.pdf")
        PDDocument().use { doc ->
            val page = PDPage(PDRectangle.A4); doc.addPage(page)
            PDPageContentStream(doc, page).use { cs -> cs.setNonStrokingColor(0, 0, 0); cs.addRect(100f, 600f, 300f, 100f); cs.fill() }
            doc.save(src)
        }
        val before = render(src, 0)
        assertTrue(bbox(before) != null)
        val whited = edits().apply(src, listOf(com.sahiljadhav.pdfstudio.engine.features.EditOp.Whiteout(0, com.sahiljadhav.pdfstudio.engine.features.NRect(0.1f, 0.1f, 0.9f, 0.3f))), 150f, out, "w", p, c).outputs.single().file
        assertEquals(null, bbox(render(whited, 0)))
        val drawn = edits().apply(whited, listOf(
            com.sahiljadhav.pdfstudio.engine.features.EditOp.Shape(0, com.sahiljadhav.pdfstudio.engine.features.ShapeKind.RECTANGLE, com.sahiljadhav.pdfstudio.engine.features.NRect(0.6f, 0.6f, 0.9f, 0.8f), stroke = 0x000000, width = 3f),
            com.sahiljadhav.pdfstudio.engine.features.EditOp.Ink(0, listOf(0.1f to 0.9f, 0.3f to 0.95f, 0.5f to 0.9f), color = 0x000000, width = 3f),
        ), 150f, out, "d", p, c).outputs.single().file
        val img = render(drawn, 0)
        val rect = bbox(img) { x, y -> y < img.height * 0.85 }!!
        assertTrue("rectangle near requested area", rect.x0 > img.width * 0.55 && rect.x1 < img.width * 0.95 && rect.y0 > img.height * 0.55 && rect.y1 < img.height * 0.85)
        assertTrue("ink stroke near the bottom-left", bbox(img) { x, y -> y > img.height * 0.85 }!!.x0 < img.width * 0.2)
    }

    @Test fun secureRedactionDestroysTheUnderlyingText() {
        val src = TestPdfs.english(tmp.root, "s.pdf", 2, "TOPSECRET")
        val r = edits().apply(src, listOf(com.sahiljadhav.pdfstudio.engine.features.EditOp.Redact(0, com.sahiljadhav.pdfstudio.engine.features.NRect(0f, 0f, 1f, 0.3f), com.sahiljadhav.pdfstudio.engine.features.RedactionMode.SECURE_REMOVE)), 100f, out, "r", p, c)
        val f = r.outputs.single().file
        assertTrue("redacted page no longer contains the text", !TestPdfs.pageText(f, 1).contains("TOPSECRET"))
        assertTrue("other pages untouched", TestPdfs.pageText(f, 2).contains("TOPSECRET-P2"))
        val raw = String(f.readBytes(), Charsets.ISO_8859_1)
        assertEquals(2, TestPdfs.pageCount(f))
        val img = render(f, 0)
        assertTrue("burned box is black", !dark(img, img.width / 2, img.height / 10).not())
        assertTrue(r.notes.any { it.contains("no longer selectable") })
    }
}
