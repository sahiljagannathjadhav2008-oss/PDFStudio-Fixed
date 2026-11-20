package com.sahiljadhav.pdfstudio.ui.home

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.sahiljadhav.pdfstudio.R
import com.sahiljadhav.pdfstudio.ui.components.AppIcon
import com.sahiljadhav.pdfstudio.ui.components.BrandMark
import com.sahiljadhav.pdfstudio.ui.components.PressableCard
import com.sahiljadhav.pdfstudio.ui.components.SectionLabel
import com.sahiljadhav.pdfstudio.ui.tool.Tool
import com.sahiljadhav.pdfstudio.ui.tool.ToolGroup

@Composable
fun HomeScreen(onTool: (Tool) -> Unit, onAbout: () -> Unit) {
    Scaffold { padding ->
        LazyColumn(
            Modifier.padding(padding).fillMaxWidth(),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item {
                Row(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    BrandMark(size = 48)
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        Text("PDF Studio", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                        Text("Your Offline PDF Toolbox", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Box(Modifier.size(44.dp).clip(CircleShape).clickable(onClick = onAbout), contentAlignment = Alignment.Center) {
                        AppIcon(R.drawable.ic_info, Modifier.size(24.dp))
                    }
                }
            }
            for (g in ToolGroup.entries) {
                item(key = g.name) { SectionLabel(g.title) }
                items(Tool.entries.filter { it.group == g }.chunked(2)) { row ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        row.forEach { tool -> ToolCard(tool, { onTool(tool) }, Modifier.weight(1f)) }
                        if (row.size == 1) Spacer(Modifier.weight(1f))
                    }
                }
            }
            item {
                Text(
                    "Files never leave your device. This app has no internet permission, no ads and no tracking.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 12.dp, start = 4.dp),
                )
            }
        }
    }
}

@Composable
private fun ToolCard(tool: Tool, onClick: () -> Unit, modifier: Modifier) {
    PressableCard(onClick, modifier) {
        Column(Modifier.padding(16.dp).fillMaxWidth()) {
            Box(
                Modifier.size(44.dp).clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.primaryContainer),
                contentAlignment = Alignment.Center,
            ) { AppIcon(tool.icon, Modifier.size(26.dp), tint = MaterialTheme.colorScheme.onPrimaryContainer) }
            Spacer(Modifier.height(12.dp))
            Text(tool.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(2.dp))
            Text(tool.subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, minLines = 2, maxLines = 2)
        }
    }
}
