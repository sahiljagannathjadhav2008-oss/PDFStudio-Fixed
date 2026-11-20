package android.print

import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import java.io.File

/**
 * Drives a WebView's [PrintDocumentAdapter] without showing the print dialog. It lives in the `android.print` package because the
 * LayoutResultCallback/WriteResultCallback constructors are package-private; this is the widely used approach. Needs device verification.
 */
object PdfPrintHelper {
    fun print(adapter: PrintDocumentAdapter, attributes: PrintAttributes, out: File, onDone: (Throwable?) -> Unit) {
        adapter.onLayout(null, attributes, null, object : PrintDocumentAdapter.LayoutResultCallback() {
            override fun onLayoutFinished(info: PrintDocumentInfo?, changed: Boolean) {
                val pfd = try {
                    ParcelFileDescriptor.open(out, ParcelFileDescriptor.MODE_READ_WRITE or ParcelFileDescriptor.MODE_CREATE or ParcelFileDescriptor.MODE_TRUNCATE)
                } catch (e: Exception) {
                    onDone(e); return
                }
                adapter.onWrite(arrayOf(PageRange.ALL_PAGES), pfd, CancellationSignal(), object : PrintDocumentAdapter.WriteResultCallback() {
                    override fun onWriteFinished(pages: Array<out PageRange>?) { runCatching { pfd.close() }; onDone(null) }
                    override fun onWriteFailed(error: CharSequence?) { runCatching { pfd.close() }; onDone(IllegalStateException(error?.toString() ?: "The document could not be written")) }
                    override fun onWriteCancelled() { runCatching { pfd.close() }; onDone(IllegalStateException("cancelled")) }
                })
            }

            override fun onLayoutFailed(error: CharSequence?) { onDone(IllegalStateException(error?.toString() ?: "The document layout failed")) }
            override fun onLayoutCancelled() { onDone(IllegalStateException("cancelled")) }
        }, null)
    }
}
