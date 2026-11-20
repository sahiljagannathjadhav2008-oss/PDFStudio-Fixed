package com.sahiljadhav.pdfstudio.engine.convert

import kotlin.math.abs

class TableBlock(val rows: List<List<String>>, val top: Float, val bottom: Float, val lineCount: Int)

/**
 * Whitespace-aligned table detection: consecutive lines that split into at least two segments whose left edges line up in
 * the same columns across >= 3 rows. Ruling lines are not used, so borderless and bordered tables are treated alike, and
 * merged cells are not detected.
 */
object TableDetector {
    fun detect(lines: List<LayoutLine>): Pair<List<TableBlock>, Set<LayoutLine>> {
        val tables = ArrayList<TableBlock>()
        val used = HashSet<LayoutLine>()
        var i = 0
        while (i < lines.size) {
            if (lines[i].segments.size < 2) { i++; continue }
            var j = i
            while (j + 1 < lines.size && lines[j + 1].segments.size >= 2 && lines[j + 1].y - lines[j].y <= maxOf(lines[j].size, lines[j + 1].size) * 2.6f) j++
            val block = lines.subList(i, j + 1)
            if (block.size >= 3) buildTable(block)?.let { t -> tables.add(t); used.addAll(block) }
            i = j + 1
        }
        return tables to used
    }

    private fun buildTable(block: List<LayoutLine>): TableBlock? {
        val tol = 6f
        val starts = ArrayList<Float>()
        for (l in block) for (s in l.segments) {
            val k = starts.indexOfFirst { abs(it - s.x) <= tol }
            if (k < 0) starts.add(s.x)
        }
        starts.sort()
        // keep columns that occur in at least 60% of rows
        val cols = starts.filter { cx -> block.count { l -> l.segments.any { abs(it.x - cx) <= tol } } >= block.size * 0.6 }
        if (cols.size < 2) return null
        val rows = block.map { l ->
            val cells = Array(cols.size) { "" }
            for (s in l.segments) {
                var idx = cols.indexOfLast { it <= s.x + tol }
                if (idx < 0) idx = 0
                cells[idx] = if (cells[idx].isEmpty()) s.text else cells[idx] + " " + s.text
            }
            cells.toList()
        }
        if (rows.count { r -> r.count { it.isNotEmpty() } >= 2 } < block.size * 0.6) return null
        return TableBlock(rows, block.first().y, block.last().y, block.size)
    }
}
