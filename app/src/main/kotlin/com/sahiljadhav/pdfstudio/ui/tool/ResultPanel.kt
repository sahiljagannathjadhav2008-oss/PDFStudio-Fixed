package com.sahiljadhav.pdfstudio.ui.tool

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.sahiljadhav.pdfstudio.R
import com.sahiljadhav.pdfstudio.engine.core.OperationResult
import com.sahiljadhav.pdfstudio.ui.components.AppButton
import com.sahiljadhav.pdfstudio.ui.components.AppIcon
import com.sahiljadhav.pdfstudio.util.formatBytes
import java.io.File

/** Shown only after every output has been reopened and validated by the engine. */
@Composable
fun ResultPanel(
    result: OperationResult,
    onOpen: (File) -> Unit,
    onShare: (List<File>) -> Unit,
    onSave: (File) -> Unit,
    onSaveAll: (List<File>) -> Unit,
    onEditAgain: () -> Unit,
    onStartOver: () -> Unit,
) {
    val files = result.outputs.map { it.file }
    Column(Modifier.fillMaxSize().padding(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            AppIcon(if (result.outputs.isEmpty()) R.drawable.ic_info else R.drawable.ic_check, Modifier.size(28.dp), tint = MaterialTheme.colorScheme.primary)
            Text(if (result.outputs.isEmpty()) "  No file was saved" else "  Done — verified", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
        }
        Text(
            if (result.outputs.isEmpty()) "Nothing was produced, and nothing was faked. Details below." else "${result.outputs.size} file(s) created and checked successfully.",
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 4.dp, bottom = 12.dp),
        )
        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            items(result.outputs, key = { it.file.absolutePath }) { o ->
                Card(
                    Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large,
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                ) {
                    Column(Modifier.padding(14.dp)) {
                        Text(o.file.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                        Text("${o.pageCount} pages · ${formatBytes(o.sizeBytes)} · ${o.label}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(Modifier.height(10.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            AppButton("Open", { onOpen(o.file) }, outlined = true, icon = R.drawable.ic_open)
                            AppButton("Share", { onShare(listOf(o.file)) }, outlined = true, icon = R.drawable.ic_share)
                            AppButton("Save", { onSave(o.file) }, icon = R.drawable.ic_save)
                        }
                    }
                }
            }
            if (result.notes.isNotEmpty()) {
                item {
                    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)) {
                        Column(Modifier.padding(12.dp)) {
                            Text("Good to know", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                            result.notes.forEach { Text("• $it", style = MaterialTheme.typography.bodySmall) }
                        }
                    }
                }
            }
        }
        if (files.size > 1) {
            Row(Modifier.fillMaxWidth().padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                AppButton("Share all", { onShare(files) }, outlined = true, modifier = Modifier.weight(1f))
                AppButton("Save all to folder", { onSaveAll(files) }, modifier = Modifier.weight(1f))
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            AppButton("Edit again", onEditAgain, outlined = true, modifier = Modifier.weight(1f))
            AppButton("New task", onStartOver, outlined = true, modifier = Modifier.weight(1f))
        }
    }
}
