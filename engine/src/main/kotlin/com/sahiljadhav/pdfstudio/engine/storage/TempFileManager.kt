package com.sahiljadhav.pdfstudio.engine.storage

import java.io.File
import java.util.UUID

/**
 * Owns every temporary/work file the engine creates, under a single root, so cleanup is safe and
 * predictable: sessions/ (imported copies), outputs/ (results offered to the user), pdfbox-tmp/ (scratch).
 */
class TempFileManager(val root: File) {
    val scratchDir: File get() = File(root, "pdfbox-tmp").also { it.mkdirs() }
    private val sessionsDir: File get() = File(root, "sessions").also { it.mkdirs() }
    val outputsRoot: File get() = File(root, "outputs").also { it.mkdirs() }

    fun newSessionDir(): File = File(sessionsDir, "${System.currentTimeMillis()}-${UUID.randomUUID().toString().take(8)}")
        .also { it.mkdirs() }

    fun newOutputDir(): File = File(outputsRoot, "${System.currentTimeMillis()}-${UUID.randomUUID().toString().take(8)}")
        .also { it.mkdirs() }

    /** Removes sessions/outputs/scratch entries last modified more than [maxAgeMs] ago. */
    fun purgeOlderThan(maxAgeMs: Long) {
        val cutoff = System.currentTimeMillis() - maxAgeMs
        listOf(sessionsDir, outputsRoot, scratchDir).forEach { dir ->
            dir.listFiles()?.forEach { if (it.lastModified() < cutoff) it.deleteRecursively() }
        }
    }

    fun purgeAll() {
        root.listFiles()?.forEach { it.deleteRecursively() }
    }

    fun deleteQuietly(file: File) {
        runCatching { file.deleteRecursively() }
    }
}
