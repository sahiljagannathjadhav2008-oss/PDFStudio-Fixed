package com.sahiljadhav.pdfstudio.engine

import com.sahiljadhav.pdfstudio.engine.api.CompressionLevel
import com.sahiljadhav.pdfstudio.engine.core.CancellationToken
import com.sahiljadhav.pdfstudio.engine.core.PageRef
import com.sahiljadhav.pdfstudio.engine.core.ProgressSink
import com.sahiljadhav.pdfstudio.engine.core.SourceFile
import com.sahiljadhav.pdfstudio.engine.features.OptimizeOperations
import java.io.File

/** Dev tool (desktop): organize in.pdf outDir 4,2,5,1,3   |   compress in.pdf outDir recommended|extreme|high */
object OpsCli {
    @JvmStatic fun main(a: Array<String>) {
        val input = File(a[1]); val out = File(a[2]).also { it.mkdirs() }
        val env = TestEnv.create(File(out, "root"))
        when (a[0]) {
            "organize" -> {
                val order = a[3].split(',').map { it.trim().toInt() - 1 }
                val r = env.operations.organize(listOf(SourceFile(0, input)), order.map { PageRef(0, it, 0) }, out, "org", ProgressSink.NONE, CancellationToken.NONE)
                println("organize OK -> ${r.outputs.single().file.absolutePath}"); r.notes.forEach { println("  note: $it") }
            }
            "pdfa" -> {
                val level = if (a[3] == "2b") com.sahiljadhav.pdfstudio.engine.api.PdfALevel.PDFA_2B else com.sahiljadhav.pdfstudio.engine.api.PdfALevel.PDFA_1B
                val ops = com.sahiljadhav.pdfstudio.engine.features.PdfAOperations(env.scratch, env.validator, TestPdfAResources)
                try {
                    val r = ops.convert(input, null, level, out, "pdfa", ProgressSink.NONE, CancellationToken.NONE)
                    val f = r.outputs.single().file
                    println("pdfa OK -> ${f.name}; preflight problems: ${ops.verify(f, level)}"); r.notes.forEach { println("  note: $it") }
                } catch (t: Throwable) { println("pdfa FAILED: ${t.javaClass.simpleName}: ${t.message}") }
            }
            "compress" -> {
                val lvl = when (a[3]) { "extreme" -> CompressionLevel.EXTREME; "high" -> CompressionLevel.HIGH_QUALITY; else -> CompressionLevel.RECOMMENDED }
                val o = OptimizeOperations(env.scratch, TestImageCodec(), env.validator)
                val r = o.compress(input, lvl, out, "cmp", ProgressSink.NONE, CancellationToken.NONE)
                val rep = r.report
                println("compress ${a[3]}: original=${rep.originalBytes} output=${rep.outputBytes} produced=${rep.produced} recompressed=${rep.imagesRecompressed} downscaled=${rep.imagesDownscaled} merged=${rep.duplicatesMerged}")
                r.result.outputs.forEach { println("  -> ${it.file.absolutePath} (${it.sizeBytes} B)") }; r.result.notes.forEach { println("  note: $it") }
            }
        }
    }
}
