package com.sahiljadhav.pdfstudio.engine.core

import java.io.File

object FileNames {
    fun sanitize(name: String): String {
        val cleaned = name.replace(Regex("[\\\\/:*?\"<>|\\u0000-\\u001F]"), "_").trim()
        return if (cleaned.isEmpty()) "document.pdf" else cleaned
    }

    fun uniqueFile(dir: File, name: String): File {
        dir.mkdirs()
        var f = File(dir, name)
        if (!f.exists()) return f
        val base = name.substringBeforeLast('.', name)
        val ext = name.substringAfterLast('.', "")
        var n = 2
        while (f.exists()) {
            f = File(dir, if (ext.isEmpty()) "$base ($n)" else "$base ($n).$ext")
            n++
        }
        return f
    }

    fun baseName(displayName: String): String =
        sanitize(displayName.replace(Regex("\\.[A-Za-z0-9]{1,5}$"), ""))
}
