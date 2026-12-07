
package com.sahiljadhav.pdfstudio.engine

import com.sahiljadhav.pdfstudio.engine.convert.BlockBuilder
import com.sahiljadhav.pdfstudio.engine.convert.ParaBlock
import com.sahiljadhav.pdfstudio.engine.convert.PdfLayoutExtractor
import com.sahiljadhav.pdfstudio.engine.convert.TableBlk
import com.sahiljadhav.pdfstudio.engine.convert.XlsxWriter
import com.sahiljadhav.pdfstudio.engine.core.CancellationToken
import com.sahiljadhav.pdfstudio.engine.core.ProgressSink
import com.sahiljadhav.pdfstudio.engine.features.PdfToOfficeOperations
import com.sahiljadhav.pdfstudio.engine.features.PptMode
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.font.PDType0Font
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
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
import java.util.zip.ZipFile

abstract class PdfToOfficeTest {
    @get:Rule val tmp = TemporaryFolder()
    protected lateinit var env: Env
    protected lateinit var out: File
    protected lateinit var ops: PdfToOfficeOperations
    protected val p = ProgressSink.NONE
    protected val c = CancellationToken.NONE

    @Before fun setUp() {
        env = TestEnv.create(tmp.newFolder("root")); out = tmp.newFolder("out")
        ops = PdfToOfficeOperations(env.scratch, TestImageCodec(), null, null)
    }

    /** Heading, two paragraphs, a 4x3 table, a Marathi paragraph and a picture. */
    protected fun sample(): File {
        val f = File(tmp.root, "sample.pdf")
        PDDocument().use { doc ->
            val page = PDPage(PDRectangle.A4); doc.addPage(page)
            val dev = PDType0Font.load(doc, TestFonts.provider.devanagariRegular()!!, true)
            val h = PDType1Font.HELVETICA; val hb = PDType1Font.HELVETICA_BOLD
            PDPageContentStream(doc, page).use { cs ->
                fun line(font: com.tom_roush.pdfbox.pdmodel.font.PDFont, size: Float, x: Float, y: Float, text: String) { cs.beginText(); cs.setFont(font, size); cs.newLineAtOffset(x, y); cs.showText(text); cs.endText() }
                line(hb, 26f, 72f, 780f, "Quarterly Report")
                line(h, 11f, 72f, 740f, "This report summarises the sales results for the first quarter of the year.")
                line(h, 11f, 72f, 726f, "All figures are in rupees and were checked by the finance team.")
                val rows = listOf(listOf("Region", "Units", "Revenue"), listOf("North", "1,200", "1,234.50"), listOf("South", "980", "(450.25)"), listOf("West", "1,500", "2,000.00"))
                rows.forEachIndexed { i, r -> r.forEachIndexed { j, t -> line(if (i == 0) hb else h, 11f, 72f + j * 150f, 670f - i * 18f, t) } }
                cs.beginText(); cs.setFont(dev, 14f); cs.newLineAtOffset(72f, 560f); cs.showText(TestPdfs.MARATHI); cs.endText()
                val emb = com.sahiljadhav.pdfstudio.engine.pdfutil.ImageEmbedder(doc, null).embed(TestImages.noiseJpeg(120, 80, 80), com.sahiljadhav.pdfstudio.engine.pdfutil.ImageQuality.ORIGINAL)
                cs.drawImage(emb.xobject, 72f, 400f, 120f, 80f)
            }
            doc.save(f)
        }
        return f
    }

    @Test fun layoutFindsHeadingParagraphsTableMarathiAndImage() {
        val lay = PdfLayoutExtractor.extract(sample(), null, env.scratch, null, true, p, c).single()
        assertEquals(1, lay.images.size)
        val body = BlockBuilder.bodySize(listOf(lay))
        val blocks = BlockBuilder.build(lay, body)
        val heading = blocks.filterIsInstance<ParaBlock>().first()
        assertEquals("Quarterly Report", heading.text); assertEquals(1, heading.heading)
        val para = blocks.filterIsInstance<ParaBlock>().first { it.text.contains("sales results") }
        assertTrue("two body lines merge into one paragraph", para.text.contains("finance team"))
        val t = blocks.filterIsInstance<TableBlk>().single()
        assertEquals(4, t.rows.size); assertEquals(listOf("Region", "Units", "Revenue"), t.rows[0]); assertEquals(listOf("South", "980", "(450.25)"), t.rows[2])
        assertTrue(blocks.filterIsInstance<ParaBlock>().any { p -> p.text.any { it in '\u0900'..'\u097F' } })
    }

    @Test fun numbersBecomeNumericCells() {
        assertEquals(1234.5, XlsxWriter.parseNumber("1,234.50")!!, 0.0001)
        assertEquals(-450.25, XlsxWriter.parseNumber("(450.25)")!!, 0.0001)
        assertEquals(123456.0, XlsxWriter.parseNumber("₹1,23,456")!!, 0.0001)
        assertEquals(0.12, XlsxWriter.parseNumber("12%")!!, 0.0001)
        assertNull(XlsxWriter.parseNumber("Region")); assertNull(XlsxWriter.parseNumber("१२३")); assertNull(XlsxWriter.parseNumber("12,34,5"))
    }

    @Test fun wordExcelAndPowerPointPackagesAreWellFormed() {
        val src = sample()
        val doc = ops.toWord(src, null, null, out, "r", p, c).outputs.single().file
        ZipFile(doc).use { z ->
            val xml = z.getInputStream(z.getEntry("word/document.xml")).readBytes().toString(Charsets.UTF_8)
            assertTrue(xml.contains("Quarterly Report") && xml.contains("<w:tbl>") && xml.contains("Heading1") && xml.contains("<w:drawing>"))
            assertTrue(xml.contains("मराठी"))
            assertNotNull(z.getEntry("word/media/image1.jpg"))
        }
        val xlsx = ops.toExcel(src, null, null, out, "r", p, c).outputs.single().file
        ZipFile(xlsx).use { z ->
            val sheet = z.getInputStream(z.getEntry("xl/worksheets/sheet1.xml")).readBytes().toString(Charsets.UTF_8)
            assertTrue("numbers are numeric: $sheet", sheet.contains("<v>1234.5</v>") && sheet.contains("<v>-450.25</v>") && sheet.contains(">North<"))
        }
        val pptx = ops.toPowerPoint(src, null, null, PptMode.EDITABLE, out, "r", p, c).outputs.single().file
        ZipFile(pptx).use { z -> val s = z.getInputStream(z.getEntry("ppt/slides/slide1.xml")).readBytes().toString(Charsets.UTF_8); assertTrue(s.contains("Quarterly Report") && s.contains("<p:pic>")) }
    }

    @Test fun scannedOrEmptyInputIsReportedNotFaked() {
        val blank = File(tmp.root, "blank.pdf").also { f -> PDDocument().use { d -> d.addPage(PDPage(PDRectangle.A4)); d.save(f) } }
        try { ops.toWord(blank, null, null, out, "r", p, c); fail("must not fabricate content") } catch (e: IllegalArgumentException) { assertTrue(e.message!!.contains("No text")) }
        assertTrue(out.listFiles()!!.isEmpty())
    }

    @Test fun pageImageModeNeedsARenderer() {
        try { ops.toPowerPoint(sample(), null, null, PptMode.PAGE_IMAGE, out, "r", p, c); fail() } catch (e: IllegalArgumentException) { assertTrue(e.message!!.contains("renderer")) }
    }
}
