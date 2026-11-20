package com.sahiljadhav.pdfstudio.engine.storage

import android.content.ContentResolver
import android.net.Uri
import android.provider.OpenableColumns
import com.sahiljadhav.pdfstudio.engine.core.CancellationToken
import com.sahiljadhav.pdfstudio.engine.core.FileNames
import com.sahiljadhav.pdfstudio.engine.core.ProgressInfo
import com.sahiljadhav.pdfstudio.engine.core.ProgressSink
import com.sahiljadhav.pdfstudio.engine.core.throwIfCancelled
import java.io.File
import java.io.FileNotFoundException

data class ImportedFile(val file: File, val displayName: String, val sizeBytes: Long)

/**
 * Copies a Storage Access Framework content:// document into app-private storage using a
 * fixed-size buffer. Never assumes the URI has a filesystem path and never holds the file in RAM.
 */
class DocumentImporter(private val resolver: ContentResolver) {

    fun displayName(uri: Uri): String {
        runCatching {
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) c.getString(idx)?.let { return it }
                }
            }
        }
        return uri.lastPathSegment?.substringAfterLast('/') ?: "document.pdf"
    }

    private fun declaredSize(uri: Uri): Long {
        runCatching {
            resolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val idx = c.getColumnIndex(OpenableColumns.SIZE)
                    if (idx >= 0 && !c.isNull(idx)) return c.getLong(idx)
                }
            }
        }
        return -1L
    }

    fun copyToTemp(uri: Uri, sessionDir: File, progress: ProgressSink, cancel: CancellationToken): ImportedFile {
        val name = displayName(uri)
        val total = declaredSize(uri)
        val target = FileNames.uniqueFile(sessionDir, FileNames.sanitize(name))
        try {
            val input = resolver.openInputStream(uri) ?: throw FileNotFoundException(name)
            input.use { ins ->
                target.outputStream().buffered(BUFFER).use { out ->
                    val buf = ByteArray(BUFFER)
                    var copied = 0L
                    while (true) {
                        cancel.throwIfCancelled()
                        val n = ins.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        copied += n
                        if (total > 0) progress.report(ProgressInfo("Reading $name", copied.toFloat() / total))
                    }
                }
            }
        } catch (t: Throwable) {
            runCatching { target.delete() }
            throw t
        }
        return ImportedFile(target, name, target.length())
    }

    companion object {
        private const val BUFFER = 64 * 1024
    }
}
