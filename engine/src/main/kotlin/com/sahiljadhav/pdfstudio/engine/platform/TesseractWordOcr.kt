package com.sahiljadhav.pdfstudio.engine.platform

import android.content.Context
import com.googlecode.tesseract.android.TessBaseAPI
import com.sahiljadhav.pdfstudio.engine.api.PdfRenderingEngine
import com.sahiljadhav.pdfstudio.engine.core.UserFacingException
import com.sahiljadhav.pdfstudio.engine.features.OcrWord
import com.sahiljadhav.pdfstudio.engine.features.WordOcr
import kotlinx.coroutines.runBlocking
import java.io.File
import java.io.FileOutputStream

/** One selectable OCR language pack (Tesseract LSTM "fast" models, Apache-2.0). New packs: add `<code>.traineddata` to assets/tessdata and an entry here. */
data class OcrLang(val code: String, val label: String)

object OcrLanguages {
    val available = listOf(OcrLang("eng", "English"), OcrLang("hin", "Hindi"), OcrLang("mar", "Marathi"))
    fun label(codes: String) = codes.split('+').joinToString(" + ") { c -> available.firstOrNull { it.code == c }?.label ?: c }
}

/** Offline OCR through Tesseract4Android. A page is rendered at ~300 dpi, recognised word by word, and boxes are converted to page points. */
class TesseractWordOcr(private val context: Context, private val renderer: PdfRenderingEngine, private val languages: () -> String) : WordOcr {
    /**
     * Copies the bundled language packs to private storage. Never uses AssetManager.openFd(): `.traineddata` assets are compressed in the APK,
     * and openFd() then throws FileNotFoundException (which used to surface as a misleading "File not accessible" message).
     * A stamp file holding the app's last update time forces a re-copy after an app update.
     */
    private fun dataDir(): File {
        try {
            val root = File(context.filesDir, "tesseract")
            val tessdata = File(root, "tessdata").also { it.mkdirs() }
            val stamp = File(root, "tessdata.stamp")
            val current = runCatching { context.packageManager.getPackageInfo(context.packageName, 0).lastUpdateTime.toString() }.getOrDefault("0")
            val stale = !stamp.exists() || runCatching { stamp.readText() }.getOrDefault("") != current
            val names = context.assets.list("tessdata").orEmpty().filter { it.endsWith(".traineddata") }
            if (names.isEmpty()) throw UserFacingException("The OCR language data is missing from this build.")
            for (name in names) {
                val target = File(tessdata, name)
                if (!stale && target.exists() && target.length() > 0) continue
                val tmp = File(tessdata, "$name.tmp")
                context.assets.open("tessdata/$name").use { input -> FileOutputStream(tmp).use { input.copyTo(it, 64 * 1024) } }
                if (tmp.length() == 0L || !tmp.renameTo(target)) { tmp.delete(); throw UserFacingException("The OCR language data could not be prepared.") }
            }
            stamp.writeText(current)
            return root
        } catch (e: UserFacingException) {
            throw e
        } catch (e: Exception) {
            throw UserFacingException("The OCR language data could not be prepared (${e.javaClass.simpleName}).", e)
        }
    }

    override fun recognize(file: File, pageIndex: Int, pageWidthPt: Float, pageHeightPt: Float): List<OcrWord> {
        val lang = languages()
        val tess = TessBaseAPI()
        try {
            if (!tess.init(dataDir().absolutePath, lang)) throw IllegalStateException("The OCR language data for \"$lang\" could not be loaded.")
            tess.setPageSegMode(TessBaseAPI.PageSegMode.PSM_AUTO)
            renderer.open(file).use { session ->
                val widthPx = (pageWidthPt * 300f / 72f).coerceIn(600f, 3600f).toInt()
                val bmp = runBlocking { session.render(pageIndex, widthPx) }
                try {
                    tess.setImage(bmp)
                    tess.getUTF8Text() // runs the recognition
                    val iter = tess.resultIterator ?: return emptyList()
                    val sx = pageWidthPt / bmp.width.toFloat(); val sy = pageHeightPt / bmp.height.toFloat()
                    val out = ArrayList<OcrWord>()
                    iter.begin()
                    do {
                        val text = iter.getUTF8Text(TessBaseAPI.PageIteratorLevel.RIL_WORD)?.trim()
                        val conf = iter.confidence(TessBaseAPI.PageIteratorLevel.RIL_WORD)
                        val r = iter.getBoundingRect(TessBaseAPI.PageIteratorLevel.RIL_WORD)
                        if (!text.isNullOrEmpty() && conf >= 30f && r != null) out.add(OcrWord(text, r.left * sx, r.top * sy, (r.right - r.left) * sx, (r.bottom - r.top) * sy))
                    } while (iter.next(TessBaseAPI.PageIteratorLevel.RIL_WORD))
                    iter.delete()
                    return out
                } finally {
                    bmp.recycle()
                }
            }
        } finally {
            tess.recycle()
        }
    }

    fun stop() { /* a running recognition is cancelled by dropping the instance; engines are created per page */ }
}
