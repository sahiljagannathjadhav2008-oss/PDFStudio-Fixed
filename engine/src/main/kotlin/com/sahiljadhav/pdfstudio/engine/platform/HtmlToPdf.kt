package com.sahiljadhav.pdfstudio.engine.platform

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.print.PdfPrintHelper
import android.print.PrintAttributes
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import com.sahiljadhav.pdfstudio.engine.core.UserFacingException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.roundToInt

/**
 * Offline HTML to PDF through the system WebView's print pipeline (Chromium). Text stays real text with embedded fonts, and
 * Devanagari is shaped by the engine's text stack. JavaScript and network access are disabled; only inline content (data: URIs) loads.
 *
 * It can never wait forever: loading and printing each have a watchdog, a crashed web-render process ends the job, and every failure
 * names the stage that failed ("loading", "page layout", "writing") so the cause can be read from the error details.
 */
class HtmlToPdf(private val context: Context) {
    suspend fun render(html: String, pageWidthPt: Float, pageHeightPt: Float, marginsPt: FloatArray, out: File, onStage: (String) -> Unit = {}) {
        withContext(Dispatchers.Main) {
            suspendCancellableCoroutine<Unit> { cont ->
                val handler = Handler(Looper.getMainLooper())
                var web: WebView? = null
                var finished = false
                fun finish(err: Throwable?) {
                    if (finished) return
                    finished = true
                    handler.removeCallbacksAndMessages(null)
                    web?.let { w -> runCatching { w.stopLoading() }; runCatching { w.destroy() } }
                    web = null
                    if (err != null) runCatching { out.delete() }
                    if (cont.isActive) { if (err == null) cont.resume(Unit) else cont.resumeWithException(err) }
                }
                cont.invokeOnCancellation { handler.post { finish(null) } }
                try {
                    val w = WebView(context.applicationContext)
                    web = w
                    w.settings.apply {
                        javaScriptEnabled = false
                        allowFileAccess = false
                        allowContentAccess = false
                        blockNetworkLoads = true
                        textZoom = 100
                    }
                    val wPx = (pageWidthPt * 96f / 72f).roundToInt().coerceAtLeast(100)
                    val hPx = (pageHeightPt * 96f / 72f).roundToInt().coerceAtLeast(100)
                    w.measure(android.view.View.MeasureSpec.makeMeasureSpec(wPx, android.view.View.MeasureSpec.EXACTLY), android.view.View.MeasureSpec.makeMeasureSpec(hPx, android.view.View.MeasureSpec.EXACTLY))
                    w.layout(0, 0, wPx, hPx)
                    var started = false
                    w.webViewClient = object : WebViewClient() {
                        override fun onPageFinished(view: WebView, url: String?) {
                            if (started || finished) return
                            started = true
                            handler.removeCallbacksAndMessages(null)
                            onStage("Preparing pages")
                            handler.postDelayed({
                                try {
                                    handler.postDelayed({ finish(UserFacingException("The page layout/writing stage did not finish within ${PRINT_TIMEOUT_MS / 1000} s (print engine did not answer).")) }, PRINT_TIMEOUT_MS)
                                    print(view, pageWidthPt, pageHeightPt, marginsPt, out, onStage) { err -> handler.post { finish(err) } }
                                } catch (t: Throwable) {
                                    finish(UserFacingException("The print engine could not be started (${t.javaClass.simpleName}).", t))
                                }
                            }, 300)
                        }

                        override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                            if (request.isForMainFrame && !finished) finish(UserFacingException("The web engine could not load the document (error ${error.errorCode}).")) 
                        }

                        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                            finish(UserFacingException(if (detail.didCrash()) "The system web engine crashed while laying out the document." else "The system web engine was stopped by Android (low memory)."))
                            return true
                        }
                    }
                    onStage("Loading document")
                    handler.postDelayed({ finish(UserFacingException("The web engine did not finish loading the document within ${LOAD_TIMEOUT_MS / 1000} s.")) }, LOAD_TIMEOUT_MS)
                    w.loadDataWithBaseURL("about:blank", html, "text/html", "UTF-8", null)
                } catch (t: Throwable) {
                    finish(UserFacingException("The Android System WebView is not available or could not start (${t.javaClass.simpleName}). Update \"Android System WebView\" in Play Store and try again.", t))
                }
            }
        }
    }

    private fun mils(pt: Float) = (pt * 1000f / 72f).roundToInt()

    private fun print(web: WebView, w: Float, h: Float, m: FloatArray, out: File, onStage: (String) -> Unit, done: (Throwable?) -> Unit) {
        val portrait = PrintAttributes.MediaSize("PDFSTUDIO", "PDF Studio", mils(minOf(w, h)), mils(maxOf(w, h)))
        val media = if (w > h) portrait.asLandscape() else portrait
        val attrs = PrintAttributes.Builder()
            .setMediaSize(media)
            .setResolution(PrintAttributes.Resolution("pdf", "pdf", 300, 300))
            .setMinMargins(PrintAttributes.Margins(mils(m[0]), mils(m[1]), mils(m[2]), mils(m[3])))
            .build()
        PdfPrintHelper.print(web.createPrintDocumentAdapter("document"), attrs, out, { onStage(it) }, done)
    }

    private companion object {
        const val LOAD_TIMEOUT_MS = 30_000L
        const val PRINT_TIMEOUT_MS = 120_000L
    }
}
