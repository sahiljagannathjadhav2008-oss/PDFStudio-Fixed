package com.sahiljadhav.pdfstudio.engine.doctor

import java.io.File

internal class Synthesized(val file: File, val pages: Int)

/**
 * Last-resort structural recovery for files whose catalog/trailer are destroyed: scans the raw bytes for page objects
 * ("N G obj << ... /Type /Page ...") and appends a fresh Pages node, Catalog and trailer so the parser's own
 * object-scanning recovery can open the file. Returns null when no page object can be found.
 */
internal object CatalogRecovery {
    fun synthesize(input: File, output: File): Synthesized? {
        val bytes = input.readBytes() // damaged files are normally small; bounded by caller-visible file size
        val text = String(bytes, Charsets.ISO_8859_1)
        val objRegex = Regex("(\\d+)\\s+(\\d+)\\s+obj\\b")
        val matches = objRegex.findAll(text).toList()
        val pageRefs = ArrayList<Pair<Int, Int>>()
        var maxNum = 0
        for ((i, m) in matches.withIndex()) {
            val num = m.groupValues[1].toInt()
            val gen = m.groupValues[2].toInt()
            maxNum = maxOf(maxNum, num)
            val end = if (i + 1 < matches.size) matches[i + 1].range.first else text.length
            var body = text.substring(m.range.last + 1, minOf(end, m.range.last + 1 + 4000))
            val streamAt = body.indexOf("stream")
            if (streamAt >= 0) body = body.substring(0, streamAt) // only the dictionary part
            if (Regex("/Type\\s*/Page(?![s\\w])").containsMatchIn(body)) pageRefs.add(num to gen)
        }
        if (pageRefs.isEmpty()) return null
        val pagesNum = maxNum + 1
        val rootNum = maxNum + 2
        val sb = StringBuilder("\n")
        sb.append("$pagesNum 0 obj\n<< /Type /Pages /Kids [${pageRefs.joinToString(" ") { "${it.first} ${it.second} R" }}] /Count ${pageRefs.size} >>\nendobj\n")
        sb.append("$rootNum 0 obj\n<< /Type /Catalog /Pages $pagesNum 0 R >>\nendobj\n")
        sb.append("trailer\n<< /Size ${maxNum + 3} /Root $rootNum 0 R >>\n%%EOF\n")
        // pages must point at the new Pages node
        output.outputStream().buffered().use { out ->
            out.write(bytes)
            out.write(sb.toString().toByteArray(Charsets.ISO_8859_1))
        }
        return Synthesized(output, pageRefs.size)
    }
}
