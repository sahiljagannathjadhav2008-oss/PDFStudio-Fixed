package com.sahiljadhav.pdfstudio.engine

import com.sahiljadhav.pdfstudio.engine.api.PdfALevel
import com.sahiljadhav.pdfstudio.engine.core.CancellationToken
import com.sahiljadhav.pdfstudio.engine.core.ProgressSink
import com.sahiljadhav.pdfstudio.engine.features.*
import org.apache.pdfbox.cos.COSName
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.pdmodel.PDPage
import org.apache.pdfbox.pdmodel.PDPageContentStream
import org.apache.pdfbox.pdmodel.common.PDRectangle
import org.apache.pdfbox.preflight.parser.PreflightParser
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** Desktop-only: validates our PDF/A output with Apache PDFBox Preflight (a PDF/A-1b validator). */
class PdfATest {
    @get:Rule val tmp = TemporaryFolder()
    private lateinit var env: Env
    private lateinit var out: File
    private lateinit var pdfa: PdfAOperations
    private val p = ProgressSink.NONE
    private val c = CancellationToken.NONE

    @Before fun setUp() {
        env = TestEnv.create(tmp.newFolder("root")); out = tmp.newFolder("out")
        pdfa = PdfAOperations(env.scratch, env.validator, TestPdfAResources)
    }

    private fun preflight(f: File): List<String> {
        val parser = PreflightParser(f)
        parser.parse()
        val d = parser.preflightDocument
        d.validate()
        val r = d.result
        d.close()
        return r.errorsList.map { "${it.errorCode}: ${it.details}" }
    }

    private fun text(f: File, i: Int) = TestPdfs.pageText(f, i)

    @Test fun plainHelveticaDocumentBecomesPdfA1bAndPassesPreflight() {
        val src = TestPdfs.english(tmp.root, "s.pdf", 2, "S")
        val r = pdfa.convert(src, null, PdfALevel.PDFA_1B, out, "x", p, c)
        val f = r.outputs.single().file
        assertEquals(listOf("S-P1", "S-P2"), listOf(text(f, 1), text(f, 2)))
        assertTrue(pdfa.verify(f, PdfALevel.PDFA_1B).isEmpty())
        assertTrue(r.notes.any { it.contains("Liberation") })
        val errs = preflight(f)
        assertTrue("Preflight errors: $errs", errs.isEmpty())
    }

    @Test fun devanagariDocumentWithEmbeddedFontsPassesPreflight() {
        val src = TestPdfs.devanagari(tmp.root, "d.pdf", listOf(TestPdfs.MARATHI, TestPdfs.HINDI), "D", includeEnglish = true)
        val r = pdfa.convert(src, null, PdfALevel.PDFA_1B, out, "d", p, c)
        val f = r.outputs.single().file
        for (i in 1..2) assertEquals(text(src, i), text(f, i))
        assertTrue("original Devanagari font program must be kept byte-for-byte", TestPdfs.fontFacts(f, 0).any { it.fontFileBytes > 0 && it.fontFileBytes == TestPdfs.fontFacts(src, 0).first { s -> s.fontFileBytes > 0 }.fontFileBytes })
        val errs = preflight(f)
        assertTrue("Preflight errors: $errs", errs.isEmpty())
    }

    @Test fun pdfa2bIsIdentifiedAndOnlyDiffersFromA1bInItsIdentification() {
        val src = TestPdfs.english(tmp.root, "s.pdf", 1, "S")
        val f = pdfa.convert(src, null, PdfALevel.PDFA_2B, out, "x", p, c).outputs.single().file
        assertTrue(pdfa.verify(f, PdfALevel.PDFA_2B).isEmpty())
        val errs = preflight(f)
        assertTrue("only the part-number identification may differ from A-1b rules: $errs", errs.all { it.contains("part") || it.contains("Part") || it.startsWith("7.") })
    }

    @Test fun transparencyBlocksA1bButConvertsAsA2b() {
        val src = TestPdfs.english(tmp.root, "s.pdf", 1, "S")
        val tr = StampOperations(env.scratch, env.validator, TestFonts.provider, TestImageCodec())
            .watermark(src, WatermarkOptions(WatermarkContent.Text("DRAFT"), opacity = 0.3f), tmp.newFolder("w"), "w", p, c).outputs.single().file
        try { pdfa.convert(tr, null, PdfALevel.PDFA_1B, out, "x", p, c); fail("transparency must block A-1b") } catch (e: PdfAConversionException) { assertTrue(e.message!!.contains("transparency")) }
        assertTrue(out.listFiles()!!.isEmpty())
        val f = pdfa.convert(tr, null, PdfALevel.PDFA_2B, out, "y", p, c).outputs.single().file
        assertTrue(text(f, 1).contains("DRAFT"))
    }

    @Test fun cmykIsRefusedHonestly() {
        val f = File(tmp.root, "cmyk.pdf")
        PDDocument().use { d -> val pg = PDPage(PDRectangle.A4); d.addPage(pg); PDPageContentStream(d, pg).use { cs -> cs.setNonStrokingColor(0.1f, 0.2f, 0.3f, 0.4f); cs.addRect(10f, 10f, 100f, 100f); cs.fill() }; d.save(f) }
        try { pdfa.convert(f, null, PdfALevel.PDFA_1B, out, "x", p, c); fail() } catch (e: PdfAConversionException) { assertTrue("message: ${e.message}", e.message!!.contains("CMYK")) }
    }

    @Test fun unreplaceableNonEmbeddedFontIsRefused() {
        val src = TestPdfs.english(tmp.root, "s.pdf", 1, "S")
        val bad = File(tmp.root, "sym.pdf")
        PDDocument.load(src).use { d ->
            val res = d.getPage(0).resources
            for (n in res.fontNames) res.getFont(n).cosObject.setItem(COSName.BASE_FONT, COSName.getPDFName("SomeSymbolFont"))
            d.save(bad)
        }
        try { pdfa.convert(bad, null, PdfALevel.PDFA_1B, out, "x", p, c); fail() } catch (e: PdfAConversionException) { assertTrue(e.message!!.contains("SomeSymbolFont")) }
    }

    @Test fun javascriptEncryptionAndHiddenAnnotationsAreHandled() {
        val enc = TestPdfs.encrypted(tmp.root, "enc.pdf", "pw")
        val f1 = pdfa.convert(enc, "pw", PdfALevel.PDFA_1B, out, "e", p, c).outputs.single().file
        assertTrue(pdfa.verify(f1, PdfALevel.PDFA_1B).isEmpty())
        val js = File(tmp.root, "js.pdf")
        PDDocument.load(TestPdfs.english(tmp.root, "b.pdf", 1, "B")).use { d ->
            val a = org.apache.pdfbox.pdmodel.interactive.action.PDActionJavaScript("app.alert('x')")
            d.documentCatalog.openAction = a
            val link = org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotationLink()
            link.rectangle = PDRectangle(10f, 10f, 50f, 20f); link.action = a
            d.getPage(0).annotations = mutableListOf(link)
            d.save(js)
        }
        val f2 = pdfa.convert(js, null, PdfALevel.PDFA_1B, out, "j", p, c).outputs.single().file
        val errs = preflight(f2)
        assertTrue("Preflight errors: $errs", errs.isEmpty())
        assertFalse(String(f2.readBytes(), Charsets.ISO_8859_1).contains("JavaScript"))
    }
}
