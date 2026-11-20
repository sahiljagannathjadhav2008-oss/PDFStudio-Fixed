
package com.sahiljadhav.pdfstudio.engine

import com.sahiljadhav.pdfstudio.engine.core.CancellationToken
import com.sahiljadhav.pdfstudio.engine.core.OperationCancelledException
import com.sahiljadhav.pdfstudio.engine.core.OutputValidationException
import com.sahiljadhav.pdfstudio.engine.core.PageRange
import com.sahiljadhav.pdfstudio.engine.core.PageRef
import com.sahiljadhav.pdfstudio.engine.core.PdfPasswordException
import com.sahiljadhav.pdfstudio.engine.core.ProgressSink
import com.sahiljadhav.pdfstudio.engine.core.SourceFile
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

abstract class PageOperationsTest {
    @get:Rule val tmp = TemporaryFolder()
    private lateinit var env: Env
    private lateinit var out: File
    private val p = ProgressSink.NONE
    private val c = CancellationToken.NONE

    @Before fun setUp() {
        env = TestEnv.create(tmp.newFolder("root"))
        out = tmp.newFolder("out")
    }


    // ---------------- merge ----------------

    @Test fun mergeKeepsOrderTextSizesRotationAndBookmarks() {
        val a = TestPdfs.english(tmp.root, "a.pdf", 3, "A", withOutline = true)
        val b = TestPdfs.english(tmp.root, "b.pdf", 2, "B", size = PDRectangle.LETTER)
        val d = TestPdfs.english(tmp.root, "d.pdf", 1, "D", size = PDRectangle.A5, rotation = 90)
        val r = env.operations.merge(listOf(a, b, d), out, "merged", p, c)
        val f = r.outputs.single().file
        assertEquals(6, r.outputs.single().pageCount)
        assertEquals(listOf("A-P1", "A-P2", "A-P3", "B-P1", "B-P2", "D-P1"), (1..6).map { TestPdfs.pageText(f, it) })
        assertEquals(TestPdfs.sizes(a) + TestPdfs.sizes(b) + TestPdfs.sizes(d), TestPdfs.sizes(f))
        assertEquals(listOf(0, 0, 0, 0, 0, 90), TestPdfs.rotations(f))
        assertTrue("bookmarks should survive a whole-file merge", TestPdfs.hasOutline(f))
    }

    @Test fun mergeKeepsImages() {
        val a = TestPdfs.english(tmp.root, "a.pdf", 2, "A", withImage = true)
        val b = TestPdfs.english(tmp.root, "b.pdf", 1, "B", withImage = true)
        val f = env.operations.merge(listOf(a, b), out, "m", p, c).outputs.single().file
        assertEquals(TestPdfs.imageBytes(a, 0), TestPdfs.imageBytes(f, 0))
        assertEquals(TestPdfs.imageBytes(b, 0), TestPdfs.imageBytes(f, 2))
        assertTrue(TestPdfs.imageBytes(f, 1).isNotEmpty())
    }

    // ---------------- split ----------------

    @Test fun splitCustomRanges() {
        val src = TestPdfs.english(tmp.root, "s.pdf", 12, "S")
        val r = env.operations.split(src, listOf(PageRange(1, 3), PageRange(4, 8), PageRange(9, 12)), out, "s", p, c)
        assertEquals(listOf(3, 5, 4), r.outputs.map { it.pageCount })
        assertEquals("S-P4", TestPdfs.pageText(r.outputs[1].file, 1))
        assertEquals("S-P12", TestPdfs.pageText(r.outputs[2].file, 4))
    }

    @Test fun splitEveryPageProducesOneFilePerPage() {
        val src = TestPdfs.english(tmp.root, "s.pdf", 4, "S")
        val ranges = (1..4).map { PageRange(it, it) }
        val r = env.operations.split(src, ranges, out, "s", p, c)
        assertEquals(4, r.outputs.size)
        assertEquals(setOf(1), r.outputs.map { it.pageCount }.toSet())
        assertEquals(4, r.outputs.map { it.file.name }.toSet().size)
    }

    // ---------------- remove / extract / organize / rotate ----------------

    @Test fun removePages() {
        val src = TestPdfs.english(tmp.root, "s.pdf", 12, "S")
        val f = env.operations.removePages(src, setOf(0, 5, 11), out, "s", p, c).outputs.single().file
        assertEquals(9, TestPdfs.pageCount(f))
        assertEquals("S-P2", TestPdfs.pageText(f, 1))
        assertEquals("S-P7", TestPdfs.pageText(f, 5))
        assertEquals("S-P11", TestPdfs.pageText(f, 9))
    }

    @Test fun removingEveryPageIsRejected() {
        val src = TestPdfs.english(tmp.root, "s.pdf", 2, "S")
        try {
            env.operations.removePages(src, setOf(0, 1), out, "s", p, c)
            fail("expected IllegalArgumentException")
        } catch (e: IllegalArgumentException) {
            assertTrue(out.listFiles()!!.isEmpty())
        }
    }

    @Test fun extractPagesKeepsRequestedOrder() {
        val src = TestPdfs.english(tmp.root, "s.pdf", 6, "S")
        val f = env.operations.extractPages(src, listOf(4, 2, 2), out, "s", p, c).outputs.single().file
        assertEquals(listOf("S-P5", "S-P3", "S-P3"), (1..3).map { TestPdfs.pageText(f, it) })
    }

    @Test fun organizeReorderDuplicateRotateAcrossSources() {
        val a = TestPdfs.english(tmp.root, "a.pdf", 3, "A")
        val b = TestPdfs.english(tmp.root, "b.pdf", 2, "B", size = PDRectangle.LETTER)
        val pages = listOf(PageRef(1, 1), PageRef(0, 2, 90), PageRef(0, 0), PageRef(0, 0, 180), PageRef(1, 0))
        val f = env.operations.organize(listOf(SourceFile(0, a), SourceFile(1, b)), pages, out, "o", p, c).outputs.single().file
        assertEquals(listOf("B-P2", "A-P3", "A-P1", "A-P1", "B-P1"), (1..5).map { TestPdfs.pageText(f, it) })
        assertEquals(listOf(0, 90, 0, 180, 0), TestPdfs.rotations(f))
        assertEquals(PDRectangle.LETTER.width, TestPdfs.sizes(f)[0].first, 0.01f)
    }

    @Test fun rotateKeepsEverythingElse() {
        val src = TestPdfs.english(tmp.root, "s.pdf", 3, "S", withOutline = true, withImage = true)
        val f = env.operations.rotate(src, mapOf(0 to 90, 2 to 270), out, "s", p, c).outputs.single().file
        assertEquals(listOf(90, 0, 270), TestPdfs.rotations(f))
        assertEquals(listOf("S-P1", "S-P2", "S-P3"), (1..3).map { TestPdfs.pageText(f, it) })
        assertTrue(TestPdfs.hasOutline(f))
        assertEquals(TestPdfs.imageBytes(src, 1), TestPdfs.imageBytes(f, 1))
    }

    // ---------------- annotations ----------------

    @Test fun extractKeepsExternalLinksAndDropsInternalOnes() {
        val src = TestPdfs.withLinks(tmp.root, "links.pdf")
        assertEquals(2, TestPdfs.linkCount(src, 0))
        val r = env.operations.extractPages(src, listOf(0), out, "l", p, c)
        assertEquals(1, TestPdfs.linkCount(r.outputs.single().file, 0))
        assertTrue(r.notes.any { it.contains("internal link") })
    }

    // ---------------- Devanagari ----------------

    private fun devanagariFixtures(): List<File> = listOf(
        TestPdfs.devanagari(tmp.root, "mr.pdf", listOf(TestPdfs.MARATHI, TestPdfs.MATRAS, TestPdfs.HALANT_REPH_RAKAR), "MR"),
        TestPdfs.devanagari(tmp.root, "hi.pdf", listOf(TestPdfs.HINDI, TestPdfs.PUNCT_DIGITS), "HI"),
        TestPdfs.devanagari(tmp.root, "mix-mr.pdf", listOf(TestPdfs.MARATHI), "MIXMR", includeEnglish = true),
        TestPdfs.devanagari(tmp.root, "mix-hi.pdf", listOf(TestPdfs.HINDI), "MIXHI", includeEnglish = true),
    )

    @Test fun devanagariTextFontsAndToUnicodeSurviveMerge() {
        val inputs = devanagariFixtures()
        val f = env.operations.merge(inputs, out, "dev", p, c).outputs.single().file
        var outPage = 1
        for (src in inputs) {
            for (pg in 1..TestPdfs.pageCount(src)) {
                val before = TestPdfs.pageText(src, pg)
                val after = TestPdfs.pageText(f, outPage)
                assertTrue("source text must contain Devanagari", before.any { it in '\u0900'..'\u097F' })
                assertEquals("selectable Unicode text must be identical", before, after)
                val factsBefore = TestPdfs.fontFacts(src, pg - 1)
                val factsAfter = TestPdfs.fontFacts(f, outPage - 1)
                assertEquals("fonts, embedding, ToUnicode and font program size must be unchanged", factsBefore, factsAfter)
                assertTrue(factsAfter.any { it.embedded && it.hasToUnicode && it.fontFileBytes > 0 })
                outPage++
            }
        }
    }

    @Test fun devanagariTextFontsAndToUnicodeSurviveSplitExtractOrganizeRotate() {
        val src = TestPdfs.devanagari(tmp.root, "mr.pdf", listOf(TestPdfs.MARATHI, TestPdfs.HINDI, TestPdfs.MATRAS, TestPdfs.HALANT_REPH_RAKAR), "MR", includeEnglish = true)
        val split = env.operations.split(src, listOf(PageRange(2, 3)), out, "d", p, c).outputs.single().file
        val extracted = env.operations.extractPages(src, listOf(3, 0), out, "d", p, c).outputs.single().file
        val organized = env.operations.organize(listOf(SourceFile(0, src)), listOf(PageRef(0, 1, 90), PageRef(0, 1)), out, "d", p, c).outputs.single().file
        val rotated = env.operations.rotate(src, mapOf(0 to 90), out, "d", p, c).outputs.single().file
        assertEquals(TestPdfs.pageText(src, 2), TestPdfs.pageText(split, 1))
        assertEquals(TestPdfs.pageText(src, 4), TestPdfs.pageText(extracted, 1))
        assertEquals(TestPdfs.pageText(src, 1), TestPdfs.pageText(extracted, 2))
        assertEquals(TestPdfs.pageText(src, 2), TestPdfs.pageText(organized, 1))
        assertEquals(TestPdfs.pageText(src, 1), TestPdfs.pageText(rotated, 1))
        assertEquals(TestPdfs.fontFacts(src, 1), TestPdfs.fontFacts(split, 0))
        assertEquals(TestPdfs.fontFacts(src, 1), TestPdfs.fontFacts(organized, 0))
        assertEquals(TestPdfs.fontFacts(src, 0), TestPdfs.fontFacts(rotated, 0))
    }

    // ---------------- passwords ----------------

    @Test fun encryptedPdfNeedsPasswordThenIsUnlockedForProcessing() {
        val enc = TestPdfs.encrypted(tmp.root, "enc.pdf", "user-pw")
        try {
            env.parser.open(enc, null)
            fail("expected password exception")
        } catch (e: PdfPasswordException) {
            assertFalse(e.wrongPassword)
        }
        try {
            env.parser.open(enc, "nope")
            fail("expected wrong password")
        } catch (e: PdfPasswordException) {
            assertTrue(e.wrongPassword)
        }
        val prepared = env.preparer.prepare(enc, "user-pw")
        assertTrue(prepared.wasDecrypted)
        assertFalse(prepared.summary.isEncrypted)
        assertEquals("SECRET-P1", TestPdfs.pageText(prepared.file, 1))
    }

    // ---------------- malformed / validation ----------------

    @Test fun garbageIsRejectedWithFriendlyMessage() {
        val bad = File(tmp.root, "bad.pdf").also { it.writeBytes(ByteArray(2000) { i -> (i * 31).toByte() }) }
        try {
            env.parser.open(bad, null)
            fail("garbage must not parse")
        } catch (e: java.io.IOException) {
            val m = com.sahiljadhav.pdfstudio.engine.core.ErrorMapper.map(e)
            assertFalse(m.message.contains("Exception"))
            assertNotEquals("", m.title)
        }
        assertFalse(env.validator.validate(bad, null).ok)
    }

    @Test fun validatorCatchesWrongCountEmptyAndMissingFiles() {
        val good = TestPdfs.english(tmp.root, "g.pdf", 3, "G")
        assertTrue(env.validator.validate(good, 3).ok)
        assertFalse(env.validator.validate(good, 4).ok)
        assertFalse(env.validator.validate(File(tmp.root, "empty.pdf").also { it.writeBytes(ByteArray(0)) }, null).ok)
        assertFalse(env.validator.validate(File(tmp.root, "nope.pdf"), null).ok)
    }

    // ---------------- cancellation / large ----------------

    @Test fun cancellationStopsAndLeavesNoOutputs() {
        val src = TestPdfs.english(tmp.root, "s.pdf", 20, "S")
        var pagesSeen = 0
        val sink = ProgressSink { pagesSeen++ }
        val token = CancellationToken { pagesSeen >= 3 }
        try {
            env.operations.split(src, listOf(PageRange(1, 10), PageRange(11, 20)), out, "s", sink, token)
            fail("expected cancellation")
        } catch (e: OperationCancelledException) {
            assertTrue(out.listFiles()!!.none { it.extension == "pdf" })
        }
    }

    @Test fun largeDocumentMergeSplitAndValidate() {
        val big = TestPdfs.english(tmp.root, "big.pdf", 250, "BIG", withOutline = true)
        val merged = env.operations.merge(listOf(big, big), out, "bigmerged", p, c).outputs.single()
        assertEquals(500, merged.pageCount)
        val parts = env.operations.split(merged.file, listOf(PageRange(1, 250), PageRange(251, 500)), out, "bp", p, c)
        assertEquals(listOf(250, 250), parts.outputs.map { it.pageCount })
        assertEquals("BIG-P250", TestPdfs.pageText(parts.outputs[1].file, 250))
    }

    // ---------------- optional real-world fixtures ----------------

    /** Drop real PDFs (e.g. shaped Marathi/Hindi documents) into engine/src/test/resources/fixtures/real/. */
    @Test fun realWorldFixturesSurviveEveryOperation() {
        val dir = File(javaClass.getResource("/fixtures/real")?.toURI() ?: return)
        val pdfs = dir.listFiles { f -> f.extension.lowercase() == "pdf" }?.sortedBy { it.name } ?: return
        for (src in pdfs) {
            val n = TestPdfs.pageCount(src)
            val r = env.operations.rotate(src, mapOf(0 to 90), out, src.nameWithoutExtension, p, c).outputs.single().file
            assertEquals(src.name, TestPdfs.pageText(src, 1), TestPdfs.pageText(r, 1))
            val e = env.operations.extractPages(src, listOf(0), out, src.nameWithoutExtension, p, c).outputs.single().file
            assertEquals(src.name, TestPdfs.pageText(src, 1), TestPdfs.pageText(e, 1))
            assertEquals(src.name, n, TestPdfs.pageCount(r))
        }
    }
}
