package com.sahiljadhav.pdfstudio.engine.features

import com.sahiljadhav.pdfstudio.engine.api.PdfALevel
import com.sahiljadhav.pdfstudio.engine.api.PdfAResources
import com.sahiljadhav.pdfstudio.engine.api.PdfValidator
import com.sahiljadhav.pdfstudio.engine.core.CancellationToken
import com.sahiljadhav.pdfstudio.engine.core.FileNames
import com.sahiljadhav.pdfstudio.engine.core.OperationResult
import com.sahiljadhav.pdfstudio.engine.core.ProgressInfo
import com.sahiljadhav.pdfstudio.engine.core.ProgressSink
import com.sahiljadhav.pdfstudio.engine.core.throwIfCancelled
import com.sahiljadhav.pdfstudio.engine.impl.PRODUCER
import com.sahiljadhav.pdfstudio.engine.impl.loadPdf
import com.tom_roush.pdfbox.contentstream.operator.Operator
import com.tom_roush.pdfbox.cos.COSArray
import com.tom_roush.pdfbox.cos.COSBase
import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.cos.COSStream
import com.tom_roush.pdfbox.cos.COSString
import com.tom_roush.pdfbox.pdfparser.PDFStreamParser
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDResources
import com.tom_roush.pdfbox.pdmodel.common.PDMetadata
import com.tom_roush.pdfbox.pdmodel.common.PDStream
import com.tom_roush.pdfbox.pdmodel.font.PDFont
import com.tom_roush.pdfbox.pdmodel.font.PDSimpleFont
import com.tom_roush.pdfbox.pdmodel.font.PDTrueTypeFont
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import com.tom_roush.pdfbox.pdmodel.font.encoding.Encoding
import com.tom_roush.pdfbox.pdmodel.font.encoding.MacRomanEncoding
import com.tom_roush.pdfbox.pdmodel.font.encoding.StandardEncoding
import com.tom_roush.pdfbox.pdmodel.font.encoding.WinAnsiEncoding
import com.tom_roush.pdfbox.pdmodel.graphics.form.PDFormXObject
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotation
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.util.Calendar
import java.util.IdentityHashMap
import java.util.TimeZone

/** The document cannot be converted without damaging it; the message tells the user why in plain language. */
class PdfAConversionException(message: String) : IOException(message)

/**
 * PDF/A-1b and PDF/A-2b conversion for the common cases: embeds substitute fonts for non-embedded standard fonts, adds an sRGB output
 * intent and XMP metadata, removes forbidden features (encryption, JavaScript, embedded files, LZW, hidden/appearance-less
 * annotations) and refuses documents it cannot convert faithfully (CMYK colour, transparency for A-1b, non-embeddable fonts).
 * The result is checked by an internal structural verifier; it has NOT been validated by veraPDF inside the app. During development
 * A-1b output is checked with Apache PDFBox Preflight.
 */
class PdfAOperations internal constructor(
    private val tempDir: File,
    validator: PdfValidator,
    private val resources: PdfAResources,
) {
    private val finisher = ResultFinisher(validator)

    fun convert(input: File, password: String?, level: PdfALevel, outDir: File, baseName: String, progress: ProgressSink, cancel: CancellationToken): OperationResult {
        val out = FileNames.uniqueFile(outDir, "${baseName}_${if (level == PdfALevel.PDFA_1B) "PDFA-1b" else "PDFA-2b"}.pdf")
        val notes = ArrayList<String>()
        val doc = loadPdf(input, password, tempDir)
        var pages = 0
        try {
            pages = doc.numberOfPages
            if (doc.isEncrypted) { doc.isAllSecurityToBeRemoved = true; notes.add("Encryption was removed (PDF/A forbids it).") }
            val a1 = level == PdfALevel.PDFA_1B
            progress.report(ProgressInfo("Checking the document", 0.05f))
            val blockers = ArrayList<String>()
            scanContent(doc, a1, blockers, cancel)
            if (blockers.isNotEmpty()) throw PdfAConversionException("This document cannot be converted to ${if (a1) "PDF/A-1b" else "PDF/A-2b"} without changing how it looks:\n• " + blockers.distinct().joinToString("\n• "))
            progress.report(ProgressInfo("Embedding fonts", 0.3f))
            embedFonts(doc, notes, cancel)
            progress.report(ProgressInfo("Cleaning forbidden features", 0.55f))
            cleanFeatures(doc, a1, notes)
            progress.report(ProgressInfo("Adding colour profile and metadata", 0.8f))
            addOutputIntent(doc)
            addMetadata(doc, level)
            doc.document.documentID = COSArray().also { a ->
                val id = ByteArray(16).also { java.security.SecureRandom().nextBytes(it) }
                a.add(COSString(id)); a.add(COSString(id))
            }
            doc.documentInformation.producer = PRODUCER
            cancel.throwIfCancelled()
            doc.save(out)
        } catch (t: Throwable) {
            runCatching { out.delete() }
            throw t
        } finally {
            doc.close()
        }
        val problems = verify(out, level)
        if (problems.isNotEmpty()) {
            out.delete()
            throw PdfAConversionException("The converted file did not pass the PDF/A self-check: " + problems.joinToString("; "))
        }
        notes.add("Self-check passed (XMP identification, output intent, embedded fonts, no encryption/JavaScript). The file was not run through an external PDF/A validator such as veraPDF.")
        return finisher.finish(listOf(ResultFinisher.Item(out, pages, if (level == PdfALevel.PDFA_1B) "PDF/A-1b" else "PDF/A-2b", notes)))
    }

    // ------------------------------------------------------------------ analysis

    private fun forEachResources(doc: PDDocument, body: (PDResources) -> Unit) {
        val seen = IdentityHashMap<Any, Boolean>()
        fun visit(r: PDResources?) {
            if (r == null || seen.put(r.cosObject, true) != null) return
            body(r)
            for (n in r.xObjectNames) (runCatching { r.getXObject(n) }.getOrNull() as? PDFormXObject)?.let { visit(it.resources) }
            for (n in r.patternNames) (runCatching { r.getPattern(n) }.getOrNull() as? com.tom_roush.pdfbox.pdmodel.graphics.pattern.PDTilingPattern)?.let { visit(it.resources) }
        }
        for (i in 0 until doc.numberOfPages) {
            val p = doc.getPage(i)
            visit(p.resources)
            for (a in runCatching { p.annotations }.getOrDefault(emptyList())) {
                val n = a.appearance?.normalAppearance
                if (n != null) {
                    if (n.isStream) visit(n.appearanceStream.resources)
                    else if (n.isSubDictionary) n.subDictionary.values.forEach { visit(it.resources) }
                }
            }
        }
    }

    private fun scanContent(doc: PDDocument, a1: Boolean, blockers: MutableList<String>, cancel: CancellationToken) {
        for (i in 0 until doc.numberOfPages) {
            cancel.throwIfCancelled()
            val page = doc.getPage(i)
            if (a1 && page.cosObject.getCOSDictionary(COSName.GROUP)?.getCOSName(COSName.S) == COSName.getPDFName("Transparency")) blockers.add("page ${i + 1} uses a transparency group, which PDF/A-1 forbids (PDF/A-2b allows it)")
            try {
                var ops = 0
                var last: Any? = null
                val parser = PDFStreamParser(page)
                parser.parse()
                for (t in parser.tokens) {
                    if (t is Operator) {
                        if (t.name == "k" || t.name == "K") ops++
                        if ((t.name == "cs" || t.name == "CS") && last is COSName && last.name == "DeviceCMYK") ops++
                    }
                    last = t
                }
                if (ops > 0) blockers.add("page ${i + 1} uses CMYK colours; this version only supplies an RGB colour profile")
            } catch (e: Exception) { /* unreadable content is reported by PDF Doctor */ }
        }
        forEachResources(doc) { res ->
            for (n in res.extGStateNames) {
                val gs = runCatching { res.getExtGState(n) }.getOrNull() ?: continue
                val d = gs.cosObject
                if (a1) {
                    if ((gs.strokingAlphaConstant ?: 1f) < 1f || (gs.nonStrokingAlphaConstant ?: 1f) < 1f) blockers.add("it uses transparency (opacity), which PDF/A-1 forbids (PDF/A-2b allows it)")
                    if (d.containsKey(COSName.SMASK) && d.getDictionaryObject(COSName.SMASK) is COSDictionary) blockers.add("it uses soft masks, which PDF/A-1 forbids (PDF/A-2b allows them)")
                    val bm = d.getDictionaryObject(COSName.BM)
                    if (bm is COSName && bm != COSName.getPDFName("Normal") && bm != COSName.getPDFName("Compatible")) blockers.add("it uses blend modes, which PDF/A-1 forbids (PDF/A-2b allows them)")
                }
                if (d.containsKey(COSName.TR) || d.containsKey(COSName.getPDFName("TR2"))) blockers.add("it uses transfer functions, which PDF/A forbids")
            }
            for (n in res.xObjectNames) {
                val x = runCatching { res.getXObject(n) }.getOrNull()
                if (x is com.tom_roush.pdfbox.pdmodel.graphics.image.PDImageXObject) {
                    if (a1 && x.cosObject.containsKey(COSName.SMASK)) blockers.add("an image has a soft mask (transparency), which PDF/A-1 forbids (PDF/A-2b allows it)")
                    val csn = runCatching { x.colorSpace.name }.getOrNull()
                    if (csn == "DeviceCMYK" || csn == "DeviceN" || csn == "Separation") blockers.add("an image uses the $csn colour space; this version only supplies an RGB colour profile")
                    if (x.cosObject.containsKey(COSName.getPDFName("OPI"))) blockers.add("an image uses OPI, which PDF/A forbids")
                }
            }
            for (n in res.fontNames) {
                val f = runCatching { res.getFont(n) }.getOrNull() ?: continue
                if (f.isEmbedded || f.subType == "Type3") continue
                if (f !is PDSimpleFont) { blockers.add("the font \"${f.name}\" is not embedded and cannot be replaced safely"); continue }
                if (substituteFor(f) == null) blockers.add("the font \"${f.name}\" is not embedded and has an encoding that cannot be replaced safely")
            }
        }
        if (a1 && doc.documentCatalog.cosObject.containsKey(COSName.getPDFName("OCProperties"))) blockers.add("it uses optional content (layers), which PDF/A-1 forbids (PDF/A-2b allows it)")
    }

    // ------------------------------------------------------------------ fonts

    private class Sub(val family: String, val bold: Boolean, val italic: Boolean, val encoding: Encoding)

    private fun substituteFor(f: PDSimpleFont): Sub? {
        val name = (f.name ?: "").replace(Regex("^[A-Z]{6}\\+"), "").lowercase()
        if (name.contains("symbol") || name.contains("dingbat") || name.contains("wingdings")) return null
        val flags = f.fontDescriptor?.flags ?: 0
        val serif = name.contains("times") || name.contains("serif") && !name.contains("sans") || name.contains("georgia") || name.contains("garamond") || name.contains("palatino") || name.contains("book") || (flags and 2) != 0 && !name.contains("arial") && !name.contains("helvetica")
        val mono = name.contains("courier") || name.contains("mono") || name.contains("consolas") || (flags and 1) != 0
        val family = if (mono) "Mono" else if (serif) "Serif" else "Sans"
        val bold = name.contains("bold") || name.contains("black") || name.contains("heavy") || (flags and 0x40000) != 0
        val italic = name.contains("italic") || name.contains("oblique") || (flags and 0x40) != 0
        val enc: Encoding = when (runCatching { f.encoding?.encodingName }.getOrNull()) {
            "WinAnsiEncoding" -> WinAnsiEncoding.INSTANCE
            "MacRomanEncoding" -> MacRomanEncoding.INSTANCE
            "StandardEncoding" -> StandardEncoding.INSTANCE
            else -> return null
        }
        return Sub(family, bold, italic, enc)
    }

    private fun embedFonts(doc: PDDocument, notes: MutableList<String>, cancel: CancellationToken) {
        val cache = HashMap<String, PDFont>()
        var replaced = 0
        val names = LinkedHashSet<String>()
        forEachResources(doc) { res ->
            for (n in res.fontNames.toList()) {
                cancel.throwIfCancelled()
                val f = runCatching { res.getFont(n) }.getOrNull() ?: continue
                if (f.isEmbedded || f.subType == "Type3" || f !is PDSimpleFont) continue
                val sub = substituteFor(f) ?: continue
                val key = "${sub.family}|${sub.bold}|${sub.italic}|${sub.encoding.encodingName}"
                val nf = cache.getOrPut(key) {
                    val stream = resources.liberation(sub.family, sub.bold, sub.italic)
                        ?: throw PdfAConversionException("A substitute font for \"${f.name}\" is not available in this build.")
                    stream.use { PDTrueTypeFont.load(doc, it, sub.encoding) }
                }
                res.put(n, nf)
                replaced++
                names.add(f.name ?: n.name)
            }
        }
        if (replaced > 0) notes.add("PDF/A requires every font to be embedded. ${names.size} non-embedded font(s) (${names.joinToString()}) were replaced by metric-compatible Liberation fonts (SIL OFL); letter shapes may differ slightly from the original.")
    }

    // ------------------------------------------------------------------ feature removal

    private fun cleanFeatures(doc: PDDocument, a1: Boolean, notes: MutableList<String>) {
        val cat = doc.documentCatalog.cosObject
        var removed = 0
        for (key in listOf("AA", "OpenAction", "Perms", "Collection", "NeedsRendering")) {
            val v = cat.getDictionaryObject(COSName.getPDFName(key))
            if (key == "OpenAction" && !(v is COSDictionary && v.getNameAsString(COSName.S) == "JavaScript")) continue
            if (v != null) { cat.removeItem(COSName.getPDFName(key)); removed++ }
        }
        if (a1) cat.removeItem(COSName.getPDFName("OCProperties"))
        val names = cat.getDictionaryObject(COSName.NAMES) as? COSDictionary
        if (names != null) {
            for (k in listOf("JavaScript", "EmbeddedFiles", "AlternatePresentations", "Renditions")) if (names.containsKey(COSName.getPDFName(k))) { names.removeItem(COSName.getPDFName(k)); removed++ }
        }
        cat.removeItem(COSName.getPDFName("XFA"))
        (cat.getDictionaryObject(COSName.ACRO_FORM) as? COSDictionary)?.let { form ->
            form.removeItem(COSName.getPDFName("XFA"))
            form.setBoolean(COSName.getPDFName("NeedAppearances"), false)
        }
        var droppedAnnots = 0
        for (i in 0 until doc.numberOfPages) {
            val page = doc.getPage(i)
            page.cosObject.removeItem(COSName.getPDFName("AA"))
            val keep = ArrayList<PDAnnotation>()
            for (a in runCatching { page.annotations }.getOrDefault(emptyList())) {
                val sub = a.subtype ?: ""
                val action = a.cosObject.getDictionaryObject(COSName.A) as? COSDictionary
                val forbiddenAction = action != null && action.getNameAsString(COSName.S) in setOf("JavaScript", "Launch", "Sound", "Movie", "ResetForm", "ImportData", "Hide", "SetOCGState", "Rendition", "Trans", "GoTo3DView")
                if (forbiddenAction) { a.cosObject.removeItem(COSName.A); removed++ }
                a.cosObject.removeItem(COSName.getPDFName("AA"))
                if (sub in setOf("Sound", "Movie", "Screen", "3D", "RichMedia", "FileAttachment") || (a1 && sub == "FileAttachment")) { droppedAnnots++; continue }
                if (sub != "Link" && sub != "Popup" && a.appearance?.normalAppearance == null) { droppedAnnots++; continue }
                a.annotationFlags = (a.annotationFlags or 4) and 2.inv() and 32.inv()
                a.cosObject.removeItem(COSName.C.takeIf { sub == "Widget" && false } ?: COSName.getPDFName("__none__"))
                keep.add(a)
            }
            page.annotations = keep
        }
        // LZW is forbidden in PDF/A-1: re-encode with Flate
        var lzw = 0
        for (obj in doc.document.objects) {
            val s = obj.getObject() as? COSStream ?: continue
            val f = s.getDictionaryObject(COSName.FILTER)
            val isLzw = f == COSName.LZW_DECODE || (f is COSArray && (0 until f.size()).any { f.getObject(it) == COSName.LZW_DECODE })
            if (!isLzw) continue
            val data = runCatching { s.createInputStream().use { it.readBytes() } }.getOrNull() ?: continue
            s.removeItem(COSName.DECODE_PARMS)
            s.createOutputStream(COSName.FLATE_DECODE).use { it.write(data) }
            lzw++
        }
        if (removed > 0) notes.add("Removed $removed forbidden element(s): JavaScript, launch/sound actions, embedded files or similar.")
        if (droppedAnnots > 0) notes.add("Removed $droppedAnnots annotation(s) that have no visible appearance or are multimedia.")
        if (lzw > 0) notes.add("Re-encoded $lzw LZW stream(s) with Flate.")
    }

    // ------------------------------------------------------------------ output intent and metadata

    private fun addOutputIntent(doc: PDDocument) {
        val cat = doc.documentCatalog.cosObject
        val profile = resources.srgbProfile().use { it.readBytes() }
        val ps = PDStream(doc, ByteArrayInputStream(profile), COSName.FLATE_DECODE)
        ps.cosObject.setInt(COSName.N, 3)
        ps.cosObject.setItem(COSName.ALTERNATE, COSName.DEVICERGB)
        val oi = COSDictionary()
        oi.setItem(COSName.TYPE, COSName.getPDFName("OutputIntent"))
        oi.setItem(COSName.S, COSName.getPDFName("GTS_PDFA1"))
        oi.setString(COSName.getPDFName("OutputConditionIdentifier"), "sRGB IEC61966-2.1")
        oi.setString(COSName.getPDFName("OutputCondition"), "sRGB IEC61966-2.1")
        oi.setString(COSName.getPDFName("RegistryName"), "http://www.color.org")
        oi.setString(COSName.INFO, "sRGB IEC61966-2.1")
        oi.setItem(COSName.getPDFName("DestOutputProfile"), ps)
        cat.setItem(COSName.getPDFName("OutputIntents"), COSArray().also { it.add(oi) })
    }

    private fun xmlEscape(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

    private fun iso(c: Calendar): String {
        val u = Calendar.getInstance(TimeZone.getTimeZone("UTC")).also { it.timeInMillis = c.timeInMillis }
        return "%04d-%02d-%02dT%02d:%02d:%02dZ".format(u.get(Calendar.YEAR), u.get(Calendar.MONTH) + 1, u.get(Calendar.DAY_OF_MONTH), u.get(Calendar.HOUR_OF_DAY), u.get(Calendar.MINUTE), u.get(Calendar.SECOND))
    }

    private fun addMetadata(doc: PDDocument, level: PdfALevel) {
        val info = doc.documentInformation
        val created = info.creationDate ?: Calendar.getInstance()
        val modified = Calendar.getInstance()
        info.creationDate = created
        info.modificationDate = modified
        val title = info.title
        val author = info.author
        val sb = StringBuilder()
        sb.append("<?xpacket begin=\"\uFEFF\" id=\"W5M0MpCehiHzreSzNTczkc9d\"?>\n<x:xmpmeta xmlns:x=\"adobe:ns:meta/\">\n<rdf:RDF xmlns:rdf=\"http://www.w3.org/1999/02/22-rdf-syntax-ns#\">\n")
        sb.append("<rdf:Description rdf:about=\"\" xmlns:pdfaid=\"http://www.aiim.org/pdfa/ns/id/\"><pdfaid:part>${if (level == PdfALevel.PDFA_1B) 1 else 2}</pdfaid:part><pdfaid:conformance>B</pdfaid:conformance></rdf:Description>\n")
        if (title != null || author != null) {
            sb.append("<rdf:Description rdf:about=\"\" xmlns:dc=\"http://purl.org/dc/elements/1.1/\">")
            if (title != null) sb.append("<dc:title><rdf:Alt><rdf:li xml:lang=\"x-default\">${xmlEscape(title)}</rdf:li></rdf:Alt></dc:title>")
            if (author != null) sb.append("<dc:creator><rdf:Seq><rdf:li>${xmlEscape(author)}</rdf:li></rdf:Seq></dc:creator>")
            sb.append("</rdf:Description>\n")
        }
        sb.append("<rdf:Description rdf:about=\"\" xmlns:xmp=\"http://ns.adobe.com/xap/1.0/\"><xmp:CreatorTool>${xmlEscape(info.creator ?: PRODUCER)}</xmp:CreatorTool><xmp:CreateDate>${iso(created)}</xmp:CreateDate><xmp:ModifyDate>${iso(modified)}</xmp:ModifyDate></rdf:Description>\n")
        sb.append("<rdf:Description rdf:about=\"\" xmlns:pdf=\"http://ns.adobe.com/pdf/1.3/\"><pdf:Producer>${xmlEscape(PRODUCER)}</pdf:Producer></rdf:Description>\n")
        sb.append("</rdf:RDF>\n</x:xmpmeta>\n<?xpacket end=\"w\"?>")
        val md = PDMetadata(doc, ByteArrayInputStream(sb.toString().toByteArray(Charsets.UTF_8)))
        doc.documentCatalog.metadata = md
        info.producer = PRODUCER
    }

    // ------------------------------------------------------------------ self-check

    /** Returns problems found by the internal structural verifier (empty = passed). */
    fun verify(file: File, level: PdfALevel): List<String> {
        val problems = ArrayList<String>()
        loadPdf(file, null, tempDir).use { doc ->
            if (doc.isEncrypted) problems.add("file is encrypted")
            val md = doc.documentCatalog.metadata
            if (md == null) problems.add("no XMP metadata") else {
                val xmp = String(md.createInputStream().use { it.readBytes() }, Charsets.UTF_8)
                val part = if (level == PdfALevel.PDFA_1B) 1 else 2
                if (!xmp.contains("<pdfaid:part>$part</pdfaid:part>") || !xmp.contains("<pdfaid:conformance>B</pdfaid:conformance>")) problems.add("XMP does not identify PDF/A-${part}b")
            }
            val oi = doc.documentCatalog.cosObject.getDictionaryObject(COSName.getPDFName("OutputIntents"))
            if (oi !is COSArray || oi.size() == 0) problems.add("no output intent")
            if (doc.document.documentID == null) problems.add("no document ID")
            if (doc.documentCatalog.cosObject.containsKey(COSName.getPDFName("AA"))) problems.add("document-level actions present")
            forEachResources(doc) { res ->
                for (n in res.fontNames) { val f = runCatching { res.getFont(n) }.getOrNull() ?: continue; if (!f.isEmbedded && f.subType != "Type3") problems.add("font ${f.name} is not embedded") }
            }
            for (i in 0 until doc.numberOfPages) for (a in runCatching { doc.getPage(i).annotations }.getOrDefault(emptyList())) {
                if ((a.annotationFlags and 4) == 0 && a.subtype != "Popup") problems.add("annotation without the print flag on page ${i + 1}")
            }
        }
        return problems.distinct()
    }
}
