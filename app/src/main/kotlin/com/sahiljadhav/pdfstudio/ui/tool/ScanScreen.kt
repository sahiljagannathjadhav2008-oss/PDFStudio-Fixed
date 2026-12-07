package com.sahiljadhav.pdfstudio.ui.tool

import android.graphics.Bitmap
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.sahiljadhav.pdfstudio.R
import com.sahiljadhav.pdfstudio.engine.platform.OcrLanguages
import com.sahiljadhav.pdfstudio.engine.scan.Quad
import com.sahiljadhav.pdfstudio.engine.scan.ScanFilter
import com.sahiljadhav.pdfstudio.ui.components.AppButton
import com.sahiljadhav.pdfstudio.ui.components.AppIcon
import com.sahiljadhav.pdfstudio.ui.components.MessagePanel
import com.sahiljadhav.pdfstudio.ui.components.ProgressPanel
import com.sahiljadhav.pdfstudio.util.OutputActions
import java.io.File

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ScanScreen(onBack: () -> Unit, vm: ScanViewModel = viewModel()) {
    val st by vm.state.collectAsStateWithLifecycle()
    val ctx = LocalContext.current
    var pendingCapture by remember { mutableStateOf<File?>(null) }
    var pendingSave by remember { mutableStateOf<File?>(null) }
    LaunchedEffect(Unit) { vm.messages.collect { Toast.makeText(ctx, it, Toast.LENGTH_SHORT).show() } }
    val take = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok -> val f = pendingCapture; if (ok && f != null) vm.addCapture(f); pendingCapture = null }
    val gallery = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris: List<Uri> -> vm.addUris(uris) }
    val saveOne = rememberLauncherForActivityResult(com.sahiljadhav.pdfstudio.util.CreateTypedDocument()) { uri: Uri? -> val f = pendingSave; if (uri != null && f != null) vm.saveTo(f, uri); pendingSave = null }
    fun capture() {
        val f = vm.captureFile(); pendingCapture = f
        try { take.launch(FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", f)) } catch (e: Exception) { Toast.makeText(ctx, "No camera app is available. Choose photos instead.", Toast.LENGTH_LONG).show() }
    }
    val busy = st.phase is Phase.Working
    BackHandler(enabled = busy) { vm.cancel() }
    Scaffold(topBar = { TopAppBar(title = { Text("Scan to PDF", fontWeight = FontWeight.SemiBold) }, navigationIcon = { Box(Modifier.padding(start = 8.dp).size(40.dp).clickable { if (busy) vm.cancel() else onBack() }, contentAlignment = Alignment.Center) { AppIcon(R.drawable.ic_back, Modifier.size(24.dp)) } }) }) { pad ->
        Box(Modifier.padding(pad).fillMaxSize()) {
            when (val phase = st.phase) {
                is Phase.Working -> ProgressPanel("Creating your PDF…", phase.info, vm::cancel, Modifier.align(Alignment.Center))
                is Phase.Failed -> MessagePanel(phase.message.title, phase.message.message, "Back", vm::dismissError, Modifier.align(Alignment.Center))
                is Phase.Done -> ResultPanel(phase.result, { OutputActions.open(ctx, it) }, { OutputActions.share(ctx, it) }, { pendingSave = it; saveOne.launch(com.sahiljadhav.pdfstudio.util.SaveRequest.forFile(it)) }, { }, vm::backToEditing, vm::startOver)
                else -> if (st.pages.isEmpty()) {
                    Column(Modifier.fillMaxSize().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                        st.notice?.let { Hint(it) }
                        AppIcon(R.drawable.ic_scan, Modifier.size(64.dp), tint = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.height(16.dp))
                        Text("Scan documents with your camera", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium)
                        Hint("Page edges are found automatically, the page is straightened, and you choose colour, grayscale or clean black-and-white.")
                        Spacer(Modifier.height(20.dp))
                        if (st.busy) CircularProgressIndicator() else Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            AppButton("Take photo", { capture() }, icon = R.drawable.ic_camera)
                            AppButton("Choose photos", { gallery.launch(arrayOf("image/*")) }, outlined = true, icon = R.drawable.ic_gallery)
                        }
                    }
                } else ScanEditor(vm, st, { capture() }, { gallery.launch(arrayOf("image/*")) })
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ScanEditor(vm: ScanViewModel, st: ScanUiState, onCapture: () -> Unit, onGallery: () -> Unit) {
    val page = st.pages[st.selected.coerceIn(0, st.pages.size - 1)]
    var showResult by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(vertical = 8.dp)) {
            itemsIndexed(st.pages, key = { _, p -> p.id }) { i, p ->
                val bmp by produceState<Bitmap?>(null, p.id) { value = decodeSmall(p.file, 160) }
                Box(Modifier.width(56.dp).height(76.dp).clip(RoundedCornerShape(8.dp)).clickable { vm.select(i) }.then(if (i == st.selected) Modifier else Modifier)) {
                    bmp?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
                    if (i == st.selected) Canvas(Modifier.fillMaxSize()) { drawRect(Color(0xFFC62828), style = Stroke(6f)) }
                }
            }
            item { Column(verticalArrangement = Arrangement.spacedBy(4.dp)) { AppIcon(R.drawable.ic_camera, Modifier.size(28.dp).clickable { onCapture() }); AppIcon(R.drawable.ic_gallery, Modifier.size(28.dp).clickable { onGallery() }) } }
        }
        ChipRow(listOf("edges" to "Adjust edges", "result" to "Result"), if (showResult) "result" else "edges") { showResult = it == "result" }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
            Spacer(Modifier.height(8.dp))
            if (showResult) ScanPreview(vm, page) else QuadEditor(vm, page)
            Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                AppButton("Auto", { vm.autoDetect(page.id) }, outlined = true)
                AppButton("Full page", { vm.fullPage(page.id) }, outlined = true)
                AppIcon(R.drawable.ic_rotate_left, Modifier.size(36.dp).clickable { vm.rotate(page.id, -1) }.padding(6.dp))
                AppIcon(R.drawable.ic_rotate_right, Modifier.size(36.dp).clickable { vm.rotate(page.id, 1) }.padding(6.dp))
            }
            if (page.autoDetected) Hint("Page edges were detected automatically. Check the corners.")
            OptionLabel("LOOK")
            ChipRow(listOf(ScanFilter.ORIGINAL.name to "Colour", ScanFilter.GRAYSCALE.name to "Grayscale", ScanFilter.BLACK_AND_WHITE.name to "Black & white"), page.filter.name) { vm.setFilter(page.id, ScanFilter.valueOf(it)) }
            LabeledSlider("Brightness", page.brightness, -0.3f..0.3f, { "%+.0f".format(it * 100) }) { vm.setBrightness(page.id, it) }
            LabeledSlider("Contrast", page.contrast, 0.7f..1.8f, { "%.1f×".format(it) }) { vm.setContrast(page.id, it) }
            Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AppButton("◀ Move", { vm.move(page.id, -1) }, outlined = true, enabled = st.selected > 0)
                AppButton("Move ▶", { vm.move(page.id, 1) }, outlined = true, enabled = st.selected < st.pages.size - 1)
                AppButton("Delete", { vm.delete(page.id) }, outlined = true, icon = R.drawable.ic_delete)
            }
            SwitchRow("Make text searchable (OCR)", st.ocr, vm::setOcr, "Hindi, Marathi and English run fully offline.")
            if (st.ocr) {
                val sel = st.ocrLangs.split('+').toSet()
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (l in OcrLanguages.available) FilterChip(l.code in sel, { val n = if (l.code in sel) sel - l.code else sel + l.code; if (n.isNotEmpty()) vm.setOcrLangs(OcrLanguages.available.map { it.code }.filter { it in n }.joinToString("+")) }, { Text(l.label) })
                }
            }
            Spacer(Modifier.height(12.dp))
        }
        BottomBar { AppButton("Create PDF (${st.pages.size})", { vm.exportPdf() }, modifier = Modifier.weight(1f)) }
    }
}

private fun decodeSmall(file: File, widthPx: Int): Bitmap? {
    val b = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
    android.graphics.BitmapFactory.decodeFile(file.absolutePath, b)
    if (b.outWidth <= 0) return null
    var s = 1; while (b.outWidth / (s * 2) >= widthPx) s *= 2
    return android.graphics.BitmapFactory.decodeFile(file.absolutePath, android.graphics.BitmapFactory.Options().apply { inSampleSize = s })
}

@Composable
private fun ScanPreview(vm: ScanViewModel, page: ScanPage) {
    val bmp by produceState<Bitmap?>(null, page) { value = vm.previewBitmap(page) }
    val b = bmp
    if (b == null) Box(Modifier.fillMaxWidth().height(240.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
    else Image(b.asImageBitmap(), null, Modifier.fillMaxWidth().aspectRatio(b.width / b.height.toFloat()).clip(RoundedCornerShape(8.dp)), contentScale = ContentScale.Fit)
}

/** The photo with four draggable corners; coordinates are kept in photo pixels. */
@Composable
private fun QuadEditor(vm: ScanViewModel, page: ScanPage) {
    val bmp by produceState<Bitmap?>(null, page.id) { value = decodeSmall(page.file, 1100) }
    val b = bmp
    if (b == null) { Box(Modifier.fillMaxWidth().height(240.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }; return }
    val pageState = rememberUpdatedState(page)
    var active by remember { mutableStateOf(-1) }
    val frame = MaterialTheme.colorScheme.primary
    Box(Modifier.fillMaxWidth().aspectRatio(page.width / page.height.toFloat()).clip(RoundedCornerShape(8.dp))) {
        Image(b.asImageBitmap(), null, Modifier.matchParentSize(), contentScale = ContentScale.FillBounds)
        Canvas(
            Modifier.matchParentSize().pointerInput(page.id) {
                detectDragGestures(
                    onDragStart = { o ->
                        val p = pageState.value; val sx = size.width / p.width.toFloat(); val sy = size.height / p.height.toFloat()
                        active = p.quad.points().indexOfFirst { (Offset(it.first * sx, it.second * sy) - o).getDistance() < 72f }
                    },
                    onDrag = { change, amount ->
                        if (active >= 0) {
                            change.consume()
                            val p = pageState.value; val sx = p.width / size.width.toFloat(); val sy = p.height / size.height.toFloat()
                            val pts = p.quad.points().toMutableList()
                            val c = pts[active]
                            pts[active] = (c.first + amount.x * sx).coerceIn(0f, p.width.toFloat()) to (c.second + amount.y * sy).coerceIn(0f, p.height.toFloat())
                            vm.setQuad(p.id, Quad(pts[0], pts[1], pts[2], pts[3]))
                        }
                    },
                    onDragEnd = { active = -1 }, onDragCancel = { active = -1 },
                )
            },
        ) {
            val sx = size.width / page.width; val sy = size.height / page.height
            val pts = page.quad.points().map { Offset(it.first * sx, it.second * sy) }
            val path = Path().apply { moveTo(pts[0].x, pts[0].y); for (i in 1..3) lineTo(pts[i].x, pts[i].y); close() }
            drawPath(path, frame, style = Stroke(4f))
            for (p in pts) { drawCircle(Color.White, 20f, p); drawCircle(frame, 15f, p) }
        }
    }
}
