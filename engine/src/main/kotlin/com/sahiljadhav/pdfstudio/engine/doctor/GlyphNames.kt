package com.sahiljadhav.pdfstudio.engine.doctor

import com.tom_roush.pdfbox.pdmodel.font.encoding.GlyphList

/**
 * Best-effort glyph name -> Unicode decoding for rebuilding ToUnicode maps from an embedded font's own `post` names.
 * Returns null (never a guess) when a name cannot be decoded with confidence.
 */
internal class GlyphNames(private val learned: Map<String, String>) {
    private val agl = GlyphList.getAdobeGlyphList()

    fun decode(rawName: String?): String? {
        if (rawName.isNullOrEmpty() || rawName == ".notdef" || rawName == ".null") return null
        val name = rawName.substringBefore('.') // drop variant suffixes (.alt, .ss01 ...)
        if (name.isEmpty()) return null
        learned[name]?.let { return it }
        if (name.startsWith("uni") && name.length >= 7 && (name.length - 3) % 4 == 0 && name.substring(3).all { it.isHexDigit() }) {
            val sb = StringBuilder()
            var i = 3
            while (i < name.length) { sb.appendCodePoint(name.substring(i, i + 4).toInt(16)); i += 4 }
            return sb.toString()
        }
        if (name.startsWith("u") && name.length in 5..7 && name.substring(1).all { it.isHexDigit() }) {
            val cp = name.substring(1).toInt(16)
            return if (cp in 0..0x10FFFF && cp !in 0xD800..0xDFFF) String(Character.toChars(cp)) else null
        }
        if (name.contains('_')) {
            val parts = name.split('_').map { decode(it) }
            return if (parts.all { it != null }) parts.joinToString("") { it!! } else null
        }
        // half forms in Devanagari fonts: "k-deva" == "ka-deva" + virama (only when the full form is known)
        if (name.endsWith("-deva")) {
            val stem = name.removeSuffix("-deva")
            if (stem.isNotEmpty() && !stem.endsWith("a")) learned["${stem}a-deva"]?.let { return it + "\u094D" }
        }
        return agl.toUnicode(name)?.takeIf { it.isNotEmpty() }
    }

    private fun Char.isHexDigit() = this in '0'..'9' || this in 'A'..'F' || this in 'a'..'f'
}
