package com.sahiljadhav.pdfstudio.engine.doctor

import java.io.File
import java.io.RandomAccessFile

internal class StructureFacts(
    val headerOk: Boolean,
    val eofOk: Boolean,
    val startxrefFound: Boolean,
    val startxrefPointsToXref: Boolean,
    val xrefEntriesChecked: Int,
    val xrefEntriesBad: Int,
    val trailerHasRoot: Boolean,
) {
    val xrefHealthy: Boolean get() = startxrefFound && startxrefPointsToXref && xrefEntriesBad == 0
    val allHealthy: Boolean get() = headerOk && eofOk && xrefHealthy && trailerHasRoot
}

/** Raw-byte structural inspection (does not trust the lenient parser, which silently rebuilds broken cross-reference tables). */
internal object StructureCheck {
    fun inspect(file: File): StructureFacts = RandomAccessFile(file, "r").use { raf ->
        val len = raf.length()
        val head = ByteArray(minOf(1024L, len).toInt()).also { raf.readFully(it) }
        val headerOk = String(head, Charsets.ISO_8859_1).contains("%PDF-")
        val tailLen = minOf(2048L, len).toInt()
        val tail = ByteArray(tailLen)
        raf.seek(len - tailLen)
        raf.readFully(tail)
        val tailStr = String(tail, Charsets.ISO_8859_1)
        val eofOk = tailStr.contains("%%EOF")
        val m = Regex("startxref\\s+(\\d+)").findAll(tailStr).lastOrNull()
        if (m == null) return@use StructureFacts(headerOk, eofOk, false, false, 0, 0, false)
        val off = m.groupValues[1].toLongOrNull() ?: return@use StructureFacts(headerOk, eofOk, true, false, 0, 0, false)
        if (off <= 0 || off >= len) return@use StructureFacts(headerOk, eofOk, true, false, 0, 0, false)
        raf.seek(off)
        val probe = ByteArray(minOf(64L, len - off).toInt()).also { raf.readFully(it) }
        val probeStr = String(probe, Charsets.ISO_8859_1).trimStart()
        if (probeStr.startsWith("xref")) {
            val (checked, bad, hasRoot) = checkClassicTable(raf, off, len)
            StructureFacts(headerOk, eofOk, true, true, checked, bad, hasRoot)
        } else if (Regex("^\\d+\\s+\\d+\\s+obj").containsMatchIn(probeStr)) {
            // cross-reference stream: accepted as pointing at an object; its entries are validated by the parser itself
            val streamHead = ByteArray(minOf(400L, len - off).toInt()).also { raf.seek(off); raf.readFully(it) }
            val hasRoot = String(streamHead, Charsets.ISO_8859_1).contains("/Root")
            StructureFacts(headerOk, eofOk, true, true, 0, 0, hasRoot)
        } else {
            StructureFacts(headerOk, eofOk, true, false, 0, 0, false)
        }
    }

    private fun checkClassicTable(raf: RandomAccessFile, start: Long, len: Long): Triple<Int, Int, Boolean> {
        // read the table (and the start of the trailer) in one bounded chunk
        val max = minOf(len - start, 4L * 1024 * 1024).toInt()
        val buf = ByteArray(max)
        raf.seek(start)
        raf.readFully(buf)
        val text = String(buf, Charsets.ISO_8859_1)
        val trailerIdx = text.indexOf("trailer")
        val table = if (trailerIdx >= 0) text.substring(0, trailerIdx) else text
        val hasRoot = trailerIdx >= 0 && text.substring(trailerIdx, minOf(text.length, trailerIdx + 600)).contains("/Root")
        val lines = table.split(Regex("\r\n|\n|\r")).drop(1)
        var checked = 0
        var bad = 0
        var i = 0
        val entries = ArrayList<Pair<Int, Long>>()
        while (i < lines.size) {
            val header = lines[i].trim().split(Regex("\\s+"))
            if (header.size == 2 && header[0].toIntOrNull() != null && header[1].toIntOrNull() != null) {
                val first = header[0].toInt()
                val count = header[1].toInt()
                i++
                for (k in 0 until count) {
                    if (i >= lines.size) break
                    val e = lines[i].trim().split(Regex("\\s+"))
                    i++
                    if (e.size >= 3 && e[2] == "n") e[0].toLongOrNull()?.let { entries.add((first + k) to it) }
                }
            } else i++
        }
        val sample = if (entries.size <= 3000) entries else entries.filterIndexed { idx, _ -> idx % (entries.size / 3000 + 1) == 0 }
        for ((num, offset) in sample) {
            checked++
            if (offset <= 0 || offset + 8 >= len) { bad++; continue }
            raf.seek(offset)
            val b = ByteArray(minOf(40L, len - offset).toInt()).also { raf.readFully(it) }
            if (!Regex("^\\s*$num\\s+\\d+\\s+obj").containsMatchIn(String(b, Charsets.ISO_8859_1))) bad++
        }
        return Triple(checked, bad, hasRoot)
    }
}
