package com.sahiljadhav.pdfstudio.util

import android.content.ContentResolver
import android.net.Uri
import android.provider.DocumentsContract
import java.io.File

/** Copies result files to a location the person chose through the Storage Access Framework. Call off the main thread. */
object OutputSaver {
    fun saveFile(resolver: ContentResolver, file: File, destination: Uri): Boolean = runCatching {
        resolver.openOutputStream(destination)!!.use { out -> file.inputStream().buffered().use { it.copyTo(out, 64 * 1024) } }
    }.isSuccess

    fun saveAll(resolver: ContentResolver, files: List<File>, tree: Uri): Int {
        val parent = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        var saved = 0
        for (f in files) runCatching {
            val mime = when (f.extension.lowercase()) { "pdf" -> "application/pdf"; "docx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document"; "xlsx" -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"; "pptx" -> "application/vnd.openxmlformats-officedocument.presentationml.presentation"; "jpg", "jpeg" -> "image/jpeg"; "png" -> "image/png"; else -> "application/octet-stream" }
            val doc = DocumentsContract.createDocument(resolver, parent, mime, f.name)!!
            resolver.openOutputStream(doc)!!.use { out -> f.inputStream().buffered().use { it.copyTo(out, 64 * 1024) } }
            saved++
        }
        return saved
    }

    fun mimeFor(file: File): String = when (file.extension.lowercase()) {
        "pdf" -> "application/pdf"
        "docx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
        "xlsx" -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
        "pptx" -> "application/vnd.openxmlformats-officedocument.presentationml.presentation"
        "jpg", "jpeg" -> "image/jpeg"
        "png" -> "image/png"
        else -> "application/octet-stream"
    }
}
