package com.sahiljadhav.pdfstudio.engine.pdfutil

import com.sahiljadhav.pdfstudio.engine.core.PageRangeParser
import com.sahiljadhav.pdfstudio.engine.core.RangeParseResult

object PageSelector {
    /** Blank or "all" selects every page. Returns 0-based indices; throws IllegalArgumentException with a user-readable message. */
    fun parse(text: String?, pageCount: Int): Set<Int> {
        val t = text?.trim().orEmpty()
        if (t.isEmpty() || t.equals("all", ignoreCase = true)) return (0 until pageCount).toSet()
        return when (val r = PageRangeParser.parse(t, pageCount)) {
            is RangeParseResult.Success -> r.ranges.flatMap { it.toIndices() }.toSet()
            is RangeParseResult.Error -> throw IllegalArgumentException(r.message)
        }
    }
}
