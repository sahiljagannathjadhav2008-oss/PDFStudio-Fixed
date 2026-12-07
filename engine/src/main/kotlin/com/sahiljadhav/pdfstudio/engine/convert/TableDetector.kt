package com.sahiljadhav.pdfstudio.engine.convert

import kotlin.math.abs

class TableBlock(val rows: List<List<String>>, val top: Float, val bottom: Float, val lineCount: Int)

/**
 * Whitespace-aligned table detection: consecutive lines that split into at least two segments whose left edges line up in
 * the same columns across >= 3 rows. Ruling lines are not used, so borderless and bordered tables are treated alike, and
 * merged cells are not detected.
 */
object TableDetector {
    /** Ruled tables (drawn grid lines / cell borders) first, then whitespace-aligned tables in the remaining lines. */
    fun detect(lines: List<LayoutLine>, vectors: PageVectors = PageVectors.EMPTY): Pair<List<TableBlock>, Set<LayoutLine>> {
        val tables = ArrayList<TableBlock>()
        val used = HashSet<LayoutLine>()
        if (!vectors.isEmpty) {
            val (ruled, ruledUsed) = RuledTables.detect(lines, vectors)
            tables.addAll(ruled); used.addAll(ruledUsed)
        }
        val rest = lines.filter { it !in used }
        val (aligned, alignedUsed) = detectAligned(rest)
        tables.addAll(aligned); used.addAll(alignedUsed)
        return tables.sortedBy { it.top } to used
    }

    private fun detectAligned(lines: List<LayoutLine>): Pair<List<TableBlock>, Set<LayoutLine>> {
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


/**
 * Tables that are drawn with ruling lines or cell rectangles. Horizontal and vertical segments (thin filled rectangles count as
 * lines, outlined rectangles contribute their four edges) that touch each other form a grid; each text segment goes to the cell
 * that contains its centre. Wrapped cell text (several lines in one cell) is joined in reading order.
 */
internal object RuledTables {
    private class Seg2(val a: Float, val b: Float, val pos: Float) // a..b along the axis, pos across it
    private const val TOL = 2.5f
    private const val TOUCH = 1.5f
    private const val MIN_COVERAGE = 0.7f

    fun detect(lines: List<LayoutLine>, v: PageVectors): Pair<List<TableBlock>, Set<LayoutLine>> {
        val hs = ArrayList<Seg2>(); val vs = ArrayList<Seg2>()
        for (l in v.lines) {
            if (l.horizontal) hs.add(Seg2(minOf(l.x1, l.x2), maxOf(l.x1, l.x2), (l.y1 + l.y2) / 2))
            else if (l.vertical) vs.add(Seg2(minOf(l.y1, l.y2), maxOf(l.y1, l.y2), (l.x1 + l.x2) / 2))
        }
        for (r in v.rects) {
            if (r.stroke == null || r.w < 3f || r.h < 3f) continue
            hs.add(Seg2(r.x, r.x + r.w, r.y)); hs.add(Seg2(r.x, r.x + r.w, r.y + r.h))
            vs.add(Seg2(r.y, r.y + r.h, r.x)); vs.add(Seg2(r.y, r.y + r.h, r.x + r.w))
        }
        if (hs.size < 2 || vs.size < 2) return emptyList<TableBlock>() to emptySet()
        // cluster touching segments (union-find over bounding boxes)
        val n = hs.size + vs.size
        val parent = IntArray(n) { it }
        fun find(i: Int): Int { var x = i; while (parent[x] != x) { parent[x] = parent[parent[x]]; x = parent[x] }; return x }
        fun box(i: Int): FloatArray = if (i < hs.size) hs[i].let { floatArrayOf(it.a, it.pos, it.b, it.pos) } else vs[i - hs.size].let { floatArrayOf(it.pos, it.a, it.pos, it.b) }
        for (i in 0 until n) for (j in i + 1 until n) {
            val p = box(i); val q = box(j)
            if (p[0] - TOUCH <= q[2] && q[0] - TOUCH <= p[2] && p[1] - TOUCH <= q[3] && q[1] - TOUCH <= p[3]) parent[find(i)] = find(j)
        }
        val tables = ArrayList<TableBlock>(); val used = HashSet<LayoutLine>()
        for (group in (0 until n).groupBy { find(it) }.values) {
            var gh = group.filter { it < hs.size }.map { hs[it] }; var gv = group.filter { it >= hs.size }.map { vs[it - hs.size] }
            var ys = cluster(gh.map { it.pos }); var xs = cluster(gv.map { it.pos })
            // A real grid: every row line spans (nearly) the whole table width and every column line the whole height.
            // Offenders (a chart axis, a connector between boxes) are pruned one at a time, worst first.
            var ok = false
            for (round in 0 until 12) {
                if (ys.size < 2 || xs.size < 2) break
                val x0 = xs.first(); val x1 = xs.last(); val y0 = ys.first(); val y1 = ys.last()
                val hCov = ys.map { y -> coverage(gh.filter { abs(it.pos - y) <= TOL }, x0, x1) }
                val vCov = xs.map { x -> coverage(gv.filter { abs(it.pos - x) <= TOL }, y0, y1) }
                val worstH = hCov.withIndex().minByOrNull { it.value }!!; val worstV = vCov.withIndex().minByOrNull { it.value }!!
                if (worstH.value >= MIN_COVERAGE && worstV.value >= MIN_COVERAGE) { ok = true; break }
                if (worstH.value <= worstV.value) { val y = ys[worstH.index]; gh = gh.filter { abs(it.pos - y) > TOL }; ys = cluster(gh.map { it.pos }) }
                else { val x = xs[worstV.index]; gv = gv.filter { abs(it.pos - x) > TOL }; xs = cluster(gv.map { it.pos }) }
            }
            if (!ok) continue
            val x0 = xs.first(); val x1 = xs.last(); val y0 = ys.first(); val y1 = ys.last()
            if (x1 - x0 < 40f || y1 - y0 < 12f) continue
            val rows = ys.size - 1; val cols = xs.size - 1
            val cells = Array(rows) { Array(cols) { ArrayList<Pair<Float, String>>() } }
            val inside = ArrayList<LayoutLine>(); var placed = 0
            for (line in lines) {
                if (line.y < y0 - TOL || line.y > y1 + TOL + line.size) continue
                val within = line.segments.all { it.x + it.width / 2 in (x0 - TOL)..(x1 + TOL) }
                if (!within) continue
                for (sg in line.segments) {
                    val cx = sg.x + sg.width / 2
                    val c = (0 until cols).firstOrNull { cx >= xs[it] - 1f && cx <= xs[it + 1] + 1f } ?: continue
                    val midY = line.y - line.size * 0.3f
                    val r = (0 until rows).firstOrNull { midY >= ys[it] - 1f && midY <= ys[it + 1] + 1f } ?: continue
                    cells[r][c].add(line.y to sg.text); placed++
                }
                inside.add(line)
            }
            if (placed < 2 || rows < 2 || cols < 2 || inside.isEmpty()) continue
            val table = cells.map { row -> row.map { cell -> cell.sortedBy { it.first }.joinToString(" ") { it.second } } }
            if (table.all { r -> r.count { it.isNotEmpty() } < 1 }) continue
            tables.add(TableBlock(table, y0, y1, inside.size)); used.addAll(inside)
        }
        return tables to used
    }

    /** Fraction of [lo]..[hi] covered by the union of the segments. */
    private fun coverage(segs: List<Seg2>, lo: Float, hi: Float): Float {
        if (hi <= lo) return 0f
        var covered = 0f; var end = lo
        for (g in segs.sortedBy { it.a }) { val a = maxOf(g.a, end, lo); val b = minOf(g.b, hi); if (b > a) { covered += b - a; end = b } }
        return covered / (hi - lo)
    }

    private fun cluster(values: List<Float>): List<Float> {
        val out = ArrayList<Float>()
        for (x in values.sorted()) if (out.isEmpty() || x - out.last() > TOL) out.add(x)
        return out
    }
}
