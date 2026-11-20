package com.sahiljadhav.pdfstudio.engine.features

import com.sahiljadhav.pdfstudio.engine.api.FormFieldInfo
import com.sahiljadhav.pdfstudio.engine.api.PdfValidator
import com.sahiljadhav.pdfstudio.engine.core.CancellationToken
import com.sahiljadhav.pdfstudio.engine.core.FileNames
import com.sahiljadhav.pdfstudio.engine.core.OperationResult
import com.sahiljadhav.pdfstudio.engine.core.ProgressInfo
import com.sahiljadhav.pdfstudio.engine.core.ProgressSink
import com.sahiljadhav.pdfstudio.engine.core.throwIfCancelled
import com.sahiljadhav.pdfstudio.engine.impl.PRODUCER
import com.sahiljadhav.pdfstudio.engine.impl.loadPdf
import com.sahiljadhav.pdfstudio.engine.pdfutil.FontProvider
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDResources
import com.tom_roush.pdfbox.pdmodel.font.PDFont
import com.tom_roush.pdfbox.pdmodel.font.PDType0Font
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDCheckBox
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDChoice
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDComboBox
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDField
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDListBox
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDPushButton
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDRadioButton
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDSignatureField
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDTextField
import java.io.File

class FormFieldDetails(
    val name: String,
    val type: String,
    val value: String?,
    val options: List<String>,
    val readOnly: Boolean,
    val multiline: Boolean,
    val pageIndex: Int?,
)

class FormScan(val fields: List<FormFieldDetails>, val hasXfa: Boolean, val notes: List<String>)

/** AcroForm detection, filling (including Unicode/Devanagari values) and flattening. Dynamic XFA forms are not supported. */
class FormOperations internal constructor(
    private val tempDir: File,
    validator: PdfValidator,
    private val fonts: FontProvider,
) {
    private val finisher = ResultFinisher(validator)

    private fun typeOf(f: PDField): String = when (f) {
        is PDTextField -> "text"
        is PDCheckBox -> "checkbox"
        is PDRadioButton -> "radio"
        is PDComboBox -> "dropdown"
        is PDListBox -> "list"
        is PDPushButton -> "button"
        is PDSignatureField -> "signature"
        else -> "other"
    }

    fun scan(input: File, password: String?): FormScan {
        val doc = loadPdf(input, password, tempDir)
        doc.use { d ->
            val form = d.documentCatalog.acroForm ?: return FormScan(emptyList(), false, listOf("This PDF has no fillable form fields."))
            val pageOf = HashMap<COSName, Int>()
            val out = ArrayList<FormFieldDetails>()
            for (f in form.fieldTree) {
                if (f is com.tom_roush.pdfbox.pdmodel.interactive.form.PDNonTerminalField) continue
                val page = f.widgets.firstOrNull()?.page?.let { p -> (0 until d.numberOfPages).firstOrNull { d.getPage(it).cosObject === p.cosObject } }
                val options = when (f) {
                    is PDChoice -> f.optionsDisplayValues
                    is PDRadioButton -> f.onValues.toList()
                    else -> emptyList()
                }
                val value = runCatching { if (f is PDChoice) f.value.joinToString("; ") else f.valueAsString }.getOrNull()
                out.add(FormFieldDetails(f.fullyQualifiedName, typeOf(f), value, options, f.isReadOnly, (f as? PDTextField)?.isMultiline == true, page))
            }
            val notes = ArrayList<String>()
            if (form.hasXFA()) notes.add("This is a dynamic XFA form. Only its AcroForm fields can be filled; XFA-only content is not supported.")
            return FormScan(out, form.hasXFA(), notes)
        }
    }

    private fun needsUnicodeFont(values: Collection<String>): Boolean = values.any { v -> v.any { it.code > 0xFF } }

    /**
     * Fills fields from [values] (name -> text). Checkboxes accept true/false/on/off, radios and dropdowns need one of the
     * field's options. When any value needs characters Helvetica cannot draw, an embedded Devanagari-capable font is used
     * for the appearance. With [flatten] the form is converted to static page content.
     */
    fun fill(input: File, password: String?, values: Map<String, String>, flatten: Boolean, outDir: File, baseName: String, progress: ProgressSink, cancel: CancellationToken): OperationResult {
        val out = FileNames.uniqueFile(outDir, "${baseName}_filled.pdf")
        val doc = loadPdf(input, password, tempDir)
        var pages = 0
        val notes = ArrayList<String>()
        try {
            pages = doc.numberOfPages
            val form = doc.documentCatalog.acroForm ?: throw IllegalArgumentException("This PDF has no fillable form fields.")
            if (form.hasXFA()) { form.xfa = null; notes.add("The dynamic XFA part was removed so that the AcroForm values are shown by all viewers.") }
            if (needsUnicodeFont(values.values)) {
                val dev: PDFont = fonts.devanagariRegular()?.use { PDType0Font.load(doc, it, false) }
                    ?: throw IllegalArgumentException("A bundled Unicode font is required for these characters but is not available.")
                val res = form.defaultResources ?: PDResources().also { form.defaultResources = it }
                val fontName = res.add(dev)
                // switch text fields that receive such values to the embedded font; Latin glyphs missing from it are drawn by fallback in viewers
                for ((n, v) in values) {
                    val f = form.getField(n)
                    if (f is PDTextField && v.any { it.code > 0xFF }) f.defaultAppearance = "/${fontName.name} 0 Tf 0 g"
                }
            } else if (form.defaultResources == null) {
                form.defaultResources = PDResources().also { it.put(COSName.getPDFName("Helv"), PDType1Font.HELVETICA) }
            }
            var done = 0
            for ((name, raw) in values) {
                cancel.throwIfCancelled()
                val f = form.getField(name) ?: throw IllegalArgumentException("There is no form field named \"$name\".")
                if (f.isReadOnly) { notes.add("\"$name\" is read-only and was not changed."); continue }
                when (f) {
                    is PDCheckBox -> if (raw.trim().lowercase() in setOf("true", "yes", "on", "1", "checked")) f.check() else f.unCheck()
                    is PDRadioButton -> {
                        if (raw !in f.onValues) throw IllegalArgumentException("\"$raw\" is not one of the choices for \"$name\": ${f.onValues.joinToString()}")
                        f.value = raw
                    }
                    is PDComboBox -> {
                        if (raw !in f.optionsDisplayValues && raw !in f.optionsExportValues && !f.isEdit) throw IllegalArgumentException("\"$raw\" is not one of the choices for \"$name\".")
                        f.setValue(raw)
                    }
                    is PDListBox -> {
                        if (raw !in f.optionsDisplayValues && raw !in f.optionsExportValues) throw IllegalArgumentException("\"$raw\" is not one of the choices for \"$name\".")
                        f.setValue(raw)
                    }
                    is PDTextField -> f.value = raw
                    else -> notes.add("\"$name\" (${typeOf(f)}) cannot be filled with text and was skipped.")
                }
                done++
                progress.report(ProgressInfo("Filling form", done.toFloat() / values.size.coerceAtLeast(1), done, values.size))
            }
            if (flatten) {
                progress.report(ProgressInfo("Flattening form", 0.9f))
                form.flatten()
                notes.add("The form was flattened: fields are now fixed page content and can no longer be edited.")
            } else {
                form.setNeedAppearances(false)
            }
            doc.documentInformation.producer = PRODUCER
            doc.save(out)
        } catch (t: Throwable) {
            runCatching { out.delete() }
            throw t
        } finally {
            doc.close()
        }
        return finisher.finish(listOf(ResultFinisher.Item(out, pages, if (flatten) "Filled and flattened" else "Filled", notes)))
    }

    /** Flattens every field without changing values. */
    fun flatten(input: File, password: String?, outDir: File, baseName: String, progress: ProgressSink, cancel: CancellationToken): OperationResult {
        val scan = scan(input, password)
        require(scan.fields.isNotEmpty()) { "This PDF has no fillable form fields." }
        return fill(input, password, emptyMap(), true, outDir, baseName, progress, cancel)
    }
}
