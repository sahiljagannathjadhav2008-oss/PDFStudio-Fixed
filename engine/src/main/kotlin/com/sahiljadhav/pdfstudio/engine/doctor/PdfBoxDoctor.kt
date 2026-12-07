package com.sahiljadhav.pdfstudio.engine.doctor

import com.sahiljadhav.pdfstudio.engine.api.PdfDoctor
import com.sahiljadhav.pdfstudio.engine.core.CancellationToken
import com.sahiljadhav.pdfstudio.engine.core.PdfPasswordException
import com.sahiljadhav.pdfstudio.engine.core.ProgressInfo
import com.sahiljadhav.pdfstudio.engine.core.ProgressSink
import com.sahiljadhav.pdfstudio.engine.core.throwIfCancelled
import com.sahiljadhav.pdfstudio.engine.impl.PRODUCER
import com.sahiljadhav.pdfstudio.engine.impl.loadPdf
import com.tom_roush.pdfbox.contentstream.operator.Operator
import com.tom_roush.pdfbox.cos.COSBase
import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.cos.COSStream
import com.tom_roush.pdfbox.pdfparser.PDFStreamParser
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.common.PDStream
import com.tom_roush.pdfbox.pdmodel.font.PDCIDFontType2
import com.tom_roush.pdfbox.pdmodel.font.PDFont
import com.tom_roush.pdfbox.pdmodel.font.PDSimpleFont
import com.tom_roush.pdfbox.pdmodel.font.PDType0Font
import com.tom_roush.pdfbox.text.PDFTextStripper
import com.tom_roush.pdfbox.text.TextPosition
import com.tom_roush.pdfbox.util.Matrix
import com.tom_roush.pdfbox.util.Vector
import java.io.File
import java.util.IdentityHashMap
import java.util.zip.Inflater

/**
 * PDF Doctor: Detect -> Diagnose -> Repair -> Validate.
 * Repairs always try to PRESERVE the original font and appearance; a substitute font is never injected automatically.
 */
internal class PdfBoxDoctor(private val tempDir: File) : PdfDoctor {

    // ------------------------------------------------------------------ analysis

    private class FontStats(val font: PDFont) {
        val pages = sortedSetOf<Int>()
        val codes = HashSet<Int>()
        val unmapped = HashSet<Int>()
        var devanagari = 0
        var latin = 0
        var pua = 0
        var replacement = 0
        val missingGlyphCodes = HashSet<Int>()
        val text = StringBuilder()
    }

    private class Collector : PDFTextStripper() {
        val fonts = IdentityHashMap<COSDictionary, FontStats>()
        override fun showGlyph(textRenderingMatrix: Matrix, font: PDFont, code: Int, unicode: String?, displacement: Vector) {
            val st = fonts.getOrPut(font.cosObject) { FontStats(font) }
            st.pages.add(currentPageNo)
            if (st.codes.size < 20000) st.codes.add(code)
            if (unicode == null || unicode.isEmpty()) {
                if (st.unmapped.size < 20000) st.unmapped.add(code)
            } else {
                for (ch in unicode) {
                    when {
                        ch in '\u0900'..'\u097F' -> st.devanagari++
                        ch == '\uFFFD' -> st.replacement++
                        ch in '\uE000'..'\uF8FF' -> st.pua++
                        ch.isLetter() -> st.latin++
                    }
                }
                if (st.text.length < 4000) st.text.append(unicode)
            }
            super.showGlyph(textRenderingMatrix, font, code, unicode, displacement)
        }
    }

    private fun stripPrefix(name: String?): String = (name ?: "?").replace(Regex("^[A-Z]{6}\\+"), "")

    private val legacyDevanagari = Regex("(?i)(kruti|devlys|shree|shusha|walkman|chanakya|apsdv|aps-dv|akruti|agra|dvb-|dvt-|dvbw|surekh-?legacy)")

    private fun streamIntact(s: COSStream): Boolean {
        return try {
            val filters = s.getFilters()
            val raw = s.createRawInputStream().use { it.readBytes() }
            if (filters is COSName && filters == COSName.FLATE_DECODE) {
                val inf = Inflater()
                inf.setInput(raw)
                val buf = ByteArray(16384)
                while (!inf.finished()) {
                    val n = inf.inflate(buf)
                    if (n == 0 && (inf.needsInput() || inf.needsDictionary())) break
                }
                val ok = inf.finished()
                inf.end()
                ok
            } else {
                s.createInputStream().use { it.readBytes() }
                true
            }
        } catch (e: Exception) {
            false
        }
    }

    private fun contentStreams(page: PDPage): List<COSStream> {
        val c = page.cosObject.getDictionaryObject(COSName.CONTENTS)
        return when (c) {
            is COSStream -> listOf(c)
            is com.tom_roush.pdfbox.cos.COSArray -> (0 until c.size()).mapNotNull { c.getObject(it) as? COSStream }
            else -> emptyList()
        }
    }

    override fun healthCheck(input: File, password: String?, progress: ProgressSink, cancel: CancellationToken): HealthReport {
        progress.report(ProgressInfo("Checking file structure", 0.05f))
        val facts = StructureCheck.inspect(input)
        val doc: PDDocument = try {
            loadPdf(input, password, tempDir)
        } catch (e: PdfPasswordException) {
            throw e
        } catch (e: Exception) {
            return HealthReport(
                StructureStatus.DAMAGED, 0, null, emptyList(), emptyList(), emptyList(),
                listOf(
                    HealthCheckItem(Severity.ERROR, "The document cannot be opened", "No readable page tree or catalog was found by the parser."),
                    HealthCheckItem(Severity.INFO, "A deeper structural recovery can be attempted", "Repair will scan the file for page objects and rebuild the catalog."),
                ),
                listOf(RepairRecommendation(RepairStrategy.REBUILD_XREF_AND_STRUCTURE, null, "Scan the raw file for page objects and rebuild the cross-reference table, catalog and page tree.")),
            )
        }
        doc.use { d ->
            val items = ArrayList<HealthCheckItem>()
            val recs = ArrayList<RepairRecommendation>()
            val pageCount = d.numberOfPages
            val claimed = runCatching { d.pages.cosObject.getInt(COSName.COUNT, -1).takeIf { it >= 0 } }.getOrNull()

            // ---- structure
            val unreadable = ArrayList<Int>()
            for (i in 0 until pageCount) {
                cancel.throwIfCancelled()
                progress.report(ProgressInfo("Checking page streams", 0.1f + 0.2f * i / pageCount.coerceAtLeast(1), i + 1, pageCount))
                if (contentStreams(d.getPage(i)).any { !streamIntact(it) }) unreadable.add(i + 1)
            }
            val structure = when {
                pageCount == 0 -> StructureStatus.DAMAGED
                unreadable.isNotEmpty() || (claimed != null && claimed != pageCount) -> StructureStatus.DAMAGED
                !facts.allHealthy -> StructureStatus.RECOVERABLE
                else -> StructureStatus.VALID
            }
            when (structure) {
                StructureStatus.VALID -> items.add(HealthCheckItem(Severity.OK, "PDF structure valid"))
                StructureStatus.RECOVERABLE -> {
                    val why = buildList {
                        if (!facts.headerOk) add("missing %PDF header")
                        if (!facts.eofOk) add("missing %%EOF marker")
                        if (!facts.startxrefFound) add("no startxref")
                        else if (!facts.startxrefPointsToXref) add("startxref does not point to a cross-reference table")
                        if (facts.xrefEntriesBad > 0) add("${facts.xrefEntriesBad} of ${facts.xrefEntriesChecked} cross-reference entries point to the wrong place")
                        if (!facts.trailerHasRoot) add("trailer without /Root")
                    }
                    items.add(HealthCheckItem(Severity.WARNING, "Cross-reference/trailer damage (the parser can recover the document)", why.joinToString("; ")))
                    recs.add(RepairRecommendation(RepairStrategy.REBUILD_XREF_AND_STRUCTURE, null, "Rewrite the file with a fresh cross-reference table and trailer."))
                }
                else -> {
                    if (claimed != null && claimed != pageCount) items.add(HealthCheckItem(Severity.ERROR, "Page tree damaged", "The document claims $claimed pages but only $pageCount could be reached."))
                    if (unreadable.isNotEmpty()) items.add(HealthCheckItem(Severity.ERROR, "Corrupted page content on page(s) ${unreadable.joinToString()}", "Only the readable part of those pages can be recovered."))
                    recs.add(RepairRecommendation(RepairStrategy.REBUILD_XREF_AND_STRUCTURE, null, "Rebuild structure and keep every readable part; unreadable data cannot be restored."))
                }
            }
            items.add(HealthCheckItem(Severity.OK, "$pageCount page(s)"))

            // ---- fonts & text
            val collector = Collector()
            val resourceFindings = ArrayList<ResourceFinding>()
            for (i in 0 until pageCount) {
                cancel.throwIfCancelled()
                progress.report(ProgressInfo("Analysing fonts and text", 0.3f + 0.6f * i / pageCount.coerceAtLeast(1), i + 1, pageCount))
                val page = d.getPage(i)
                try {
                    collector.startPage = i + 1
                    collector.endPage = i + 1
                    collector.getText(d)
                } catch (e: Exception) {
                    resourceFindings.add(ResourceFinding(i + 1, Severity.WARNING, "Text could not be analysed on this page"))
                }
                resourceFindings.addAll(missingResources(page, i + 1))
            }
            val findings = collector.fonts.values.map { toFinding(it) }
            if (findings.isEmpty()) items.add(HealthCheckItem(Severity.INFO, "No text fonts used (image-only or empty pages)"))
            else {
                items.add(HealthCheckItem(Severity.OK, "${findings.size} font(s) used by text"))
                val notEmbedded = findings.filter { FontIssue.NOT_EMBEDDED in it.issues }
                if (notEmbedded.isNotEmpty()) items.add(HealthCheckItem(Severity.WARNING, "${notEmbedded.size} font(s) are not embedded", notEmbedded.joinToString { it.baseFont }))
            }
            for (f in findings) addFontItems(f, items, recs)
            for (r in resourceFindings) items.add(HealthCheckItem(r.severity, "Page ${r.pageNumber}: ${r.description}"))
            val devTotal = findings.sumOf { it.devanagariCharCount }
            if (devTotal > 0) {
                val risky = findings.any { f -> f.issues.any { it in setOf(FontIssue.NOT_EMBEDDED, FontIssue.MISSING_TO_UNICODE, FontIssue.BROKEN_TO_UNICODE, FontIssue.LEGACY_DEVANAGARI_FONT, FontIssue.DEVANAGARI_ORDER_SUSPECT, FontIssue.MISSING_GLYPHS) } && f.devanagariCharCount > 0 }
                items.add(
                    if (risky) HealthCheckItem(Severity.WARNING, "Possible Devanagari compatibility issue", "$devTotal Devanagari characters found; see the font findings above.")
                    else HealthCheckItem(Severity.OK, "Devanagari text looks consistent", "$devTotal Devanagari characters with embedded fonts and valid Unicode mapping."),
                )
            }
            progress.report(ProgressInfo("Done", 1f))
            return HealthReport(structure, pageCount, claimed, unreadable, findings, resourceFindings, items, RepairStrategyPolicy.ordered(recs))
        }
    }

    private fun toFinding(st: FontStats): FontFinding {
        val font = st.font
        val issues = ArrayList<FontIssue>()
        val baseRaw = font.name
        val embedding = when {
            font.isEmbedded -> if (Regex("^[A-Z]{6}\\+").containsMatchIn(baseRaw ?: "")) FontEmbedding.EMBEDDED_SUBSET else FontEmbedding.EMBEDDED_FULL
            runCatching { font.isStandard14 }.getOrDefault(false) -> FontEmbedding.STANDARD_14
            else -> FontEmbedding.NOT_EMBEDDED
        }
        if (embedding == FontEmbedding.NOT_EMBEDDED && font.subType != "Type3") { issues.add(FontIssue.NOT_EMBEDDED); issues.add(FontIssue.SUBSTITUTION_LIKELY) }
        val isCid = font is PDType0Font
        val encoding: String? = try {
            if (font is PDType0Font) font.cMap?.name else (font as? PDSimpleFont)?.encoding?.encodingName
        } catch (e: Exception) { null }
        val hasToUnicode = font.cosObject.containsKey(COSName.TO_UNICODE)
        val used = st.codes.size
        val unmapped = st.unmapped.size
        val textChars = st.devanagari + st.latin + st.pua + st.replacement
        val toUni = when {
            hasToUnicode && used > 0 && (st.pua + st.replacement) * 2 > textChars.coerceAtLeast(1) && (st.pua + st.replacement) > 0 -> ToUnicodeStatus.BROKEN
            hasToUnicode && unmapped > 0 -> ToUnicodeStatus.INCOMPLETE
            hasToUnicode -> ToUnicodeStatus.PRESENT
            unmapped > 0 -> ToUnicodeStatus.MISSING
            // Composite fonts with an Identity encoding only expose Unicode through ToUnicode in most viewers
            // (PDFBox alone can sometimes fall back to the font's own cmap, other readers cannot).
            font is PDType0Font && (encoding ?: "").startsWith("Identity") -> ToUnicodeStatus.MISSING
            else -> ToUnicodeStatus.NOT_REQUIRED
        }
        when (toUni) {
            ToUnicodeStatus.MISSING, ToUnicodeStatus.INCOMPLETE -> issues.add(FontIssue.MISSING_TO_UNICODE)
            ToUnicodeStatus.BROKEN -> issues.add(FontIssue.BROKEN_TO_UNICODE)
            else -> {}
        }
        if (st.pua > 0 && toUni != ToUnicodeStatus.BROKEN) issues.add(FontIssue.PRIVATE_USE_UNICODE)
        // missing glyphs (embedded CID TrueType)
        var missing: Int? = null
        if (font is PDType0Font && font.isEmbedded) {
            val d = font.descendantFont
            if (d is PDCIDFontType2) {
                val total = runCatching { d.trueTypeFont?.numberOfGlyphs ?: 0 }.getOrDefault(0)
                var m = 0
                for (c in st.codes) {
                    val gid = runCatching { d.codeToGID(c) }.getOrDefault(0)
                    if (gid <= 0 || (total > 0 && gid >= total)) m++
                }
                missing = m
                if (m > 0) issues.add(FontIssue.MISSING_GLYPHS)
            }
        }
        // legacy Devanagari fonts: viewers draw them fine, but extraction gives Latin gibberish
        val plainName = stripPrefix(baseRaw)
        if (legacyDevanagari.containsMatchIn(plainName) && st.devanagari == 0 && st.latin > 0) issues.add(FontIssue.LEGACY_DEVANAGARI_FONT)
        if (st.devanagari > 0 && Regex("(^|\\s)\\u093F[\\u0915-\\u0939]").containsMatchIn(st.text)) issues.add(FontIssue.DEVANAGARI_ORDER_SUSPECT)
        return FontFinding(st.pages.toList(), plainName, font.subType ?: "?", embedding, encoding, toUni, isCid, missing, issues.distinct(), used, unmapped, st.devanagari)
    }

    private fun addFontItems(f: FontFinding, items: ArrayList<HealthCheckItem>, recs: ArrayList<RepairRecommendation>) {
        val where = "pages ${f.pageNumbers.take(8).joinToString()}"
        for (issue in f.issues) when (issue) {
            FontIssue.MISSING_TO_UNICODE -> {
                items.add(HealthCheckItem(Severity.WARNING, "Missing ToUnicode mapping: ${f.baseFont}", "${f.unmappedCodeCount} of ${f.usedCodeCount} used codes have no Unicode value ($where). Copy/search/extraction will fail."))
                recs.add(RepairRecommendation(RepairStrategy.REBUILD_TOUNICODE_FROM_EMBEDDED_FONT, f.baseFont, "Rebuild the mapping from the embedded font program. Glyph appearance is not changed."))
            }
            FontIssue.BROKEN_TO_UNICODE -> {
                items.add(HealthCheckItem(Severity.WARNING, "Broken ToUnicode mapping: ${f.baseFont}", "The mapping yields private-use or replacement characters ($where)."))
                recs.add(RepairRecommendation(RepairStrategy.REBUILD_TOUNICODE_FROM_EMBEDDED_FONT, f.baseFont, "Replace the broken mapping with one rebuilt from the embedded font program."))
            }
            FontIssue.NOT_EMBEDDED -> {
                items.add(HealthCheckItem(Severity.WARNING, "Font not embedded: ${f.baseFont}", "Viewers substitute another font ($where). The original font program is not in the file, so it cannot be recovered offline."))
                if (f.devanagariCharCount > 0) items.add(HealthCheckItem(Severity.WARNING, "Devanagari text uses a non-embedded font: ${f.baseFont}", "Substituting another font would break conjuncts; re-export the document from its source with fonts embedded."))
            }
            FontIssue.MISSING_GLYPHS -> items.add(HealthCheckItem(Severity.ERROR, "Missing glyphs in embedded font: ${f.baseFont}", "${f.missingGlyphCount} used character code(s) have no glyph in the font file ($where). This cannot be repaired from the file."))
            FontIssue.LEGACY_DEVANAGARI_FONT -> items.add(HealthCheckItem(Severity.WARNING, "Legacy (non-Unicode) Devanagari font: ${f.baseFont}", "Text is drawn correctly but extracts as Latin letters. Converting legacy encodings is not supported in this version."))
            FontIssue.DEVANAGARI_ORDER_SUSPECT -> items.add(HealthCheckItem(Severity.WARNING, "Devanagari character order looks visual instead of logical: ${f.baseFont}", "A vowel sign appears before its consonant in extracted text ($where)."))
            FontIssue.PRIVATE_USE_UNICODE -> items.add(HealthCheckItem(Severity.INFO, "Some characters map to private-use code points: ${f.baseFont}", where))
            else -> {}
        }
    }

    private fun missingResources(page: PDPage, pageNo: Int): List<ResourceFinding> {
        val out = ArrayList<ResourceFinding>()
        val res = page.resources ?: return out
        try {
            val parser = PDFStreamParser(page)
            parser.parse()
            val tokens = parser.tokens
            val operands = ArrayList<COSBase>()
            val reported = HashSet<String>()
            for (t in tokens) {
                if (t is Operator) {
                    val first = operands.firstOrNull() as? COSName
                    val what: String? = when (t.name) {
                        "Tf" -> if (first != null && runCatching { res.getFont(first) }.getOrNull() == null) "font /${first.name}" else null
                        "Do" -> if (first != null && runCatching { res.getXObject(first) }.getOrNull() == null) "object /${first.name}" else null
                        "gs" -> if (first != null && runCatching { res.getExtGState(first) }.getOrNull() == null) "graphics state /${first.name}" else null
                        else -> null
                    }
                    if (what != null && reported.add(what)) out.add(ResourceFinding(pageNo, Severity.WARNING, "$what is used but missing from the page resources"))
                    operands.clear()
                } else if (t is COSBase) operands.add(t)
            }
        } catch (e: Exception) {
            // content stream cannot be tokenised; reported through the stream-integrity check
        }
        return out
    }

    // ------------------------------------------------------------------ repair

    override fun repair(input: File, output: File, plan: List<RepairRecommendation>, progress: ProgressSink, cancel: CancellationToken): DoctorRepairResult {
        val actions = ArrayList<String>()
        val limits = ArrayList<String>()
        var source = input
        var recovered: File? = null
        val doc: PDDocument = try {
            loadPdf(source, null, tempDir)
        } catch (e: PdfPasswordException) {
            throw e
        } catch (e: Exception) {
            progress.report(ProgressInfo("Searching the file for page objects", 0.1f))
            val synth = CatalogRecovery.synthesize(input, File(tempDir, "recover-${System.nanoTime()}.pdf"))
                ?: return DoctorRepairResult(RepairOutcome.NONE, emptyList(), PostRepairValidation(false, false, emptyList()),
                    "No page objects could be found in this file, so nothing could be recovered.")
            recovered = synth.file
            actions.add("Located ${synth.pages} page object(s) by scanning the raw file and rebuilt the catalog and page tree.")
            loadPdf(synth.file, null, tempDir)
        }
        var pagesBefore = 0
        try {
            pagesBefore = doc.numberOfPages
            cancel.throwIfCancelled()
            val facts = StructureCheck.inspect(input)
            if (!facts.allHealthy && recovered == null) actions.add("Rebuilt the cross-reference table and trailer.")

            progress.report(ProgressInfo("Analysing fonts", 0.3f))
            val collector = Collector()
            for (i in 0 until pagesBefore) {
                cancel.throwIfCancelled()
                runCatching { collector.startPage = i + 1; collector.endPage = i + 1; collector.getText(doc) }
            }
            var rebuilt = 0
            for (st in collector.fonts.values) {
                val f = toFinding(st)
                val needs = f.toUnicode in setOf(ToUnicodeStatus.MISSING, ToUnicodeStatus.BROKEN, ToUnicodeStatus.INCOMPLETE)
                if (!needs) continue
                val font = st.font
                if (font is PDType0Font && font.isEmbedded && ToUnicodeBuilder.supports(font)) {
                    val r = ToUnicodeBuilder.build(font, st.codes)
                    if (r != null && r.cmap != null) {
                        val stream = PDStream(doc)
                        stream.createOutputStream(COSName.FLATE_DECODE).use { it.write(r.cmap.toByteArray(Charsets.ISO_8859_1)) }
                        font.cosObject.setItem(COSName.TO_UNICODE, stream)
                        rebuilt++
                        actions.add("Rebuilt the ToUnicode map of ${f.baseFont} from the embedded font (${r.mapped} codes mapped).")
                        if (r.unmapped > 0) limits.add("${r.unmapped} glyph(s) of ${f.baseFont} have no recoverable Unicode value (typically conjunct/matra variants).")
                    } else limits.add("${f.baseFont}: the mapping cannot be rebuilt because ${r?.reason ?: "no Unicode information could be derived"}. The OCR tool can add a searchable text layer instead.")
                } else limits.add("${f.baseFont}: the mapping cannot be rebuilt automatically (${if (!font.isEmbedded) "font is not embedded" else "unsupported font type"}).")
            }
            for (st in collector.fonts.values) {
                val f = toFinding(st)
                if (FontIssue.NOT_EMBEDDED in f.issues) limits.add("${f.baseFont} is not embedded; its original font program is not in the file, so appearance was left untouched (no substitute font was injected).")
                if (FontIssue.LEGACY_DEVANAGARI_FONT in f.issues) limits.add("${f.baseFont} is a legacy Devanagari font; its text cannot be converted to Unicode automatically.")
                if (FontIssue.MISSING_GLYPHS in f.issues) limits.add("${f.baseFont} lacks glyphs for some characters; this cannot be repaired from the file.")
            }
            progress.report(ProgressInfo("Writing repaired PDF", 0.8f))
            doc.documentInformation.producer = PRODUCER
            doc.save(output)
        } catch (t: Throwable) {
            runCatching { output.delete() }
            throw t
        } finally {
            doc.close()
            recovered?.let { runCatching { it.delete() } }
        }
        // ---- validate by reopening and re-analysing the output
        progress.report(ProgressInfo("Validating the result", 0.9f))
        val after = try { healthCheck(output, null, ProgressSink.NONE, cancel) } catch (e: Exception) { null }
        val reopened = after != null
        val remaining = after?.fonts?.flatMap { it.issues }?.distinct()?.filter { it != FontIssue.SUBSTITUTION_LIKELY }.orEmpty()
        val pagesAfter = after?.pageCount ?: 0
        val validation = PostRepairValidation(reopened, pagesAfter == pagesBefore && pagesAfter > 0, remaining)
        val fullyHealthy = after != null && after.structure == StructureStatus.VALID && remaining.isEmpty() && limits.isEmpty()
        val damagedParts = after != null && after.unreadablePages.isNotEmpty()
        val outcome = when {
            !reopened || pagesAfter == 0 -> RepairOutcome.NONE
            fullyHealthy && !damagedParts -> RepairOutcome.FULL
            else -> RepairOutcome.PARTIAL
        }
        if (damagedParts) limits.add("Page(s) ${after!!.unreadablePages.joinToString()} contain corrupted data; only the readable part could be kept.")
        val message = when (outcome) {
            RepairOutcome.FULL -> "Repaired. The repaired PDF was reopened and re-checked: structure valid, ${pagesAfter} page(s)."
            RepairOutcome.PARTIAL -> "Partially repaired. " + limits.joinToString(" ")
            RepairOutcome.NONE -> "The repair could not produce a usable PDF."
        }
        return DoctorRepairResult(outcome, actions + limits.map { "Limitation: $it" }, validation, message)
    }
}
