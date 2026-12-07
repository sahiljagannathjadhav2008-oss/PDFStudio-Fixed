package com.sahiljadhav.pdfstudio.engine.impl

import com.sahiljadhav.pdfstudio.engine.api.PdfWriter
import com.sahiljadhav.pdfstudio.engine.core.AssemblyJob
import com.sahiljadhav.pdfstudio.engine.core.CancellationToken
import com.sahiljadhav.pdfstudio.engine.core.ProgressInfo
import com.sahiljadhav.pdfstudio.engine.core.ProgressSink
import com.sahiljadhav.pdfstudio.engine.core.SourceFile
import com.sahiljadhav.pdfstudio.engine.core.WriteReport
import com.sahiljadhav.pdfstudio.engine.core.normalizeRotation
import com.sahiljadhav.pdfstudio.engine.core.throwIfCancelled
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.multipdf.PDFMergerUtility
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.interactive.action.PDActionGoTo
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotation
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotationLink
import java.io.File
import java.io.IOException

internal const val PRODUCER = "PDF Studio (Offline PDF Toolkit)"

/**
 * PDFBox-Android based writer. Pages are imported at object level (content streams, fonts, images,
 * annotations); nothing is rasterized. All documents are loaded temp-file-backed, and source
 * documents stay open until the destination is saved (imported pages share source objects).
 */
internal class PdfBoxWriter(private val tempDir: File) : PdfWriter {

    override fun assemble(
        sources: List<SourceFile>,
        jobs: List<AssemblyJob>,
        progress: ProgressSink,
        cancel: CancellationToken,
    ): List<WriteReport> {
        val opened = LinkedHashMap<Int, PDDocument>()
        val written = ArrayList<File>()
        try {
            for (s in sources) {
                cancel.throwIfCancelled()
                opened[s.id] = PDDocument.load(s.file, pdfBoxMemory(tempDir))
            }
            val total = jobs.sumOf { it.pages.size }.coerceAtLeast(1)
            var done = 0
            val reports = ArrayList<WriteReport>()
            for (job in jobs) {
                cancel.throwIfCancelled()
                val dest = PDDocument(pdfBoxMemory(tempDir))
                try {
                    var droppedLinks = 0
                    var firstDoc: PDDocument? = null
                    for (ref in job.pages) {
                        cancel.throwIfCancelled()
                        val srcDoc = opened[ref.sourceId]
                            ?: throw IllegalArgumentException("Unknown source ${ref.sourceId}")
                        if (firstDoc == null) firstDoc = srcDoc
                        val srcPage = srcDoc.getPage(ref.pageIndex)
                        val imported = dest.importPage(srcPage)
                        if (srcPage.resources != null && !srcPage.cosObject.containsKey(COSName.RESOURCES)) {
                            imported.resources = srcPage.resources
                        }
                        droppedLinks += sanitizeAnnotations(imported)
                        if (ref.extraRotation != 0) {
                            imported.rotation = normalizeRotation(imported.rotation + ref.extraRotation)
                        }
                        done++
                        progress.report(
                            ProgressInfo("Building PDF", done.toFloat() / total, done, total),
                        )
                    }
                    if (firstDoc != null) {
                        copyMetadata(firstDoc, dest)
                        dest.document.version = maxVersion(opened.values, dest.version)
                    }
                    cancel.throwIfCancelled()
                    written.add(job.output)
                    dest.save(job.output)
                    val notes = ArrayList<String>()
                    if (droppedLinks > 0) {
                        notes.add("$droppedLinks internal link(s) were removed because their target pages are not in the new file.")
                    }
                    reports.add(WriteReport(job.pages.size, notes))
                } finally {
                    dest.close()
                }
            }
            return reports
        } catch (t: Throwable) {
            written.forEach { runCatching { it.delete() } }
            throw t
        } finally {
            opened.values.forEach { runCatching { it.close() } }
        }
    }

    override fun appendDocuments(
        inputs: List<File>,
        output: File,
        progress: ProgressSink,
        cancel: CancellationToken,
    ): WriteReport {
        val opened = ArrayList<PDDocument>()
        val dest = PDDocument(pdfBoxMemory(tempDir))
        try {
            val merger = PDFMergerUtility()
            merger.documentMergeMode = PDFMergerUtility.DocumentMergeMode.PDFBOX_LEGACY_MODE
            inputs.forEachIndexed { i, file ->
                cancel.throwIfCancelled()
                progress.report(ProgressInfo("Merging files", i.toFloat() / inputs.size, i + 1, inputs.size))
                val src = PDDocument.load(file, pdfBoxMemory(tempDir))
                opened.add(src)
                merger.appendDocument(dest, src)
            }
            if (opened.isNotEmpty()) {
                copyMetadata(opened.first(), dest)
                dest.document.version = maxVersion(opened, dest.version)
            }
            cancel.throwIfCancelled()
            progress.report(ProgressInfo("Writing merged PDF", 0.95f))
            try {
                dest.save(output)
            } catch (t: Throwable) {
                runCatching { output.delete() }
                throw t
            }
            return WriteReport(dest.numberOfPages)
        } finally {
            runCatching { dest.close() }
            opened.forEach { runCatching { it.close() } }
        }
    }

    override fun rotate(
        input: File,
        rotations: Map<Int, Int>,
        output: File,
        progress: ProgressSink,
        cancel: CancellationToken,
    ): WriteReport {
        val doc = PDDocument.load(input, pdfBoxMemory(tempDir))
        try {
            var i = 0
            for ((index, delta) in rotations) {
                cancel.throwIfCancelled()
                val page = doc.getPage(index)
                page.rotation = normalizeRotation(page.rotation + delta)
                i++
                progress.report(ProgressInfo("Rotating pages", i.toFloat() / rotations.size.coerceAtLeast(1), i, rotations.size))
            }
            cancel.throwIfCancelled()
            doc.documentInformation.producer = PRODUCER
            try {
                doc.save(output)
            } catch (t: Throwable) {
                runCatching { output.delete() }
                throw t
            }
            return WriteReport(doc.numberOfPages)
        } finally {
            doc.close()
        }
    }

    /**
     * Imported pages keep external links and other annotations, but internal GoTo links would point
     * into the source document's page tree (and drag unrelated pages into the output), so they are removed.
     */
    private fun sanitizeAnnotations(page: PDPage): Int {
        val annots: List<PDAnnotation> = try {
            page.annotations
        } catch (e: IOException) {
            return 0
        }
        if (annots.isEmpty()) return 0
        val kept = ArrayList<PDAnnotation>(annots.size)
        var dropped = 0
        for (a in annots) {
            a.cosObject.removeItem(COSName.P)
            if (a is PDAnnotationLink && isInternalLink(a)) {
                dropped++
                continue
            }
            kept.add(a)
        }
        if (dropped > 0) page.annotations = kept
        return dropped
    }

    private fun isInternalLink(link: PDAnnotationLink): Boolean {
        val action = link.action
        if (action is PDActionGoTo) return true
        if (action == null) {
            return try {
                link.destination != null
            } catch (e: IOException) {
                true
            }
        }
        return false
    }

    private fun copyMetadata(from: PDDocument, to: PDDocument) {
        val src = from.documentInformation
        val dst = to.documentInformation
        dst.title = src.title
        dst.author = src.author
        dst.subject = src.subject
        dst.keywords = src.keywords
        dst.creator = src.creator
        dst.producer = PRODUCER
    }

    private fun maxVersion(docs: Collection<PDDocument>, current: Float): Float =
        docs.maxOfOrNull { it.version }?.let { maxOf(it, current) } ?: current
}
