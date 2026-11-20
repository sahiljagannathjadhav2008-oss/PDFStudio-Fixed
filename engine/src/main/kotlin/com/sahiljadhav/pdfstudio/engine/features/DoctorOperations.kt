package com.sahiljadhav.pdfstudio.engine.features

import com.sahiljadhav.pdfstudio.engine.api.PdfValidator
import com.sahiljadhav.pdfstudio.engine.core.CancellationToken
import com.sahiljadhav.pdfstudio.engine.core.FileNames
import com.sahiljadhav.pdfstudio.engine.core.OperationResult
import com.sahiljadhav.pdfstudio.engine.core.ProgressSink
import com.sahiljadhav.pdfstudio.engine.doctor.DoctorRepairResult
import com.sahiljadhav.pdfstudio.engine.doctor.HealthReport
import com.sahiljadhav.pdfstudio.engine.doctor.PdfBoxDoctor
import com.sahiljadhav.pdfstudio.engine.doctor.RepairOutcome
import java.io.File

/** PDF Doctor / PDF Repair entry points used by the UI. */
class DoctorOperations internal constructor(private val tempDir: File, private val validator: PdfValidator) {
    private val doctor = PdfBoxDoctor(tempDir)

    fun healthCheck(input: File, password: String?, progress: ProgressSink, cancel: CancellationToken): HealthReport =
        doctor.healthCheck(input, password, progress, cancel)

    class RepairOutcomeResult(val result: OperationResult?, val repair: DoctorRepairResult, val after: HealthReport?)

    /** Repairs into a new file. The output is reopened by the validator; outcome NONE keeps no file. */
    fun repair(input: File, outDir: File, baseName: String, progress: ProgressSink, cancel: CancellationToken): RepairOutcomeResult {
        val out = FileNames.uniqueFile(outDir, "${baseName}_repaired.pdf")
        val r = doctor.repair(input, out, emptyList(), progress, cancel)
        if (r.outcome == RepairOutcome.NONE || !out.exists()) {
            runCatching { out.delete() }
            return RepairOutcomeResult(null, r, null)
        }
        val finisher = ResultFinisher(validator)
        val label = when (r.outcome) { RepairOutcome.FULL -> "Repaired"; else -> "Partially repaired" }
        val pages = com.sahiljadhav.pdfstudio.engine.impl.loadPdf(out, null, tempDir).use { it.numberOfPages }
        val result = finisher.finish(listOf(ResultFinisher.Item(out, pages, label, r.actions)))
        return RepairOutcomeResult(result, r, doctor.healthCheck(out, null, ProgressSink.NONE, cancel))
    }
}
