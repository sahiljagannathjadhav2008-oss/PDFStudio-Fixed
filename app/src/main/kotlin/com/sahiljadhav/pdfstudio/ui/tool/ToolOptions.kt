package com.sahiljadhav.pdfstudio.ui.tool

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.sahiljadhav.pdfstudio.R
import com.sahiljadhav.pdfstudio.engine.doctor.RepairStrategy
import com.sahiljadhav.pdfstudio.engine.doctor.Severity
import com.sahiljadhav.pdfstudio.engine.doctor.StructureStatus
import com.sahiljadhav.pdfstudio.engine.platform.OcrLanguages
import com.sahiljadhav.pdfstudio.ui.components.AppButton
import com.sahiljadhav.pdfstudio.ui.components.AppIcon

/** The option form of every Round 2-4 tool. Values live in [ToolUiState.opts] and are parsed by the view model when the tool runs. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun OptionsPanel(
    vm: ToolViewModel,
    st: ToolUiState,
    onPreview: (PreviewRequest) -> Unit
) {
    when (vm.tool) {
        Tool.COMPRESS -> {
            OptionLabel("COMPRESSION LEVEL")
            ChipRow(
                listOf(
                    "extreme" to "Extreme",
                    "recommended" to "Recommended",
                    "high" to "High quality"
                ),
                st.opt("level", "recommended")
            ) { vm.setOpt("level", it) }

            Hint(
                when (st.opt("level", "recommended")) {
                    "extreme" -> "Images are downsampled to about 72 dpi at lower quality, thumbnails and XMP metadata are removed. Smallest file, visible loss in photos."
                    "high" -> "Images above about 220 dpi are downsampled with high JPEG quality. Largest result, least visible change."
                    else -> "Images above about 144 dpi are downsampled at good quality. Best balance for sharing."
                }
            )

            Hint("Text, fonts and vector graphics are never rasterized. If the result is not smaller, nothing is saved and you are told so.")
        }

        Tool.DOCTOR, Tool.REPAIR -> DoctorPanel(vm, st)

        Tool.OCR -> {
            OcrLangChips(vm, st)
            PagesField(vm, st)

            SwitchRow(
                "Skip pages that already have text",
                st.optB("skipText", true),
                { vm.setOptB("skipText", it) }
            )

            Hint("The original page images stay untouched; an invisible Unicode text layer is added so the PDF becomes searchable and selectable. Recognition can contain mistakes.")
        }

        Tool.JPG_TO_PDF -> {
            OptionLabel("PAGE SIZE")
            ChipRow(
                listOf(
                    "A4" to "A4",
                    "Letter" to "Letter",
                    "Original" to "Image size"
                ),
                st.opt("pageSize", "A4")
            ) { vm.setOpt("pageSize", it) }

            OptionLabel("ORIENTATION")
            ChipRow(
                listOf(
                    "auto" to "Auto",
                    "portrait" to "Portrait",
                    "landscape" to "Landscape"
                ),
                st.opt("orientation", "auto")
            ) { vm.setOpt("orientation", it) }

            OptionLabel("MARGIN")
            ChipRow(
                listOf(
                    "0" to "None",
                    "18" to "Small",
                    "36" to "Big"
                ),
                st.opt("margin", "0")
            ) { vm.setOpt("margin", it) }

            OptionLabel("IMAGE FIT")
            ChipRow(
                listOf(
                    "fit" to "Fit (whole image)",
                    "fill" to "Fill (crop edges)"
                ),
                st.opt("fit", "fit")
            ) { vm.setOpt("fit", it) }

            OptionLabel("IMAGE QUALITY")
            ChipRow(
                listOf(
                    "original" to "Original (no recompression)",
                    "high" to "High",
                    "medium" to "Medium"
                ),
                st.opt("quality", "original")
            ) { vm.setOpt("quality", it) }

            Hint("JPEG photos are embedded byte-for-byte unless you choose a lower quality. Phone-photo rotation (EXIF) is applied.")
        }

        Tool.PDF_TO_JPG -> {
            OptionLabel("RESOLUTION")
            ChipRow(
                listOf(
                    "72" to "72 dpi",
                    "150" to "150 dpi",
                    "200" to "200 dpi",
                    "300" to "300 dpi"
                ),
                st.opt("dpi", "150").substringBefore('.')
            ) { vm.setOpt("dpi", it) }

            OptionLabel("FORMAT")
            ChipRow(
                listOf(
                    "jpg" to "JPG",
                    "png" to "PNG"
                ),
                st.opt("format", "jpg")
            ) { vm.setOpt("format", it) }

            if (st.opt("format", "jpg") == "jpg") {
                LabeledSlider(
                    "JPG quality",
                    st.optF("jpgQuality", 85f),
                    40f..100f,
                    { "${it.toInt()}" }
                ) {
                    vm.setOpt("jpgQuality", it.toInt().toString())
                }
            }

            PagesField(vm, st)
        }

        Tool.PDF_TO_WORD, Tool.PDF_TO_EXCEL, Tool.PDF_TO_PPT -> {
            PagesField(vm, st)

            if (vm.tool == Tool.PDF_TO_PPT) {
                OptionLabel("SLIDE STYLE")
                ChipRow(
                    listOf(
                        "editable" to "Editable text boxes",
                        "image" to "Page picture (looks identical)"
                    ),
                    st.opt("pptMode", "editable")
                ) { vm.setOpt("pptMode", it) }
            }

            OcrLangChips(
                vm,
                st,
                title = "LANGUAGE FOR SCANNED PAGES"
            )

            Hint(
                when (vm.tool) {
                    Tool.PDF_TO_WORD -> "Rebuilds paragraphs, headings (by font size), tables and images from the PDF's real text. Scanned pages go through OCR. Vector drawings and multi-column layouts are not reproduced."
                    Tool.PDF_TO_EXCEL -> "Detects tables from text alignment; numbers become numeric cells. Merged cells are not recognised."
                    else -> "Editable mode places each text line as a text box; vector artwork is not reproduced. Use the page picture for an exact look."
                }
            )
        }

        Tool.PDF_TO_PDFA -> {
            OptionLabel("CONFORMANCE")
            ChipRow(
                listOf(
                    "1b" to "PDF/A-1b",
                    "2b" to "PDF/A-2b"
                ),
                st.opt("pdfa", "1b")
            ) { vm.setOpt("pdfa", it) }

            Hint("Embeds fonts, adds an sRGB colour profile and XMP metadata and removes forbidden features. Documents using transparency (A-1b only), CMYK colours or fonts that cannot be embedded are refused instead of being damaged. The result passes the app's self-check; it has not been checked by an external validator such as veraPDF.")
        }

        Tool.PAGE_NUMBERS -> {
            OptionLabel("POSITION")
            ChipRow(
                listOf(
                    "top" to "Top",
                    "bottom" to "Bottom"
                ),
                st.opt("v", "bottom")
            ) { vm.setOpt("v", it) }

            Spacer(Modifier.height(6.dp))

            ChipRow(
                listOf(
                    "left" to "Left",
                    "center" to "Center",
                    "right" to "Right"
                ),
                st.opt("h", "center")
            ) { vm.setOpt("h", it) }

            OptionLabel("NUMBERING")

            TextOpt("Start at", st.opt("start", "1")) {
                vm.setOpt(
                    "start",
                    it.filter { c -> c.isDigit() || c == '-' }.take(6)
                )
            }

            TextOpt("Prefix", st.opt("prefix", ""), "Page ") {
                vm.setOpt("prefix", it)
            }

            TextOpt("Suffix", st.opt("suffix", ""), " of {total}") {
                vm.setOpt("suffix", it)
            }

            Hint("Use {total} for the number of pages. The first numbered page gets the start number; selected pages are numbered in order.")

            OptionLabel("FONT")
            ChipRow(
                listOf(
                    "helvetica" to "Sans",
                    "times" to "Serif",
                    "courier" to "Mono"
                ),
                st.opt("font", "helvetica")
            ) { vm.setOpt("font", it) }

            LabeledSlider(
                "Size",
                st.optF("size", 11f),
                8f..24f,
                { "${it.toInt()} pt" }
            ) { vm.setOpt("size", it.toInt().toString()) }

            LabeledSlider(
                "Margin",
                st.optF("margin", 28f),
                10f..80f,
                { "${it.toInt()} pt" }
            ) { vm.setOpt("margin", it.toInt().toString()) }

            OptionLabel("DIGITS")
            ChipRow(
                listOf(
                    "latin" to "1 2 3",
                    "devanagari" to "१ २ ३"
                ),
                st.opt("numerals", "latin")
            ) { vm.setOpt("numerals", it) }

            PagesField(vm, st)
        }

        Tool.WATERMARK -> WatermarkPanel(vm, st)

        Tool.CROP -> CropPanel(vm, st)

        Tool.FORMS -> FormsPanel(vm, st)

        Tool.EDIT_PDF -> EditCanvas(vm, st)

        else -> {}
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun OcrLangChips(
    vm: ToolViewModel,
    st: ToolUiState,
    title: String = "LANGUAGES"
) {
    OptionLabel(title)

    val selected = st.opt("langs", "eng").split('+').toSet()

    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (l in OcrLanguages.available) {
            FilterChip(
                l.code in selected,
                {
                    val next =
                        if (l.code in selected) selected - l.code
                        else selected + l.code

                    if (next.isNotEmpty()) {
                        vm.setOpt(
                            "langs",
                            OcrLanguages.available
                                .map { it.code }
                                .filter { it in next }
                                .joinToString("+")
                        )
                    }
                },
                { Text(l.label) }
            )
        }
    }

    Hint("Pick every language that appears in the document, for example Marathi + English.")
}

@Composable
private fun WatermarkPanel(vm: ToolViewModel, st: ToolUiState) {
    val pickImage =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) vm.onExtraImagePicked(uri)
        }

    OptionLabel("TYPE")

    ChipRow(
        listOf(
            "text" to "Text",
            "image" to "Image"
        ),
        st.opt("wmType", "text")
    ) { vm.setOpt("wmType", it) }

    if (st.opt("wmType", "text") == "text") {
        Spacer(Modifier.height(6.dp))

        TextOpt(
            "Watermark text",
            st.opt("wmText", "CONFIDENTIAL")
        ) { vm.setOpt("wmText", it) }

        LabeledSlider(
            "Text size",
            st.optF("fontSize", 64f),
            14f..160f,
            { "${it.toInt()} pt" }
        ) { vm.setOpt("fontSize", it.toInt().toString()) }

        OptionLabel("COLOUR")

        ChipRow(
            listOf(
                "808080" to "Grey",
                "C62828" to "Red",
                "1565C0" to "Blue",
                "2E7D32" to "Green",
                "000000" to "Black"
            ),
            st.opt("color", "808080")
        ) { vm.setOpt("color", it) }
    } else {
        Spacer(Modifier.height(6.dp))

        Row(verticalAlignment = Alignment.CenterVertically) {
            AppButton(
                if (st.extraImage == null) "Choose image" else "Change image",
                { pickImage.launch(arrayOf("image/*")) },
                outlined = true,
                icon = R.drawable.ic_gallery
            )

            Text(
                "  " + (st.extraImage?.name ?: "No image chosen"),
                style = MaterialTheme.typography.bodySmall
            )
        }

        LabeledSlider(
            "Width on page",
            st.optF("imgWidth", 0.4f),
            0.1f..1f,
            { fmtPct(it) }
        ) {
            vm.setOpt(
                "imgWidth",
                "%.2f".format(java.util.Locale.US, it)
            )
        }
    }

    LabeledSlider(
        "Opacity",
        st.optF("opacity", 0.3f),
        0.05f..1f,
        { fmtPct(it) }
    ) {
        vm.setOpt(
            "opacity",
            "%.2f".format(java.util.Locale.US, it)
        )
    }

    LabeledSlider(
        "Rotation",
        st.optF("rotation", 45f),
        -90f..90f,
        { "${it.toInt()}°" }
    ) { vm.setOpt("rotation", it.toInt().toString()) }

    OptionLabel("POSITION")

    val grid = listOf(
        listOf("tl" to "↖", "tc" to "↑", "tr" to "↗"),
        listOf("ml" to "←", "center" to "●", "mr" to "→"),
        listOf("bl" to "↙", "bc" to "↓", "br" to "↘")
    )

    for (row in grid) {
        ChipRow(row, st.opt("position", "center")) {
            vm.setOpt("position", it)
        }
        Spacer(Modifier.height(4.dp))
    }

    ChipRow(
        listOf("tiled" to "Tiled over the page"),
        st.opt("position", "center")
    ) { vm.setOpt("position", it) }

    SwitchRow(
        "Place behind the page content",
        st.optB("behind", false),
        { vm.setOptB("behind", it) }
    )

    PagesField(vm, st)
}

@Composable
private fun CropPanel(vm: ToolViewModel, st: ToolUiState) {
    OptionLabel("CROP MODE")

    ChipRow(
        listOf(
            "free" to "Drag the frame",
            "a4" to "A4 shape (centered)",
            "margins" to "Equal margins"
        ),
        st.opt("cropMode", "free")
    ) { vm.setOpt("cropMode", it) }

    when (st.opt("cropMode", "free")) {
        "free" -> {
            val src = st.sources.first()

            Hint("Drag the corners or the frame. The same frame (as a share of each page) is applied to every selected page.")

            CropEditor(vm, st)

            if (src.pageCount > 1) {
                Hint("Preview shows page ${st.currentPage + 1} of ${src.pageCount}.")
            }
        }

        "margins" -> {
            LabeledSlider(
                "Remove from each side",
                st.optF("cropMargin", 36f),
                0f..150f,
                { "${it.toInt()} pt" }
            ) { vm.setOpt("cropMargin", it.toInt().toString()) }
        }

        else -> Hint("Keeps the largest centered area with the A4 proportions.")
    }

    PagesField(vm, st)

    Hint("Cropping sets the page's CropBox: no rasterizing, and the cut-off area stays in the file.")
}

@Composable
private fun DoctorPanel(vm: ToolViewModel, st: ToolUiState) {
    val h = st.health

    if (h == null) {
        Hint("PDF Doctor checks the file structure, every font (embedded or not), Unicode/ToUnicode mappings, missing glyphs, page resources and Devanagari compatibility, then repairs what can be repaired without replacing fonts.")
        return
    }

    OptionLabel("PDF HEALTH CHECK")

    for (item in h.items) {
        val (mark, color) = when (item.severity) {
            Severity.OK -> "✓" to MaterialTheme.colorScheme.primary
            Severity.INFO -> "ℹ" to MaterialTheme.colorScheme.onSurfaceVariant
            Severity.WARNING -> "⚠" to MaterialTheme.colorScheme.tertiary
            Severity.ERROR -> "✗" to MaterialTheme.colorScheme.error
        }

        Row(Modifier.padding(vertical = 3.dp)) {
            Text("$mark  ", color = color, fontWeight = FontWeight.Bold)

            Column {
                Text(
                    item.title,
                    style = MaterialTheme.typography.bodyMedium
                )

                item.detail?.let {
                    Text(
                        it,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }

    if (h.recommendations.isNotEmpty()) {
        OptionLabel("RECOMMENDED")

        for (r in h.recommendations) {
            Text(
                "• " + when (r.strategy) {
                    RepairStrategy.REBUILD_XREF_AND_STRUCTURE ->
                        "Rebuild the file structure"

                    RepairStrategy.REBUILD_TOUNICODE_FROM_EMBEDDED_FONT ->
                        "Rebuild the Unicode mapping of ${r.targetFont}"

                    else -> r.strategy.name.lowercase().replace('_', ' ')
                } + " — " + r.rationale,
                style = MaterialTheme.typography.bodySmall
            )
        }
    } else if (h.structure == StructureStatus.VALID) {
        Hint("No repair is needed. Running the repair anyway rewrites the file cleanly.")
    }

    Hint("Fonts are never replaced blindly. If the original font program is not in the file it cannot be recovered here, and you are told so.")
}

@Composable
private fun FormsPanel(vm: ToolViewModel, st: ToolUiState) {
    val scan = st.formScan

    if (scan == null) {
        Hint("Reading the form…")
        return
    }

    scan.notes.forEach { Hint(it) }

    if (scan.fields.isEmpty()) return

    OptionLabel("FIELDS (${scan.fields.size})")

    for (f in scan.fields) {
        val value = st.formValues[f.name] ?: ""

        Card(
            Modifier
                .fillMaxWidth()
                .padding(vertical = 4.dp),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surface
            ),
            border = BorderStroke(
                1.dp,
                MaterialTheme.colorScheme.outlineVariant
            )
        ) {
            Column(Modifier.padding(12.dp)) {
                Text(
                    "${f.name}  ·  ${f.type}${f.pageIndex?.let { "  ·  page ${it + 1}" }.orEmpty()}",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                when {
                    f.readOnly || f.type == "button" || f.type == "signature" -> {
                        Text(
                            if (f.type == "signature") {
                                "Signature fields are not filled here."
                            } else {
                                "Read-only"
                            },
                            style = MaterialTheme.typography.bodySmall
                        )
                    }

                    f.type == "checkbox" -> {
                        SwitchRow(
                            "Checked",
                            value.isNotEmpty() && value != "Off",
                            {
                                vm.setFormValue(
                                    f.name,
                                    if (it) "true" else "Off"
                                )
                            }
                        )
                    }

                    f.type == "radio" ||
                        f.type == "dropdown" ||
                        f.type == "list" -> {
                        ChipRow(f.options.map { it to it }, value) {
                            vm.setFormValue(f.name, it)
                        }
                    }

                    else -> {
                        TextOpt(
                            "Value",
                            value,
                            singleLine = !f.multiline
                        ) { vm.setFormValue(f.name, it) }
                    }
                }
            }
        }
    }

    SwitchRow(
        "Flatten after filling",
        st.optB("flatten", false),
        { vm.setOptB("flatten", it) },
        "Turns the fields into fixed page content that can no longer be edited."
    )
}
