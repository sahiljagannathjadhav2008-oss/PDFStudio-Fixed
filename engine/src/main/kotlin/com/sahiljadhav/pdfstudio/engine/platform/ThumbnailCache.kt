package com.sahiljadhav.pdfstudio.engine.render

import android.graphics.Bitmap
import android.util.LruCache

/** Byte-bounded LRU cache for page thumbnails, so large documents never keep every page bitmap alive. */
class ThumbnailCache(maxBytes: Int) {
    private val cache = object : LruCache<String, Bitmap>(maxBytes) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    fun get(key: String): Bitmap? = cache.get(key)
    fun put(key: String, bitmap: Bitmap) {
        cache.put(key, bitmap)
    }

    fun clear() = cache.evictAll()

    companion object {
        /** An eighth of the app heap, capped at 48 MB. */
        fun defaultMaxBytes(): Int = minOf((Runtime.getRuntime().maxMemory() / 8).toInt(), 48 * 1024 * 1024)
    }
}
