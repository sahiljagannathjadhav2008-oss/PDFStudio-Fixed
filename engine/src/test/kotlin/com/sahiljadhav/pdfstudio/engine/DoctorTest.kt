
package com.sahiljadhav.pdfstudio.engine

import com.sahiljadhav.pdfstudio.engine.core.CancellationToken
import com.sahiljadhav.pdfstudio.engine.core.ProgressSink
import com.sahiljadhav.pdfstudio.engine.doctor.FontIssue
import com.sahiljadhav.pdfstudio.engine.doctor.RepairOutcome
import com.sahiljadhav.pdfstudio.engine.doctor.RepairStrategy
import com.sahiljadhav.pdfstudio.engine.doctor.Severity
import com.sahiljadhav.pdfstudio.engine.doctor.StructureStatus
import com.sahiljadhav.pdfstudio.engine.doctor.ToUnicodeStatus
import com.sahiljadhav.pdfstudio.engine.features.DoctorOperations
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.cos.COSStream
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.common.PDStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

abstract class DoctorTest {
    @get:Rule val tmp = TemporaryFolder()
    private lateinit var env: Env
    private lateinit var out: File
    private lateinit var doctor: DoctorOperations
    private val p = ProgressSink.NONE
    private val c = CancellationToken.NONE

    @Before fun setUp() {
        env = TestEnv.create(tmp.newFolder("root"))
        out = tmp.newFolder("out")
        doctor = DoctorOperations(env.scratch, env.validator)
    }

    private fun devDoc(subset: Boolean = false) = TestPdfs.devanagari(tmp.root, "dev.pdf", listOf(TestPdfs.MARATHI, TestPdfs.HINDI, TestPdfs.MATRAS, TestPdfs.HALANT_REPH_RAKAR), "D", includeEnglish = true, subset = subset)

    private fun mutateFonts(src: File, name: String, change: (PDDocument, com.tom_roush.pdfbox.cos.COSDictionary) -> Unit): File {
        val f = File(tmp.root, name)
        PDDocument.load(src).use { doc ->
            val seen = HashSet<com.tom_roush.pdfbox.cos.COSDictionary>()
            for (i in 0 until doc.numberOfPages) {
                val res = doc.getPage(i).resources
                for (n in res.fontNames) {
                    val d = res.getFont(n).cosObject
                    if (seen.add(d)) change(doc, d)
                }
            }
            doc.save(f)
        }
        return f
    }

    private fun stripToUnicode(src: File) = mutateFonts(src, "nounicode.pdf") { _, d -> if (d.getNameAsString(COSName.SUBTYPE) == "Type0") d.removeItem(COSName.TO_UNICODE) }

    private fun brokenToUnicode(src: File) = mutateFonts(src, "brokenuni.pdf") { doc, d ->
        if (d.getNameAsString(COSName.SUBTYPE) == "Type0") {
            val cmap = "/CIDInit /ProcSet findresource begin 12 dict begin begincmap /CMapName /X def /CMapType 2 def\n1 begincodespacerange <0000> <FFFF> endcodespacerange\n1 beginbfrange <0000> <FFFF> <E000> endbfrange\nendcmap CMapName currentdict /CMap defineresource pop end end"
            val s = PDStream(doc)
            s.createOutputStream().use { it.write(cmap.toByteArray()) }
            d.setItem(COSName.TO_UNICODE, s)
        }
    }

    private fun allText(f: File) = (1..TestPdfs.pageCount(f)).map { TestPdfs.pageText(f, it) }

    @Test fun healthyDevanagariPdfHasNoFontIssues() {
        val r = doctor.healthCheck(devDoc(), null, p, c)
        assertEquals(StructureStatus.VALID, r.structure)
        assertEquals(4, r.pageCount)
        assertTrue(r.fonts.any { it.devanagariCharCount > 0 && it.embedding.name.startsWith("EMBEDDED") && it.toUnicode == ToUnicodeStatus.PRESENT })
        assertTrue("no issue expected: ${r.fonts.map { it.baseFont to it.issues }}", r.fonts.all { it.issues.isEmpty() })
        assertTrue(r.items.any { it.severity == Severity.OK && it.title.contains("Devanagari") })
        assertTrue(r.recommendations.isEmpty())
    }

    @Test fun missingToUnicodeIsDiagnosedAndRepairedFromTheEmbeddedFont() {
        val original = devDoc()
        val broken = stripToUnicode(original)
        val report = doctor.healthCheck(broken, null, p, c)
        val f = report.fonts.first { it.isCidKeyed }
        assertEquals(ToUnicodeStatus.MISSING, f.toUnicode)
        assertTrue(FontIssue.MISSING_TO_UNICODE in f.issues)
        assertTrue(report.recommendations.any { it.strategy == RepairStrategy.REBUILD_TOUNICODE_FROM_EMBEDDED_FONT })
        assertTrue(report.recommendations.none { it.strategy == RepairStrategy.REPLACE_WITH_FALLBACK_FONT })

        val o = doctor.repair(broken, out, "fix", p, c)
        assertEquals(RepairOutcome.FULL, o.repair.outcome)
        val fixed = o.result!!.outputs.single().file
        assertEquals("text must extract exactly like the untouched original", allText(original), allText(fixed))
        assertEquals("font program, embedding and appearance untouched", TestPdfs.fontFacts(original, 0).map { it.fontFileBytes }, TestPdfs.fontFacts(fixed, 0).map { it.fontFileBytes })
        assertTrue(TestPdfs.fontFacts(fixed, 0).any { it.hasToUnicode })
        assertTrue(o.repair.validation.reopened && o.repair.validation.pageCountMatches && o.repair.validation.remainingIssues.isEmpty())
        assertTrue(o.after!!.fonts.all { it.issues.isEmpty() })
        // the rebuilt map must agree with the original ToUnicode map for every code that exists in the document
        fun mapping(file: File): Map<Int, String?> = PDDocument.load(file).use { doc ->
            val font = doc.getPage(0).resources.let { r -> r.fontNames.map { r.getFont(it) }.first { it is com.tom_roush.pdfbox.pdmodel.font.PDType0Font } }
            (1..400).associateWith { runCatching { font.toUnicode(it) }.getOrNull() }
        }
        val before = mapping(original)
        val after = mapping(fixed)
        val compared = before.filterValues { it != null }
        assertTrue(compared.isNotEmpty())
        for ((code, uni) in compared) assertEquals("code $code orig=${uni?.map { "U+%04X".format(it.code) }} rebuilt=${after[code]?.map { "U+%04X".format(it.code) }}", uni, after[code])
    }

    @Test fun subsetFontWithoutCmapIsHonestlyNotRepairable() {
        val original = devDoc(subset = true)
        val broken = stripToUnicode(original)
        val o = doctor.repair(broken, out, "fix", p, c)
        assertEquals("must not claim success when Unicode cannot be recovered", RepairOutcome.PARTIAL, o.repair.outcome)
        assertTrue(o.repair.userMessage.contains("cannot be rebuilt"))
        assertEquals("no invented mapping", allText(broken), allText(o.result!!.outputs.single().file))
    }

    @Test fun brokenToUnicodeIsDetectedAndReplaced() {
        val original = devDoc()
        val broken = brokenToUnicode(original)
        val f = doctor.healthCheck(broken, null, p, c).fonts.first { it.isCidKeyed }
        assertEquals(ToUnicodeStatus.BROKEN, f.toUnicode)
        val o = doctor.repair(broken, out, "fix", p, c)
        assertEquals(allText(original), allText(o.result!!.outputs.single().file))
    }

    @Test fun damagedCrossReferenceIsRecoverableAndRepaired() {
        val src = devDoc()
        val bytes = src.readBytes()
        val s = String(bytes, Charsets.ISO_8859_1)
        val m = Regex("startxref\\s+(\\d+)").findAll(s).last()
        val bad = s.replaceRange(m.groups[1]!!.range, "7")
        val damaged = File(tmp.root, "badxref.pdf").also { it.writeBytes(bad.toByteArray(Charsets.ISO_8859_1)) }
        val r = doctor.healthCheck(damaged, null, p, c)
        assertEquals(StructureStatus.RECOVERABLE, r.structure)
        assertTrue(r.recommendations.any { it.strategy == RepairStrategy.REBUILD_XREF_AND_STRUCTURE })
        val o = doctor.repair(damaged, out, "fix", p, c)
        val fixed = o.result!!.outputs.single().file
        assertEquals(allText(src), allText(fixed))
        assertEquals(StructureStatus.VALID, o.after!!.structure)
        assertEquals(4, TestPdfs.pageCount(fixed))
    }

    @Test fun destroyedCatalogIsRebuiltFromPageObjects() {
        val src = TestPdfs.english(tmp.root, "plain.pdf", 3, "P")
        var s = String(src.readBytes(), Charsets.ISO_8859_1)
        s = s.replace("/Type /Catalog", "/Type /Catalox").replace("/Root", "/Roox").replace("/Type/Catalog", "/Type/Catalox")
        val damaged = File(tmp.root, "nocatalog.pdf").also { it.writeBytes(s.toByteArray(Charsets.ISO_8859_1)) }
        val r = doctor.healthCheck(damaged, null, p, c)
        assertEquals(StructureStatus.DAMAGED, r.structure)
        val o = doctor.repair(damaged, out, "fix", p, c)
        assertNotNull("recovery should find the page objects", o.result)
        val fixed = o.result!!.outputs.single().file
        assertEquals(3, TestPdfs.pageCount(fixed))
        assertEquals(listOf("P-P1", "P-P2", "P-P3"), allText(fixed))
        assertTrue(o.repair.actions.any { it.contains("page object") })
    }

    @Test fun corruptedContentStreamGivesHonestPartialRecovery() {
        val src = TestPdfs.english(tmp.root, "plain.pdf", 3, "P")
        val f = File(tmp.root, "corrupt.pdf")
        PDDocument.load(src).use { doc ->
            val s = doc.getPage(1).cosObject.getDictionaryObject(COSName.CONTENTS) as COSStream
            val raw = s.createRawInputStream().use { it.readBytes() }
            for (i in 6 until raw.size - 2) raw[i] = (raw[i].toInt() xor 0x5A).toByte()
            s.createRawOutputStream().use { it.write(raw) }
            doc.save(f)
        }
        val r = doctor.healthCheck(f, null, p, c)
        assertEquals(StructureStatus.DAMAGED, r.structure)
        assertEquals(listOf(2), r.unreadablePages)
        val o = doctor.repair(f, out, "fix", p, c)
        assertEquals("never claim a full repair of corrupted data", RepairOutcome.PARTIAL, o.repair.outcome)
        assertTrue(o.repair.userMessage.contains("2"))
        assertEquals(3, TestPdfs.pageCount(o.result!!.outputs.single().file))
    }

    @Test fun nonEmbeddedFontIsReportedAndNeverReplacedBlindly() {
        val src = TestPdfs.english(tmp.root, "plain.pdf", 1, "P")
        val odd = mutateFonts(src, "odd.pdf") { _, d -> d.setItem(COSName.BASE_FONT, COSName.getPDFName("VendorSerif-Regular")) }
        val r = doctor.healthCheck(odd, null, p, c)
        val f = r.fonts.single()
        assertTrue(FontIssue.NOT_EMBEDDED in f.issues)
        assertTrue(r.recommendations.none { it.strategy == RepairStrategy.REPLACE_WITH_FALLBACK_FONT })
        val o = doctor.repair(odd, out, "fix", p, c)
        assertEquals(RepairOutcome.PARTIAL, o.repair.outcome)
        assertTrue(o.repair.userMessage.contains("no substitute font"))
        assertEquals(allText(odd), allText(o.result!!.outputs.single().file))
    }

    @Test fun missingPageResourcesAreReported() {
        val src = TestPdfs.english(tmp.root, "plain.pdf", 1, "P")
        val f = File(tmp.root, "nores.pdf")
        PDDocument.load(src).use { doc ->
            val res = doc.getPage(0).resources
            for (n in res.fontNames.toList()) res.cosObject.getCOSDictionary(COSName.FONT)!!.removeItem(n)
            doc.save(f)
        }
        val r = doctor.healthCheck(f, null, p, c)
        assertTrue("expected a missing-font finding: ${r.resources}", r.resources.any { it.description.contains("font") && it.description.contains("missing") })
    }

    @Test fun healthyFileRepairKeepsContentAndIsFull() {
        val src = TestPdfs.english(tmp.root, "plain.pdf", 2, "P")
        val o = doctor.repair(src, out, "fix", p, c)
        assertEquals(RepairOutcome.FULL, o.repair.outcome)
        assertEquals(allText(src), allText(o.result!!.outputs.single().file))
    }

    @Test fun cancellationLeavesNoFiles() {
        var n = 0
        try {
            doctor.healthCheck(TestPdfs.english(tmp.root, "plain.pdf", 20, "P"), null, ProgressSink { n++ }, CancellationToken { n > 3 })
            org.junit.Assert.fail("expected cancellation")
        } catch (e: com.sahiljadhav.pdfstudio.engine.core.OperationCancelledException) {
            assertNull(out.listFiles()!!.firstOrNull())
        }
    }
}
