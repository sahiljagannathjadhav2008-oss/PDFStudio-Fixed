package com.sahiljadhav.pdfstudio

import com.sahiljadhav.pdfstudio.ui.about.LicenseData
import com.sahiljadhav.pdfstudio.ui.tool.Tool
import com.sahiljadhav.pdfstudio.ui.tool.ToolGroup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AppSanityTest {
    @Test fun toolIdsAreUniqueAndRoundTrip() {
        val ids = Tool.entries.map { it.id }
        assertEquals(ids.size, ids.toSet().size)
        Tool.entries.forEach { assertEquals(it, Tool.fromId(it.id)) }
    }

    @Test fun everyHomeSectionHasToolsAndEveryToolIsReachable() {
        ToolGroup.entries.forEach { g -> assertTrue("${g.title} is empty", Tool.entries.any { it.group == g }) }
        assertEquals(26, Tool.entries.size)
    }

    @Test fun requiredAttributionsArePresent() {
        val names = LicenseData.libraries.joinToString { it.name }
        listOf("PdfBox-Android", "Tesseract4Android", "Noto Sans Devanagari", "Liberation", "sRGB").forEach { assertTrue("missing $it", names.contains(it)) }
        assertTrue(LicenseData.libraries.any { it.name.contains("PdfBox") && it.note.contains("Adobe Glyph List") })
    }
}
