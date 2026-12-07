package com.sahiljadhav.pdfstudio.engine.convert

import java.io.File
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.math.roundToInt

internal fun esc(s: String): String {
    val sb = StringBuilder(s.length + 8)
    for (ch in s) when {
        ch == '&' -> sb.append("&amp;"); ch == '<' -> sb.append("&lt;"); ch == '>' -> sb.append("&gt;"); ch == '"' -> sb.append("&quot;")
        ch.code < 0x20 && ch != '\t' && ch != '\n' && ch != '\r' -> {}
        else -> sb.append(ch)
    }
    return sb.toString()
}

internal fun hasDevanagari(s: String) = s.any { it in '\u0900'..'\u097F' }

private class Zip(out: OutputStream) {
    private val z = ZipOutputStream(out.buffered())
    fun text(name: String, content: String) { z.putNextEntry(ZipEntry(name)); z.write(content.toByteArray(Charsets.UTF_8)); z.closeEntry() }
    fun bytes(name: String, b: ByteArray) { z.putNextEntry(ZipEntry(name)); z.write(b); z.closeEntry() }
    fun close() = z.close()
}

// ======================================================================= blocks

sealed interface Block { val y: Float }
class ParaBlock(val text: String, val size: Float, val bold: Boolean, val italic: Boolean, val heading: Int, override val y: Float) : Block
class TableBlk(val rows: List<List<String>>, override val y: Float) : Block
class ImageBlk(val img: LayoutImage, override val y: Float) : Block

object BlockBuilder {
    fun bodySize(pages: List<PageLayout>): Float {
        val sizes = ArrayList<Pair<Float, Int>>()
        for (p in pages) for (l in p.lines) sizes.add(l.size to l.text.length)
        if (sizes.isEmpty()) return 11f
        val sorted = sizes.sortedBy { it.first }
        val half = sorted.sumOf { it.second } / 2
        var acc = 0
        for ((s, n) in sorted) { acc += n; if (acc >= half) return s }
        return sorted.last().first
    }

    fun build(page: PageLayout, body: Float): List<Block> {
        val (tables, used) = TableDetector.detect(page.lines, page.vectors)
        val flow = page.lines.filter { it !in used }
        val blocks = ArrayList<Block>()
        var cur: MutableList<LayoutLine>? = null
        fun flush() {
            val c = cur ?: return
            val sb = StringBuilder()
            for ((i, l) in c.withIndex()) {
                if (i > 0) { if (sb.endsWith("-") && sb.length > 1 && sb[sb.length - 2].isLetter()) sb.setLength(sb.length - 1) else sb.append(' ') }
                sb.append(l.text)
            }
            val size = c.map { it.size }.sorted()[c.size / 2]
            val heading = when {
                size >= body * 1.5f -> 1
                size >= body * 1.25f -> 2
                c.all { it.bold } && size >= body * 1.05f && sb.length < 90 -> 3
                else -> 0
            }
            blocks.add(ParaBlock(sb.toString(), size, c.all { it.bold }, c.all { it.italic }, heading, c.first().y))
            cur = null
        }
        for (l in flow) {
            val c = cur
            if (c != null) {
                val prev = c.last()
                val gap = l.y - prev.y
                val sameStyle = kotlin.math.abs(l.size - prev.size) < 1.2f && l.bold == prev.bold
                val aligned = kotlin.math.abs(l.x - c.first().x) < prev.size * 2.5f || kotlin.math.abs(l.x - prev.x) < prev.size * 2.5f
                if (gap <= prev.size * 1.7f && sameStyle && aligned && prev.size < body * 1.2f) { c.add(l); continue }
                flush()
            }
            cur = mutableListOf(l)
        }
        flush()
        for (t in tables) blocks.add(TableBlk(t.rows, t.top))
        for (im in page.images) blocks.add(ImageBlk(im, im.y))
        return blocks.sortedBy { it.y }
    }
}

// ======================================================================= DOCX

object DocxWriter {
    private const val EMU = 12700L
    private const val NS = "xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\" xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\" xmlns:wp=\"http://schemas.openxmlformats.org/drawingml/2006/wordprocessingDrawing\" xmlns:a=\"http://schemas.openxmlformats.org/drawingml/2006/main\" xmlns:pic=\"http://schemas.openxmlformats.org/drawingml/2006/picture\""

    private fun run(text: String, size: Float, bold: Boolean, italic: Boolean): String {
        val half = (size * 2).roundToInt().coerceIn(2, 400)
        val dev = hasDevanagari(text)
        val rpr = StringBuilder("<w:rPr>")
        if (dev) rpr.append("<w:rFonts w:ascii=\"Calibri\" w:hAnsi=\"Calibri\" w:cs=\"Mangal\"/>")
        else if ('₹' in text) rpr.append("<w:rFonts w:ascii=\"Arial\" w:hAnsi=\"Arial\" w:cs=\"Arial\"/>") // Arial has U+20B9; avoids a missing-glyph box in viewers whose default font lacks it
        if (bold) rpr.append("<w:b/><w:bCs/>")
        if (italic) rpr.append("<w:i/><w:iCs/>")
        rpr.append("<w:sz w:val=\"$half\"/><w:szCs w:val=\"$half\"/></w:rPr>")
        return "<w:r>$rpr<w:t xml:space=\"preserve\">${esc(text)}</w:t></w:r>"
    }

    private fun para(b: ParaBlock): String {
        val style = when (b.heading) { 1 -> "<w:pStyle w:val=\"Heading1\"/>"; 2 -> "<w:pStyle w:val=\"Heading2\"/>"; 3 -> "<w:pStyle w:val=\"Heading3\"/>"; else -> "" }
        return "<w:p><w:pPr>$style</w:pPr>${run(b.text, b.size, b.bold && b.heading == 0, b.italic)}</w:p>"
    }

    private fun table(t: TableBlk, body: Float): String {
        val cols = t.rows.maxOf { it.size }
        val sb = StringBuilder("<w:tbl><w:tblPr><w:tblW w:w=\"0\" w:type=\"auto\"/><w:tblBorders>")
        for (e in listOf("top", "left", "bottom", "right", "insideH", "insideV")) sb.append("<w:$e w:val=\"single\" w:sz=\"4\" w:space=\"0\" w:color=\"999999\"/>")
        sb.append("</w:tblBorders></w:tblPr><w:tblGrid>")
        repeat(cols) { sb.append("<w:gridCol w:w=\"${(9000 / cols)}\"/>") }
        sb.append("</w:tblGrid>")
        for (row in t.rows) {
            sb.append("<w:tr>")
            for (c in 0 until cols) {
                val text = row.getOrElse(c) { "" }
                sb.append("<w:tc><w:tcPr><w:tcW w:w=\"${9000 / cols}\" w:type=\"dxa\"/></w:tcPr><w:p>")
                if (text.isNotEmpty()) sb.append(run(text, body, false, false))
                sb.append("</w:p></w:tc>")
            }
            sb.append("</w:tr>")
        }
        sb.append("</w:tbl><w:p/>")
        return sb.toString()
    }

    private fun sect(p: PageLayout): String {
        val w = (p.width * 20).roundToInt(); val h = (p.height * 20).roundToInt()
        return "<w:sectPr><w:pgSz w:w=\"$w\" w:h=\"$h\"${if (w > h) " w:orient=\"landscape\"" else ""}/><w:pgMar w:top=\"1134\" w:right=\"1134\" w:bottom=\"1134\" w:left=\"1134\" w:header=\"709\" w:footer=\"709\" w:gutter=\"0\"/></w:sectPr>"
    }

    fun write(pages: List<PageLayout>, out: File, title: String?) {
        require(pages.isNotEmpty()) { "No pages" }
        val body = BlockBuilder.bodySize(pages)
        val media = ArrayList<Pair<String, ByteArray>>()
        val doc = StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n<w:document $NS><w:body>")
        for ((pi, page) in pages.withIndex()) {
            val blocks = BlockBuilder.build(page, body)
            if (blocks.isEmpty()) doc.append("<w:p/>")
            for (b in blocks) when (b) {
                is ParaBlock -> doc.append(para(b))
                is TableBlk -> doc.append(table(b, body))
                is ImageBlk -> {
                    val idx = media.size + 1
                    val name = "image$idx.${b.img.ext}"
                    media.add(name to b.img.bytes)
                    val maxW = (page.width - 80f).coerceAtLeast(100f)
                    val scale = if (b.img.w > maxW) maxW / b.img.w else 1f
                    val cx = (b.img.w * scale * EMU).toLong().coerceAtLeast(EMU); val cy = (b.img.h * scale * EMU).toLong().coerceAtLeast(EMU)
                    doc.append("<w:p><w:r><w:drawing><wp:inline distT=\"0\" distB=\"0\" distL=\"0\" distR=\"0\"><wp:extent cx=\"$cx\" cy=\"$cy\"/><wp:docPr id=\"$idx\" name=\"Picture $idx\"/><a:graphic><a:graphicData uri=\"http://schemas.openxmlformats.org/drawingml/2006/picture\"><pic:pic><pic:nvPicPr><pic:cNvPr id=\"$idx\" name=\"$name\"/><pic:cNvPicPr/></pic:nvPicPr><pic:blipFill><a:blip r:embed=\"rIdImg$idx\"/><a:stretch><a:fillRect/></a:stretch></pic:blipFill><pic:spPr><a:xfrm><a:off x=\"0\" y=\"0\"/><a:ext cx=\"$cx\" cy=\"$cy\"/></a:xfrm><a:prstGeom prst=\"rect\"><a:avLst/></a:prstGeom></pic:spPr></pic:pic></a:graphicData></a:graphic></wp:inline></w:drawing></w:r></w:p>")
                }
            }
            if (pi < pages.size - 1) doc.append("<w:p><w:pPr>${sect(page)}</w:pPr></w:p>") else doc.append(sect(page))
        }
        doc.append("</w:body></w:document>")
        val styles = StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n<w:styles xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\"><w:docDefaults><w:rPrDefault><w:rPr><w:rFonts w:ascii=\"Calibri\" w:hAnsi=\"Calibri\" w:cs=\"Mangal\"/><w:sz w:val=\"${(body * 2).roundToInt()}\"/><w:szCs w:val=\"${(body * 2).roundToInt()}\"/></w:rPr></w:rPrDefault><w:pPrDefault><w:pPr><w:spacing w:after=\"120\" w:line=\"264\" w:lineRule=\"auto\"/></w:pPr></w:pPrDefault></w:docDefaults><w:style w:type=\"paragraph\" w:default=\"1\" w:styleId=\"Normal\"><w:name w:val=\"Normal\"/></w:style>")
        for ((n, mult) in listOf(1 to 1.8f, 2 to 1.45f, 3 to 1.15f)) {
            val sz = (body * mult * 2).roundToInt()
            styles.append("<w:style w:type=\"paragraph\" w:styleId=\"Heading$n\"><w:name w:val=\"heading $n\"/><w:basedOn w:val=\"Normal\"/><w:next w:val=\"Normal\"/><w:qFormat/><w:pPr><w:keepNext/><w:spacing w:before=\"240\" w:after=\"120\"/><w:outlineLvl w:val=\"${n - 1}\"/></w:pPr><w:rPr><w:b/><w:bCs/><w:sz w:val=\"$sz\"/><w:szCs w:val=\"$sz\"/></w:rPr></w:style>")
        }
        styles.append("</w:styles>")
        val rels = StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\"><Relationship Id=\"rIdStyles\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles\" Target=\"styles.xml\"/>")
        media.forEachIndexed { i, (n, _) -> rels.append("<Relationship Id=\"rIdImg${i + 1}\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/image\" Target=\"media/$n\"/>") }
        rels.append("</Relationships>")
        val types = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\"><Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/><Default Extension=\"xml\" ContentType=\"application/xml\"/><Default Extension=\"png\" ContentType=\"image/png\"/><Default Extension=\"jpg\" ContentType=\"image/jpeg\"/><Override PartName=\"/word/document.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml\"/><Override PartName=\"/word/styles.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.styles+xml\"/><Override PartName=\"/docProps/core.xml\" ContentType=\"application/vnd.openxmlformats-package.core-properties+xml\"/></Types>"
        val core = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n<cp:coreProperties xmlns:cp=\"http://schemas.openxmlformats.org/package/2006/metadata/core-properties\" xmlns:dc=\"http://purl.org/dc/elements/1.1/\"><dc:title>${esc(title ?: "")}</dc:title><dc:creator>PDF Studio</dc:creator></cp:coreProperties>"
        val z = Zip(out.outputStream())
        try {
            z.text("[Content_Types].xml", types)
            z.text("_rels/.rels", "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\"><Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument\" Target=\"word/document.xml\"/><Relationship Id=\"rId2\" Type=\"http://schemas.openxmlformats.org/package/2006/relationships/metadata/core-properties\" Target=\"docProps/core.xml\"/></Relationships>")
            z.text("docProps/core.xml", core)
            z.text("word/document.xml", doc.toString())
            z.text("word/styles.xml", styles.toString())
            z.text("word/_rels/document.xml.rels", rels.toString())
            for ((n, b) in media) z.bytes("word/media/$n", b)
        } finally { z.close() }
    }
}

// ======================================================================= XLSX

class SheetData(val name: String, val rows: List<List<String>>)

object XlsxWriter {
    /** Parses plain numbers incl. thousands separators (also Indian lakh grouping), currency symbols, parentheses and trailing minus. */
    fun parseNumber(raw: String): Double? {
        var s = raw.trim()
        if (s.isEmpty() || hasDevanagari(s)) return null
        var neg = false
        if (s.startsWith("(") && s.endsWith(")")) { neg = true; s = s.substring(1, s.length - 1) }
        if (s.endsWith("-")) { neg = true; s = s.dropLast(1) }
        s = s.trim().trimStart('+')
        if (s.startsWith("-")) { neg = !neg; s = s.substring(1) }
        s = s.trimStart('₹', '$', '€', '£', '¥', ' ').trimEnd('%', ' ')
        if (s.isEmpty() || !s[0].isDigit() && s[0] != '.') return null
        if (!Regex("^\\d{1,3}(,\\d{2,3})*(\\.\\d+)?$|^\\d+(\\.\\d+)?$|^\\.\\d+$").matches(s)) return null
        val v = s.replace(",", "").toDoubleOrNull() ?: return null
        val value = if (raw.trim().endsWith("%")) v / 100.0 else v
        return if (neg) -value else value
    }

    /** How one cell is stored. [fmt] is an Excel number-format code (null = General). Text cells keep their exact characters. */
    class CellValue(val number: Double?, val fmt: String?, val asText: Boolean)

    /**
     * Decides how a PDF text cell is stored without losing information: identifiers with leading zeros (00041) and very long digit
     * strings stay text; percentages keep their percent format (28.4% -> 0.284 shown as 28.4%); currency symbols become a number format
     * (so the cell is numeric AND shows the rupee sign); decimals and thousands separators of the source are kept as a display format.
     */
    fun classify(raw: String): CellValue {
        val t = raw.trim()
        if (Regex("^0\\d+$").matches(t) || Regex("^\\d{12,}$").matches(t)) return CellValue(null, null, true)
        val n = parseNumber(t) ?: return CellValue(null, null, true)
        val body = t.trimStart('(', '-', '+', ' ').trimEnd(')', '-', ' ')
        val symbol = listOf('₹', '$', '€', '£', '¥').firstOrNull { body.startsWith(it) }
        val digits = body.trimStart('₹', '$', '€', '£', '¥', ' ').trimEnd('%', ' ')
        val decimals = if (digits.contains('.')) digits.substringAfter('.').length.coerceAtMost(10) else 0
        val grouped = digits.contains(',')
        val core = (if (grouped) "#,##0" else "0") + (if (decimals > 0) "." + "0".repeat(decimals) else "")
        return when {
            t.trimEnd().endsWith("%") -> CellValue(n, "0" + (if (decimals > 0) "." + "0".repeat(decimals) else "") + "%", false)
            symbol != null -> { val money = (if (grouped) core else "#,##0" + (if (decimals > 0) "." + "0".repeat(decimals) else "")); CellValue(n, "\"$symbol\"$money;-\"$symbol\"$money", false) }
            grouped || decimals > 0 -> CellValue(n, core, false)
            else -> CellValue(n, null, false)
        }
    }

    private fun colName(i: Int): String { var n = i; val sb = StringBuilder(); do { sb.insert(0, ('A' + n % 26)); n = n / 26 - 1 } while (n >= 0); return sb.toString() }

    private fun safeName(n: String, used: MutableSet<String>): String {
        var base = n.replace(Regex("[\\[\\]:*?/\\\\]"), " ").trim().ifEmpty { "Sheet" }.take(31)
        var name = base; var k = 2
        while (!used.add(name.lowercase())) { name = base.take(28) + " ${k++}" }
        return name
    }

    fun write(sheets: List<SheetData>, out: File) {
        require(sheets.isNotEmpty()) { "No sheets" }
        val used = HashSet<String>()
        val names = sheets.map { safeName(it.name, used) }
        val z = Zip(out.outputStream())
        try {
            val ct = StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\"><Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/><Default Extension=\"xml\" ContentType=\"application/xml\"/><Override PartName=\"/xl/workbook.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml\"/><Override PartName=\"/xl/styles.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.styles+xml\"/>")
            sheets.indices.forEach { ct.append("<Override PartName=\"/xl/worksheets/sheet${it + 1}.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml\"/>") }
            ct.append("</Types>")
            z.text("[Content_Types].xml", ct.toString())
            z.text("_rels/.rels", "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\"><Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument\" Target=\"xl/workbook.xml\"/></Relationships>")
            val wb = StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n<workbook xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\" xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\"><sheets>")
            names.forEachIndexed { i, n -> wb.append("<sheet name=\"${esc(n)}\" sheetId=\"${i + 1}\" r:id=\"rId${i + 1}\"/>") }
            wb.append("</sheets></workbook>")
            z.text("xl/workbook.xml", wb.toString())
            val rels = StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">")
            sheets.indices.forEach { rels.append("<Relationship Id=\"rId${it + 1}\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet\" Target=\"worksheets/sheet${it + 1}.xml\"/>") }
            rels.append("<Relationship Id=\"rId${sheets.size + 1}\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles\" Target=\"styles.xml\"/></Relationships>")
            z.text("xl/_rels/workbook.xml.rels", rels.toString())
            val formats = ArrayList<String>() // custom number formats, ids 164+
            val xfs = ArrayList<Pair<Int, Boolean>>() // (numFmtId, text)
            fun styleFor(c: CellValue): Int {
                if (c.asText) return 1 // xf 1 = text (@)
                val f = c.fmt ?: return 0
                var k = formats.indexOf(f); if (k < 0) { formats.add(f); k = formats.size - 1 }
                val key = 164 + k
                var idx = xfs.indexOfFirst { it.first == key }; if (idx < 0) { xfs.add(key to false); idx = xfs.size - 1 }
                return 2 + idx
            }
            sheets.forEachIndexed { i, s ->
                val sb = StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n<worksheet xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\">")
                val width = s.rows.maxOfOrNull { it.size } ?: 0
                if (width > 0) {
                    sb.append("<cols>")
                    for (c in 0 until width) { val m = s.rows.maxOf { it.getOrNull(c)?.length ?: 0 }; sb.append("<col min=\"${c + 1}\" max=\"${c + 1}\" width=\"${(m + 2).coerceIn(8, 60)}\" customWidth=\"1\"/>") }
                    sb.append("</cols>")
                }
                sb.append("<sheetData>")
                s.rows.forEachIndexed { r, row ->
                    sb.append("<row r=\"${r + 1}\">")
                    row.forEachIndexed { c, v ->
                        if (v.isEmpty()) return@forEachIndexed
                        val ref = "${colName(c)}${r + 1}"
                        val cv = classify(v)
                        val st = styleFor(cv)
                        val sAttr = if (st != 0) " s=\"$st\"" else ""
                        val num = cv.number
                        if (num != null) sb.append("<c r=\"$ref\"$sAttr><v>${if (num == Math.rint(num) && kotlin.math.abs(num) < 1e15) num.toLong().toString() else java.math.BigDecimal(num).round(java.math.MathContext(15)).stripTrailingZeros().toPlainString()}</v></c>")
                        else sb.append("<c r=\"$ref\"$sAttr t=\"inlineStr\"><is><t xml:space=\"preserve\">${esc(v)}</t></is></c>")
                    }
                    sb.append("</row>")
                }
                sb.append("</sheetData></worksheet>")
                z.text("xl/worksheets/sheet${i + 1}.xml", sb.toString())
            }
            val numFmts = if (formats.isEmpty()) "" else "<numFmts count=\"${formats.size}\">" + formats.mapIndexed { k, f -> "<numFmt numFmtId=\"${164 + k}\" formatCode=\"${esc(f)}\"/>" }.joinToString("") + "</numFmts>"
            val xfXml = StringBuilder("<xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\" borderId=\"0\" xfId=\"0\"/><xf numFmtId=\"49\" fontId=\"0\" fillId=\"0\" borderId=\"0\" xfId=\"0\" applyNumberFormat=\"1\"/>")
            xfs.forEach { (id, _) -> xfXml.append("<xf numFmtId=\"$id\" fontId=\"0\" fillId=\"0\" borderId=\"0\" xfId=\"0\" applyNumberFormat=\"1\"/>") }
            z.text("xl/styles.xml", "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n<styleSheet xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\">$numFmts<fonts count=\"1\"><font><sz val=\"11\"/><name val=\"Calibri\"/><family val=\"2\"/></font></fonts><fills count=\"2\"><fill><patternFill patternType=\"none\"/></fill><fill><patternFill patternType=\"gray125\"/></fill></fills><borders count=\"1\"><border><left/><right/><top/><bottom/><diagonal/></border></borders><cellStyleXfs count=\"1\"><xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\" borderId=\"0\"/></cellStyleXfs><cellXfs count=\"${2 + xfs.size}\">$xfXml</cellXfs><cellStyles count=\"1\"><cellStyle name=\"Normal\" xfId=\"0\" builtinId=\"0\"/></cellStyles></styleSheet>")
        } finally { z.close() }
    }
}

// ======================================================================= PPTX

object PptxWriter {
    private const val E = 12700L
    private const val A = "xmlns:a=\"http://schemas.openxmlformats.org/drawingml/2006/main\""
    private const val R = "xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\""
    private const val P = "xmlns:p=\"http://schemas.openxmlformats.org/presentationml/2006/main\""
    private const val RT = "http://schemas.openxmlformats.org/officeDocument/2006/relationships"

    private fun theme(): String {
        val clr = listOf("dk1" to "000000", "lt1" to "FFFFFF", "dk2" to "44546A", "lt2" to "E7E6E6", "accent1" to "4472C4", "accent2" to "ED7D31", "accent3" to "A5A5A5", "accent4" to "FFC000", "accent5" to "5B9BD5", "accent6" to "70AD47", "hlink" to "0563C1", "folHlink" to "954F72")
        val fill = "<a:solidFill><a:schemeClr val=\"phClr\"/></a:solidFill>"
        val ln = "<a:ln w=\"6350\" cap=\"flat\" cmpd=\"sng\" algn=\"ctr\"><a:solidFill><a:schemeClr val=\"phClr\"/></a:solidFill><a:prstDash val=\"solid\"/></a:ln>"
        return "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n<a:theme $A name=\"PDF Studio\"><a:themeElements><a:clrScheme name=\"PDF Studio\">" +
            clr.joinToString("") { (n, v) -> "<a:$n>${if (n == "dk1") "<a:sysClr val=\"windowText\" lastClr=\"$v\"/>" else if (n == "lt1") "<a:sysClr val=\"window\" lastClr=\"$v\"/>" else "<a:srgbClr val=\"$v\"/>"}</a:$n>" } +
            "</a:clrScheme><a:fontScheme name=\"PDF Studio\"><a:majorFont><a:latin typeface=\"Calibri\"/><a:ea typeface=\"\"/><a:cs typeface=\"Mangal\"/></a:majorFont><a:minorFont><a:latin typeface=\"Calibri\"/><a:ea typeface=\"\"/><a:cs typeface=\"Mangal\"/></a:minorFont></a:fontScheme>" +
            "<a:fmtScheme name=\"PDF Studio\"><a:fillStyleLst>$fill$fill$fill</a:fillStyleLst><a:lnStyleLst>$ln$ln$ln</a:lnStyleLst><a:effectStyleLst><a:effectStyle><a:effectLst/></a:effectStyle><a:effectStyle><a:effectLst/></a:effectStyle><a:effectStyle><a:effectLst/></a:effectStyle></a:effectStyleLst><a:bgFillStyleLst>$fill$fill$fill</a:bgFillStyleLst></a:fmtScheme></a:themeElements></a:theme>"
    }

    /** [pageImages] (index -> JPEG) selects the "page appearance" mode: one picture per slide, not editable text. */
    fun write(pages: List<PageLayout>, pageImages: Map<Int, ByteArray>?, out: File) {
        require(pages.isNotEmpty()) { "No pages" }
        val first = pages.first()
        val cx = (first.width * E).toLong(); val cy = (first.height * E).toLong()
        val z = Zip(out.outputStream())
        try {
            val ct = StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\"><Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/><Default Extension=\"xml\" ContentType=\"application/xml\"/><Default Extension=\"png\" ContentType=\"image/png\"/><Default Extension=\"jpg\" ContentType=\"image/jpeg\"/><Override PartName=\"/ppt/presentation.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.presentationml.presentation.main+xml\"/><Override PartName=\"/ppt/slideMasters/slideMaster1.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.presentationml.slideMaster+xml\"/><Override PartName=\"/ppt/slideLayouts/slideLayout1.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.presentationml.slideLayout+xml\"/><Override PartName=\"/ppt/theme/theme1.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.theme+xml\"/>")
            pages.indices.forEach { ct.append("<Override PartName=\"/ppt/slides/slide${it + 1}.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.presentationml.slide+xml\"/>") }
            ct.append("</Types>")
            z.text("[Content_Types].xml", ct.toString())
            z.text("_rels/.rels", "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\"><Relationship Id=\"rId1\" Type=\"$RT/officeDocument\" Target=\"ppt/presentation.xml\"/></Relationships>")
            val ids = pages.indices.joinToString("") { "<p:sldId id=\"${256 + it}\" r:id=\"rId${it + 3}\"/>" }
            z.text("ppt/presentation.xml", "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n<p:presentation $A $R $P><p:sldMasterIdLst><p:sldMasterId id=\"2147483648\" r:id=\"rId1\"/></p:sldMasterIdLst><p:sldIdLst>$ids</p:sldIdLst><p:sldSz cx=\"$cx\" cy=\"$cy\"/><p:notesSz cx=\"6858000\" cy=\"9144000\"/></p:presentation>")
            val prels = StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\"><Relationship Id=\"rId1\" Type=\"$RT/slideMaster\" Target=\"slideMasters/slideMaster1.xml\"/><Relationship Id=\"rId2\" Type=\"$RT/theme\" Target=\"theme/theme1.xml\"/>")
            pages.indices.forEach { prels.append("<Relationship Id=\"rId${it + 3}\" Type=\"$RT/slide\" Target=\"slides/slide${it + 1}.xml\"/>") }
            prels.append("</Relationships>")
            z.text("ppt/_rels/presentation.xml.rels", prels.toString())
            z.text("ppt/theme/theme1.xml", theme())
            val tree = "<p:spTree><p:nvGrpSpPr><p:cNvPr id=\"1\" name=\"\"/><p:cNvGrpSpPr/><p:nvPr/></p:nvGrpSpPr><p:grpSpPr><a:xfrm><a:off x=\"0\" y=\"0\"/><a:ext cx=\"0\" cy=\"0\"/><a:chOff x=\"0\" y=\"0\"/><a:chExt cx=\"0\" cy=\"0\"/></a:xfrm></p:grpSpPr></p:spTree>"
            z.text("ppt/slideMasters/slideMaster1.xml", "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n<p:sldMaster $A $R $P><p:cSld><p:bg><p:bgRef idx=\"1001\"><a:schemeClr val=\"bg1\"/></p:bgRef></p:bg>$tree</p:cSld><p:clrMap bg1=\"lt1\" tx1=\"dk1\" bg2=\"lt2\" tx2=\"dk2\" accent1=\"accent1\" accent2=\"accent2\" accent3=\"accent3\" accent4=\"accent4\" accent5=\"accent5\" accent6=\"accent6\" hlink=\"hlink\" folHlink=\"folHlink\"/><p:sldLayoutIdLst><p:sldLayoutId id=\"2147483649\" r:id=\"rId1\"/></p:sldLayoutIdLst></p:sldMaster>")
            z.text("ppt/slideMasters/_rels/slideMaster1.xml.rels", "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\"><Relationship Id=\"rId1\" Type=\"$RT/slideLayout\" Target=\"../slideLayouts/slideLayout1.xml\"/><Relationship Id=\"rId2\" Type=\"$RT/theme\" Target=\"../theme/theme1.xml\"/></Relationships>")
            z.text("ppt/slideLayouts/slideLayout1.xml", "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n<p:sldLayout $A $R $P type=\"blank\" preserve=\"1\"><p:cSld name=\"Blank\">$tree</p:cSld><p:clrMapOvr><a:masterClrMapping/></p:clrMapOvr></p:sldLayout>")
            z.text("ppt/slideLayouts/_rels/slideLayout1.xml.rels", "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\"><Relationship Id=\"rId1\" Type=\"$RT/slideMaster\" Target=\"../slideMasters/slideMaster1.xml\"/></Relationships>")
            var mediaCount = 0
            for ((pi, page) in pages.withIndex()) {
                var shapeId = 2
                val shapes = StringBuilder()
                val rels = StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\"><Relationship Id=\"rId1\" Type=\"$RT/slideLayout\" Target=\"../slideLayouts/slideLayout1.xml\"/>")
                var relN = 2
                fun pic(bytes: ByteArray, ext: String, x: Float, y: Float, w: Float, h: Float) {
                    mediaCount++
                    val name = "image$mediaCount.$ext"
                    z.bytes("ppt/media/$name", bytes)
                    rels.append("<Relationship Id=\"rId$relN\" Type=\"$RT/image\" Target=\"../media/$name\"/>")
                    shapes.append("<p:pic><p:nvPicPr><p:cNvPr id=\"${shapeId++}\" name=\"Picture $mediaCount\"/><p:cNvPicPr><a:picLocks noChangeAspect=\"1\"/></p:cNvPicPr><p:nvPr/></p:nvPicPr><p:blipFill><a:blip r:embed=\"rId$relN\"/><a:stretch><a:fillRect/></a:stretch></p:blipFill><p:spPr><a:xfrm><a:off x=\"${(x * E).toLong()}\" y=\"${(y * E).toLong()}\"/><a:ext cx=\"${(w * E).toLong().coerceAtLeast(1)}\" cy=\"${(h * E).toLong().coerceAtLeast(1)}\"/></a:xfrm><a:prstGeom prst=\"rect\"><a:avLst/></a:prstGeom></p:spPr></p:pic>")
                    relN++
                }
                if (pageImages != null) {
                    pageImages[page.index]?.let { pic(it, "jpg", 0f, 0f, page.width, page.height) }
                } else {
                    fun hex(c: Int) = "%06X".format(c and 0xFFFFFF)
                    fun lnXml(c: Int?, w: Float) = if (c == null) "<a:ln><a:noFill/></a:ln>" else "<a:ln w=\"${(w.coerceIn(0.25f, 12f) * E).toLong()}\"><a:solidFill><a:srgbClr val=\"${hex(c)}\"/></a:solidFill></a:ln>"
                    for (r in page.vectors.rects) {
                        val fill = if (r.fill != null) "<a:solidFill><a:srgbClr val=\"${hex(r.fill)}\"/></a:solidFill>" else "<a:noFill/>"
                        shapes.append("<p:sp><p:nvSpPr><p:cNvPr id=\"${shapeId++}\" name=\"Shape ${shapeId}\"/><p:cNvSpPr/><p:nvPr/></p:nvSpPr><p:spPr><a:xfrm><a:off x=\"${(r.x * E).toLong().coerceAtLeast(0)}\" y=\"${(r.y * E).toLong().coerceAtLeast(0)}\"/><a:ext cx=\"${(r.w * E).toLong().coerceAtLeast(1)}\" cy=\"${(r.h * E).toLong().coerceAtLeast(1)}\"/></a:xfrm><a:prstGeom prst=\"rect\"><a:avLst/></a:prstGeom>$fill${lnXml(r.stroke, r.strokeWidth)}</p:spPr></p:sp>")
                    }
                    for (ln in page.vectors.lines) {
                        val flip = (ln.x2 - ln.x1) * (ln.y2 - ln.y1) < 0
                        shapes.append("<p:cxnSp><p:nvCxnSpPr><p:cNvPr id=\"${shapeId++}\" name=\"Line ${shapeId}\"/><p:cNvCxnSpPr/><p:nvPr/></p:nvCxnSpPr><p:spPr><a:xfrm${if (flip) " flipV=\"1\"" else ""}><a:off x=\"${(minOf(ln.x1, ln.x2) * E).toLong().coerceAtLeast(0)}\" y=\"${(minOf(ln.y1, ln.y2) * E).toLong().coerceAtLeast(0)}\"/><a:ext cx=\"${(kotlin.math.abs(ln.x2 - ln.x1) * E).toLong()}\" cy=\"${(kotlin.math.abs(ln.y2 - ln.y1) * E).toLong()}\"/></a:xfrm><a:prstGeom prst=\"line\"><a:avLst/></a:prstGeom>${lnXml(ln.color, ln.width)}</p:spPr></p:cxnSp>")
                    }
                    for (im in page.images) pic(im.bytes, im.ext, im.x, im.y, im.w, im.h)
                    for (l in page.lines) for (s in l.segments) {
                        val sz = (l.size * 100).roundToInt().coerceIn(100, 400000)
                        val dev = hasDevanagari(s.text)
                        val w = (s.width + l.size * 2).coerceAtLeast(10f)
                        shapes.append("<p:sp><p:nvSpPr><p:cNvPr id=\"${shapeId++}\" name=\"Text ${shapeId}\"/><p:cNvSpPr txBox=\"1\"/><p:nvPr/></p:nvSpPr><p:spPr><a:xfrm><a:off x=\"${(s.x * E).toLong()}\" y=\"${((l.y - l.size) * E).toLong().coerceAtLeast(0)}\"/><a:ext cx=\"${(w * E).toLong()}\" cy=\"${(l.size * 1.4f * E).toLong()}\"/></a:xfrm><a:prstGeom prst=\"rect\"><a:avLst/></a:prstGeom><a:noFill/></p:spPr><p:txBody><a:bodyPr wrap=\"none\" lIns=\"0\" tIns=\"0\" rIns=\"0\" bIns=\"0\"><a:noAutofit/></a:bodyPr><a:lstStyle/><a:p><a:r><a:rPr lang=\"${if (dev) "hi-IN" else "en-US"}\" sz=\"$sz\" b=\"${if (l.bold) 1 else 0}\" i=\"${if (l.italic) 1 else 0}\"><a:solidFill><a:srgbClr val=\"000000\"/></a:solidFill>${if ('₹' in s.text) "<a:latin typeface=\"Arial\"/>" else ""}${if (dev) "<a:cs typeface=\"Mangal\"/>" else ""}</a:rPr><a:t>${esc(s.text)}</a:t></a:r></a:p></p:txBody></p:sp>")
                    }
                }
                rels.append("</Relationships>")
                z.text("ppt/slides/slide${pi + 1}.xml", "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n<p:sld $A $R $P><p:cSld><p:spTree><p:nvGrpSpPr><p:cNvPr id=\"1\" name=\"\"/><p:cNvGrpSpPr/><p:nvPr/></p:nvGrpSpPr><p:grpSpPr><a:xfrm><a:off x=\"0\" y=\"0\"/><a:ext cx=\"0\" cy=\"0\"/><a:chOff x=\"0\" y=\"0\"/><a:chExt cx=\"0\" cy=\"0\"/></a:xfrm></p:grpSpPr>$shapes</p:spTree></p:cSld><p:clrMapOvr><a:masterClrMapping/></p:clrMapOvr></p:sld>")
                z.text("ppt/slides/_rels/slide${pi + 1}.xml.rels", rels.toString())
            }
        } finally { z.close() }
    }
}
