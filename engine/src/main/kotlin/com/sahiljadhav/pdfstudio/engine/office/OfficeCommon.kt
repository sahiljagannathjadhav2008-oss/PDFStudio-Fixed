package com.sahiljadhav.pdfstudio.engine.office

import org.xml.sax.Attributes
import org.xml.sax.helpers.DefaultHandler
import java.io.InputStream
import java.util.zip.ZipFile
import javax.xml.parsers.SAXParserFactory

/** Result of converting an Office document to printable HTML. Sizes are CSS points. */
class HtmlDoc(val html: String, val pageWidthPt: Float, val pageHeightPt: Float, val notes: List<String>, val marginsPt: FloatArray = floatArrayOf(0f, 0f, 0f, 0f))

class UnsupportedOfficeFileException(message: String) : Exception(message)

internal fun htmlEsc(s: String): String {
    val sb = StringBuilder(s.length + 8)
    for (ch in s) when (ch) { '&' -> sb.append("&amp;"); '<' -> sb.append("&lt;"); '>' -> sb.append("&gt;"); '"' -> sb.append("&quot;"); else -> if (ch.code >= 0x20 || ch == '\n' || ch == '\t') sb.append(ch) }
    return sb.toString()
}

internal fun parseXml(stream: InputStream, handler: DefaultHandler) {
    val f = SAXParserFactory.newInstance()
    f.isNamespaceAware = true
    try { f.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) } catch (e: Exception) { /* parser without the feature */ }
    stream.use { f.newSAXParser().parse(it, handler) }
}

internal fun ZipFile.read(name: String): ByteArray? = getEntry(name)?.let { e -> getInputStream(e).use { it.readBytes() } }

internal fun ZipFile.parse(name: String, handler: DefaultHandler): Boolean {
    val e = getEntry(name) ?: return false
    parseXml(getInputStream(e), handler)
    return true
}

internal fun Attributes.v(local: String): String? {
    for (i in 0 until length) if (getLocalName(i) == local) return getValue(i)
    return null
}

internal fun resolve(base: String, target: String): String {
    if (target.startsWith("/")) return target.removePrefix("/")
    val parts = ArrayList(base.split('/').dropLast(1))
    for (seg in target.split('/')) when (seg) { ".." -> if (parts.isNotEmpty()) parts.removeAt(parts.size - 1); ".", "" -> {}; else -> parts.add(seg) }
    return parts.joinToString("/")
}

/** relationship id -> (target, external?) for a part. */
internal fun relationships(zip: ZipFile, relsPath: String): Map<String, Pair<String, Boolean>> {
    val m = HashMap<String, Pair<String, Boolean>>()
    zip.parse(relsPath, object : DefaultHandler() {
        override fun startElement(uri: String?, localName: String, qName: String?, a: Attributes) {
            if (localName == "Relationship") m[a.v("Id") ?: return] = (a.v("Target") ?: "") to (a.v("TargetMode") == "External")
        }
    })
    return m
}

internal fun relsPathFor(part: String): String = part.substringBeforeLast('/', "") .let { d -> (if (d.isEmpty()) "" else "$d/") + "_rels/" + part.substringAfterLast('/') + ".rels" }

internal fun dataUri(zip: ZipFile, path: String): String? {
    val b = zip.read(path) ?: return null
    val mime = when (path.substringAfterLast('.').lowercase()) { "png" -> "image/png"; "jpg", "jpeg" -> "image/jpeg"; "gif" -> "image/gif"; "bmp" -> "image/bmp"; "svg" -> "image/svg+xml"; "webp" -> "image/webp"; else -> return null }
    return "data:$mime;base64," + java.util.Base64.getEncoder().encodeToString(b)
}

internal fun cssFont(name: String?): String {
    val n = (name ?: return "").trim()
    if (n.isEmpty()) return ""
    val lower = n.lowercase()
    val generic = when {
        "courier" in lower || "consolas" in lower || "mono" in lower -> "monospace"
        "times" in lower || "georgia" in lower || "cambria" in lower || "garamond" in lower || "serif" in lower && "sans" !in lower -> "serif"
        else -> "sans-serif"
    }
    return "'${n.replace("'", "")}', 'Noto Sans Devanagari', $generic"
}
