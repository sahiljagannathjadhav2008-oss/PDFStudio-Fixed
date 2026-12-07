package com.sahiljadhav.pdfstudio.ui.tool

import android.graphics.Bitmap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import com.sahiljadhav.pdfstudio.R
import com.sahiljadhav.pdfstudio.engine.features.EditOp
import com.sahiljadhav.pdfstudio.engine.features.MarkupKind
import com.sahiljadhav.pdfstudio.engine.features.NRect
import com.sahiljadhav.pdfstudio.engine.features.RedactionMode
import com.sahiljadhav.pdfstudio.engine.features.ShapeKind
import com.sahiljadhav.pdfstudio.ui.components.AppButton
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

@Composable
private fun PageNav(vm: ToolViewModel, st: ToolUiState) {
    val total = st.sources.firstOrNull()?.pageCount ?: 1
    if (total <= 1) return
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
        AppButton("‹ Previous", { vm.setCurrentPage(st.currentPage - 1) }, outlined = true, enabled = st.currentPage > 0)
        Text("Page ${st.currentPage + 1} / $total", style = MaterialTheme.typography.labelLarge)
        AppButton("Next ›", { vm.setCurrentPage(st.currentPage + 1) }, outlined = true, enabled = st.currentPage < total - 1)
    }
}

@Composable
private fun pageBitmap(vm: ToolViewModel, st: ToolUiState): Bitmap? {
    val src = st.sources.first()
    val bmp by produceState<Bitmap?>(null, src.id, st.currentPage) { value = vm.previewBitmap(src.id, st.currentPage, 1000) }
    return bmp
}

/** Draggable crop frame over the current page (corners resize, inside moves). The frame is stored as fractions of the page. */
@Composable
fun CropEditor(vm: ToolViewModel, st: ToolUiState) {
    PageNav(vm, st)
    val b = pageBitmap(vm, st)
    if (b == null) { Box(Modifier.fillMaxWidth().height(220.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }; return }
    val rectState = rememberUpdatedState(st.cropRect)
    var dragging by remember { mutableStateOf(-1) }
    val frame = MaterialTheme.colorScheme.primary
    Box(Modifier.fillMaxWidth().aspectRatio(b.width / b.height.toFloat()).clip(RoundedCornerShape(8.dp))) {
        Image(b.asImageBitmap(), null, Modifier.matchParentSize(), contentScale = ContentScale.FillBounds)
        Canvas(
            Modifier.matchParentSize().pointerInput(Unit) {
                detectDragGestures(
                    onDragStart = { o ->
                        val r = rectState.value; val w = size.width.toFloat(); val h = size.height.toFloat()
                        val pts = listOf(Offset(r.left * w, r.top * h), Offset(r.right * w, r.top * h), Offset(r.right * w, r.bottom * h), Offset(r.left * w, r.bottom * h))
                        val near = pts.indexOfFirst { (it - o).getDistance() < 64f }
                        dragging = if (near >= 0) near else if (o.x in r.left * w..r.right * w && o.y in r.top * h..r.bottom * h) 4 else -1
                    },
                    onDrag = { change, amount ->
                        change.consume()
                        val r = rectState.value; val dx = amount.x / size.width; val dy = amount.y / size.height; val m = 0.05f
                        var l = r.left; var t = r.top; var rr = r.right; var bt = r.bottom
                        when (dragging) {
                            0 -> { l += dx; t += dy }; 1 -> { rr += dx; t += dy }; 2 -> { rr += dx; bt += dy }; 3 -> { l += dx; bt += dy }
                            4 -> { val w = rr - l; val h = bt - t; l = (l + dx).coerceIn(0f, 1f - w); t = (t + dy).coerceIn(0f, 1f - h); rr = l + w; bt = t + h }
                        }
                        if (dragging in 0..3) { l = l.coerceIn(0f, rr - m); t = t.coerceIn(0f, bt - m); rr = rr.coerceIn(l + m, 1f); bt = bt.coerceIn(t + m, 1f) }
                        if (dragging >= 0) vm.setCropRect(NRect(l, t, rr, bt))
                    },
                    onDragEnd = { dragging = -1 }, onDragCancel = { dragging = -1 },
                )
            },
        ) {
            val r = st.cropRect; val w = size.width; val h = size.height
            val dim = Color(0x99000000)
            drawRect(dim, Offset.Zero, Size(w, r.top * h)); drawRect(dim, Offset(0f, r.bottom * h), Size(w, h - r.bottom * h))
            drawRect(dim, Offset(0f, r.top * h), Size(r.left * w, (r.bottom - r.top) * h)); drawRect(dim, Offset(r.right * w, r.top * h), Size(w - r.right * w, (r.bottom - r.top) * h))
            drawRect(frame, Offset(r.left * w, r.top * h), Size((r.right - r.left) * w, (r.bottom - r.top) * h), style = Stroke(3f))
            for (p in listOf(Offset(r.left * w, r.top * h), Offset(r.right * w, r.top * h), Offset(r.right * w, r.bottom * h), Offset(r.left * w, r.bottom * h))) { drawCircle(Color.White, 16f, p); drawCircle(frame, 12f, p) }
        }
    }
}

private enum class EditMode(val label: String) {
    TEXT("Text"), IMAGE("Image"), HIGHLIGHT("Highlight"), UNDERLINE("Underline"), STRIKE("Strikeout"), DRAW("Draw"),
    RECT("Rectangle"), ELLIPSE("Ellipse"), LINE("Line"), ARROW("Arrow"), WHITEOUT("Whiteout"), REDACT("Redact"),
}

private val editColors = listOf("D32F2F" to Color(0xFFD32F2F), "000000" to Color.Black, "1565C0" to Color(0xFF1565C0), "2E7D32" to Color(0xFF2E7D32), "FFEB3B" to Color(0xFFFFEB3B))

/** Overlay editor: choose a tool, then tap (text) or drag on the page. Everything is stored as normalised coordinates and applied as real PDF objects. */
@Composable
fun EditCanvas(vm: ToolViewModel, st: ToolUiState) {
    var mode by remember { mutableStateOf(EditMode.TEXT) }
    var colorHex by remember { mutableStateOf("D32F2F") }
    var textPos by remember { mutableStateOf<Offset?>(null) }
    var dragStart by remember { mutableStateOf<Offset?>(null) }
    var dragNow by remember { mutableStateOf<Offset?>(null) }
    var path by remember { mutableStateOf(listOf<Offset>()) }
    val pickImage = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) vm.onExtraImagePicked(uri) }
    val color = editColors.first { it.first == colorHex }.second
    val rgb = colorHex.toInt(16)
    val secure = st.optB("secureRedact", true)

    PageNav(vm, st)
    OptionLabel("TOOL")
    ChipRow(EditMode.entries.map { it.name to it.label }, mode.name) { mode = EditMode.valueOf(it) }
    OptionLabel("COLOUR")
    ChipRow(editColors.map { it.first to when (it.first) { "D32F2F" -> "Red"; "000000" -> "Black"; "1565C0" -> "Blue"; "2E7D32" -> "Green"; else -> "Yellow" } }, colorHex) { colorHex = it }
    if (mode == EditMode.IMAGE) Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 6.dp)) {
        AppButton(if (st.extraImage == null) "Choose image" else "Change image", { pickImage.launch(arrayOf("image/*")) }, outlined = true, icon = R.drawable.ic_gallery)
        Text("  " + (st.extraImage?.name ?: "then drag a box on the page"), style = MaterialTheme.typography.bodySmall)
    }
    if (mode == EditMode.REDACT) SwitchRow("Secure redaction", secure, { vm.setOptB("secureRedact", it) }, "On: the page is rebuilt as an image so the covered text is really destroyed (that page is no longer selectable text). Off: only a black box is painted; the text stays in the file.")
    Hint(when (mode) {
        EditMode.TEXT -> "Tap where the text should start. Existing PDF text cannot be edited in place; this adds new text on top."
        EditMode.IMAGE, EditMode.HIGHLIGHT, EditMode.UNDERLINE, EditMode.STRIKE, EditMode.RECT, EditMode.ELLIPSE, EditMode.WHITEOUT, EditMode.REDACT -> "Drag a box on the page."
        EditMode.DRAW -> "Draw freely with your finger."
        else -> "Drag from the start to the end of the line."
    })
    Spacer(Modifier.height(8.dp))
    val b = pageBitmap(vm, st)
    val editSrcId = st.sources.first().id
    val pageWidthPt by produceState<Float?>(null, editSrcId, st.currentPage) { value = vm.pageWidthPt(editSrcId, st.currentPage) }
    if (b == null) { Box(Modifier.fillMaxWidth().height(220.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() } } else {
        Box(Modifier.fillMaxWidth().aspectRatio(b.width / b.height.toFloat()).clip(RoundedCornerShape(8.dp))) {
            Image(b.asImageBitmap(), null, Modifier.matchParentSize(), contentScale = ContentScale.FillBounds)
            Canvas(
                Modifier.matchParentSize().pointerInput(mode, st.currentPage, colorHex, secure, st.extraImage?.id) {
                    val w = size.width.toFloat(); val h = size.height.toFloat()
                    fun n(o: Offset) = Offset((o.x / w).coerceIn(0f, 1f), (o.y / h).coerceIn(0f, 1f))
                    if (mode == EditMode.TEXT) detectTapGestures { textPos = Offset((it.x / w).coerceIn(0f, 1f), (it.y / h).coerceIn(0f, 1f)) }
                    else detectDragGestures(
                        onDragStart = { dragStart = it; dragNow = it; path = listOf(it) },
                        onDrag = { change, _ -> change.consume(); dragNow = change.position; if (mode == EditMode.DRAW && (change.position - path.last()).getDistance() > 4f) path = path + change.position },
                        onDragEnd = {
                            val s = dragStart; val e = dragNow
                            if (s != null && e != null) {
                                val a = n(s); val z = n(e)
                                val box = NRect(min(a.x, z.x), min(a.y, z.y), max(a.x, z.x), max(a.y, z.y))
                                val big = abs(a.x - z.x) > 0.01f || abs(a.y - z.y) > 0.01f
                                val p = st.currentPage
                                if (big) when (mode) {
                                    EditMode.HIGHLIGHT -> vm.addEditOp(EditOp.Markup(p, MarkupKind.HIGHLIGHT, listOf(box), if (rgb == 0xD32F2F) 0xFFEB3B else rgb))
                                    EditMode.UNDERLINE -> vm.addEditOp(EditOp.Markup(p, MarkupKind.UNDERLINE, listOf(box), rgb))
                                    EditMode.STRIKE -> vm.addEditOp(EditOp.Markup(p, MarkupKind.STRIKEOUT, listOf(box), rgb))
                                    EditMode.RECT -> vm.addEditOp(EditOp.Shape(p, ShapeKind.RECTANGLE, box, rgb))
                                    EditMode.ELLIPSE -> vm.addEditOp(EditOp.Shape(p, ShapeKind.ELLIPSE, box, rgb))
                                    EditMode.LINE -> vm.addEditOp(EditOp.Shape(p, ShapeKind.LINE, NRect(a.x, a.y, z.x, z.y), rgb))
                                    EditMode.ARROW -> vm.addEditOp(EditOp.Shape(p, ShapeKind.ARROW, NRect(a.x, a.y, z.x, z.y), rgb))
                                    EditMode.WHITEOUT -> vm.addEditOp(EditOp.Whiteout(p, box))
                                    EditMode.REDACT -> vm.addEditOp(EditOp.Redact(p, box, if (secure) RedactionMode.SECURE_REMOVE else RedactionMode.COVER_ONLY))
                                    EditMode.IMAGE -> st.extraImage?.let { vm.addEditOp(EditOp.Image(p, it.file.readBytes(), box)) }
                                    EditMode.DRAW -> if (path.size > 1) vm.addEditOp(EditOp.Ink(p, path.map { q -> n(q).let { it.x to it.y } }, rgb, 3f))
                                    else -> {}
                                }
                            }
                            dragStart = null; dragNow = null; path = emptyList()
                        },
                        onDragCancel = { dragStart = null; dragNow = null; path = emptyList() },
                    )
                },
            ) {
                val w = size.width; val h = size.height
                fun rectOf(r: NRect) = Pair(Offset(r.left * w, r.top * h), Size((r.right - r.left) * w, (r.bottom - r.top) * h))
                for (op in st.editOps) {
                    if (op.page != st.currentPage) continue
                    when (op) {
                        is EditOp.Markup -> for (r in op.rects) { val (o, s) = rectOf(r); drawRect(Color(0x66000000 or (op.color and 0xFFFFFF)), o, s) }
                        is EditOp.Shape -> { val (o, s) = rectOf(op.rect); val c = Color(0xFF000000.toInt() or op.stroke); when (op.kind) { ShapeKind.RECTANGLE -> drawRect(c, o, s, style = Stroke(3f)); ShapeKind.ELLIPSE -> drawOval(c, o, s, style = Stroke(3f)); else -> drawLine(c, Offset(op.rect.left * w, op.rect.top * h), Offset(op.rect.right * w, op.rect.bottom * h), 3f) } }
                        is EditOp.Whiteout -> { val (o, s) = rectOf(op.rect); drawRect(Color(0xCCFFFFFF), o, s); drawRect(Color.Gray, o, s, style = Stroke(1f)) }
                        is EditOp.Redact -> { val (o, s) = rectOf(op.rect); drawRect(Color(0xCC000000), o, s) }
                        is EditOp.Image -> { val (o, s) = rectOf(op.rect); drawRect(Color(0x552196F3), o, s); drawRect(Color(0xFF2196F3), o, s, style = Stroke(2f)) }
                        is EditOp.Text -> {
                            // Real preview of the text at the size and position it will have in the PDF: the engine puts the first baseline one font size below the tapped point.
                            val pt = pageWidthPt
                            val px = if (pt != null && pt > 0f) op.fontSize * w / pt else 0f
                            if (px > 0f) {
                                val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { textSize = px; this.color = (0xFF000000.toInt() or op.color) }
                                drawIntoCanvas { c -> op.text.split('\n').forEachIndexed { i, line -> c.nativeCanvas.drawText(line, op.x * w, op.y * h + px + i * px * 1.25f, paint) } }
                            }
                            drawCircle(Color(0xFF000000.toInt() or op.color), 4f, Offset(op.x * w, op.y * h))
                        }
                        is EditOp.Ink -> { val pa = Path(); op.points.forEachIndexed { i, q -> if (i == 0) pa.moveTo(q.first * w, q.second * h) else pa.lineTo(q.first * w, q.second * h) }; drawPath(pa, Color(0xFF000000.toInt() or op.color), style = Stroke(4f)) }
                    }
                }
                val s = dragStart; val e = dragNow
                if (s != null && e != null) {
                    if (mode == EditMode.DRAW) { val pa = Path(); path.forEachIndexed { i, q -> if (i == 0) pa.moveTo(q.x, q.y) else pa.lineTo(q.x, q.y) }; drawPath(pa, color, style = Stroke(4f)) }
                    else if (mode == EditMode.LINE || mode == EditMode.ARROW) drawLine(color, s, e, 3f)
                    else drawRect(color, Offset(min(s.x, e.x), min(s.y, e.y)), Size(abs(e.x - s.x), abs(e.y - s.y)), style = Stroke(3f))
                }
            }
        }
    }
    Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
        Text("${st.editOps.size} change(s) waiting", style = MaterialTheme.typography.bodyMedium)
        AppButton("Undo", { vm.undoEditOp() }, outlined = true, enabled = st.editOps.isNotEmpty(), icon = R.drawable.ic_undo)
    }

    textPos?.let { pos ->
        var text by remember { mutableStateOf("") }
        var size by remember { mutableStateOf("16") }
        AlertDialog(
            onDismissRequest = { textPos = null },
            title = { Text("Add text") },
            text = {
                Column {
                    TextOpt("Text (Latin, Devanagari)", text, singleLine = false) { text = it }
                    OptionLabel("SIZE")
                    ChipRow(listOf("12" to "12", "16" to "16", "24" to "24", "36" to "36"), size) { size = it }
                }
            },
            confirmButton = {
                TextButton(enabled = text.isNotBlank(), onClick = {
                    vm.addEditOp(EditOp.Text(st.currentPage, pos.x.coerceAtLeast(0f), pos.y.coerceAtLeast(0f), text, size.toFloat(), rgb))
                    textPos = null
                }) { Text("Add") }
            },
            dismissButton = { TextButton(onClick = { textPos = null }) { Text("Cancel") } },
        )
    }
}
