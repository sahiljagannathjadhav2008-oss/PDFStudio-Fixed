package com.sahiljadhav.pdfstudio.engine.core

/** Progress snapshot reported by long-running engine operations. */
data class ProgressInfo(
    val stage: String,
    val fraction: Float? = null,
    val currentPage: Int? = null,
    val totalPages: Int? = null,
)

fun interface ProgressSink {
    fun report(info: ProgressInfo)

    companion object {
        val NONE: ProgressSink = ProgressSink { }
    }
}

/** Polled by the engine between pages/files. Implemented by the caller (e.g. from a coroutine Job). */
fun interface CancellationToken {
    fun isCancelled(): Boolean

    companion object {
        val NONE: CancellationToken = CancellationToken { false }
    }
}

class OperationCancelledException : RuntimeException("Operation cancelled")

fun CancellationToken.throwIfCancelled() {
    if (isCancelled()) throw OperationCancelledException()
}
