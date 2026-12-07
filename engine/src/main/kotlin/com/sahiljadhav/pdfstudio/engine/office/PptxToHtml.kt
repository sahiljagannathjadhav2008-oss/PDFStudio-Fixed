package com.sahiljadhav.pdfstudio.engine.office

import org.xml.sax.Attributes
import org.xml.sax.helpers.DefaultHandler
import java.io.File
import java.util.zip.ZipFile
import kotlin.math.roundToInt

/**
 * PPTX -> one absolutely positioned page per slide (slide size = page size): text boxes with paragraphs/runs (size, bold, italic,
 * colour, alignment, simple bullets), pictures, rectangles/rounded rectangles/ellipses/lines, tables, solid or picture backgrounds,
 * group transforms, and placeholder positions inherited from layout/master.
 * Not supported: charts, SmartArt, video/audio, animations/transitions, gradients/patterns, WordArt effects, notes. Legacy .ppt is not supported.
 */
object PptxToHtml {
    private const val EMU = 12700f
    private class Ph(val type: String?, val idx: String?, var x: Float = Float.NaN, var y: Float = 0f, var w: Float = 0f, var h: Float = 0f, var size: Float = 0f)

    private fun themeColors(zip: ZipFile, master: String): Map<String, String> {
        val rels = relationships(zip, relsPathFor(master))
        val path = rels.values.firstOrNull { it.first.contains("theme") }?.let { resolve(master, it.first) } ?: return emptyMap()
        val m = HashMap<String, String>()
        zip.parse(path, object : DefaultHandler() {
            var cur: String? = null
            override fun startElement(u: String?, l: String, q: String?, a: Attributes) {
                when (l) { "dk1", "lt1", "dk2", "lt2", "accent1", "accent2", "accent3", "accent4", "accent5", "accent6", "hlink", "folHlink" -> cur = l
                    "srgbClr" -> cur?.let { m[it] = "#" + (a.v("val") ?: "000000") }
                    "sysClr" -> cur?.let { m[it] = "#" + (a.v("lastClr") ?: "000000") } }
            }
            override fun endElement(u: String?, l: String, q: String?) { if (l == cur) cur = null }
        })
        m["tx1"] = m["dk1"] ?: "#000000"; m["bg1"] = m["lt1"] ?: "#ffffff"; m["tx2"] = m["dk2"] ?: "#44546a"; m["bg2"] = m["lt2"] ?: "#e7e6e6"
        return m
    }

    private fun placeholders(zip: ZipFile, part: String, defaultTitle: Float, defaultBody: Float): List<Ph> {
        val list = ArrayList<Ph>()
        if (zip.getEntry(part) == null) return list
        zip.parse(part, object : DefaultHandler() {
            var cur: Ph? = null; var depth = 0
            override fun startElement(u: String?, l: String, q: String?, a: Attributes) {
                when (l) {
                    "sp" -> cur = null
                    "ph" -> { cur = Ph(a.v("type"), a.v("idx")); list.add(cur!!) }
                    "off" -> cur?.let { if (it.x.isNaN()) { it.x = (a.v("x")?.toFloatOrNull() ?: 0f) / EMU; it.y = (a.v("y")?.toFloatOrNull() ?: 0f) / EMU } }
                    "ext" -> cur?.let { if (it.w == 0f) { it.w = (a.v("cx")?.toFloatOrNull() ?: 0f) / EMU; it.h = (a.v("cy")?.toFloatOrNull() ?: 0f) / EMU } }
                    "defRPr" -> cur?.let { if (it.size == 0f) a.v("sz")?.toFloatOrNull()?.let { s -> it.size = s / 100f } }
                }
            }
        })
        list.forEach { if (it.size == 0f) it.size = if (it.type == "title" || it.type == "ctrTitle") defaultTitle else defaultBody }
        return list
    }

    fun convert(file: File): HtmlDoc {
        ZipFile(file).use { zip ->
            if (zip.getEntry("ppt/presentation.xml") == null) throw UnsupportedOfficeFileException("This is not a PPTX presentation (ppt/presentation.xml is missing).")
            val notes = ArrayList<String>()
            val prels = relationships(zip, "ppt/_rels/presentation.xml.rels")
            var cx = 9144000f; var cy = 6858000f; val order = ArrayList<String>()
            zip.parse("ppt/presentation.xml", object : DefaultHandler() {
                override fun startElement(u: String?, l: String, q: String?, a: Attributes) {
                    if (l == "sldSz") { cx = a.v("cx")?.toFloatOrNull() ?: cx; cy = a.v("cy")?.toFloatOrNull() ?: cy }
                    if (l == "sldId") a.v("id").let { _ -> a.v("id") }.also { _ -> prels[a.v("id")]?.let { } }
                    if (l == "sldId") (a.v("id") ?: "").let { }
                }
            })
            // slide order: the r:id attribute of sldId
            zip.parse("ppt/presentation.xml", object : DefaultHandler() {
                override fun startElement(u: String?, l: String, q: String?, a: Attributes) {
                    if (l == "sldId") { for (i in 0 until a.length) if (a.getLocalName(i) == "id" && a.getURI(i).contains("relationships")) prels[a.getValue(i)]?.let { order.add(resolve("ppt/presentation.xml", it.first)) } }
                }
            })
            if (order.isEmpty()) throw UnsupportedOfficeFileException("The presentation has no slides.")
            val pageW = cx / EMU; val pageH = cy / EMU
            val body = StringBuilder()
            var skipped = 0
            for (slidePath in order) {
                val srels = relationships(zip, relsPathFor(slidePath))
                val layoutPath = srels.values.firstOrNull { it.first.contains("slideLayout") }?.let { resolve(slidePath, it.first) }
                val lrels = layoutPath?.let { relationships(zip, relsPathFor(it)) } ?: emptyMap()
                val masterPath = lrels.values.firstOrNull { it.first.contains("slideMaster") }?.let { resolve(layoutPath!!, it.first) }
                val theme = masterPath?.let { themeColors(zip, it) } ?: emptyMap()
                val phs = ArrayList<Ph>()
                if (layoutPath != null) phs.addAll(placeholders(zip, layoutPath, 44f, 24f))
                if (masterPath != null) phs.addAll(placeholders(zip, masterPath, 44f, 24f))
                val h = SlideHandler(zip, slidePath, srels, theme, phs, pageW, pageH)
                zip.parse(slidePath, h)
                skipped += h.skipped
                body.append("<section class=\"slide\" style=\"width:${pageW}pt;height:${pageH}pt;${h.bg}\">${h.html()}</section>")
            }
            if (skipped > 0) notes.add("$skipped unsupported object(s) (charts, SmartArt, media or similar) were not rendered.")
            notes.add("Animations, transitions, gradients and notes are not included.")
            val html = "<!DOCTYPE html><html><head><meta charset=\"utf-8\"><style>@page{size:${pageW}pt ${pageH}pt;margin:0}html,body{margin:0;padding:0}body{font-family:'Calibri','Carlito','Noto Sans Devanagari',sans-serif;-webkit-print-color-adjust:exact}.slide{position:relative;overflow:hidden;break-after:page;background:#fff}.slide:last-child{break-after:auto}.tb{position:absolute;box-sizing:border-box;overflow:hidden}.tb p{margin:0;white-space:pre-wrap;overflow-wrap:anywhere}</style></head><body>$body</body></html>"
            return HtmlDoc(html, pageW, pageH, notes)
        }
    }

    private class SlideHandler(val zip: ZipFile, val slidePath: String, val rels: Map<String, Pair<String, Boolean>>, val theme: Map<String, String>, val phs: List<Ph>, val pageW: Float, val pageH: Float) : DefaultHandler() {
        private val out = StringBuilder(); var skipped = 0; var bg = ""
        fun html() = out.toString()
        // shape state
        private data class Group(val offX: Float, val offY: Float, val sx: Float, val sy: Float)
        private val groups = ArrayList<Group>(); private var gOff = floatArrayOf(0f, 0f); private var gExt = floatArrayOf(0f, 0f); private var gChOff = floatArrayOf(0f, 0f); private var gChExt = floatArrayOf(0f, 0f)
        private var inSp = false; private var inPic = false; private var inGraphicFrame = false; private var inTxBody = false; private var inSpPr = false; private var inBg = false; private var inGrpSpPr = false
        private var x = 0f; private var y = 0f; private var w = 0f; private var h = 0f; private var hasXfrm = false
        private var geom = "rect"; private var fill: String? = null; private var line: String? = null; private var lineW = 1f; private var picUri: String? = null
        private var phType: String? = null; private var phIdx: String? = null; private var inLn = false; private var inSolid = false; private var flipV = false
        private val paras = StringBuilder(); private var pAlgn: String? = null; private var pBullet = false; private var inP = false; private val pRuns = StringBuilder()
        private var rSize: Float? = null; private var rBold = false; private var rItalic = false; private var rColor: String? = null; private var rFont: String? = null; private var inT = false; private var inRPr = false; private var inRun = false
        private var tbl = StringBuilder(); private var inTbl = false; private var cellHtml = StringBuilder(); private var tblCols = ArrayList<Float>(); private var rowH = 0f; private var gridSpan = 1; private var inTc = false; private var inTxFill = false
        private var bgUri: String? = null

        private fun color(a: Attributes, local: String): String? = when (local) {
            "srgbClr" -> "#" + (a.v("val") ?: "000000")
            "schemeClr" -> theme[a.v("val") ?: ""] ?: theme[when (a.v("val")) { "tx1" -> "dk1"; "bg1" -> "lt1"; else -> a.v("val") ?: "" }]
            "prstClr" -> if (a.v("val") == "white") "#ffffff" else "#000000"
            else -> null
        }

        override fun startElement(u: String?, l: String, q: String?, a: Attributes) {
            when (l) {
                "bg" -> inBg = true
                "sp", "cxnSp" -> { inSp = true; hasXfrm = false; geom = if (l == "cxnSp") "line" else "rect"; fill = null; line = null; lineW = 1f; phType = null; phIdx = null; paras.setLength(0); flipV = false }
                "pic" -> { inPic = true; hasXfrm = false; picUri = null }
                "graphicFrame" -> { inGraphicFrame = true; hasXfrm = false; tbl = StringBuilder(); tblCols = ArrayList() }
                "grpSp" -> { gOff = floatArrayOf(0f, 0f); gExt = floatArrayOf(0f, 0f); gChOff = floatArrayOf(0f, 0f); gChExt = floatArrayOf(0f, 0f); groups.add(Group(0f, 0f, 1f, 1f)) }
                "grpSpPr" -> inGrpSpPr = true
                "spPr" -> inSpPr = true
                "xfrm" -> { flipV = a.v("flipV") == "1" }
                "off" -> { val ox = (a.v("x")?.toFloatOrNull() ?: 0f) / EMU; val oy = (a.v("y")?.toFloatOrNull() ?: 0f) / EMU; if (inGrpSpPr) gOff = floatArrayOf(ox, oy) else { x = ox; y = oy; hasXfrm = true } }
                "ext" -> { val ew = (a.v("cx")?.toFloatOrNull() ?: 0f) / EMU; val eh = (a.v("cy")?.toFloatOrNull() ?: 0f) / EMU; if (inGrpSpPr) gExt = floatArrayOf(ew, eh) else { w = ew; h = eh } }
                "chOff" -> gChOff = floatArrayOf((a.v("x")?.toFloatOrNull() ?: 0f) / EMU, (a.v("y")?.toFloatOrNull() ?: 0f) / EMU)
                "chExt" -> { gChExt = floatArrayOf((a.v("cx")?.toFloatOrNull() ?: 0f) / EMU, (a.v("cy")?.toFloatOrNull() ?: 0f) / EMU)
                    if (groups.isNotEmpty()) groups[groups.size - 1] = Group(gOff[0], gOff[1], if (gChExt[0] > 0) gExt[0] / gChExt[0] else 1f, if (gChExt[1] > 0) gExt[1] / gChExt[1] else 1f).also { gcOff -> gcOffSet(gcOff) } }
                "prstGeom" -> geom = a.v("prst") ?: "rect"
                "ph" -> { phType = a.v("type"); phIdx = a.v("idx") }
                "ln" -> inLn = true
                "solidFill" -> inSolid = true
                "srgbClr", "schemeClr", "prstClr" -> { val c = color(a, l); if (c != null) { if (inRPr) rColor = c else if (inBg && inSolid) bg = "background:$c;" else if (inLn) line = c else if (inSpPr && inSolid) fill = c else if (inTxFill) {} } }
                "noFill" -> if (inSpPr && !inLn) fill = "none"
                "blip" -> a.v("embed")?.let { id -> rels[id]?.let { (t, ext) -> if (!ext) dataUri(zip, resolve(slidePath, t)).let { uri -> if (inBg) bg = if (uri != null) "background:url($uri) center/cover no-repeat;" else bg else if (inPic) picUri = uri else if (inSp && inSpPr) picUri = uri } } }
                "txBody" -> { inTxBody = true; if (!inTbl) paras.setLength(0) }
                "p" -> if (inTxBody || inTc) { inP = true; pAlgn = null; pBullet = false; pRuns.setLength(0) }
                "pPr" -> if (inP) pAlgn = a.v("algn")
                "buChar" -> pBullet = true
                "buAutoNum" -> pBullet = true
                "r" -> { inRun = true; rSize = null; rBold = false; rItalic = false; rColor = null; rFont = null }
                "rPr", "endParaRPr" -> { inRPr = l == "rPr"; if (inRun || inP) { a.v("sz")?.toFloatOrNull()?.let { rSize = it / 100f }; if (a.v("b") == "1") rBold = true; if (a.v("i") == "1") rItalic = true } }
                "latin" -> if (inRPr) rFont = a.v("typeface")
                "t" -> if (inRun) inT = true
                "br" -> if (inP) pRuns.append("<br>")
                "tbl" -> { inTbl = true; tbl = StringBuilder("<table style=\"border-collapse:collapse;width:100%;height:100%\">") }
                "gridCol" -> tblCols.add((a.v("w")?.toFloatOrNull() ?: 0f) / EMU)
                "tr" -> if (inTbl) { rowH = (a.v("h")?.toFloatOrNull() ?: 0f) / EMU; tbl.append("<tr style=\"height:${rowH}pt\">") }
                "tc" -> if (inTbl) { inTc = true; cellHtml = StringBuilder(); gridSpan = a.v("gridSpan")?.toIntOrNull() ?: 1 }
                "sldNum", "chart", "oleObj", "relIds", "videoFile", "audioFile" -> skipped++
            }
        }

        private fun gcOffSet(g: Group) { gOff = floatArrayOf(g.offX, g.offY) }

        override fun characters(ch: CharArray, s: Int, n: Int) {
            if (!inT) return
            val st = StringBuilder()
            rSize?.let { st.append("font-size:${it}pt;") }; if (rBold) st.append("font-weight:bold;"); if (rItalic) st.append("font-style:italic;"); rColor?.let { st.append("color:$it;") }
            cssFont(rFont).takeIf { it.isNotEmpty() }?.let { st.append("font-family:$it;") }
            pRuns.append("<span style=\"$st\">${htmlEsc(String(ch, s, n))}</span>")
        }

        override fun endElement(u: String?, l: String, q: String?) {
            when (l) {
                "bg" -> inBg = false
                "solidFill" -> inSolid = false
                "ln" -> inLn = false
                "spPr" -> inSpPr = false
                "grpSpPr" -> inGrpSpPr = false
                "rPr" -> inRPr = false
                "t" -> inT = false
                "r" -> inRun = false
                "p" -> if (inP) {
                    val align = when (pAlgn) { "ctr" -> "center"; "r" -> "right"; "just" -> "justify"; else -> "left" }
                    val text = if (pRuns.isEmpty()) "&nbsp;" else (if (pBullet) "• " else "") + pRuns
                    val html = "<p style=\"text-align:$align;${if (pBullet) "margin-left:14pt;text-indent:-14pt;" else ""}\">$text</p>"
                    if (inTc) cellHtml.append(html) else paras.append(html)
                    inP = false
                }
                "txBody" -> inTxBody = false
                "tc" -> if (inTbl) { tbl.append("<td colspan=\"$gridSpan\" style=\"border:1px solid #999;padding:2pt 4pt;vertical-align:top\">$cellHtml</td>"); inTc = false }
                "tr" -> if (inTbl) tbl.append("</tr>")
                "tbl" -> { tbl.append("</table>"); inTbl = false }
                "grpSp" -> if (groups.isNotEmpty()) groups.removeAt(groups.size - 1)
                "sp", "cxnSp" -> { if (l == "sp" || l == "cxnSp") emitShape(); inSp = false }
                "pic" -> { emitPicture(); inPic = false }
                "graphicFrame" -> { if (tbl.isNotEmpty() && tbl.toString().endsWith("</table>")) emitBox(x, y, w, h, tbl.toString()) else skipped++; inGraphicFrame = false; tbl = StringBuilder() }
            }
        }

        private fun mapped(px: Float, py: Float, pw: Float, ph: Float): FloatArray {
            var rx = px; var ry = py; var rw = pw; var rh = ph
            for (g in groups.asReversed()) { rx = g.offX + rx * g.sx; ry = g.offY + ry * g.sy; rw *= g.sx; rh *= g.sy }
            return floatArrayOf(rx, ry, rw, rh)
        }

        private fun emitBox(px: Float, py: Float, pw: Float, ph: Float, inner: String, style: String = "") {
            val m = mapped(px, py, pw, ph)
            out.append("<div class=\"tb\" style=\"left:${m[0]}pt;top:${m[1]}pt;width:${m[2]}pt;height:${m[3]}pt;$style\">$inner</div>")
        }

        private fun emitShape() {
            var bx = x; var by = y; var bw = w; var bh = h; var size = 0f
            if (!hasXfrm) {
                val ph = phs.firstOrNull { it.type == phType && (phIdx == null || it.idx == phIdx || phType != null) && !it.x.isNaN() } ?: phs.firstOrNull { phIdx != null && it.idx == phIdx && !it.x.isNaN() }
                if (ph == null) { if (paras.isNotEmpty()) skipped++; return }
                bx = ph.x; by = ph.y; bw = ph.w; bh = ph.h; size = ph.size
            } else if (phType != null) size = phs.firstOrNull { it.type == phType }?.size ?: 0f
            val style = StringBuilder()
            if (size > 0f) style.append("font-size:${size}pt;")
            val textual = paras.isNotEmpty()
            if (geom == "line" || geom == "straightConnector1") {
                val m = mapped(bx, by, bw, bh)
                val c = line ?: "#000000"
                out.append("<svg style=\"position:absolute;left:${m[0]}pt;top:${m[1]}pt;width:${maxOf(m[2], 0.1f)}pt;height:${maxOf(m[3], 0.1f)}pt;overflow:visible\" viewBox=\"0 0 ${maxOf(m[2], 0.1f)} ${maxOf(m[3], 0.1f)}\"><line x1=\"0\" y1=\"${if (flipV) m[3] else 0f}\" x2=\"${m[2]}\" y2=\"${if (flipV) 0f else m[3]}\" stroke=\"$c\" stroke-width=\"1\"/></svg>")
                return
            }
            if (fill != null && fill != "none") style.append("background:$fill;")
            if (line != null) style.append("border:1px solid $line;")
            if (geom == "ellipse") style.append("border-radius:50%;") else if (geom == "roundRect") style.append("border-radius:8pt;")
            picUri?.let { style.append("background:url($it) center/cover no-repeat;") }
            if (!textual && style.isEmpty()) return
            style.append("padding:3.6pt 7.2pt;")
            emitBox(bx, by, bw, bh, paras.toString(), style.toString())
        }

        private fun emitPicture() { val uri = picUri ?: run { skipped++; return }; emitBox(x, y, w, h, "<img src=\"$uri\" style=\"width:100%;height:100%\">") }
    }
}
