package com.sahiljadhav.pdfstudio.engine.doctor

import com.tom_roush.fontbox.ttf.TrueTypeFont
import com.tom_roush.pdfbox.pdmodel.font.PDCIDFontType2
import com.tom_roush.pdfbox.pdmodel.font.PDType0Font

internal class ToUnicodeResult(val cmap: String?, val mapped: Int, val unmapped: Int, val reason: String? = null)

/**
 * Rebuilds a ToUnicode CMap for an embedded TrueType CID font (Identity-H/V) from the font program itself:
 * glyph id -> Unicode through the font's cmap table (private-use code points avoided), then through `post` glyph names.
 * Only codes that actually map are written; unmappable glyphs are counted and reported, never guessed.
 */
internal object ToUnicodeBuilder {
    fun supports(font: PDType0Font): Boolean {
        val d = font.descendantFont
        val cmapName = font.cMap?.name ?: return false
        return d is PDCIDFontType2 && d.trueTypeFont != null && (cmapName == "Identity-H" || cmapName == "Identity-V")
    }

    fun build(font: PDType0Font, usedCodes: Collection<Int>): ToUnicodeResult? {
        val desc = font.descendantFont as? PDCIDFontType2 ?: return null
        val ttf: TrueTypeFont = desc.trueTypeFont ?: return null
        val gidToUnicode = try {
            reverseMap(ttf)
        } catch (e: java.io.IOException) {
            return ToUnicodeResult(null, 0, 0, "the embedded font has no usable cmap table (subset fonts often drop it)")
        }
        // map every glyph the font can reach (not only codes seen on the pages) so later edits and other pages keep working
        val upper = maxOf(ttf.numberOfGlyphs, (usedCodes.maxOrNull() ?: 0) + 1).coerceAtMost(65536)
        val codes: Collection<Int> = (0 until upper).toList()
        val entries = java.util.TreeMap<Int, String>()
        var unmapped = 0
        for (code in codes) {
            val gid = try { desc.codeToGID(code) } catch (e: Exception) { -1 }
            val u = if (gid > 0) gidToUnicode[gid] else null
            if (u != null) entries[code] = u else if (code in usedCodes) unmapped++
        }
        if (entries.isEmpty()) return ToUnicodeResult(null, 0, unmapped, "the embedded font carries no Unicode information (no cmap entries and no decodable glyph names)")
        return ToUnicodeResult(cmapText(entries), entries.size, unmapped)
    }

    private fun reverseMap(ttf: TrueTypeFont): Map<Int, String> {
        val result = HashMap<Int, String>()
        val lookup = ttf.unicodeCmapLookup
        val puaGid = HashMap<Int, Int>()
        val learned = HashMap<String, String>()
        val names: Array<String>? = try { ttf.postScript?.glyphNames } catch (e: Exception) { null }
        for (cp in 0x20..0xFFFF) {
            if (cp in 0xD800..0xDFFF) continue
            val gid = lookup.getGlyphId(cp)
            if (gid <= 0) continue
            val isPua = cp in 0xE000..0xF8FF
            if (isPua) { puaGid.putIfAbsent(gid, cp); continue }
            if (!result.containsKey(gid)) {
                result[gid] = String(Character.toChars(cp))
                val n = names?.getOrNull(gid)
                if (n != null) learned.putIfAbsent(n, String(Character.toChars(cp)))
            }
        }
        for (cp in 0x10000..0x1FFFF step 1) {
            if (cp > 0x1F000) break
            val gid = lookup.getGlyphId(cp)
            if (gid > 0 && !result.containsKey(gid)) result[gid] = String(Character.toChars(cp))
        }
        if (names != null) {
            val decoder = GlyphNames(learned)
            for (gid in names.indices) {
                if (result.containsKey(gid)) continue
                decoder.decode(names[gid])?.let { result[gid] = it }
            }
        }
        // a PUA mapping is better than nothing only if the user asked for it; we leave those glyphs unmapped on purpose
        return result
    }

    private fun hex16(v: Int) = "%04X".format(v)

    private fun utf16(s: String): String = buildString { for (ch in s) append(hex16(ch.code)) }

    private fun cmapText(entries: Map<Int, String>): String {
        val sb = StringBuilder()
        sb.append("/CIDInit /ProcSet findresource begin\n12 dict begin\nbegincmap\n")
        sb.append("/CIDSystemInfo << /Registry (Adobe) /Ordering (UCS) /Supplement 0 >> def\n")
        sb.append("/CMapName /Adobe-Identity-UCS def\n/CMapType 2 def\n")
        sb.append("1 begincodespacerange\n<0000> <FFFF>\nendcodespacerange\n")
        val list = entries.entries.toList()
        for (chunk in list.chunked(100)) {
            sb.append("${chunk.size} beginbfchar\n")
            for ((code, uni) in chunk) sb.append("<${hex16(code)}> <${utf16(uni)}>\n")
            sb.append("endbfchar\n")
        }
        sb.append("endcmap\nCMapName currentdict /CMap defineresource pop\nend\nend\n")
        return sb.toString()
    }
}
