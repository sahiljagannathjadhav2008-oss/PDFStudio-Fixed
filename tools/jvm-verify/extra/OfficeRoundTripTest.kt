package com.sahiljadhav.pdfstudio.engine

import com.sahiljadhav.pdfstudio.engine.features.PptMode
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.text.PDFTextStripper
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.concurrent.TimeUnit

/** Desktop-only: LibreOffice (an independent OOXML consumer) opens the files we generate and renders them to PDF. */
class OfficeRoundTripTest : PdfToOfficeTest() {
    private fun lo(file: File): File {
        val dir = tmp.newFolder("lo-" + file.nameWithoutExtension + System.nanoTime())
        val pb = ProcessBuilder("soffice", "--headless", "--norestore", "-env:UserInstallation=file:///tmp/lo-profile", "--convert-to", "pdf", "--outdir", dir.absolutePath, file.absolutePath)
        pb.redirectErrorStream(true).redirectOutput(File(dir, "lo.log"))
        val proc = pb.start()
        if (!proc.waitFor(150, TimeUnit.SECONDS)) { proc.destroyForcibly(); throw AssertionError("LibreOffice timed out on ${file.name}") }
        val pdf = File(dir, file.nameWithoutExtension + ".pdf")
        assertTrue("LibreOffice could not open ${file.name}: " + File(dir, "lo.log").readText(), pdf.exists())
        return pdf
    }
    private fun text(f: File) = PDDocument.load(f).use { PDFTextStripper().getText(it).replace(Regex("\\s+"), "") }
    private fun pages(f: File) = PDDocument.load(f).use { it.numberOfPages }

    @Test fun libreOfficeOpensAndRendersAllThreeFormats() {
        val src = sample()
        val docx = lo(ops.toWord(src, null, null, out, "w", p, c).outputs.single().file)
        val t1 = text(docx)
        assertTrue("docx text: $t1", t1.contains("QuarterlyReport") && t1.contains("Region") && t1.contains("1,234.50") && t1.contains("(450.25)"))
        assertTrue("Marathi survives Word round trip", t1.count { it in '\u0900'..'\u097F' } > 10)
        val xlsx = lo(ops.toExcel(src, null, null, out, "x", p, c).outputs.single().file)
        val t2 = text(xlsx)
        assertTrue("xlsx text: $t2", t2.contains("North") && t2.contains("1,234.50") && t2.contains("-450.25"))
        val pptx = lo(ops.toPowerPoint(src, null, null, PptMode.EDITABLE, out, "p", p, c).outputs.single().file)
        val t3 = text(pptx)
        assertTrue("pptx text: $t3", t3.contains("QuarterlyReport") && t3.contains("North") && t3.count { it in '\u0900'..'\u097F' } > 10)
        assertTrue(pages(pptx) == 1)
    }
}
