package com.sahiljadhav.pdfstudio.engine

import com.sahiljadhav.pdfstudio.engine.convert.PdfLayoutExtractor
import com.sahiljadhav.pdfstudio.engine.convert.TableDetector
import com.sahiljadhav.pdfstudio.engine.convert.XlsxWriter
import com.sahiljadhav.pdfstudio.engine.convert.SheetData
import com.sahiljadhav.pdfstudio.engine.core.CancellationToken
import com.sahiljadhav.pdfstudio.engine.core.ProgressSink
import com.sahiljadhav.pdfstudio.engine.api.CompressionLevel
import com.sahiljadhav.pdfstudio.engine.features.ImagesToPdf
import com.sahiljadhav.pdfstudio.engine.features.ImagesToPdfOptions
import com.sahiljadhav.pdfstudio.engine.features.OptimizeOperations
import com.sahiljadhav.pdfstudio.engine.features.PdfToOfficeOperations
import com.sahiljadhav.pdfstudio.engine.features.PptMode
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import com.tom_roush.pdfbox.pdmodel.graphics.image.PDImageXObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.zip.ZipFile

/** Fidelity of PDF -> Word/Excel/PowerPoint: ruled tables, vector shapes, number/ID preservation. Deterministic fixtures, known expected values. */
abstract class ConvertFidelityTest {
    @get:Rule val tmp = TemporaryFolder()
    private lateinit var env: Env
    private lateinit var out: File
    private val p = ProgressSink.NONE
    private val c = CancellationToken.NONE

    @Before fun setUp() { env = TestEnv.create(tmp.newFolder("root")); out = tmp.newFolder("out") }

    private fun text(cs: PDPageContentStream, x: Float, y: Float, t: String) { cs.beginText(); cs.setFont(PDType1Font.HELVETICA, 10f); cs.newLineAtOffset(x, y); cs.showText(t); cs.endText() }

    /** 3 rows x 3 columns drawn with ruling lines; text sits inside the cells. */
    private fun ruledPdf(): File {
        val f = File(tmp.root, "ruled.pdf")
        PDDocument().use { doc ->
            val page = PDPage(PDRectangle.A4); doc.addPage(page)
            PDPageContentStream(doc, page).use { cs ->
                val xs = floatArrayOf(60f, 180f, 300f, 420f); val ys = floatArrayOf(700f, 676f, 652f, 628f)
                cs.setLineWidth(0.8f)
                for (y in ys) { cs.moveTo(xs.first(), y); cs.lineTo(xs.last(), y); cs.stroke() }
                for (x in xs) { cs.moveTo(x, ys.first()); cs.lineTo(x, ys.last()); cs.stroke() }
                val cells = listOf(listOf("ID", "Name", "Amount"), listOf("00041", "Asha", "12,500.00"), listOf("00042", "Ravi", "8,250.50"))
                cells.forEachIndexed { r, row -> row.forEachIndexed { k, t -> text(cs, xs[k] + 6f, ys[r] - 16f, t) } }
            }
            doc.save(f)
        }
        return f
    }

    /** Three boxes joined by connector lines plus chart axes: a diagram, not a table. */
    private fun diagramPdf(): File {
        val f = File(tmp.root, "diagram.pdf")
        PDDocument().use { doc ->
            val page = PDPage(PDRectangle.A4); doc.addPage(page)
            PDPageContentStream(doc, page).use { cs ->
                for (i in 0 until 3) { val x = 60f + i * 130f; cs.addRect(x, 500f, 90f, 36f); cs.stroke(); text(cs, x + 20f, 514f, "Step ${i + 1}") }
                cs.moveTo(150f, 518f); cs.lineTo(190f, 518f); cs.stroke(); cs.moveTo(280f, 518f); cs.lineTo(320f, 518f); cs.stroke()
                cs.moveTo(60f, 300f); cs.lineTo(320f, 300f); cs.stroke(); cs.moveTo(60f, 300f); cs.lineTo(60f, 440f); cs.stroke()
                cs.setNonStrokingColor(0.2f, 0.4f, 0.8f); cs.addRect(80f, 300f, 40f, 90f); cs.fill()
            }
            doc.save(f)
        }
        return f
    }

    @Test fun ruledGridBecomesExactCells() {
        val lay = PdfLayoutExtractor.extract(ruledPdf(), null, env.scratch, null, false, p, c).single()
        val (tables, used) = TableDetector.detect(lay.lines, lay.vectors)
        assertEquals(1, tables.size)
        assertEquals(listOf(listOf("ID", "Name", "Amount"), listOf("00041", "Asha", "12,500.00"), listOf("00042", "Ravi", "8,250.50")), tables[0].rows)
        assertEquals(lay.lines.size, used.size)
    }

    @Test fun diagramAndAxesAreNotMistakenForTables() {
        val lay = PdfLayoutExtractor.extract(diagramPdf(), null, env.scratch, null, false, p, c).single()
        assertTrue("boxes/lines were read as vectors", lay.vectors.rects.isNotEmpty() && lay.vectors.lines.isNotEmpty())
        assertTrue(TableDetector.detect(lay.lines, lay.vectors).first.isEmpty())
    }

    @Test fun editablePowerPointKeepsBoxesLinesAndFills() {
        val ops = PdfToOfficeOperations(env.scratch, TestImageCodec(), null, null)
        val pptx = ops.toPowerPoint(diagramPdf(), null, null, PptMode.EDITABLE, out, "d", p, c).outputs.single().file
        val slide = ZipFile(pptx).use { z -> z.getInputStream(z.getEntry("ppt/slides/slide1.xml")).readBytes().toString(Charsets.UTF_8) }
        assertTrue("3 outlined boxes + 1 filled bar", Regex("<p:sp><p:nvSpPr><p:cNvPr id=\"\\d+\" name=\"Shape").findAll(slide).count() >= 4)
        assertTrue("connector lines", Regex("<p:cxnSp>").findAll(slide).count() >= 4)
        assertTrue("fill colour of the bar", slide.contains("3366CC") || slide.contains("3366CB"))
    }

    @Test fun wordFromRuledPdfHasARealTableElement() {
        val ops = PdfToOfficeOperations(env.scratch, TestImageCodec(), null, null)
        val docx = ops.toWord(ruledPdf(), null, null, out, "r", p, c).outputs.single().file
        val xml = ZipFile(docx).use { z -> z.getInputStream(z.getEntry("word/document.xml")).readBytes().toString(Charsets.UTF_8) }
        assertEquals(1, Regex("<w:tbl>").findAll(xml).count())
        assertEquals(3, Regex("<w:tr>").findAll(xml).count())
        assertEquals(9, Regex("<w:tc>").findAll(xml).count())
    }

    @Test fun excelKeepsLeadingZerosPercentAndCurrency() {
        val z = XlsxWriter.classify("00041"); assertTrue(z.asText)
        assertTrue(XlsxWriter.classify("123456789012").asText)
        val pct = XlsxWriter.classify("28.4%"); assertEquals(0.284, pct.number!!, 1e-9); assertEquals("0.0%", pct.fmt)
        val money = XlsxWriter.classify("₹ 1,00,000.00"); assertEquals(100000.0, money.number!!, 0.0); assertTrue(money.fmt!!.startsWith("\"₹\"#,##0.00"))
        val neg = XlsxWriter.classify("(450.25)"); assertEquals(-450.25, neg.number!!, 0.0); assertEquals("0.00", neg.fmt)
        assertFalse(XlsxWriter.classify("0").asText); assertFalse(XlsxWriter.classify("0.5").asText)
        val f = File(out, "t.xlsx")
        XlsxWriter.write(listOf(SheetData("S", listOf(listOf("ID", "Amt", "Pct"), listOf("00041", "₹ 12,500.00", "28.4%")))), f)
        ZipFile(f).use { zip ->
            val sheet = zip.getInputStream(zip.getEntry("xl/worksheets/sheet1.xml")).readBytes().toString(Charsets.UTF_8)
            assertTrue("leading-zero id stays text", sheet.contains(">00041<"))
            assertTrue(sheet.contains("<v>0.284</v>") && sheet.contains("<v>12500</v>"))
            val styles = zip.getInputStream(zip.getEntry("xl/styles.xml")).readBytes().toString(Charsets.UTF_8)
            assertTrue(styles.contains("numFmtId=\"164\"") && styles.contains("0.0%"))
            assertNotNull(zip.getEntry("xl/workbook.xml"))
        }
    }

    @Test fun compressAlsoShrinksImagesThatHaveASoftMask() {
        val codec = TestImageCodec()
        val png = File(tmp.root, "alpha.png").also { it.writeBytes(TestImages.alphaPng(1800, 2400)) }
        val src = ImagesToPdf(env.scratch, codec, env.validator).convert(listOf(png), ImagesToPdfOptions(), out, "alpha", p, c).outputs.single().file
        fun smaskCount(f: File) = PDDocument.load(f).use { d ->
            val res = d.getPage(0).resources
            res.xObjectNames.count { (res.getXObject(it) as PDImageXObject).cosObject.containsKey(COSName.SMASK) }
        }
        assertEquals("fixture has a soft-masked image", 1, smaskCount(src))
        val o = OptimizeOperations(env.scratch, codec, env.validator).compress(src, CompressionLevel.RECOMMENDED, out, "alpha-c", p, c)
        assertTrue("soft-masked image was processed (notes: ${o.result.notes})", o.report.imagesDownscaled == 1)
        val f = o.result.outputs.single().file
        assertEquals("soft mask is still attached", 1, smaskCount(f))
        PDDocument.load(f).use { d -> val res = d.getPage(0).resources; assertTrue((res.getXObject(res.xObjectNames.first()) as PDImageXObject).width < 1300) }
    }

    @Test fun originalQualityReportsProvenByteIdenticalJpegs() {
        val a = File(tmp.root, "a.jpg").also { it.writeBytes(TestImages.noiseJpeg(640, 480, 90)) }
        val b = File(tmp.root, "b.jpg").also { it.writeBytes(TestImages.noiseJpeg(320, 240, 75)) }
        val r = ImagesToPdf(env.scratch, TestImageCodec(), env.validator).convert(listOf(a, b), ImagesToPdfOptions(), out, "orig", p, c)
        assertTrue("notes: ${r.notes}", r.notes.any { it.startsWith("Verified: all 2 JPEG image(s) are stored byte-for-byte identical") })
    }
}
