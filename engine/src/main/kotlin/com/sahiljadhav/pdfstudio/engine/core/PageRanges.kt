package com.sahiljadhav.pdfstudio.engine.core

/** 1-based inclusive page range as typed by users ("4-8"). */
data class PageRange(val start: Int, val end: Int) {
    init {
        require(start >= 1 && end >= start) { "Invalid range $start-$end" }
    }

    val size: Int get() = end - start + 1
    val label: String get() = if (start == end) "$start" else "$start-$end"

    /** 0-based page indices. */
    fun toIndices(): List<Int> = (start - 1 until end).toList()
}

sealed class RangeParseResult {
    data class Success(val ranges: List<PageRange>) : RangeParseResult()
    data class Error(val message: String) : RangeParseResult()
}

object PageRangeParser {
    /**
     * Accepts "1-3, 4-8" / one range per line / "5" / "9-" (to the last page).
     * Separators: comma, semicolon, newline. Overlapping ranges are allowed.
     */
    fun parse(text: String, pageCount: Int): RangeParseResult {
        val parts = text.split(',', ';', '\n', '\r').map { it.trim() }.filter { it.isNotEmpty() }
        if (parts.isEmpty()) return RangeParseResult.Error("Enter at least one page range, for example 1-3.")
        val out = ArrayList<PageRange>()
        for (part in parts) {
            val pieces = part.split('-').map { it.trim() }
            if (pieces.size > 2) return RangeParseResult.Error("\"$part\" is not a valid range.")
            val start = pieces[0].toIntOrNull()
            val end: Int? = when {
                pieces.size == 1 -> start
                pieces[1].isEmpty() -> pageCount
                else -> pieces[1].toIntOrNull()
            }
            if (start == null || end == null) return RangeParseResult.Error("\"$part\" is not a valid range.")
            if (start < 1 || end < 1) return RangeParseResult.Error("Page numbers start at 1 (\"$part\").")
            if (start > end) return RangeParseResult.Error("Range \"$part\" ends before it starts.")
            if (end > pageCount) return RangeParseResult.Error("Range \"$part\" is outside the document ($pageCount pages).")
            out.add(PageRange(start, end))
        }
        return RangeParseResult.Success(out)
    }
}
