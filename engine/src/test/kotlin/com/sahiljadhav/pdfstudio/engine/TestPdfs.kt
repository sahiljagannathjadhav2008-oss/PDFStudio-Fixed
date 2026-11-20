package com.sahiljadhav.pdfstudio.engine

import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.encryption.AccessPermission
import com.tom_roush.pdfbox.pdmodel.encryption.StandardProtectionPolicy
import com.tom_roush.pdfbox.pdmodel.font.PDFont
import com.tom_roush.pdfbox.pdmodel.font.PDType0Font
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import com.tom_roush.pdfbox.pdmodel.graphics.color.PDDeviceRGB
import com.tom_roush.pdfbox.pdmodel.graphics.image.PDImageXObject
import com.tom_roush.pdfbox.pdmodel.interactive.action.PDActionURI
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotation
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotationLink
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.destination.PDPageFitDestination
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.outline.PDDocumentOutline
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.outline.PDOutlineItem
import com.tom_roush.pdfbox.text.PDFTextStripper
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.DeflaterOutputStream

/** Synthetic fixture generator. Devanagari fixtures embed Noto Sans Devanagari (OFL, test-only resource). */
object TestPdfs {
    const val MARATHI = "मराठी भाषा: ज्ञान, क्षत्रिय, कर्म, श्री, ळ, ॲ, ऑ, ऱ्ह"
    const val HINDI = "हिन्दी भाषा: विद्यालय, प्रक्रिया, क़िताब, ज़रूर, ईश्वर, ऋषि"
    const val MATRAS = "कि की कु कू के कै को कौ कं कः कँ"
    const val HALANT_REPH_RAKAR = "क् र्क क्र त्र द्य"
    const val PUNCT_DIGITS = "।॥ ०१२३४५६७८९ 0123456789"

    fun english(
        dir: File,
        name: String,
        pages: Int,
        tag: String,
        size: PDRectangle = PDRectangle.A4,
        rotation: Int = 0,
        withImage: Boolean = false,
        withOutline: Boolean = false,
    ): File {
        val file = File(dir, name)
        PDDocument().use { doc ->
            val outline = PDDocumentOutline()
            if (withOutline) doc.documentCatalog.documentOutline = outline
            for (i in 1..pages) {
                val page = PDPage(size)
                page.rotation = rotation
                doc.addPage(page)
                PDPageContentStream(doc, page).use { cs ->
                    cs.beginText()
                    cs.setFont(PDType1Font.HELVETICA, 14f)
                    cs.newLineAtOffset(50f, size.height - 80f)
                    cs.showText("$tag-P$i")
                    cs.endText()
                    if (withImage) cs.drawImage(redImage(doc), 50f, 300f, 100f, 100f)
                }
                if (withOutline) {
                    val item = PDOutlineItem()
                    item.title = "$tag chapter $i"
                    val dest = PDPageFitDestination()
                    dest.page = page
                    item.destination = dest
                    outline.addLast(item)
                }
            }
            doc.save(file)
        }
        return file
    }

    fun devanagari(dir: File, name: String, lines: List<String>, tag: String, includeEnglish: Boolean = false, subset: Boolean = true): File {
        val file = File(dir, name)
        PDDocument().use { doc ->
            val dev = PDType0Font.load(doc, TestPdfs::class.java.getResourceAsStream("/fonts/NotoSansDevanagari-Regular.ttf")!!, subset)
            val latin = PDType1Font.HELVETICA
            lines.forEachIndexed { i, text ->
                val page = PDPage(PDRectangle.A4)
                doc.addPage(page)
                PDPageContentStream(doc, page).use { cs ->
                    cs.beginText()
                    cs.newLineAtOffset(50f, 760f)
                    if (includeEnglish) {
                        cs.setFont(latin, 14f)
                        cs.showText("$tag-P${i + 1} ")
                    }
                    cs.setFont(dev, 16f)
                    cs.showText(text)
                    cs.endText()
                }
            }
            doc.save(file)
        }
        return file
    }

    /** Page 1 has one external URI link and one internal link to page 2. */
    fun withLinks(dir: File, name: String): File {
        val file = File(dir, name)
        PDDocument().use { doc ->
            val p1 = PDPage(PDRectangle.A4)
            val p2 = PDPage(PDRectangle.A4)
            doc.addPage(p1)
            doc.addPage(p2)
            val uri = PDAnnotationLink()
            uri.rectangle = PDRectangle(50f, 50f, 100f, 20f)
            val action = PDActionURI()
            action.uri = "https://example.com"
            uri.action = action
            val internal = PDAnnotationLink()
            internal.rectangle = PDRectangle(50f, 100f, 100f, 20f)
            val dest = PDPageFitDestination()
            dest.page = p2
            internal.destination = dest
            p1.annotations = mutableListOf<PDAnnotation>(uri, internal)
            doc.save(file)
        }
        return file
    }

    fun encrypted(dir: File, name: String, userPassword: String): File {
        val file = File(dir, name)
        PDDocument().use { doc ->
            val page = PDPage(PDRectangle.A4)
            doc.addPage(page)
            PDPageContentStream(doc, page).use { cs ->
                cs.beginText()
                cs.setFont(PDType1Font.HELVETICA, 14f)
                cs.newLineAtOffset(50f, 700f)
                cs.showText("SECRET-P1")
                cs.endText()
            }
            val policy = StandardProtectionPolicy("owner-pw", userPassword, AccessPermission())
            policy.encryptionKeyLength = 128
            doc.protect(policy)
            doc.save(file)
        }
        return file
    }

    fun redImage(doc: PDDocument): PDImageXObject {
        val w = 32
        val h = 32
        val raw = ByteArray(w * h * 3) { i -> if (i % 3 == 0) 0xFF.toByte() else 0 }
        val bos = ByteArrayOutputStream()
        DeflaterOutputStream(bos).use { it.write(raw) }
        return PDImageXObject(doc, ByteArrayInputStream(bos.toByteArray()), COSName.FLATE_DECODE, w, h, 8, PDDeviceRGB.INSTANCE)
    }

    // ---- inspection helpers ----

    fun pageText(file: File, pageNumber1: Int): String = PDDocument.load(file).use { doc ->
        val s = PDFTextStripper()
        s.startPage = pageNumber1
        s.endPage = pageNumber1
        // Rotated pages make the stripper insert spaces differently, so compare text with all whitespace removed.
        s.getText(doc).replace(Regex("\\s+"), "")
    }

    fun pageCount(file: File): Int = PDDocument.load(file).use { it.numberOfPages }

    fun rotations(file: File): List<Int> = PDDocument.load(file).use { doc -> (0 until doc.numberOfPages).map { doc.getPage(it).rotation } }

    fun sizes(file: File): List<Pair<Float, Float>> = PDDocument.load(file).use { doc ->
        (0 until doc.numberOfPages).map { doc.getPage(it).mediaBox.let { b -> b.width to b.height } }
    }

    fun hasOutline(file: File): Boolean = PDDocument.load(file).use { it.documentCatalog.documentOutline?.firstChild != null }

    data class FontFacts(val embedded: Boolean, val hasToUnicode: Boolean, val fontFileBytes: Int)

    /** Per page, per font resource: embedded flag, ToUnicode presence and embedded font program size. */
    fun fontFacts(file: File, pageIndex: Int): List<FontFacts> = PDDocument.load(file).use { doc ->
        val res = doc.getPage(pageIndex).resources
        res.fontNames.map { name ->
            val font: PDFont = res.getFont(name)
            var bytes = 0
            if (font is PDType0Font) {
                bytes = font.descendantFont.fontDescriptor?.fontFile2?.toByteArray()?.size ?: 0
            }
            FontFacts(font.isEmbedded, font.cosObject.containsKey(COSName.TO_UNICODE), bytes)
        }
    }

    /** Sizes (in bytes, decoded) of all image XObjects on a page. */
    fun imageBytes(file: File, pageIndex: Int): List<Int> = PDDocument.load(file).use { doc ->
        val res = doc.getPage(pageIndex).resources
        res.xObjectNames.mapNotNull { n ->
            val x = res.getXObject(n)
            if (x is PDImageXObject) x.cosObject.length.toInt() else null
        }
    }

    fun linkCount(file: File, pageIndex: Int): Int = PDDocument.load(file).use { it.getPage(pageIndex).annotations.size }
}
