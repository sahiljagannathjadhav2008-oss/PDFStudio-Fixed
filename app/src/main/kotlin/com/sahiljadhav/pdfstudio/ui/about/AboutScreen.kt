package com.sahiljadhav.pdfstudio.ui.about

import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.sahiljadhav.pdfstudio.BuildConfig
import com.sahiljadhav.pdfstudio.R
import com.sahiljadhav.pdfstudio.pdfEngine
import com.sahiljadhav.pdfstudio.ui.components.AppButton
import com.sahiljadhav.pdfstudio.ui.components.AppIcon
import com.sahiljadhav.pdfstudio.ui.components.BrandMark
import com.sahiljadhav.pdfstudio.ui.components.SectionLabel
import com.sahiljadhav.pdfstudio.ui.theme.ThemeMode

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AboutScreen(mode: ThemeMode, onMode: (ThemeMode) -> Unit, onBack: () -> Unit, onLicenses: () -> Unit) {
    val context = LocalContext.current
    Scaffold(topBar = { BackTopBar("About", onBack) }) { padding ->
        Column(Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                BrandMark(size = 56)
                Spacer(Modifier.size(14.dp))
                Column {
                    Text("PDF Studio — Offline PDF Toolkit", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    Text("Version ${BuildConfig.VERSION_NAME}", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Spacer(Modifier.height(20.dp))
            SectionLabel("DEVELOPER")
            Text("Developer:", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text("Sahil Jadhav", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)

            Spacer(Modifier.height(16.dp))
            SectionLabel("APPEARANCE")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(mode == ThemeMode.SYSTEM, { onMode(ThemeMode.SYSTEM) }, { Text("System") })
                FilterChip(mode == ThemeMode.LIGHT, { onMode(ThemeMode.LIGHT) }, { Text("Light") })
                FilterChip(mode == ThemeMode.DARK, { onMode(ThemeMode.DARK) }, { Text("Dark") })
            }

            Spacer(Modifier.height(16.dp))
            SectionLabel("PRIVACY")
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface), border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
                Text(
                    "All processing happens on this device. PDFs are never uploaded. The app requests no permissions " +
                        "(not even internet), contains no analytics and no ads. Files you pick are copied into a private " +
                        "temporary workspace, which is cleaned automatically; results are only written where you choose to save or share them.",
                    Modifier.padding(14.dp), style = MaterialTheme.typography.bodyMedium,
                )
            }
            Spacer(Modifier.height(10.dp))
            AppButton("Clear temporary files", {
                context.pdfEngine.temp.purgeAll()
                Toast.makeText(context, "Temporary files cleared", Toast.LENGTH_SHORT).show()
            }, outlined = true)

            Spacer(Modifier.height(16.dp))
            SectionLabel("OPEN SOURCE")
            Text("Third-party libraries used by this app and their licenses.", style = MaterialTheme.typography.bodyMedium)
            Spacer(Modifier.height(8.dp))
            AppButton("Open-source licenses", onLicenses, outlined = true)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BackTopBar(title: String, onBack: () -> Unit) {
    TopAppBar(
        title = { Text(title, fontWeight = FontWeight.SemiBold) },
        navigationIcon = {
            Box(Modifier.padding(start = 8.dp).size(40.dp).clickable(onClick = onBack), contentAlignment = Alignment.Center) {
                AppIcon(R.drawable.ic_back, Modifier.size(24.dp))
            }
        },
    )
}

@Composable
fun LicensesScreen(onBack: () -> Unit) {
    Scaffold(topBar = { BackTopBar("Open-source licenses", onBack) }) { padding ->
        LazyColumn(Modifier.padding(padding).fillMaxSize(), contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item {
                Text(
                    "PDF Studio is built on the following components. All are used unmodified from their official releases and remain the property of their respective authors.",
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            items(LicenseData.libraries) { lib ->
                var expanded by remember { mutableStateOf(false) }
                val ctx = LocalContext.current
                Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface), border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
                    Column(Modifier.padding(14.dp)) {
                        Text(lib.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                        Text("${lib.version} · ${lib.license}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.height(6.dp))
                        Text(lib.note, style = MaterialTheme.typography.bodySmall)
                        Spacer(Modifier.height(6.dp))
                        Text(
                            if (expanded) "Hide full license text" else "Show full license text",
                            style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.clickable { expanded = !expanded }.padding(vertical = 4.dp),
                        )
                        if (expanded) {
                            val text = remember(lib.licenseAsset) {
                                runCatching { ctx.assets.open("licenses/${lib.licenseAsset}").bufferedReader().use { it.readText() } }
                                    .getOrDefault("License text unavailable.")
                            }
                            Text(text, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
                        }
                    }
                }
            }
            item { Text(LicenseData.APACHE_NOTICE, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
    }
}
