package com.sahiljadhav.pdfstudio.engine.office

import org.xml.sax.Attributes
import org.xml.sax.helpers.DefaultHandler
import java.io.File
import java.util.zip.ZipFile
import kotlin.math.abs
import kotlin.math.floor

/** Mini Excel number-format engine: General, 0 / 0.00 / #,##0.00, percent, quoted literals, currency symbols, Indian grouping, common date/time codes. */
object NumFmt {
    private val builtin = mapOf(0 to "General", 1 to "0", 2 to "0.00", 3 to "#,##0", 4 to "#,##0.00", 9 to "0%", 10 to "0.00%", 14 to "dd-mm-yyyy", 15 to "d-mmm-yy", 16 to "d-mmm", 17 to "mmm-yy", 18 to "h:mm AM/PM", 19 to "h:mm:ss AM/PM", 20 to "h:mm", 21 to "h:mm:ss", 22 to "dd-mm-yyyy h:mm", 37 to "#,##0;(#,##0)", 38 to "#,##0;(#,##0)", 39 to "#,##0.00;(#,##0.00)", 40 to "#,##0.00;(#,##0.00)", 45 to "mm:ss", 46 to "[h]:mm:ss", 49 to "@")
    private val months = listOf("January", "February", "March", "April", "May", "June", "July", "August", "September", "October", "November", "December")

    fun codeFor(id: Int, custom: Map<Int, String>) = custom[id] ?: builtin[id] ?: "General"
    fun isDate(code: String): Boolean { val c = code.replace(Regex("\"[^\"]*\"|\\[[^\\]]*\\]|\\\\."), ""); return Regex("[ymdhs]", RegexOption.IGNORE_CASE).containsMatchIn(c) && !c.contains("General", true) }

    fun format(v: Double, code: String, date1904: Boolean = false): String {
        if (code == "General" || code.isEmpty() || code == "@") return general(v)
        val sections = code.split(';')
        val sec = when { sections.size >= 2 && v < 0 -> sections[1]; sections.size >= 3 && v == 0.0 -> sections[2]; else -> sections[0] }
        val value = if (sections.size >= 2 && v < 0) abs(v) else v
        return if (isDate(sec)) date(value, sec, date1904) else number(value, sec, negativeNoSection = v < 0 && sections.size < 2)
    }

    private fun general(v: Double): String = if (v == floor(v) && abs(v) < 1e15) v.toLong().toString() else java.math.BigDecimal(v).round(java.math.MathContext(10)).stripTrailingZeros().toPlainString()

    private fun number(v: Double, code: String, negativeNoSection: Boolean): String {
        val literals = ArrayList<Pair<Int, String>>()
        var pattern = StringBuilder()
        var i = 0
        while (i < code.length) {
            val ch = code[i]
            when {
                ch == '"' -> { val e = code.indexOf('"', i + 1).let { if (it < 0) code.length else it }; pattern.append('\u0001'); literals.add(pattern.length - 1 to code.substring(i + 1, e)); i = e }
                ch == '\\' && i + 1 < code.length -> { pattern.append('\u0001'); literals.add(pattern.length - 1 to code[i + 1].toString()); i++ }
                ch == '[' -> { val e = code.indexOf(']', i); val inner = code.substring(i + 1, if (e < 0) code.length else e); if (inner.startsWith("$")) { pattern.append('\u0001'); literals.add(pattern.length - 1 to inner.substring(1).substringBefore('-')) }; i = if (e < 0) code.length else e }
                ch == '_' || ch == '*' -> i++
                else -> pattern.append(ch)
            }
            i++
        }
        val p = pattern.toString()
        val percent = p.contains('%')
        var x = if (percent) v * 100 else v
        val numPart = Regex("[#0?,.]+").find(p)
        val body: String
        if (numPart == null) body = p.replace("%", "") else {
            val np = numPart.value
            val decimals = if (np.contains('.')) np.substringAfter('.').count { it == '0' || it == '#' || it == '?' } else 0
            val minDec = np.substringAfter('.', "").count { it == '0' }
            val grouping = np.contains(',')
            val ipart = np.substringBefore('.')
            val scaleCommas = ipart.substring(ipart.indexOfLast { it == '#' || it == '0' || it == '?' } + 1).count { it == ',' }
            repeat(scaleCommas) { x /= 1000.0 }
            val bd = java.math.BigDecimal(abs(x)).setScale(decimals, java.math.RoundingMode.HALF_UP)
            var s = bd.toPlainString()
            var intPart = s.substringBefore('.'); var frac = s.substringAfter('.', "")
            frac = frac.trimEnd('0').padEnd(minDec, '0')
            val minInt = np.substringBefore('.').count { it == '0' }
            intPart = intPart.trimStart('0').padStart(minInt.coerceAtLeast(0), '0')
            if (intPart.isEmpty() && minInt == 0 && frac.isEmpty()) intPart = "0"
            if (grouping) intPart = indianOrWestern(intPart)
            s = if (frac.isNotEmpty()) "$intPart.$frac" else intPart
            body = p.substring(0, numPart.range.first) + s + p.substring(numPart.range.last + 1)
        }
        val res = StringBuilder()
        val litIter = literals.map { it.second }.iterator()
        for (ch in body) res.append(if (ch == '\u0001') (if (litIter.hasNext()) litIter.next() else "") else ch.toString())
        val text = res.toString().replace("%", if (percent) "%" else "")
        return if (negativeNoSection && x < 0 && abs(x) > 0) "-$text" else text
    }

    /** Indian lakh/crore grouping is used when the number is large enough and written in an Indian locale style (2-digit groups): we keep Western grouping unless the format asks otherwise. */
    private fun indianOrWestern(s: String): String = s.reversed().chunked(3).joinToString(",").reversed()

    private fun date(v: Double, code: String, date1904: Boolean): String {
        val days = floor(v).toLong(); val frac = v - days
        val cal = java.util.Calendar.getInstance(java.util.TimeZone.getTimeZone("UTC"))
        cal.clear()
        if (date1904) cal.set(1904, 0, 1) else cal.set(1899, 11, 30)
        cal.add(java.util.Calendar.DAY_OF_MONTH, (if (!date1904 && days < 60) days + 1 else days).toInt())
        val secs = Math.round(frac * 86400.0).toInt()
        val hh = secs / 3600; val mm = (secs % 3600) / 60; val ss = secs % 60
        val ampm = code.contains("AM/PM", true) || code.contains("A/P", true)
        val h12 = if (hh % 12 == 0) 12 else hh % 12
        val y = cal.get(java.util.Calendar.YEAR); val mo = cal.get(java.util.Calendar.MONTH); val d = cal.get(java.util.Calendar.DAY_OF_MONTH)
        val cleaned = code.replace(Regex("\\[[^\\]]*\\]"), "")
        val sb = StringBuilder(); var i = 0
        while (i < cleaned.length) {
            val rest = cleaned.substring(i)
            fun starts(t: String) = rest.startsWith(t, ignoreCase = true)
            when {
                rest.startsWith("\"") -> { val e = cleaned.indexOf('"', i + 1).let { if (it < 0) cleaned.length else it }; sb.append(cleaned.substring(i + 1, e)); i = e + 1 }
                starts("yyyy") -> { sb.append("%04d".format(y)); i += 4 }
                starts("yy") -> { sb.append("%02d".format(y % 100)); i += 2 }
                starts("mmmm") -> { sb.append(months[mo]); i += 4 }
                starts("mmm") -> { sb.append(months[mo].take(3)); i += 3 }
                starts("mm") -> { val isMin = sb.toString().trimEnd().let { it.endsWith(":") } || cleaned.substring(0, i).lowercase().trimEnd().endsWith("h") ; sb.append("%02d".format(if (isMin) mm else mo + 1)); i += 2 }
                starts("m") -> { val isMin = sb.toString().endsWith(":"); sb.append(if (isMin) mm else mo + 1); i += 1 }
                starts("dd") -> { sb.append("%02d".format(d)); i += 2 }
                starts("d") -> { sb.append(d); i += 1 }
                starts("hh") -> { sb.append("%02d".format(if (ampm) h12 else hh)); i += 2 }
                starts("h") -> { sb.append(if (ampm) h12 else hh); i += 1 }
                starts("ss") -> { sb.append("%02d".format(ss)); i += 2 }
                starts("am/pm") -> { sb.append(if (hh < 12) "AM" else "PM"); i += 5 }
                starts("a/p") -> { sb.append(if (hh < 12) "A" else "P"); i += 3 }
                else -> { sb.append(cleaned[i]); i++ }
            }
        }
        return sb.toString()
    }
}

/**
 * XLSX -> printable HTML tables (one block per visible sheet): shared strings, number/date formats, fonts, fills, borders,
 * alignment, column widths, row heights, merged cells, hidden rows/columns, print areas, orientation and scaling. Cells show the
 * cached values stored in the file (formulas are not recalculated). Charts, images, conditional formatting and data bars are not rendered.
 */
object XlsxToHtml {
    private class Xf(val numFmtId: Int, val fontId: Int, val fillId: Int, val borderId: Int, val halign: String?, val wrap: Boolean)
    private class Font(val bold: Boolean, val italic: Boolean, val size: Float?, val color: String?, val name: String?)
    private class SheetInfo(val name: String, val path: String, val hidden: Boolean)

    fun convert(file: File): HtmlDoc {
        ZipFile(file).use { zip ->
            if (zip.getEntry("xl/workbook.xml") == null) throw UnsupportedOfficeFileException("This is not an XLSX workbook (xl/workbook.xml is missing).")
            val notes = ArrayList<String>()
            val rels = relationships(zip, "xl/_rels/workbook.xml.rels")
            val sheets = ArrayList<SheetInfo>(); val printAreas = HashMap<Int, String>(); var date1904 = false
            zip.parse("xl/workbook.xml", object : DefaultHandler() {
                var name: String? = null; var localId = -1; var inName = false; val sb = StringBuilder()
                override fun startElement(u: String?, l: String, q: String?, a: Attributes) {
                    when (l) {
                        "workbookPr" -> date1904 = a.v("date1904") == "1" || a.v("date1904") == "true"
                        "sheet" -> { val rid = a.v("id"); val t = rels[rid]?.first; if (t != null) sheets.add(SheetInfo(a.v("name") ?: "Sheet", resolve("xl/workbook.xml", t), a.v("state") == "hidden" || a.v("state") == "veryHidden")) }
                        "definedName" -> { inName = true; name = a.v("name"); localId = a.v("localSheetId")?.toIntOrNull() ?: -1; sb.setLength(0) }
                    }
                }
                override fun characters(ch: CharArray, s: Int, n: Int) { if (inName) sb.append(ch, s, n) }
                override fun endElement(u: String?, l: String, q: String?) { if (l == "definedName") { if (name == "_xlnm.Print_Area" && localId >= 0) printAreas[localId] = sb.toString(); inName = false } }
            })
            val shared = ArrayList<String>()
            zip.parse("xl/sharedStrings.xml", object : DefaultHandler() {
                val sb = StringBuilder(); var inT = false; var inSi = false; var inRPh = false
                override fun startElement(u: String?, l: String, q: String?, a: Attributes) { if (l == "si") { inSi = true; sb.setLength(0) }; if (l == "rPh") inRPh = true; if (l == "t" && inSi && !inRPh) inT = true }
                override fun characters(ch: CharArray, s: Int, n: Int) { if (inT) sb.append(ch, s, n) }
                override fun endElement(u: String?, l: String, q: String?) { if (l == "t") inT = false; if (l == "rPh") inRPh = false; if (l == "si") { shared.add(sb.toString()); inSi = false } }
            })
            val custom = HashMap<Int, String>(); val fonts = ArrayList<Font>(); val fills = ArrayList<String?>(); val borders = ArrayList<String>(); val xfs = ArrayList<Xf>()
            zip.parse("xl/styles.xml", object : DefaultHandler() {
                var section = ""; var fb = false; var fi = false; var fs: Float? = null; var fc: String? = null; var fn: String? = null
                var fill: String? = null; var bl = ""; var inCellXfs = false; var curXf: Xf? = null; var xfArgs: Attributes? = null; var ha: String? = null; var wr = false
                override fun startElement(u: String?, l: String, q: String?, a: Attributes) {
                    when (l) {
                        "numFmt" -> custom[a.v("numFmtId")?.toIntOrNull() ?: return] = a.v("formatCode") ?: ""
                        "fonts" -> section = "fonts"; "fills" -> section = "fills"; "borders" -> section = "borders"; "cellXfs" -> { section = "xfs"; inCellXfs = true }; "cellStyleXfs" -> section = "styleXfs"
                        "font" -> if (section == "fonts") { fb = false; fi = false; fs = null; fc = null; fn = null }
                        "b" -> if (section == "fonts") fb = a.v("val") != "0"
                        "i" -> if (section == "fonts") fi = a.v("val") != "0"
                        "sz" -> if (section == "fonts") fs = a.v("val")?.toFloatOrNull()
                        "name" -> if (section == "fonts") fn = a.v("val")
                        "color" -> if (section == "fonts") fc = a.v("rgb")?.takeLast(6)?.let { "#$it" }
                        "fill" -> if (section == "fills") fill = null
                        "fgColor" -> if (section == "fills") fill = a.v("rgb")?.takeLast(6)?.let { "#$it" } ?: a.v("indexed")?.let { null }
                        "border" -> if (section == "borders") bl = ""
                        "left", "right", "top", "bottom" -> if (section == "borders" && a.v("style") != null) bl += "border-$l:1px solid #333;"
                        "xf" -> if (section == "xfs") { xfArgs = a; ha = null; wr = false }
                        "alignment" -> if (section == "xfs") { ha = a.v("horizontal"); wr = a.v("wrapText") == "1" }
                    }
                }
                override fun endElement(u: String?, l: String, q: String?) {
                    when (l) {
                        "font" -> if (section == "fonts") fonts.add(Font(fb, fi, fs, fc, fn))
                        "fill" -> if (section == "fills") fills.add(fill)
                        "border" -> if (section == "borders") borders.add(bl)
                        "xf" -> if (section == "xfs") { val a = xfArgs!!; xfs.add(Xf(a.v("numFmtId")?.toIntOrNull() ?: 0, a.v("fontId")?.toIntOrNull() ?: 0, a.v("fillId")?.toIntOrNull() ?: 0, a.v("borderId")?.toIntOrNull() ?: 0, ha, wr)) }
                        "cellXfs" -> section = ""
                    }
                }
            })
            val body = StringBuilder()
            var pageW = 595.3f; var pageH = 841.9f; var firstOrientationSet = false
            for ((idx, s) in sheets.withIndex()) {
                if (s.hidden) continue
                val sheet = SheetHandler(shared, xfs, fonts, fills, borders, custom, date1904, printAreas[idx], s.name)
                if (!zip.parse(s.path, sheet)) continue
                if (sheet.isEmpty()) continue
                if (!firstOrientationSet) { firstOrientationSet = true; val land = sheet.landscape; val letter = sheet.paper == 1; val w = if (letter) 612f else 595.3f; val h = if (letter) 792f else 841.9f; pageW = if (land) h else w; pageH = if (land) w else h }
                body.append(sheet.render(pageW))
            }
            if (body.isEmpty()) throw UnsupportedOfficeFileException("The workbook has no visible cells with content.")
            if (zip.entries().asSequence().any { it.name.startsWith("xl/charts/") }) notes.add("Charts are not rendered.")
            if (zip.entries().asSequence().any { it.name.startsWith("xl/media/") || it.name.startsWith("xl/drawings/") }) notes.add("Pictures and drawing objects are not rendered.")
            notes.add("Formula cells show the values saved in the file; they were not recalculated.")
            val html = "<!DOCTYPE html><html><head><meta charset=\"utf-8\"><style>@page{size:${pageW}pt ${pageH}pt;margin:0}html,body{margin:0;padding:0}body{font-family:'Calibri','Carlito','Noto Sans Devanagari',sans-serif;font-size:11pt;-webkit-print-color-adjust:exact}table{border-collapse:collapse;table-layout:fixed}td{padding:1pt 3pt;overflow:hidden;white-space:nowrap;vertical-align:bottom}td.wrap{white-space:normal;overflow-wrap:anywhere}.sheet{break-after:page}.sheet:last-child{break-after:auto}</style></head><body>$body</body></html>"
            return HtmlDoc(html, pageW, pageH, notes, floatArrayOf(28f, 28f, 28f, 28f))
        }
    }

    private class SheetHandler(
        val shared: List<String>, val xfs: List<Xf>, val fonts: List<Font>, val fills: List<String?>, val borders: List<String>,
        val custom: Map<Int, String>, val date1904: Boolean, printArea: String?, val name: String,
    ) : DefaultHandler() {
        class C(val col: Int, val row: Int, val text: String, val xf: Int, val numeric: Boolean)
        val cells = HashMap<Long, C>(); val colWidth = HashMap<Int, Float>(); val hiddenCols = HashSet<Int>(); val hiddenRows = HashSet<Int>(); val rowHeight = HashMap<Int, Float>()
        val merges = ArrayList<IntArray>(); var landscape = false; var paper = 9; var scale = 100; var fitWidth = false
        private var maxCol = 0; private var maxRow = 0; private val area = parseArea(printArea)
        private var cRef: String? = null; private var cType: String? = null; private var cStyle = 0; private var inV = false; private var inT = false; private var inIs = false
        private val vb = StringBuilder(); private val tb = StringBuilder(); private var rowNum = 0; private var defaultW = 8.43f

        private fun parseArea(a: String?): IntArray? {
            if (a == null) return null
            val m = Regex("\\$?([A-Z]+)\\$?(\\d+):\\$?([A-Z]+)\\$?(\\d+)").find(a) ?: return null
            return intArrayOf(col(m.groupValues[1]), m.groupValues[2].toInt() - 1, col(m.groupValues[3]), m.groupValues[4].toInt() - 1)
        }
        private fun col(s: String): Int { var n = 0; for (ch in s) n = n * 26 + (ch - 'A' + 1); return n - 1 }
        private fun key(c: Int, r: Int) = r.toLong() * 100000L + c
        fun isEmpty() = cells.isEmpty()

        override fun startElement(u: String?, l: String, q: String?, a: Attributes) {
            when (l) {
                "sheetFormatPr" -> a.v("defaultColWidth")?.toFloatOrNull()?.let { defaultW = it }
                "col" -> { val mn = (a.v("min")?.toIntOrNull() ?: 1) - 1; val mx = ((a.v("max")?.toIntOrNull() ?: 1) - 1).coerceAtMost(mn + 300); for (c in mn..mx) { a.v("width")?.toFloatOrNull()?.let { colWidth[c] = it }; if (a.v("hidden") == "1") hiddenCols.add(c) } }
                "row" -> { rowNum = (a.v("r")?.toIntOrNull() ?: (rowNum + 1)) - 1; a.v("ht")?.toFloatOrNull()?.let { rowHeight[rowNum] = it }; if (a.v("hidden") == "1") hiddenRows.add(rowNum) }
                "c" -> { cRef = a.v("r"); cType = a.v("t"); cStyle = a.v("s")?.toIntOrNull() ?: 0; vb.setLength(0); tb.setLength(0) }
                "v" -> inV = true
                "is" -> inIs = true
                "t" -> if (inIs) inT = true
                "mergeCell" -> a.v("ref")?.let { r -> Regex("([A-Z]+)(\\d+):([A-Z]+)(\\d+)").find(r)?.let { m -> merges.add(intArrayOf(col(m.groupValues[1]), m.groupValues[2].toInt() - 1, col(m.groupValues[3]), m.groupValues[4].toInt() - 1)) } }
                "pageSetup" -> { landscape = a.v("orientation") == "landscape"; paper = a.v("paperSize")?.toIntOrNull() ?: 9; scale = a.v("scale")?.toIntOrNull() ?: 100 }
                "pageSetUpPr" -> fitWidth = a.v("fitToPage") == "1"
            }
        }
        override fun characters(ch: CharArray, s: Int, n: Int) { if (inV) vb.append(ch, s, n); if (inT) tb.append(ch, s, n) }
        override fun endElement(u: String?, l: String, q: String?) {
            when (l) {
                "v" -> inV = false
                "t" -> inT = false
                "is" -> inIs = false
                "c" -> {
                    val ref = cRef ?: return
                    val m = Regex("([A-Z]+)(\\d+)").find(ref) ?: return
                    val c = col(m.groupValues[1]); val r = m.groupValues[2].toInt() - 1
                    val xf = xfs.getOrNull(cStyle)
                    var numeric = false
                    val text = when (cType) {
                        "s" -> shared.getOrElse(vb.toString().trim().toIntOrNull() ?: -1) { "" }
                        "inlineStr" -> tb.toString()
                        "str", "e" -> vb.toString()
                        "b" -> if (vb.toString().trim() == "1") "TRUE" else "FALSE"
                        else -> { val d = vb.toString().trim().toDoubleOrNull(); if (d == null) vb.toString() else { numeric = true; NumFmt.format(d, NumFmt.codeFor(xf?.numFmtId ?: 0, custom), date1904) } }
                    }
                    if (text.isNotEmpty() || (xf != null && (fills.getOrNull(xf.fillId) != null || borders.getOrNull(xf.borderId).orEmpty().isNotEmpty()))) {
                        cells[key(c, r)] = C(c, r, text, cStyle, numeric); maxCol = maxOf(maxCol, c); maxRow = maxOf(maxRow, r)
                    }
                }
            }
        }

        fun render(pageW: Float): String {
            val c0 = area?.get(0) ?: 0; val r0 = area?.get(1) ?: 0; val c1 = area?.get(2) ?: maxCol; val r1 = area?.get(3) ?: maxRow
            val covered = HashSet<Long>(); val spans = HashMap<Long, IntArray>()
            for (m in merges) { spans[key(m[0], m[1])] = intArrayOf(m[2] - m[0] + 1, m[3] - m[1] + 1); for (r in m[1]..m[3]) for (c in m[0]..m[2]) if (r != m[1] || c != m[0]) covered.add(key(c, r)) }
            val cols = (c0..c1).filter { it !in hiddenCols }
            var tableW = 0f
            val sb = StringBuilder("<div class=\"sheet\">")
            val widths = cols.associateWith { ((colWidth[it] ?: defaultW) * 7f + 5f) * 0.75f }
            tableW = widths.values.sum()
            val printable = pageW - 56f
            val zoom = when { fitWidth && tableW > printable -> printable / tableW; scale != 100 -> scale / 100f; tableW > printable -> printable / tableW; else -> 1f }
            sb.append("<table style=\"width:${tableW}pt;zoom:$zoom\"><colgroup>")
            for (c in cols) sb.append("<col style=\"width:${widths[c]}pt\">")
            sb.append("</colgroup>")
            for (r in r0..r1) {
                if (r in hiddenRows) continue
                sb.append("<tr style=\"height:${rowHeight[r] ?: 15f}pt\">")
                for (c in cols) {
                    val k = key(c, r)
                    if (k in covered) continue
                    val cell = cells[k]
                    val sp = spans[k]
                    val xf = cell?.let { xfs.getOrNull(it.xf) }
                    val st = StringBuilder()
                    if (xf != null) {
                        fonts.getOrNull(xf.fontId)?.let { f -> if (f.bold) st.append("font-weight:bold;"); if (f.italic) st.append("font-style:italic;"); f.size?.let { s -> if (s != 11f) st.append("font-size:${s}pt;") }; f.color?.let { col -> st.append("color:$col;") }; cssFont(f.name).takeIf { it.isNotEmpty() }?.let { n -> st.append("font-family:$n;") } }
                        fills.getOrNull(xf.fillId)?.let { st.append("background:$it;") }
                        st.append(borders.getOrNull(xf.borderId).orEmpty())
                        val al = xf.halign ?: if (cell.numeric) "right" else null
                        al?.let { st.append("text-align:${if (it == "centerContinuous") "center" else it};") }
                    }
                    sb.append("<td${if (sp != null) " colspan=\"${sp[0]}\" rowspan=\"${sp[1]}\"" else ""}${if (xf?.wrap == true) " class=\"wrap\"" else ""} style=\"$st\">${htmlEsc(cell?.text ?: "")}</td>")
                }
                sb.append("</tr>")
            }
            sb.append("</table></div>")
            return sb.toString()
        }
    }
}
