package com.sahiljadhav.pdfstudio.ui.tool

import android.app.Application
import android.graphics.BitmapFactory
import android.media.ExifInterface
import android.net.Uri
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.sahiljadhav.pdfstudio.engine.PdfEngine
import com.sahiljadhav.pdfstudio.engine.api.RawImage
import com.sahiljadhav.pdfstudio.engine.core.CancellationToken
import com.sahiljadhav.pdfstudio.engine.core.ErrorMapper
import com.sahiljadhav.pdfstudio.engine.core.OperationCancelledException
import com.sahiljadhav.pdfstudio.engine.core.OperationResult
import com.sahiljadhav.pdfstudio.engine.core.ProgressInfo
import com.sahiljadhav.pdfstudio.engine.core.ProgressSink
import com.sahiljadhav.pdfstudio.engine.features.FitOption
import com.sahiljadhav.pdfstudio.engine.features.ImagesToPdfOptions
import com.sahiljadhav.pdfstudio.engine.features.OrientationOption
import com.sahiljadhav.pdfstudio.engine.features.PageSizeOption
import com.sahiljadhav.pdfstudio.engine.platform.OcrLanguages
import com.sahiljadhav.pdfstudio.engine.platform.toBitmap
import com.sahiljadhav.pdfstudio.engine.pdfutil.ImageQuality
import com.sahiljadhav.pdfstudio.engine.scan.DocumentDetector
import com.sahiljadhav.pdfstudio.engine.scan.PerspectiveWarp
import com.sahiljadhav.pdfstudio.engine.scan.Quad
import com.sahiljadhav.pdfstudio.engine.scan.ScanEnhance
import com.sahiljadhav.pdfstudio.engine.scan.ScanFilter
import com.sahiljadhav.pdfstudio.pdfEngine
import com.sahiljadhav.pdfstudio.util.OutputSaver
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** One scanned page. [file] is the orientation-normalised photo; the quad is in that image's pixels. */
data class ScanPage(
    val id: Int, val file: File, val width: Int, val height: Int, val quad: Quad,
    val filter: ScanFilter = ScanFilter.ORIGINAL, val brightness: Float = 0f, val contrast: Float = 1f, val turns: Int = 0,
    val autoDetected: Boolean = false,
)

data class ScanUiState(
    val pages: List<ScanPage> = emptyList(),
    val selected: Int = 0,
    val busy: Boolean = false,
    val phase: Phase = Phase.Idle,
    val ocr: Boolean = false,
    val ocrLangs: String = "eng",
    val notice: String? = null,
)

class ScanViewModel(app: Application) : AndroidViewModel(app) {
    private val engine: PdfEngine = app.pdfEngine
    private val _state = MutableStateFlow(ScanUiState())
    val state: StateFlow<ScanUiState> = _state.asStateFlow()
    private val _messages = Channel<String>(Channel.BUFFERED)
    val messages = _messages.receiveAsFlow()
    private var nextId = 0
    private var job: Job? = null
    private val dir: File by lazy { engine.temp.newSessionDir() }

    fun captureFile(): File = File(getApplication<Application>().cacheDir, "pdfstudio/captures").also { it.mkdirs() }.let { File(it, "capture_${System.currentTimeMillis()}.jpg") }

    fun addUris(uris: List<Uri>) {
        viewModelScope.launch {
            _state.update { it.copy(busy = true, notice = null) }
            for (u in uris) {
                val f = withContext(Dispatchers.IO) { runCatching { copyToDir(u) }.getOrNull() }
                if (f == null) { _state.update { it.copy(notice = "A photo could not be read.") }; continue }
                addFile(f)
            }
            _state.update { it.copy(busy = false) }
        }
    }

    fun addCapture(file: File) {
        viewModelScope.launch {
            _state.update { it.copy(busy = true, notice = null) }
            if (file.exists() && file.length() > 0) addFile(file) else _state.update { it.copy(notice = "No photo was taken.") }
            _state.update { it.copy(busy = false) }
        }
    }

    private fun copyToDir(uri: Uri): File {
        val target = File(dir, "src_${System.nanoTime()}.jpg")
        getApplication<Application>().contentResolver.openInputStream(uri)!!.use { i -> target.outputStream().use { i.copyTo(it) } }
        return target
    }

    private suspend fun addFile(src: File) {
        val page = withContext(Dispatchers.IO) {
            runCatching {
                val bytes = src.readBytes()
                var raw = engine.codec.decode(bytes, MAX_PIXELS) ?: return@runCatching null
                val turns = when (runCatching { ExifInterface(src.absolutePath).getAttributeInt(ExifInterface.TAG_ORIENTATION, 1) }.getOrDefault(1)) { 6 -> 1; 3 -> 2; 8 -> 3; else -> 0 }
                if (turns != 0) raw = ScanEnhance.rotate90(raw, turns)
                val normalized = File(dir, "page_${nextId}.jpg")
                normalized.writeBytes(engine.codec.encodeJpeg(raw, 92))
                val detected = DocumentDetector.detect(raw)
                val full = Quad(0f to 0f, raw.width.toFloat() to 0f, raw.width.toFloat() to raw.height.toFloat(), 0f to raw.height.toFloat())
                ScanPage(nextId++, normalized, raw.width, raw.height, detected ?: full, filter = ScanFilter.ORIGINAL, autoDetected = detected != null)
            }.onFailure { Log.w(TAG, "Scan page failed", it) }.getOrNull()
        }
        if (page == null) { _state.update { it.copy(notice = "A photo could not be decoded.") }; return }
        _state.update { it.copy(pages = it.pages + page, selected = it.pages.size) }
    }

    private fun update(id: Int, f: (ScanPage) -> ScanPage) = _state.update { st -> st.copy(pages = st.pages.map { if (it.id == id) f(it) else it }) }

    fun select(i: Int) = _state.update { it.copy(selected = i.coerceIn(0, (it.pages.size - 1).coerceAtLeast(0))) }
    fun setQuad(id: Int, q: Quad) = update(id) { it.copy(quad = q, autoDetected = false) }
    fun fullPage(id: Int) = update(id) { Quad(0f to 0f, it.width.toFloat() to 0f, it.width.toFloat() to it.height.toFloat(), 0f to it.height.toFloat()).let { q -> it.copy(quad = q, autoDetected = false) } }
    fun setFilter(id: Int, f: ScanFilter) = update(id) { it.copy(filter = f) }
    fun setBrightness(id: Int, v: Float) = update(id) { it.copy(brightness = v) }
    fun setContrast(id: Int, v: Float) = update(id) { it.copy(contrast = v) }
    fun rotate(id: Int, delta: Int) = update(id) { it.copy(turns = ((it.turns + delta) % 4 + 4) % 4) }
    fun setOcr(on: Boolean) = _state.update { it.copy(ocr = on) }
    fun setOcrLangs(l: String) = _state.update { it.copy(ocrLangs = l) }

    fun autoDetect(id: Int) {
        val page = _state.value.pages.firstOrNull { it.id == id } ?: return
        viewModelScope.launch {
            val q = withContext(Dispatchers.IO) { engine.codec.decode(page.file.readBytes(), MAX_PIXELS)?.let { DocumentDetector.detect(it) } }
            if (q != null) update(id) { it.copy(quad = q, autoDetected = true) } else _messages.trySend("No page edges were found. Drag the corners by hand.")
        }
    }

    fun move(id: Int, delta: Int) = _state.update { st ->
        val i = st.pages.indexOfFirst { it.id == id }; val j = i + delta
        if (i < 0 || j !in st.pages.indices) st else st.copy(pages = st.pages.toMutableList().also { java.util.Collections.swap(it, i, j) }, selected = j)
    }

    fun delete(id: Int) = _state.update { st ->
        val rest = st.pages.filter { it.id != id }
        st.copy(pages = rest, selected = st.selected.coerceAtMost((rest.size - 1).coerceAtLeast(0)))
    }

    /** Rectified + enhanced page. [maxPixels] lets the on-screen preview work on a smaller decode. */
    fun process(page: ScanPage, maxPixels: Int): RawImage? {
        val raw = engine.codec.decode(page.file.readBytes(), maxPixels) ?: return null
        val sx = raw.width / page.width.toFloat(); val sy = raw.height / page.height.toFloat()
        val q = page.quad.scaled(sx, sy)
        val (w, h) = PerspectiveWarp.outputSize(q, if (maxPixels > 3_000_000) 3000 else 1100)
        var out = PerspectiveWarp.warp(raw, q, w, h)
        if (page.turns != 0) out = ScanEnhance.rotate90(out, page.turns)
        return ScanEnhance.apply(out, page.filter, page.brightness, page.contrast)
    }

    suspend fun previewBitmap(page: ScanPage) = withContext(Dispatchers.Default) { process(page, 1_500_000)?.toBitmap() }

    fun exportPdf() {
        val st = _state.value
        if (st.pages.isEmpty() || st.phase !is Phase.Idle) return
        job = viewModelScope.launch {
            _state.update { it.copy(phase = Phase.Working(ProgressInfo("Preparing pages"))) }
            try {
                val sink = ProgressSink { info -> _state.update { s -> s.copy(phase = Phase.Working(info)) } }
                val result = withContext(Dispatchers.IO) {
                    val scope = this
                    val token = CancellationToken { !scope.isActive }
                    val outDir = engine.temp.newOutputDir()
                    val files = st.pages.mapIndexed { i, p ->
                        if (token.isCancelled()) throw OperationCancelledException()
                        sink.report(ProgressInfo("Straightening and enhancing", i.toFloat() / st.pages.size, i + 1, st.pages.size))
                        val img = process(p, MAX_PIXELS) ?: throw IllegalStateException("A page could not be read")
                        File(dir, "export_$i.jpg").also { it.writeBytes(engine.codec.encodeJpeg(img, 90)) }
                    }
                    val stamp = java.text.SimpleDateFormat("yyyyMMdd_HHmm", java.util.Locale.US).format(java.util.Date())
                    val plain = engine.imagesToPdf.convert(files, ImagesToPdfOptions(PageSizeOption.A4, OrientationOption.AUTO, 0f, FitOption.FIT, ImageQuality.ORIGINAL), outDir, "Scan_$stamp", sink, token)
                    if (!st.ocr) plain else {
                        engine.ocrSettings.languages = st.ocrLangs
                        val ocrDir = engine.temp.newOutputDir()
                        val searchable = engine.ocr.makeSearchable(plain.outputs.single().file, null, null, false, OcrLanguages.label(st.ocrLangs), ocrDir, "Scan_$stamp", sink, token)
                        plain.outputs.forEach { it.file.delete() }
                        OperationResult(searchable.outputs, plain.notes + searchable.notes)
                    }
                }
                _state.update { it.copy(phase = Phase.Done(result)) }
            } catch (e: CancellationException) { _state.update { it.copy(phase = Phase.Idle) }; throw e }
            catch (e: OperationCancelledException) { _state.update { it.copy(phase = Phase.Idle) } }
            catch (t: Throwable) {
                Log.e(TAG, "Scan export failed", t)
                _state.update { it.copy(phase = Phase.Failed(ErrorMapper.map(t))) }
            }
        }
    }

    fun cancel() { job?.cancel() }
    fun backToEditing() = _state.update { it.copy(phase = Phase.Idle) }
    fun dismissError() = _state.update { it.copy(phase = Phase.Idle) }
    fun startOver() { job?.cancel(); _state.value = ScanUiState() }

    fun saveTo(file: File, destination: Uri) {
        viewModelScope.launch(Dispatchers.IO) { _messages.trySend(if (OutputSaver.saveFile(getApplication<Application>().contentResolver, file, destination)) "Saved ${file.name}" else "Could not save the file.") }
    }

    private companion object { const val TAG = "PDFStudio"; const val MAX_PIXELS = 8_000_000 }
}
