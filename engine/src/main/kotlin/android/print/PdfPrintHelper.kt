package android.print

import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import java.io.File

/**
 * Drives a WebView's [PrintDocumentAdapter] without showing the print dialog. It lives in the `android.print` package because the
 * LayoutResultCallback/WriteResultCallback constructors are package-private; this is the widely used approach. Needs device verification:
 * if the runtime refuses the package-private access (IllegalAccessError), [onDone] receives that error instead of the job hanging.
 */
object PdfPrintHelper {
    fun print(adapter: PrintDocumentAdapter, attributes: PrintAttributes, out: File, onStage: (String) -> Unit, onDone: (Throwable?) -> Unit) {
        try {
            onStage("Laying out pages")
            adapter.onLayout(null, attributes, CancellationSignal(), object : PrintDocumentAdapter.LayoutResultCallback() {
                override fun onLayoutFinished(info: PrintDocumentInfo?, changed: Boolean) {
                    try {
                        onStage("Writing PDF")
                        val pfd = ParcelFileDescriptor.open(out, ParcelFileDescriptor.MODE_READ_WRITE or ParcelFileDescriptor.MODE_CREATE or ParcelFileDescriptor.MODE_TRUNCATE)
                        adapter.onWrite(arrayOf(PageRange.ALL_PAGES), pfd, CancellationSignal(), object : PrintDocumentAdapter.WriteResultCallback() {
                            override fun onWriteFinished(pages: Array<out PageRange>?) { runCatching { pfd.close() }; onDone(null) }
                            override fun onWriteFailed(error: CharSequence?) { runCatching { pfd.close() }; onDone(IllegalStateException("Print engine write failed: ${error ?: "unknown"}")) }
                            override fun onWriteCancelled() { runCatching { pfd.close() }; onDone(IllegalStateException("Print engine write was cancelled")) }
                        })
                    } catch (t: Throwable) {
                        onDone(t)
                    }
                }

                override fun onLayoutFailed(error: CharSequence?) { onDone(IllegalStateException("Print engine layout failed: ${error ?: "unknown"}")) }
                override fun onLayoutCancelled() { onDone(IllegalStateException("Print engine layout was cancelled")) }
            }, null)
        } catch (t: Throwable) {
            onDone(t)
        }
    }
}
