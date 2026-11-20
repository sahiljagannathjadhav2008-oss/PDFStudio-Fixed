
package com.sahiljadhav.pdfstudio.engine

import android.content.Context
import com.sahiljadhav.pdfstudio.engine.api.PdfParser
import com.sahiljadhav.pdfstudio.engine.api.PdfValidator
import com.sahiljadhav.pdfstudio.engine.api.PdfWriter
import com.sahiljadhav.pdfstudio.engine.features.PageOperations
import com.sahiljadhav.pdfstudio.engine.features.SourcePreparer
import org.robolectric.RuntimeEnvironment
import java.io.File

/**
 * Everything the engine tests need.
 * Robolectric-based Android test environment.
 */
class Env(
    val parser: PdfParser,
    val writer: PdfWriter,
    val validator: PdfValidator,
    val operations: PageOperations,
    val preparer: SourcePreparer,
    val scratch: File,
)

object TestEnv {

    fun create(root: File): Env {
        try {
            System.err.println(
                "TEST ENV DEBUG: Root = ${root.absolutePath}"
            )

            val context: Context = RuntimeEnvironment.getApplication()

            val engine = PdfEngineFactory.create(context, root)

            return Env(
                parser = engine.parser,
                writer = engine.writer,
                validator = engine.validator,
                operations = engine.operations,
                preparer = engine.sourcePreparer,
                scratch = engine.temp.scratchDir
            )
        } catch (e: Throwable) {
            System.err.println(
                "========== TEST ENV INITIALIZATION FAILED =========="
            )
            e.printStackTrace(System.err)
            System.err.println(
                "====================================================="
            )
            throw e
        }
    }
}
