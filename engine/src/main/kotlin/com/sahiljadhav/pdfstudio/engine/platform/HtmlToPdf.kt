package com.sahiljadhav.pdfstudio.engine.platform

import android.content.Context
import android.print.PdfPrintHelper
import android.print.PrintAttributes
import android.webkit.WebView
import android.webkit.WebViewClient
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
 */
class HtmlToPdf(private val context: Context) {
    suspend fun render(html: String, pageWidthPt: Float, pageHeightPt: Float, marginsPt: FloatArray, out: File) {
        withContext(Dispatchers.Main) {
            suspendCancellableCoroutine<Unit> { cont ->
                val web = WebView(context.applicationContext)
                var started = false
                web.settings.apply {
                    javaScriptEnabled = false
                    allowFileAccess = false
                    allowContentAccess = false
                    blockNetworkLoads = true
                    textZoom = 100
                }
                val wPx = (pageWidthPt * 96f / 72f).roundToInt().coerceAtLeast(100)
                val hPx = (pageHeightPt * 96f / 72f).roundToInt().coerceAtLeast(100)
                web.measure(android.view.View.MeasureSpec.makeMeasureSpec(wPx, android.view.View.MeasureSpec.EXACTLY), android.view.View.MeasureSpec.makeMeasureSpec(hPx, android.view.View.MeasureSpec.EXACTLY))
                web.layout(0, 0, wPx, hPx)
                web.webViewClient = object : WebViewClient() {
                    override fun onPageFinished(view: WebView, url: String?) {
                        if (started) return
                        started = true
                        view.postDelayed({ print(view, pageWidthPt, pageHeightPt, marginsPt, out) { err ->
                            runCatching { view.destroy() }
                            if (cont.isActive) { if (err == null) cont.resume(Unit) else cont.resumeWithException(err) }
                        } }, 300)
                    }
                }
                cont.invokeOnCancellation { runCatching { web.stopLoading(); web.destroy() } }
                web.loadDataWithBaseURL("about:blank", html, "text/html", "UTF-8", null)
            }
        }
    }

    private fun mils(pt: Float) = (pt * 1000f / 72f).roundToInt()

    private fun print(web: WebView, w: Float, h: Float, m: FloatArray, out: File, done: (Throwable?) -> Unit) {
        val portrait = PrintAttributes.MediaSize("PDFSTUDIO", "PDF Studio", mils(minOf(w, h)), mils(maxOf(w, h)))
        val media = if (w > h) portrait.asLandscape() else portrait
        val attrs = PrintAttributes.Builder()
            .setMediaSize(media)
            .setResolution(PrintAttributes.Resolution("pdf", "pdf", 300, 300))
            .setMinMargins(PrintAttributes.Margins(mils(m[0]), mils(m[1]), mils(m[2]), mils(m[3])))
            .build()
        PdfPrintHelper.print(web.createPrintDocumentAdapter("document"), attrs, out, done)
    }
}
