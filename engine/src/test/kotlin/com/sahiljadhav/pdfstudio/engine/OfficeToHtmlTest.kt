package com.sahiljadhav.pdfstudio.engine

import com.sahiljadhav.pdfstudio.engine.office.DocxToHtml
import com.sahiljadhav.pdfstudio.engine.office.NumFmt
import com.sahiljadhav.pdfstudio.engine.office.PptxToHtml
import com.sahiljadhav.pdfstudio.engine.office.UnsupportedOfficeFileException
import com.sahiljadhav.pdfstudio.engine.office.XlsxToHtml
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** Fixtures were produced by python-docx / openpyxl / python-pptx, i.e. independent of our own writers. */
class OfficeToHtmlTest {
    @get:Rule val tmp = TemporaryFolder()
    private fun fixture(name: String) = File(javaClass.getResource("/office/$name")!!.toURI())

    @Test fun docxStructureFormattingTablesImagesAndMarathi() {
        val r = DocxToHtml.convert(fixture("sample.docx"))
        val h = r.html
        assertTrue(h.contains("<h1") && h.contains("Annual Report") && h.contains("Summary"))
        assertTrue("bold run", Regex("font-weight:bold;\"?>bold part").containsMatchIn(h))
        assertTrue("italic run", h.contains("font-style:italic;\">") && h.contains("italic part"))
        assertTrue("run colour", h.contains("#C62828"))
        assertTrue("justified", h.contains("text-align:justify"))
        assertTrue("Marathi bullets", h.contains("• ") && h.contains("पहिला मुद्दा") && h.contains("दुसरा मुद्दा"))
        assertTrue("numbered list", h.contains("1. ") && h.contains("2. "))
        assertTrue("Marathi/Hindi paragraph", h.contains("मराठी आणि हिंदी: ज्ञान, क्षत्रिय, श्री, हिन्दी भाषा."))
        assertEquals("table rows", 3, Regex("<tr>").findAll(h).count())
        assertTrue(h.contains("1,234.50") && h.contains("North"))
        assertTrue("embedded picture", h.contains("<img src=\"data:image/png;base64,"))
        assertTrue("page break", h.contains("break-after:page"))
        assertTrue(h.contains("Second page text"))
        assertEquals(595f, r.pageWidthPt, 2f); assertEquals(842f, r.pageHeightPt, 2f)
        assertTrue(h.contains("@page { size: ${r.pageWidthPt}pt"))
    }

    @Test fun xlsxValuesFormatsMergesPrintAreaAndHiddenSheets() {
        val r = XlsxToHtml.convert(fixture("sample.xlsx"))
        val h = r.html
        for (expect in listOf("Item", "Pen", "1200", "₹12.50", "15-Mar-2026", "12.5%", "1,234,567.89", "2026-12-01", "(7)", "मराठी वस्तू", "Merged heading", "Second sheet cell"))
            assertTrue("missing '$expect' in: ${h.take(1500)}", h.contains(expect))
        assertFalse("hidden sheet must not print", h.contains("SHOULD-NOT-APPEAR"))
        assertTrue("merged cell colspan", h.contains("colspan=\"3\""))
        assertTrue("header fill", h.contains("background:#C62828"))
        assertTrue("landscape from pageSetup", r.pageWidthPt > r.pageHeightPt)
        assertTrue(r.notes.any { it.contains("not recalculated") })
    }

    @Test fun pptxSlidesPlaceholdersPicturesShapesAndTables() {
        val r = PptxToHtml.convert(fixture("sample.pptx"))
        val h = r.html
        assertEquals(2, Regex("<section class=\"slide\"").findAll(h).count())
        for (expect in listOf("Launch Plan", "Subtitle: मराठी शीर्षक", "Agenda", "First point", "Second point", "Free text box", "Rounded", "A1", "B2"))
            assertTrue("missing '$expect'", h.contains(expect))
        assertTrue("picture", h.contains("<img src=\"data:image/png;base64,"))
        assertTrue("rounded rectangle", h.contains("border-radius:8pt"))
        assertTrue("table", h.contains("<table"))
        assertEquals(720f, r.pageWidthPt, 1f); assertEquals(540f, r.pageHeightPt, 1f)
        // the title has no xfrm of its own: its position must come from the layout/master
        val titleBox = Regex("<div class=\"tb\" style=\"left:([0-9.]+)pt;top:([0-9.]+)pt;width:([0-9.]+)pt[^>]*>(?:(?!</div>).)*Agenda", RegexOption.DOT_MATCHES_ALL).find(h)
        assertTrue("inherited title geometry", titleBox != null && titleBox.groupValues[3].toFloat() > 300f)
    }

    @Test fun wrongFileTypesAreRejectedWithAClearMessage() {
        val notDocx = File(tmp.root, "x.docx").also { it.writeBytes(fixture("sample.xlsx").readBytes()) }
        try { DocxToHtml.convert(notDocx); fail() } catch (e: UnsupportedOfficeFileException) { assertTrue(e.message!!.contains("DOCX")) }
        try { PptxToHtml.convert(fixture("sample.docx")); fail() } catch (e: UnsupportedOfficeFileException) { assertTrue(e.message!!.contains("PPTX")) }
    }

    @Test fun numberAndDateFormats() {
        assertEquals("1,234,567.89", NumFmt.format(1234567.891, "#,##0.00"))
        assertEquals("12.5%", NumFmt.format(0.125, "0.0%"))
        assertEquals("₹12.50", NumFmt.format(12.5, "\"₹\"#,##0.00"))
        assertEquals("(7)", NumFmt.format(-7.0, "#,##0;(#,##0)"))
        assertEquals("007", NumFmt.format(7.0, "000"))
        assertEquals("01-01-2024", NumFmt.format(45292.0, "dd-mm-yyyy"))
        assertEquals("1-Jan-24", NumFmt.format(45292.0, "d-mmm-yy"))
        assertEquals("2024 January 01 13:30", NumFmt.format(45292.0 + 13.5 / 24, "yyyy mmmm dd hh:mm"))
        assertEquals("1:30 PM", NumFmt.format(13.5 / 24, "h:mm AM/PM"))
        assertEquals("3", NumFmt.format(3.0, "General")); assertEquals("0.5", NumFmt.format(0.5, "General"))
    }
}
