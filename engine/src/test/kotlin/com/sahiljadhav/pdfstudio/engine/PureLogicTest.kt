package com.sahiljadhav.pdfstudio.engine

import com.sahiljadhav.pdfstudio.engine.core.ErrorMapper
import com.sahiljadhav.pdfstudio.engine.core.PageRange
import com.sahiljadhav.pdfstudio.engine.core.PageRangeParser
import com.sahiljadhav.pdfstudio.engine.core.PdfPasswordException
import com.sahiljadhav.pdfstudio.engine.core.RangeParseResult
import com.sahiljadhav.pdfstudio.engine.core.SplitPlanner
import com.sahiljadhav.pdfstudio.engine.core.SplitSpec
import com.sahiljadhav.pdfstudio.engine.core.normalizeRotation
import com.sahiljadhav.pdfstudio.engine.doctor.RepairStrategy
import com.sahiljadhav.pdfstudio.engine.doctor.RepairStrategyPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PureLogicTest {
    private fun ok(text: String, pages: Int) = (PageRangeParser.parse(text, pages) as RangeParseResult.Success).ranges

    @Test fun parsesMultipleRanges() {
        assertEquals(listOf(PageRange(1, 3), PageRange(4, 8), PageRange(9, 12)), ok("1-3\n4-8\n9-12", 12))
        assertEquals(listOf(PageRange(5, 5), PageRange(9, 12)), ok("5, 9-", 12))
    }

    @Test fun rejectsBadRanges() {
        listOf("", "0-2", "5-3", "1-99", "a-b", "1-2-3").forEach {
            assertTrue("'$it' should fail", PageRangeParser.parse(it, 12) is RangeParseResult.Error)
        }
    }

    @Test fun splitPlans() {
        assertEquals(12, SplitPlanner.plan(SplitSpec.EveryPage, 12).size)
        val everyFive = SplitPlanner.plan(SplitSpec.EveryN(5), 12)
        assertEquals(listOf(PageRange(1, 5), PageRange(6, 10), PageRange(11, 12)), everyFive)
        assertEquals(listOf(0, 2), SplitPlanner.remaining(3, setOf(1)))
    }

    @Test fun rotationNormalizes() {
        assertEquals(270, normalizeRotation(-90))
        assertEquals(0, normalizeRotation(360))
        assertEquals(90, normalizeRotation(450))
    }

    @Test fun fontFallbackOnlyAfterEveryPreservingStrategy() {
        assertFalse(RepairStrategyPolicy.fallbackAllowed(emptySet()))
        assertFalse(RepairStrategyPolicy.fallbackAllowed(setOf(RepairStrategy.REPAIR_ENCODING_MAP)))
        val all = RepairStrategy.entries.filter { it != RepairStrategy.REPLACE_WITH_FALLBACK_FONT }.toSet()
        assertTrue(RepairStrategyPolicy.fallbackAllowed(all))
        assertEquals(RepairStrategy.REPLACE_WITH_FALLBACK_FONT, RepairStrategy.entries.last())
    }

    @Test fun errorsAreFriendly() {
        val m = ErrorMapper.map(java.io.IOException("Error: Expected a long type at offset 123, xref"))
        assertTrue(m.message.contains("damaged"))
        assertFalse(m.message.contains("IOException"))
        assertEquals("Password needed", ErrorMapper.map(PdfPasswordException(false)).title)
    }
}
