package com.infdev.storageclient.media

import android.content.Context
import coil.ImageLoader
import coil.disk.DiskCache
import coil.imageLoader
import coil.memory.MemoryCache
import java.io.File

/**
 * One place for everything cache related:
 *   - a user-set size limit (Settings -> Cache) split between
 *       60%  ThumbnailCache  (small thumbnails of photos AND video frames made from your own files),
 *       40%  Coil disk cache (cloud-only thumbnails downloaded from the server),
 *   - used size and "Clear cache".
 * Only thumbnails are ever cached - never full photos or videos.
 */
object CacheManager {
    private const val PREFS = "cache_prefs"
    private const val KEY_LIMIT_MB = "limit_mb"
    const val DEFAULT_LIMIT_MB = 256
    val OPTIONS_MB = listOf(64, 128, 256, 512, 1024)

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun limitMb(context: Context): Int = prefs(context).getInt(KEY_LIMIT_MB, DEFAULT_LIMIT_MB)

    fun setLimitMb(context: Context, mb: Int) {
        prefs(context).edit().putInt(KEY_LIMIT_MB, mb).apply()
        trim(context)
    }

    private fun limitBytes(context: Context) = limitMb(context) * 1024L * 1024L
    fun thumbShare(context: Context) = (limitBytes(context) * 0.6).toLong()
    private fun coilShare(context: Context) = (limitBytes(context) * 0.4).toLong()
    private fun coilDir(context: Context) = File(context.cacheDir, "coil_thumbs")

    fun buildImageLoader(context: Context): ImageLoader = ImageLoader.Builder(context)
        .memoryCache { MemoryCache.Builder(context).maxSizePercent(0.20).build() }
        .diskCache { DiskCache.Builder().directory(coilDir(context)).maxSizeBytes(coilShare(context)).build() }
        .respectCacheHeaders(false)   // always keep cloud thumbnails; the server URL includes size
        .crossfade(false)             // each request opts in, so scrolling stays cheap
        .build()

    /** Cache size on disk (bytes). */
    fun usedBytes(context: Context): Long =
        ThumbnailCache.cacheSizeBytes(context) + dirSize(coilDir(context))

    /** Drops the oldest thumbnails until the cache fits the limit. Safe to call any time. */
    fun trim(context: Context) {
        ThumbnailCache.trimTo(context, thumbShare(context))
        // Coil trims its own disk cache to the maxSize given at build time; rebuild takes effect next launch,
        // so trim its directory by age here as well when the limit was lowered.
        trimDir(coilDir(context), coilShare(context))
    }

    /** Settings -> Clear cache. Thumbnails are simply made again when needed. */
    fun clearAll(context: Context) {
        ThumbnailCache.clearCache(context)
        context.imageLoader.memoryCache?.clear()
        context.imageLoader.diskCache?.clear()
    }

    private fun dirSize(dir: File): Long =
        dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }

    private fun trimDir(dir: File, maxBytes: Long) {
        val files = dir.walkTopDown().filter { it.isFile && !it.name.endsWith(".journal") }.toMutableList()
        var total = files.sumOf { it.length() }
        if (total <= maxBytes) return
        files.sortBy { it.lastModified() }
        for (f in files) {
            if (total <= maxBytes * 0.9) break
            total -= f.length()
            f.delete()
        }
    }
}
