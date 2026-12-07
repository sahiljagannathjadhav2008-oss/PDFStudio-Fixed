package com.sahiljadhav.pdfstudio.ui.tool

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.sahiljadhav.pdfstudio.R
import com.sahiljadhav.pdfstudio.ui.components.AppButton
import com.sahiljadhav.pdfstudio.ui.components.AppIcon
import com.sahiljadhav.pdfstudio.util.formatBytes

/** Layout for tools driven by an options form (everything except the page-grid, merge, split and image-list tools). */
@Composable
internal fun ConfigEditor(vm: ToolViewModel, st: ToolUiState, onPick: () -> Unit, onPreview: (PreviewRequest) -> Unit, modifier: Modifier) {
    val tool = vm.tool
    val src = st.sources.first()
    Column(modifier.padding(horizontal = 0.dp)) {
        Notices(st.notices)
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (src.kind == SourceKind.PDF) PageThumbnail(vm, src.id, 0, 0, Modifier.width(52.dp).height(70.dp).clip(RoundedCornerShape(8.dp)), widthPx = 180)
            else AppIcon(tool.icon, Modifier.size(40.dp), tint = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(src.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, maxLines = 2)
                Text(if (src.pageCount > 0) "${src.pageCount} pages · ${formatBytes(src.sizeBytes)}" else formatBytes(src.sizeBytes), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (src.wasDecrypted) Text("Unlocked with password", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
            }
            TextButton(onClick = onPick) { Text("Change") }
        }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
            OptionsPanel(vm, st, onPreview)
            Spacer(Modifier.height(16.dp))
        }
        val repairReady = (tool == Tool.DOCTOR || tool == Tool.REPAIR) && st.health != null
        val label = if (repairReady) "Repair PDF" else tool.actionLabel
        val enabled = when (tool) {
            Tool.EDIT_PDF -> st.editOps.isNotEmpty()
            Tool.FORMS -> st.formScan?.fields?.isNotEmpty() == true
            Tool.WATERMARK -> st.opt("wmType", "text") != "image" || st.extraImage != null
            else -> true
        }
        BottomBar {
            AppButton(label, { vm.execute() }, enabled = enabled, modifier = Modifier.weight(1f))
        }
    }
}

/** JPG to PDF: reorderable image list plus a "page setup" tab with the conversion options. */
@Composable
internal fun ImageListEditor(vm: ToolViewModel, st: ToolUiState, onPick: () -> Unit, modifier: Modifier) {
    var tab by remember { mutableStateOf("images") }
    Column(modifier) {
        Notices(st.notices)
        ChipRow(listOf("images" to "Images (${st.sources.size})", "setup" to "Page setup"), tab) { tab = it }
        Spacer(Modifier.height(8.dp))
        if (tab == "images") {
            Hint("Long-press and drag to reorder, or use the arrows.")
            MergeList(vm, st.sources, vm::moveSource, vm::removeSource, onPreview = {}, modifier = Modifier.weight(1f))
        } else {
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) { OptionsPanel(vm, st) { } }
        }
        BottomBar {
            AppButton("Add images", onPick, outlined = true, icon = R.drawable.ic_add, modifier = Modifier.weight(1f))
            AppButton("Create PDF", { vm.execute() }, enabled = st.sources.isNotEmpty(), modifier = Modifier.weight(1f))
        }
    }
}
