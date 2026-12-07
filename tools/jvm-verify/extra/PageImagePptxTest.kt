package com.sahiljadhav.pdfstudio.engine

import com.sahiljadhav.pdfstudio.engine.api.RawImage
import com.sahiljadhav.pdfstudio.engine.features.PageRasterizer
import com.sahiljadhav.pdfstudio.engine.features.PdfToOfficeOperations
import com.sahiljadhav.pdfstudio.engine.features.PptMode
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.rendering.PDFRenderer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.concurrent.TimeUnit
import java.util.zip.ZipFile

/** Desktop-only: PowerPoint "page picture" mode must put a visible picture of the PDF page on each slide (user reported blank slides). */
class PageImagePptxTest : PdfToOfficeTest() {
    private val raster = PageRasterizer { f, i, dpi ->
        PDDocument.load(f).use { d ->
            val img = PDFRenderer(d).renderImageWithDPI(i, dpi)
            val px = IntArray(img.width * img.height); img.getRGB(0, 0, img.width, img.height, px, 0, img.width)
            RawImage(img.width, img.height, px)
        }
    }

    private fun lo(file: File): File {
        val dir = tmp.newFolder("lo-" + System.nanoTime())
        val pb = ProcessBuilder("soffice", "--headless", "--norestore", "-env:UserInstallation=file:///tmp/lo-profile", "--convert-to", "pdf", "--outdir", dir.absolutePath, file.absolutePath)
        pb.redirectErrorStream(true).redirectOutput(File(dir, "lo.log"))
        val proc = pb.start()
        if (!proc.waitFor(150, TimeUnit.SECONDS)) { proc.destroyForcibly(); throw AssertionError("LibreOffice timed out") }
        val pdf = File(dir, file.nameWithoutExtension + ".pdf")
        assertTrue("LibreOffice could not open ${file.name}: " + File(dir, "lo.log").readText(), pdf.exists())
        return pdf
    }

    private fun darkPixels(pdf: File, page: Int): Int = PDDocument.load(pdf).use { d ->
        val img = PDFRenderer(d).renderImageWithDPI(page, 60f)
        var n = 0
        for (y in 0 until img.height) for (x in 0 until img.width) { val c = img.getRGB(x, y); if (((c shr 16) and 255) + ((c shr 8) and 255) + (c and 255) < 600) n++ }
        n
    }

    @Test fun pageImageSlideContainsVisiblePageContent() {
        val o = PdfToOfficeOperations(env.scratch, TestImageCodec(), raster, null)
        val src = sample()
        val pptx = o.toPowerPoint(src, null, null, PptMode.PAGE_IMAGE, out, "pi", p, c).outputs.single().file
        ZipFile(pptx).use { z ->
            val media = z.entries().toList().filter { it.name.startsWith("ppt/media/") }
            assertEquals("one picture per slide", 1, media.size)
            assertTrue("picture bytes are a JPEG", z.getInputStream(media[0]).use { it.read() == 0xFF })
            val slide = z.getInputStream(z.getEntry("ppt/slides/slide1.xml")).readBytes().toString(Charsets.UTF_8)
            assertTrue("slide references the picture", slide.contains("<p:pic>") && slide.contains("r:embed"))
        }
        val rendered = lo(pptx)
        val srcDark = darkPixels(src, 0)
        val dark = darkPixels(rendered, 0)
        assertTrue("source page has content ($srcDark)", srcDark > 200)
        assertTrue("slide rendered by LibreOffice shows page content: $dark dark px vs source $srcDark", dark > srcDark / 3)
    }
}
