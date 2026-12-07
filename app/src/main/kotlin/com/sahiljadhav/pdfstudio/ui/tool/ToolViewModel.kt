package com.sahiljadhav.pdfstudio.ui.tool

import android.app.Application
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.ExifInterface
import android.net.Uri
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import com.sahiljadhav.pdfstudio.engine.PdfEngine
import com.sahiljadhav.pdfstudio.engine.api.CompressionLevel
import com.sahiljadhav.pdfstudio.engine.api.PdfALevel
import com.sahiljadhav.pdfstudio.engine.api.RenderSession
import com.sahiljadhav.pdfstudio.engine.core.CancellationToken
import com.sahiljadhav.pdfstudio.engine.core.ErrorMapper
import com.sahiljadhav.pdfstudio.engine.core.FileNames
import com.sahiljadhav.pdfstudio.engine.core.OperationCancelledException
import com.sahiljadhav.pdfstudio.engine.core.OperationResult
import com.sahiljadhav.pdfstudio.engine.core.PageRange
import com.sahiljadhav.pdfstudio.engine.core.PageRangeParser
import com.sahiljadhav.pdfstudio.engine.core.PageRef
import com.sahiljadhav.pdfstudio.engine.core.PdfPasswordException
import com.sahiljadhav.pdfstudio.engine.core.ProgressInfo
import com.sahiljadhav.pdfstudio.engine.core.ProgressSink
import com.sahiljadhav.pdfstudio.engine.core.RangeParseResult
import com.sahiljadhav.pdfstudio.engine.core.SourceFile
import com.sahiljadhav.pdfstudio.engine.core.SplitPlanner
import com.sahiljadhav.pdfstudio.engine.core.SplitSpec
import com.sahiljadhav.pdfstudio.engine.core.UserMessage
import com.sahiljadhav.pdfstudio.engine.core.normalizeRotation
import com.sahiljadhav.pdfstudio.engine.doctor.HealthReport
import com.sahiljadhav.pdfstudio.engine.features.CropOptions
import com.sahiljadhav.pdfstudio.engine.features.CropSpec
import com.sahiljadhav.pdfstudio.engine.features.EditOp
import com.sahiljadhav.pdfstudio.engine.features.FormScan
import com.sahiljadhav.pdfstudio.engine.features.FitOption
import com.sahiljadhav.pdfstudio.engine.features.HAlign
import com.sahiljadhav.pdfstudio.engine.features.ImagesToPdfOptions
import com.sahiljadhav.pdfstudio.engine.features.NRect
import com.sahiljadhav.pdfstudio.engine.features.NumberFont
import com.sahiljadhav.pdfstudio.engine.features.Numerals
import com.sahiljadhav.pdfstudio.engine.features.OrientationOption
import com.sahiljadhav.pdfstudio.engine.features.PageNumberOptions
import com.sahiljadhav.pdfstudio.engine.features.PageSizeOption
import com.sahiljadhav.pdfstudio.engine.features.PptMode
import com.sahiljadhav.pdfstudio.engine.features.RedactionMode
import com.sahiljadhav.pdfstudio.engine.features.VPos
import com.sahiljadhav.pdfstudio.engine.features.WatermarkContent
import com.sahiljadhav.pdfstudio.engine.features.WatermarkOptions
import com.sahiljadhav.pdfstudio.engine.features.WatermarkPosition
import com.sahiljadhav.pdfstudio.engine.platform.ImageFormat
import com.sahiljadhav.pdfstudio.engine.platform.OcrLanguages
import com.sahiljadhav.pdfstudio.engine.platform.OfficeKind
import com.sahiljadhav.pdfstudio.engine.pdfutil.ImageQuality
import com.sahiljadhav.pdfstudio.engine.render.ThumbnailCache
import com.sahiljadhav.pdfstudio.pdfEngine
import com.sahiljadhav.pdfstudio.util.OutputSaver
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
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
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.roundToInt

enum class SourceKind { PDF, IMAGE, OTHER }

data class SourceUi(val id: Int, val name: String, val file: File, val pageCount: Int, val sizeBytes: Long, val wasDecrypted: Boolean, val kind: SourceKind = SourceKind.PDF)

/** One page in the working list. [rotation] is the extra rotation applied by the user (0/90/180/270). */
data class PageItem(val uid: Long, val sourceId: Int, val pageIndex: Int, val rotation: Int = 0)

enum class SplitModeUi { RANGES, EVERY_PAGE, EVERY_N }

sealed interface Phase {
    data object Idle : Phase
    data class Importing(val name: String, val fraction: Float?) : Phase
    data class Working(val info: ProgressInfo) : Phase
    data class Done(val result: OperationResult) : Phase
    data class Failed(val message: UserMessage) : Phase
}

data class PasswordRequest(val fileName: String, val wrong: Boolean)

sealed interface SplitPlanResult {
    data class Ok(val ranges: List<PageRange>) : SplitPlanResult
    data class Invalid(val message: String) : SplitPlanResult
}

data class ToolUiState(
    val sources: List<SourceUi> = emptyList(),
    val pages: List<PageItem> = emptyList(),
    val selected: Set<Long> = emptySet(),
    val splitMode: SplitModeUi = SplitModeUi.RANGES,
    val rangeText: String = "",
    val everyN: String = "2",
    val phase: Phase = Phase.Idle,
    val passwordRequest: PasswordRequest? = null,
    val notices: List<String> = emptyList(),
    /** Free-form option values for the Round 2-4 tools (string keys/values, parsed where used). */
    val opts: Map<String, String> = emptyMap(),
    val health: HealthReport? = null,
    val formScan: FormScan? = null,
    val formValues: Map<String, String> = emptyMap(),
    val editOps: List<EditOp> = emptyList(),
    val cropRect: NRect = NRect(0.05f, 0.05f, 0.95f, 0.95f),
    val extraImage: SourceUi? = null,
    val currentPage: Int = 0,
) {
    fun opt(key: String, default: String) = opts[key] ?: default
    fun optF(key: String, default: Float) = opts[key]?.toFloatOrNull() ?: default
    fun optB(key: String, default: Boolean) = opts[key]?.let { it == "1" } ?: default

    fun splitPlan(): SplitPlanResult {
        val src = sources.firstOrNull() ?: return SplitPlanResult.Invalid("Select a PDF first.")
        return when (splitMode) {
            SplitModeUi.RANGES -> when (val r = PageRangeParser.parse(rangeText, src.pageCount)) {
                is RangeParseResult.Success -> SplitPlanResult.Ok(SplitPlanner.plan(SplitSpec.Ranges(r.ranges), src.pageCount))
                is RangeParseResult.Error -> SplitPlanResult.Invalid(r.message)
            }
            SplitModeUi.EVERY_PAGE -> SplitPlanResult.Ok(SplitPlanner.plan(SplitSpec.EveryPage, src.pageCount))
            SplitModeUi.EVERY_N -> {
                val n = everyN.trim().toIntOrNull()
                if (n == null || n < 1) SplitPlanResult.Invalid("Enter a number of pages (1 or more).")
                else SplitPlanResult.Ok(SplitPlanner.plan(SplitSpec.EveryN(n), src.pageCount))
            }
        }
    }
}

class ToolViewModel(app: Application, handle: SavedStateHandle) : AndroidViewModel(app) {
    val tool: Tool = Tool.fromId(handle.get<String>("toolId"))
    private val engine: PdfEngine = app.pdfEngine

    private val _state = MutableStateFlow(ToolUiState())
    val state: StateFlow<ToolUiState> = _state.asStateFlow()

    private val _messages = Channel<String>(Channel.BUFFERED)
    val messages = _messages.receiveAsFlow()

    private var nextSourceId = 0
    private var nextUid = 0L
    private var job: Job? = null
    private var sessionDir: File? = null
    private var pwDeferred: CompletableDeferred<String?>? = null

    private val cache = ThumbnailCache(ThumbnailCache.defaultMaxBytes())
    private val sessions = HashMap<Int, RenderSession>()
    private val sessionLock = Mutex()
    private val thumbGate = Semaphore(2)

    // ------------------------------------------------------------------ importing

    fun onFilesPicked(uris: List<Uri>) {
        if (uris.isEmpty() || _state.value.phase !is Phase.Idle) return
        job = viewModelScope.launch {
            _state.update { it.copy(notices = emptyList()) }
            try {
                for (uri in uris) importOne(uri, extra = false)
                afterImport()
                _state.update { it.copy(phase = Phase.Idle, passwordRequest = null) }
            } catch (e: CancellationException) {
                _state.update { it.copy(phase = Phase.Idle, passwordRequest = null) }
                throw e
            } catch (e: OperationCancelledException) {
                _state.update { it.copy(phase = Phase.Idle, passwordRequest = null) }
            }
        }
    }

    /** Secondary picker (watermark image). */
    fun onExtraImagePicked(uri: Uri) {
        if (_state.value.phase !is Phase.Idle) return
        job = viewModelScope.launch {
            try { importOne(uri, extra = true) } catch (e: CancellationException) { throw e } catch (e: OperationCancelledException) { }
            _state.update { it.copy(phase = Phase.Idle) }
        }
    }

    private suspend fun afterImport() {
        val st = _state.value
        val src = st.sources.firstOrNull() ?: return
        if (tool == Tool.FORMS && st.formScan == null) {
            runCatching { withContext(Dispatchers.IO) { engine.forms.scan(src.file, null) } }
                .onSuccess { scan -> _state.update { it.copy(formScan = scan, formValues = scan.fields.filter { f -> !f.readOnly && f.type != "button" && f.type != "signature" }.associate { f -> f.name to (f.value ?: "") }) } }
                .onFailure { notice(ErrorMapper.map(it).message) }
        }
    }

    private suspend fun importOne(uri: Uri, extra: Boolean) {
        val dir = sessionDir ?: engine.temp.newSessionDir().also { sessionDir = it }
        val name = withContext(Dispatchers.IO) { engine.importer.displayName(uri) }
        _state.update { it.copy(phase = Phase.Importing(name, null)) }
        var copied: File? = null
        try {
            val imported = withContext(Dispatchers.IO) {
                val scope = this
                engine.importer.copyToTemp(
                    uri, dir,
                    ProgressSink { info -> _state.update { it.copy(phase = Phase.Importing(name, info.fraction)) } },
                    CancellationToken { !scope.isActive },
                )
            }
            copied = imported.file
            if (extra || tool.input == InputKind.IMAGES) {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(imported.file.absolutePath, bounds)
                if (bounds.outWidth <= 0) { notice("$name: this is not an image the device can read."); return }
                val id = nextSourceId++
                val src = SourceUi(id, imported.displayName, imported.file, 1, imported.file.length(), false, SourceKind.IMAGE)
                copied = null
                _state.update { st -> if (extra) st.copy(extraImage = src) else st.copy(sources = st.sources + src) }
                return
            }
            if (!tool.needsPdfPreparation) {
                val id = nextSourceId++
                copied = null
                _state.update { st -> st.copy(sources = listOf(SourceUi(id, imported.displayName, imported.file, 0, imported.file.length(), false, SourceKind.OTHER))) }
                return
            }
            var password: String? = null
            while (true) {
                try {
                    val prepared = withContext(Dispatchers.IO) { engine.sourcePreparer.prepare(imported.file, password) }
                    addPdfSource(imported.displayName, prepared.file, prepared.summary.pageCount, prepared.wasDecrypted)
                    copied = null
                    return
                } catch (e: PdfPasswordException) {
                    val pw = askPassword(imported.displayName, e.wrongPassword)
                    if (pw == null) { notice("${imported.displayName}: skipped (password not provided)."); return }
                    password = pw
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: OperationCancelledException) {
            throw e
        } catch (t: Throwable) {
            Log.e(TAG, "Import failed for $name", t)
            val m = ErrorMapper.map(t)
            notice("$name: ${m.title}. ${m.message}")
        } finally {
            copied?.let { engine.temp.deleteQuietly(it) }
        }
    }

    private suspend fun askPassword(fileName: String, wrong: Boolean): String? {
        val d = CompletableDeferred<String?>()
        pwDeferred = d
        _state.update { it.copy(passwordRequest = PasswordRequest(fileName, wrong)) }
        return d.await()
    }

    fun submitPassword(password: String?) {
        _state.update { it.copy(passwordRequest = null) }
        pwDeferred?.complete(password?.takeIf { it.isNotEmpty() })
        pwDeferred = null
    }

    private fun notice(text: String) = _state.update { it.copy(notices = it.notices + text) }

    private fun addPdfSource(name: String, file: File, pageCount: Int, wasDecrypted: Boolean) {
        val id = nextSourceId++
        val src = SourceUi(id, name, file, pageCount, file.length(), wasDecrypted)
        val newPages = (0 until pageCount).map { PageItem(nextUid++, id, it) }
        val keepOld = tool.multiFile || tool == Tool.ORGANIZE
        if (!keepOld) _state.value.sources.forEach { closeSession(it.id) }
        _state.update { st ->
            when {
                tool == Tool.MERGE -> st.copy(sources = st.sources + src)
                tool == Tool.ORGANIZE -> st.copy(sources = st.sources + src, pages = st.pages + newPages)
                tool.usesPageGrid -> st.copy(sources = listOf(src), pages = newPages, selected = emptySet())
                else -> st.copy(sources = listOf(src), pages = emptyList(), rangeText = "", health = null, formScan = null, formValues = emptyMap(), editOps = emptyList(), currentPage = 0)
            }
        }
    }

    // ------------------------------------------------------------------ editing state

    fun removeSource(id: Int) {
        closeSession(id)
        _state.update { st -> st.copy(sources = st.sources.filter { it.id != id }, pages = st.pages.filter { it.sourceId != id }) }
    }

    fun moveSource(from: Int, to: Int) = _state.update { st ->
        if (from !in st.sources.indices || to !in st.sources.indices || from == to) st
        else st.copy(sources = st.sources.toMutableList().also { it.add(to, it.removeAt(from)) })
    }

    fun movePage(from: Int, to: Int) = _state.update { st ->
        if (from !in st.pages.indices || to !in st.pages.indices || from == to) st
        else st.copy(pages = st.pages.toMutableList().also { it.add(to, it.removeAt(from)) })
    }

    fun toggleSelect(uid: Long) = _state.update { st -> st.copy(selected = if (uid in st.selected) st.selected - uid else st.selected + uid) }
    fun selectAll() = _state.update { st -> st.copy(selected = st.pages.map { it.uid }.toSet()) }
    fun clearSelection() = _state.update { it.copy(selected = emptySet()) }

    fun rotateSelected(delta: Int) = _state.update { st ->
        val targets = if (st.selected.isEmpty() && tool == Tool.ROTATE) st.pages.map { it.uid }.toSet() else st.selected
        st.copy(pages = st.pages.map { if (it.uid in targets) it.copy(rotation = normalizeRotation(it.rotation + delta)) else it })
    }

    fun deleteSelected() = _state.update { st -> st.copy(pages = st.pages.filter { it.uid !in st.selected }, selected = emptySet()) }

    fun duplicateSelected() = _state.update { st ->
        val out = ArrayList<PageItem>(st.pages.size + st.selected.size)
        for (p in st.pages) { out.add(p); if (p.uid in st.selected) out.add(p.copy(uid = nextUid++)) }
        st.copy(pages = out)
    }

    fun moveSelected(delta: Int) = _state.update { st ->
        val l = st.pages.toMutableList(); val sel = st.selected
        if (delta < 0) { for (i in 1 until l.size) if (l[i].uid in sel && l[i - 1].uid !in sel) java.util.Collections.swap(l, i, i - 1) }
        else { for (i in l.size - 2 downTo 0) if (l[i].uid in sel && l[i + 1].uid !in sel) java.util.Collections.swap(l, i, i + 1) }
        st.copy(pages = l)
    }

    fun setSplitMode(mode: SplitModeUi) = _state.update { it.copy(splitMode = mode) }
    fun setRangeText(text: String) = _state.update { it.copy(rangeText = text) }
    fun setEveryN(text: String) = _state.update { it.copy(everyN = text.filter { c -> c.isDigit() }.take(5)) }

    fun setOpt(key: String, value: String) = _state.update { it.copy(opts = it.opts + (key to value)) }
    fun setOptB(key: String, value: Boolean) = setOpt(key, if (value) "1" else "0")
    fun setCropRect(r: NRect) = _state.update { it.copy(cropRect = r) }
    fun setCurrentPage(i: Int) = _state.update { st -> st.copy(currentPage = i.coerceIn(0, ((st.sources.firstOrNull()?.pageCount ?: 1) - 1).coerceAtLeast(0))) }
    fun addEditOp(op: EditOp) = _state.update { it.copy(editOps = it.editOps + op) }
    fun undoEditOp() = _state.update { it.copy(editOps = it.editOps.dropLast(1)) }
    fun setFormValue(name: String, value: String) = _state.update { it.copy(formValues = it.formValues + (name to value)) }
    fun clearExtraImage() = _state.update { it.copy(extraImage = null) }

    // ------------------------------------------------------------------ running

    private fun fail(t: Throwable) {
        Log.e(TAG, "Operation failed", t)
        val m = if (t is IllegalArgumentException && t.message != null && t !is NumberFormatException) UserMessage("Check your settings", t.message!!, t.toString()) else ErrorMapper.map(t)
        _state.update { it.copy(phase = Phase.Failed(m)) }
    }

    fun execute(selectedOnly: Boolean = false) {
        val st = _state.value
        if (st.phase !is Phase.Idle) return
        if ((tool == Tool.DOCTOR || tool == Tool.REPAIR) && st.health == null) { runHealthCheck(); return }
        job = viewModelScope.launch {
            _state.update { it.copy(phase = Phase.Working(ProgressInfo("Preparing"))) }
            try {
                val sink = ProgressSink { info -> _state.update { s -> s.copy(phase = Phase.Working(info)) } }
                val result = if (tool.isOfficeToPdf) runOffice(st, sink) else withContext(Dispatchers.IO) {
                    val scope = this
                    runTool(st, selectedOnly, sink, CancellationToken { !scope.isActive })
                }
                _state.update { it.copy(phase = Phase.Done(result)) }
            } catch (e: CancellationException) {
                _state.update { it.copy(phase = Phase.Idle) }
                throw e
            } catch (e: OperationCancelledException) {
                _state.update { it.copy(phase = Phase.Idle) }
            } catch (t: Throwable) {
                fail(t)
            }
        }
    }

    fun runHealthCheck() {
        val st = _state.value
        val src = st.sources.firstOrNull() ?: return
        if (st.phase !is Phase.Idle) return
        job = viewModelScope.launch {
            _state.update { it.copy(phase = Phase.Working(ProgressInfo("Checking the PDF"))) }
            try {
                val report = withContext(Dispatchers.IO) {
                    val scope = this
                    engine.doctor.healthCheck(src.file, null, ProgressSink { info -> _state.update { s -> s.copy(phase = Phase.Working(info)) } }, CancellationToken { !scope.isActive })
                }
                _state.update { it.copy(health = report, phase = Phase.Idle) }
            } catch (e: CancellationException) { _state.update { it.copy(phase = Phase.Idle) }; throw e }
            catch (e: OperationCancelledException) { _state.update { it.copy(phase = Phase.Idle) } }
            catch (t: Throwable) { fail(t) }
        }
    }

    private suspend fun runOffice(st: ToolUiState, sink: ProgressSink): OperationResult {
        val src = st.sources.first()
        val kind = when (tool) { Tool.WORD_TO_PDF -> OfficeKind.WORD; Tool.PPT_TO_PDF -> OfficeKind.POWERPOINT; Tool.EXCEL_TO_PDF -> OfficeKind.EXCEL; else -> OfficeKind.HTML }
        val outDir = engine.temp.newOutputDir()
        return engine.officeToPdf.convert(src.file, kind, src.name, outDir, sink)
    }

    private fun pagesOpt(st: ToolUiState): String? = st.opt("pages", "").takeIf { it.isNotBlank() }

    private fun runTool(st: ToolUiState, selectedOnly: Boolean, sink: ProgressSink, token: CancellationToken): OperationResult {
        val outDir = engine.temp.newOutputDir()
        val first = st.sources.first()
        val base = FileNames.baseName(first.name)
        val ops = engine.operations
        val chosen = st.pages.filter { it.uid in st.selected }
        val result: OperationResult = when (tool) {
            Tool.MERGE -> ops.merge(st.sources.map { it.file }, outDir, "merged", sink, token)
            Tool.SPLIT -> {
                val plan = st.splitPlan()
                require(plan is SplitPlanResult.Ok) { "Invalid split settings" }
                ops.split(first.file, plan.ranges, outDir, base, sink, token)
            }
            Tool.REMOVE_PAGES -> ops.removePages(first.file, chosen.map { it.pageIndex }.toSet(), outDir, base, sink, token)
            Tool.EXTRACT_PAGES -> ops.extractPages(first.file, chosen.map { it.pageIndex }, outDir, base, sink, token)
            Tool.ORGANIZE -> {
                val pages = if (selectedOnly) chosen else st.pages
                ops.organize(st.sources.map { SourceFile(it.id, it.file) }, pages.map { PageRef(it.sourceId, it.pageIndex, it.rotation) }, outDir, base, sink, token)
            }
            Tool.ROTATE -> ops.rotate(first.file, st.pages.filter { it.rotation != 0 }.associate { it.pageIndex to it.rotation }, outDir, base, sink, token)
            Tool.SCAN -> throw IllegalStateException("Scan has its own screen")

            Tool.COMPRESS -> {
                val level = when (st.opt("level", "recommended")) { "extreme" -> CompressionLevel.EXTREME; "high" -> CompressionLevel.HIGH_QUALITY; else -> CompressionLevel.RECOMMENDED }
                val o = engine.optimize.compress(first.file, level, outDir, base, sink, token)
                o.result
            }
            Tool.REPAIR, Tool.DOCTOR -> {
                val r = engine.doctor.repair(first.file, outDir, base, sink, token)
                val notes = listOf(r.repair.userMessage) + r.repair.actions
                r.result?.let { OperationResult(it.outputs, notes + it.notes) } ?: OperationResult(emptyList(), notes)
            }
            Tool.OCR -> {
                val langs = st.opt("langs", "eng")
                engine.ocrSettings.languages = langs
                engine.ocr.makeSearchable(first.file, null, pagesOpt(st), st.optB("skipText", true), OcrLanguages.label(langs), outDir, base, sink, token)
            }

            Tool.JPG_TO_PDF -> {
                val size = when (st.opt("pageSize", "A4")) { "Letter" -> PageSizeOption.LETTER; "Original" -> PageSizeOption.ORIGINAL; else -> PageSizeOption.A4 }
                val orient = when (st.opt("orientation", "auto")) { "portrait" -> OrientationOption.PORTRAIT; "landscape" -> OrientationOption.LANDSCAPE; else -> OrientationOption.AUTO }
                val quality = when (st.opt("quality", "original")) { "high" -> ImageQuality.HIGH; "medium" -> ImageQuality.MEDIUM; else -> ImageQuality.ORIGINAL }
                val opts = ImagesToPdfOptions(size, orient, st.optF("margin", 0f), if (st.opt("fit", "fit") == "fill") FitOption.FILL else FitOption.FIT, quality)
                engine.imagesToPdf.convert(st.sources.map { it.file }, opts, outDir, base.ifBlank { "images" }, sink, token)
            }
            Tool.WORD_TO_PDF, Tool.PPT_TO_PDF, Tool.EXCEL_TO_PDF, Tool.HTML_TO_PDF -> throw IllegalStateException("handled by runOffice")

            Tool.PDF_TO_JPG -> engine.pdfToImages.convert(first.file, pagesOpt(st), st.optF("dpi", 150f).roundToInt(), if (st.opt("format", "jpg") == "png") ImageFormat.PNG else ImageFormat.JPG, st.optF("jpgQuality", 85f).roundToInt(), outDir, base, sink, token)
            Tool.PDF_TO_WORD -> { engine.ocrSettings.languages = st.opt("langs", "eng"); engine.toOffice.toWord(first.file, null, pagesOpt(st), outDir, base, sink, token) }
            Tool.PDF_TO_EXCEL -> { engine.ocrSettings.languages = st.opt("langs", "eng"); engine.toOffice.toExcel(first.file, null, pagesOpt(st), outDir, base, sink, token) }
            Tool.PDF_TO_PPT -> { engine.ocrSettings.languages = st.opt("langs", "eng"); engine.toOffice.toPowerPoint(first.file, null, pagesOpt(st), if (st.opt("pptMode", "editable") == "image") PptMode.PAGE_IMAGE else PptMode.EDITABLE, outDir, base, sink, token) }
            Tool.PDF_TO_PDFA -> engine.pdfa.convert(first.file, null, if (st.opt("pdfa", "1b") == "2b") PdfALevel.PDFA_2B else PdfALevel.PDFA_1B, outDir, base, sink, token)

            Tool.PAGE_NUMBERS -> {
                val h = when (st.opt("h", "center")) { "left" -> HAlign.LEFT; "right" -> HAlign.RIGHT; else -> HAlign.CENTER }
                val v = if (st.opt("v", "bottom") == "top") VPos.TOP else VPos.BOTTOM
                val font = when (st.opt("font", "helvetica")) { "times" -> NumberFont.TIMES; "courier" -> NumberFont.COURIER; else -> NumberFont.HELVETICA }
                val o = PageNumberOptions(v, h, st.opt("start", "1").toIntOrNull() ?: 1, st.opt("prefix", ""), st.opt("suffix", ""), font, st.optF("size", 11f), st.optF("margin", 28f), pagesOpt(st), if (st.opt("numerals", "latin") == "devanagari") Numerals.DEVANAGARI else Numerals.LATIN)
                engine.stamps.pageNumbers(first.file, o, outDir, base, sink, token)
            }
            Tool.WATERMARK -> {
                val color = (st.opt("color", "808080").toIntOrNull(16) ?: 0x808080)
                val content: WatermarkContent = if (st.opt("wmType", "text") == "image") {
                    val img = st.extraImage ?: throw IllegalArgumentException("Choose an image for the watermark first.")
                    WatermarkContent.Image(img.file.readBytes(), st.optF("imgWidth", 0.4f))
                } else {
                    val t = st.opt("wmText", "CONFIDENTIAL")
                    require(t.isNotBlank()) { "Enter the watermark text." }
                    WatermarkContent.Text(t, st.optF("fontSize", 64f), color, true)
                }
                val pos = when (st.opt("position", "center")) {
                    "tl" -> WatermarkPosition.TOP_LEFT; "tc" -> WatermarkPosition.TOP_CENTER; "tr" -> WatermarkPosition.TOP_RIGHT
                    "ml" -> WatermarkPosition.MIDDLE_LEFT; "mr" -> WatermarkPosition.MIDDLE_RIGHT
                    "bl" -> WatermarkPosition.BOTTOM_LEFT; "bc" -> WatermarkPosition.BOTTOM_CENTER; "br" -> WatermarkPosition.BOTTOM_RIGHT
                    "tiled" -> WatermarkPosition.TILED; else -> WatermarkPosition.CENTER
                }
                engine.stamps.watermark(first.file, WatermarkOptions(content, st.optF("opacity", 0.3f), st.optF("rotation", 45f), pos, pagesOpt(st), st.optB("behind", false)), outDir, base, sink, token)
            }
            Tool.CROP -> {
                val spec: CropSpec = when (st.opt("cropMode", "free")) {
                    "a4" -> CropSpec.Aspect(210f, 297f)
                    "margins" -> st.optF("cropMargin", 36f).let { CropSpec.Margins(it, it, it, it) }
                    else -> st.cropRect.let { CropSpec.Fractions(it.left, it.top, it.right, it.bottom) }
                }
                engine.stamps.crop(first.file, CropOptions(spec, pagesOpt(st)), outDir, base, sink, token)
            }
            Tool.EDIT_PDF -> engine.edits.apply(first.file, st.editOps, 150f, outDir, base, sink, token)
            Tool.FORMS -> engine.forms.fill(first.file, null, st.formValues.filter { it.value.isNotEmpty() || st.formScan?.fields?.firstOrNull { f -> f.name == it.key }?.type == "checkbox" }, st.optB("flatten", false), outDir, base, sink, token)
        }
        return if (st.sources.any { it.wasDecrypted }) result.copy(notes = result.notes + "Password-protected input was unlocked for processing; the new file is not encrypted.") else result
    }

    fun cancel() {
        job?.cancel()
        pwDeferred?.complete(null)
        pwDeferred = null
    }

    fun dismissError() = _state.update { it.copy(phase = Phase.Idle) }
    fun backToEditing() = _state.update { it.copy(phase = Phase.Idle) }

    fun startOver() {
        job?.cancel()
        sessions.keys.toList().forEach { closeSession(it) }
        cache.clear()
        _state.value = ToolUiState()
    }

    // ------------------------------------------------------------------ thumbnails & preview

    private suspend fun sessionFor(sourceId: Int): RenderSession? {
        val src = _state.value.sources.firstOrNull { it.id == sourceId && it.kind == SourceKind.PDF } ?: return null
        return sessionLock.withLock {
            sessions[sourceId] ?: withContext(Dispatchers.IO) { engine.renderer.open(src.file) }.also { sessions[sourceId] = it }
        }
    }

    private fun decodeImage(file: File, widthPx: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        if (bounds.outWidth <= 0) return null
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= widthPx) sample *= 2
        val bmp = BitmapFactory.decodeFile(file.absolutePath, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return null
        val rot = when (runCatching { ExifInterface(file.absolutePath).getAttributeInt(ExifInterface.TAG_ORIENTATION, 1) }.getOrDefault(1)) { 6 -> 90; 3 -> 180; 8 -> 270; else -> 0 }
        if (rot == 0) return bmp
        val m = android.graphics.Matrix().apply { postRotate(rot.toFloat()) }
        return Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
    }

    suspend fun thumbnail(sourceId: Int, pageIndex: Int, widthPx: Int): Bitmap? {
        val key = "$sourceId:$pageIndex:$widthPx"
        cache.get(key)?.let { return it }
        return try {
            thumbGate.withPermit {
                cache.get(key) ?: run {
                    val src = _state.value.sources.firstOrNull { it.id == sourceId } ?: _state.value.extraImage?.takeIf { it.id == sourceId }
                    if (src?.kind == SourceKind.IMAGE) withContext(Dispatchers.IO) { decodeImage(src.file, widthPx) }
                    else sessionFor(sourceId)?.render(pageIndex, widthPx)
                }?.also { cache.put(key, it) }
            }
        } catch (e: CancellationException) { throw e } catch (t: Throwable) { Log.w(TAG, "Thumbnail failed for $sourceId/$pageIndex", t); null }
    }

    /** Large render for zoomable preview / editing canvases (not cached). */
    suspend fun previewBitmap(sourceId: Int, pageIndex: Int, widthPx: Int): Bitmap? = try {
        thumbGate.withPermit { sessionFor(sourceId)?.render(pageIndex, widthPx) }
    } catch (e: CancellationException) { throw e } catch (t: Throwable) { null }

    /** Width of a page in PDF points, used to draw an accurate text preview in the editor. */
    suspend fun pageWidthPt(sourceId: Int, pageIndex: Int): Float? = try { sessionFor(sourceId)?.pageSize(pageIndex)?.widthPt } catch (e: CancellationException) { throw e } catch (t: Throwable) { null }

    private fun closeSession(sourceId: Int) { sessions.remove(sourceId)?.let { runCatching { it.close() } } }

    // ------------------------------------------------------------------ saving

    fun saveTo(file: File, destination: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            val ok = OutputSaver.saveFile(getApplication<Application>().contentResolver, file, destination)
            _messages.trySend(if (ok) "Saved ${file.name}" else "Could not save the file.")
        }
    }

    fun saveAllTo(files: List<File>, tree: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            val saved = OutputSaver.saveAll(getApplication<Application>().contentResolver, files, tree)
            _messages.trySend("Saved $saved of ${files.size} files")
        }
    }

    override fun onCleared() {
        job?.cancel()
        sessions.values.forEach { runCatching { it.close() } }
        sessions.clear()
        cache.clear()
    }

    private companion object { const val TAG = "PDFStudio" }
}
