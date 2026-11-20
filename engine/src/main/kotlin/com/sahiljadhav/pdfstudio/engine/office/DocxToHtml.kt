package com.sahiljadhav.pdfstudio.engine.office

import org.xml.sax.Attributes
import org.xml.sax.helpers.DefaultHandler
import java.io.File
import java.util.zip.ZipFile

/**
 * DOCX -> printable HTML (paragraphs, headings, run formatting, lists, tables with spans/shading, images, hyperlinks, page breaks,
 * page size and margins). Layout is done by the platform's HTML engine, which shapes Devanagari correctly.
 * Not supported: floating shapes/text boxes positioning, footnotes, fields (page numbers), repeated headers/footers, equations, SmartArt, charts.
 * Legacy .doc (binary) is not supported.
 */
object DocxToHtml {
    private class Style(val name: String, val basedOn: String?)

    fun convert(file: File): HtmlDoc {
        ZipFile(file).use { zip ->
            if (zip.getEntry("word/document.xml") == null) throw UnsupportedOfficeFileException("This is not a DOCX document (word/document.xml is missing).")
            val rels = relationships(zip, "word/_rels/document.xml.rels")
            val styles = HashMap<String, Style>()
            val styleNumbering = HashMap<String, Pair<String, Int>>()
            var defaultSize = 11f
            zip.parse("word/styles.xml", object : DefaultHandler() {
                var cur: String? = null; var name: String? = null; var based: String? = null; var inDefaults = false
                override fun startElement(u: String?, l: String, q: String?, a: Attributes) {
                    when (l) {
                        "docDefaults" -> inDefaults = true
                        "sz" -> if (inDefaults) a.v("val")?.toFloatOrNull()?.let { defaultSize = it / 2f }
                        "style" -> { cur = a.v("styleId"); name = null; based = null }
                        "name" -> if (cur != null) name = a.v("val")
                        "basedOn" -> if (cur != null) based = a.v("val")
                        "numId" -> if (cur != null) styleNumbering[cur!!] = (a.v("val") ?: "0") to (styleNumbering[cur!!]?.second ?: 0)
                        "ilvl" -> if (cur != null) styleNumbering[cur!!] = (styleNumbering[cur!!]?.first ?: "0") to (a.v("val")?.toIntOrNull() ?: 0)
                    }
                }
                override fun endElement(u: String?, l: String, q: String?) {
                    if (l == "docDefaults") inDefaults = false
                    if (l == "style" && cur != null) { styles[cur!!] = Style(name ?: cur!!, based); cur = null }
                }
            })
            fun headingLevel(id: String?): Int {
                var s = id; var guard = 0
                while (s != null && guard++ < 6) {
                    val st = styles[s] ?: return 0
                    val n = st.name.lowercase()
                    if (n == "title") return 1
                    Regex("heading ([1-6])").find(n)?.let { return it.groupValues[1].toInt() }
                    s = st.basedOn
                }
                return 0
            }
            val numbering = Numbering.parse(zip)
            val notes = ArrayList<String>()
            val handler = BodyHandler(zip, rels, ::headingLevel, defaultSize, notes, numbering, styleNumbering)
            zip.parse("word/document.xml", handler)
            val header = rels.values.firstOrNull { it.first.startsWith("header") && !it.second }?.let { textOf(zip, "word/${it.first}") }
            val footer = rels.values.firstOrNull { it.first.startsWith("footer") && !it.second }?.let { textOf(zip, "word/${it.first}") }
            if (!header.isNullOrBlank() || !footer.isNullOrBlank()) notes.add("Headers and footers are printed once (top of the first page / end of the document), not repeated on every page.")
            if (zip.getEntry("word/footnotes.xml") != null) notes.add("Footnotes/endnotes are not included.")
            val w = handler.pageW; val h = handler.pageH
            val css = "@page { size: ${w}pt ${h}pt; margin: 0 }\n" +
                "html,body{margin:0;padding:0} body{font-family:'Calibri','Carlito','Noto Sans Devanagari',sans-serif;font-size:${defaultSize}pt;line-height:1.25;-webkit-print-color-adjust:exact}\n" +
                "p{margin:0 0 ${defaultSize * 0.6f}pt 0;min-height:1em;white-space:pre-wrap;overflow-wrap:anywhere} h1,h2,h3,h4,h5,h6{margin:${defaultSize}pt 0 ${defaultSize * 0.5f}pt 0;line-height:1.2;white-space:pre-wrap}\n" +
                "table{border-collapse:collapse;margin:0 0 ${defaultSize}pt 0;max-width:100%} td{vertical-align:top;padding:2pt 4pt;overflow-wrap:anywhere} img{max-width:100%;height:auto}\n"
            val html = "<!DOCTYPE html><html><head><meta charset=\"utf-8\"><style>$css</style></head><body>" +
                (if (!header.isNullOrBlank()) "<p style=\"color:#555;font-size:${defaultSize * 0.85f}pt\">${htmlEsc(header)}</p>" else "") +
                handler.html() +
                (if (!footer.isNullOrBlank()) "<p style=\"color:#555;font-size:${defaultSize * 0.85f}pt\">${htmlEsc(footer)}</p>" else "") + "</body></html>"
            return HtmlDoc(html, w, h, notes + handler.notes, floatArrayOf(handler.mLeft, handler.mTop, handler.mRight, handler.mBottom))
        }
    }

    private fun textOf(zip: ZipFile, path: String): String? {
        val sb = StringBuilder()
        val ok = zip.parse(path, object : DefaultHandler() {
            var inT = false
            override fun startElement(u: String?, l: String, q: String?, a: Attributes) { if (l == "t") inT = true; if (l == "p" && sb.isNotEmpty()) sb.append(' ') }
            override fun endElement(u: String?, l: String, q: String?) { if (l == "t") inT = false }
            override fun characters(ch: CharArray, s: Int, n: Int) { if (inT) sb.append(ch, s, n) }
        })
        return if (ok) sb.toString().trim() else null
    }

    private class Cell(var html: StringBuilder = StringBuilder(), var span: Int = 1, var fill: String? = null, var vMergeContinue: Boolean = false, var vMergeStart: Boolean = false, var borders: String = "")
    private class TableState { val rows = ArrayList<MutableList<Cell>>(); var grid = ArrayList<Int>(); var tblBorders = false }

    private class BodyHandler(val zip: ZipFile, val rels: Map<String, Pair<String, Boolean>>, val headingOf: (String?) -> Int, val bodySize: Float, val notes: MutableList<String>, val numbering: Numbering, val styleNumbering: Map<String, Pair<String, Int>>) : DefaultHandler() {
        var pageW = 595.3f; var pageH = 841.9f; var mTop = 56.7f; var mRight = 56.7f; var mBottom = 56.7f; var mLeft = 56.7f
        private val out = StringBuilder()
        private var sink: StringBuilder = out
        private val sinkStack = ArrayList<StringBuilder>()
        private val tables = ArrayList<TableState>()
        private var cell: Cell? = null
        // paragraph state
        private var inP = false; private var pHtml = StringBuilder(); private var pStyle: String? = null; private var jc: String? = null
        private var indLeft = 0f; private var indFirst = 0f; private var pageBreakBefore = false; private var numId: String? = null; private var ilvl = 0
        private var pSectionBreak = false
        // run state
        private var rb = false; private var ri = false; private var ru = false; private var rs = false; private var rColor: String? = null; private var rSize: Float? = null
        private var rFont: String? = null; private var rHl: String? = null; private var rSup: String? = null; private var rCaps = false
        private var inRPr = false; private var inPPr = false; private var inT = false; private var inTc = false
        private var linkHref: String? = null
        private var drawW = 0f; private var drawH = 0f
        private val counters = HashMap<String, IntArray>()
        private var inSectPr = false; private var sectCount = 0; private var lastW = 0f

        fun html(): String = out.toString()

        private fun twipPt(s: String?) = (s?.toFloatOrNull() ?: 0f) / 20f

        override fun startElement(u: String?, l: String, q: String?, a: Attributes) {
            when (l) {
                "p" -> { inP = true; pHtml = StringBuilder(); pStyle = null; jc = null; indLeft = 0f; indFirst = 0f; pageBreakBefore = false; numId = null; ilvl = 0; pSectionBreak = false }
                "pPr" -> inPPr = true
                "pStyle" -> if (inPPr) pStyle = a.v("val")
                "jc" -> if (inPPr && !inRPr) jc = a.v("val")
                "ind" -> if (inPPr) { indLeft = twipPt(a.v("left") ?: a.v("start")); indFirst = if (a.v("hanging") != null) -twipPt(a.v("hanging")) else twipPt(a.v("firstLine")) }
                "pageBreakBefore" -> if (inPPr) pageBreakBefore = true
                "numId" -> if (inPPr) numId = a.v("val")
                "ilvl" -> if (inPPr) ilvl = a.v("val")?.toIntOrNull() ?: 0
                "sectPr" -> { inSectPr = true; if (inPPr) pSectionBreak = true }
                "pgSz" -> if (inSectPr) { val w = twipPt(a.v("w")); val h = twipPt(a.v("h")); if (w > 0 && h > 0) { lastW = w; pageW = w; pageH = h } }
                "pgMar" -> if (inSectPr) { mTop = twipPt(a.v("top")); mRight = twipPt(a.v("right")); mBottom = twipPt(a.v("bottom")); mLeft = twipPt(a.v("left")) }
                "r" -> { rb = false; ri = false; ru = false; rs = false; rColor = null; rSize = null; rFont = null; rHl = null; rSup = null; rCaps = false }
                "rPr" -> inRPr = true
                "b" -> if (inRPr) rb = a.v("val") != "0" && a.v("val") != "false"
                "i" -> if (inRPr) ri = a.v("val") != "0" && a.v("val") != "false"
                "u" -> if (inRPr) ru = (a.v("val") ?: "single") != "none"
                "strike" -> if (inRPr) rs = true
                "caps" -> if (inRPr) rCaps = true
                "color" -> if (inRPr) a.v("val")?.takeIf { it != "auto" && it.length == 6 }?.let { rColor = "#$it" }
                "sz" -> if (inRPr) rSize = a.v("val")?.toFloatOrNull()?.div(2f)
                "rFonts" -> if (inRPr) rFont = a.v("ascii") ?: a.v("hAnsi") ?: a.v("cs")
                "highlight" -> if (inRPr) rHl = when (a.v("val")) { "yellow" -> "#ffff00"; "green" -> "#00ff00"; "cyan" -> "#00ffff"; "magenta" -> "#ff00ff"; "red" -> "#ff0000"; "blue" -> "#0000ff"; "lightGray" -> "#d3d3d3"; else -> null }
                "vertAlign" -> if (inRPr) rSup = a.v("val")
                "t" -> inT = true
                "tab" -> if (inP && !inPPr && !inRPr) pHtml.append("<span style=\"display:inline-block;width:36pt\"></span>")
                "br" -> if (inP) { if (a.v("type") == "page") pHtml.append("<span style=\"break-after:page\"></span>") else pHtml.append("<br>") }
                "hyperlink" -> linkHref = a.v("id")?.let { rels[it]?.takeIf { r -> r.second }?.first } ?: a.v("anchor")?.let { "#$it" }
                "extent" -> { drawW = (a.v("cx")?.toFloatOrNull() ?: 0f) / 12700f; drawH = (a.v("cy")?.toFloatOrNull() ?: 0f) / 12700f }
                "blip" -> a.v("embed")?.let { id -> rels[id]?.let { (t, ext) -> if (!ext) dataUri(zip, resolve("word/document.xml", t))?.let { uri ->
                    val sz = if (drawW > 0) " width=\"${drawW.toInt()}\" height=\"${drawH.toInt()}\"" else ""
                    pHtml.append("<img src=\"$uri\"$sz style=\"max-width:100%\">")
                } ?: notes.add("An image in an unsupported format was skipped.") } }
                "tbl" -> { tables.add(TableState()) }
                "tblBorders" -> tables.lastOrNull()?.tblBorders = true
                "gridCol" -> tables.lastOrNull()?.grid?.add(((a.v("w")?.toFloatOrNull() ?: 0f) / 20f).toInt())
                "tr" -> tables.lastOrNull()?.rows?.add(ArrayList())
                "tc" -> { inTc = true; val c = Cell(); cell = c; sinkStack.add(sink); sink = c.html }
                "gridSpan" -> cell?.span = a.v("val")?.toIntOrNull() ?: 1
                "vMerge" -> cell?.let { if (a.v("val") == "restart") it.vMergeStart = true else it.vMergeContinue = true }
                "shd" -> if (cell != null && !inRPr) a.v("fill")?.takeIf { it != "auto" && it.length == 6 }?.let { cell!!.fill = "#$it" }
                "tcBorders" -> cell?.borders = "border:1px solid #888;"
                "AlternateContent" -> {}
            }
        }

        override fun characters(ch: CharArray, s: Int, n: Int) {
            if (!inT || !inP) return
            var text = htmlEsc(String(ch, s, n))
            if (text.isEmpty()) return
            val st = StringBuilder()
            if (rb) st.append("font-weight:bold;"); if (ri) st.append("font-style:italic;")
            if (ru && rs) st.append("text-decoration:underline line-through;") else if (ru) st.append("text-decoration:underline;") else if (rs) st.append("text-decoration:line-through;")
            rColor?.let { st.append("color:$it;") }; rSize?.let { if (kotlin.math.abs(it - bodySize) > 0.1f) st.append("font-size:${it}pt;") }
            rHl?.let { st.append("background:$it;") }; if (rCaps) st.append("text-transform:uppercase;")
            cssFont(rFont).takeIf { it.isNotEmpty() }?.let { st.append("font-family:$it;") }
            if (rSup == "superscript") st.append("vertical-align:super;font-size:smaller;") else if (rSup == "subscript") st.append("vertical-align:sub;font-size:smaller;")
            val span = if (st.isEmpty()) text else "<span style=\"$st\">$text</span>"
            pHtml.append(if (linkHref != null) "<a href=\"${htmlEsc(linkHref!!)}\">$span</a>" else span)
        }

        override fun endElement(u: String?, l: String, q: String?) {
            when (l) {
                "pPr" -> inPPr = false
                "rPr" -> inRPr = false
                "t" -> inT = false
                "hyperlink" -> linkHref = null
                "sectPr" -> { inSectPr = false }
                "p" -> { endParagraph(); inP = false }
                "tc" -> {
                    inTc = false
                    val c = cell
                    sink = sinkStack.removeAt(sinkStack.size - 1)
                    if (c != null) tables.lastOrNull()?.rows?.lastOrNull()?.add(c)
                    cell = null
                }
                "tbl" -> { val t = tables.removeAt(tables.size - 1); sink.append(renderTable(t)) }
            }
        }

        private fun endParagraph() {
            val level = headingOf(pStyle)
            val style = StringBuilder()
            when (jc) { "center" -> style.append("text-align:center;"); "right", "end" -> style.append("text-align:right;"); "both", "distribute" -> style.append("text-align:justify;") }
            if (indLeft != 0f) style.append("margin-left:${indLeft}pt;"); if (indFirst != 0f) style.append("text-indent:${indFirst}pt;")
            if (pageBreakBefore) style.append("break-before:page;")
            var prefix = ""
            var nid = numId; var lvl = ilvl
            if (nid == null) styleNumbering[pStyle ?: ""]?.let { nid = it.first; lvl = it.second }
            if (nid != null && nid != "0") {
                val ctr = counters.getOrPut(nid!!) { IntArray(10) }
                ctr[lvl.coerceIn(0, 9)]++; for (k in lvl + 1 until 10) ctr[k] = 0
                prefix = numbering.marker(nid!!, lvl, ctr[lvl.coerceIn(0, 9)]) + " "
                style.append("margin-left:${indLeft.coerceAtLeast(18f + lvl * 18f)}pt;text-indent:-14pt;")
            }
            val content = prefix + pHtml
            sink.append(if (level in 1..6) "<h$level style=\"$style\">$content</h$level>" else "<p style=\"$style\">$content</p>")
            if (pSectionBreak && sectCount++ >= 0) sink.append("<div style=\"break-after:page\"></div>")
        }

        private fun renderTable(t: TableState): String {
            val sb = StringBuilder()
            val border = if (t.tblBorders) "border:1px solid #888;" else ""
            sb.append("<table style=\"${if (t.grid.isNotEmpty()) "width:${t.grid.sum()}pt;table-layout:fixed" else ""}\">")
            if (t.grid.isNotEmpty()) { sb.append("<colgroup>"); t.grid.forEach { sb.append("<col style=\"width:${it}pt\">") }; sb.append("</colgroup>") }
            for ((ri, row) in t.rows.withIndex()) {
                sb.append("<tr>")
                for ((ci, c) in row.withIndex()) {
                    var rowspan = 1
                    if (c.vMergeStart) { var k = ri + 1; while (k < t.rows.size && t.rows[k].getOrNull(ci)?.vMergeContinue == true) { rowspan++; k++ } }
                    if (c.vMergeContinue) continue
                    sb.append("<td colspan=\"${c.span}\"${if (rowspan > 1) " rowspan=\"$rowspan\"" else ""} style=\"$border${c.borders}${c.fill?.let { "background:$it;" } ?: ""}\">${c.html}</td>")
                }
                sb.append("</tr>")
            }
            sb.append("</table>")
            return sb.toString()
        }
    }
}


/** numbering.xml: numId -> abstractNum -> per-level number format. */
internal class Numbering private constructor(private val numToAbstract: Map<String, String>, private val formats: Map<String, Map<Int, String>>) {
    fun marker(numId: String, level: Int, count: Int): String {
        val fmt = formats[numToAbstract[numId] ?: ""]?.get(level) ?: "decimal"
        return when (fmt) {
            "bullet" -> "\u2022"
            "lowerLetter" -> "${('a' + (count - 1) % 26)})"
            "upperLetter" -> "${('A' + (count - 1) % 26)})"
            "lowerRoman" -> roman(count).lowercase() + "."
            "upperRoman" -> roman(count) + "."
            "none" -> ""
            else -> "$count."
        }
    }
    private fun roman(n: Int): String { var x = n; val sb = StringBuilder(); for ((v, s) in listOf(1000 to "M", 900 to "CM", 500 to "D", 400 to "CD", 100 to "C", 90 to "XC", 50 to "L", 40 to "XL", 10 to "X", 9 to "IX", 5 to "V", 4 to "IV", 1 to "I")) while (x >= v) { sb.append(s); x -= v }; return sb.toString() }

    companion object {
        fun parse(zip: ZipFile): Numbering {
            val num = HashMap<String, String>(); val fmts = HashMap<String, MutableMap<Int, String>>()
            zip.parse("word/numbering.xml", object : DefaultHandler() {
                var abs: String? = null; var lvl = 0; var numId: String? = null
                override fun startElement(u: String?, l: String, q: String?, a: Attributes) {
                    when (l) {
                        "abstractNum" -> { abs = a.v("abstractNumId"); numId = null }
                        "lvl" -> lvl = a.v("ilvl")?.toIntOrNull() ?: 0
                        "numFmt" -> abs?.let { fmts.getOrPut(it) { HashMap() }[lvl] = a.v("val") ?: "decimal" }
                        "num" -> { numId = a.v("numId"); abs = null }
                        "abstractNumId" -> numId?.let { num[it] = a.v("val") ?: "" }
                    }
                }
            })
            return Numbering(num, fmts)
        }
    }
}
