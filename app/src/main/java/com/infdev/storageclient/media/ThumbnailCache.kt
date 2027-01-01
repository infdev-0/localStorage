package com.infdev.storageclient.media

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest

/**
 * Generates small (max 300px) cached thumbnails on disk instead of loading
 * full-resolution originals into the grid. Thumbnails live in the app's
 * cache dir (auto-cleared by Android under storage pressure, never counted
 * against your server storage) so re-opening the Gallery/Music tab is fast
 * even for large photo/video libraries.
 */
object ThumbnailCache {
    private const val TARGET_SIZE = 320 // px, long edge: sharp on a phone grid, small on disk
    private const val QUALITY = 76
    private val writes = java.util.concurrent.atomic.AtomicInteger()

    private fun cacheDirFor(context: Context): File =
        File(context.cacheDir, "thumbnails").apply { mkdirs() }

    private fun keyFor(item: LocalMediaItem): String {
        val raw = "v3:${item.file.absolutePath}:${item.lastModified}"
        val digest = MessageDigest.getInstance("MD5").digest(raw.toByteArray())
        return digest.joinToString("") { "%02x".format(it) }
    }

    /** Instant, non-suspending lookup so a tile can show its image on the very first frame (no blank flash). */
    fun cachedFile(context: Context, item: LocalMediaItem): File? {
        val f = File(cacheDirFor(context), "${keyFor(item)}.jpg")
        if (!f.exists()) return null
        // Mark as recently used for LRU trimming, but only occasionally (a write per tile would cost scroll time).
        if (System.currentTimeMillis() - f.lastModified() > 24L * 3600 * 1000) f.setLastModified(System.currentTimeMillis())
        return f
    }

    /**
     * Returns a cached thumbnail file, generating it first if needed.
     * Returns null if no thumbnail could be produced (e.g. audio with no
     * embedded album art) - callers should fall back to a generic icon.
     */
    suspend fun getOrCreate(context: Context, item: LocalMediaItem): File? = withContext(Dispatchers.IO) {
        val outFile = File(cacheDirFor(context), "${keyFor(item)}.jpg")
        if (outFile.exists()) return@withContext outFile

        val bitmap: Bitmap? = when (item.kind) {
            MediaKind.IMAGE -> decodeSampledImage(item.file, TARGET_SIZE)
            MediaKind.VIDEO -> extractVideoFrame(item.file)
            MediaKind.AUDIO -> extractAlbumArt(item.file)
            else -> null
        }

        bitmap ?: return@withContext null

        val tmp = File(outFile.parentFile, outFile.name + ".tmp")
        FileOutputStream(tmp).use { out ->
            // Lossy WebP is ~30% smaller than JPEG at the same quality (Android 11+); JPEG before that.
            val format = if (android.os.Build.VERSION.SDK_INT >= 30) Bitmap.CompressFormat.WEBP_LOSSY else Bitmap.CompressFormat.JPEG
            bitmap.compress(format, QUALITY, out)
        }
        bitmap.recycle()
        tmp.renameTo(outFile)
        if (writes.incrementAndGet() % 50 == 0) trimTo(context, CacheManager.thumbShare(context))
        outFile
    }

    private fun decodeSampledImage(file: File, targetSize: Int): Bitmap? {
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.absolutePath, bounds)

            var sample = 1
            while (bounds.outWidth / (sample * 2) >= targetSize && bounds.outHeight / (sample * 2) >= targetSize) {
                sample *= 2
            }

            val options = BitmapFactory.Options().apply { inSampleSize = sample }
            val full = BitmapFactory.decodeFile(file.absolutePath, options) ?: return null
            scaleDown(applyExifRotation(file, full), targetSize)
        } catch (e: Exception) {
            null
        }
    }

    /** Camera photos store rotation in EXIF; without this portrait shots would thumbnail sideways. */
    private fun applyExifRotation(file: File, bitmap: Bitmap): Bitmap {
        return try {
            val degrees = when (android.media.ExifInterface(file.absolutePath)
                .getAttributeInt(android.media.ExifInterface.TAG_ORIENTATION, android.media.ExifInterface.ORIENTATION_NORMAL)) {
                android.media.ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                android.media.ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                android.media.ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                else -> return bitmap
            }
            val m = android.graphics.Matrix().apply { postRotate(degrees) }
            val rotated = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, m, true)
            if (rotated !== bitmap) bitmap.recycle()
            rotated
        } catch (e: Exception) {
            bitmap
        }
    }

    private fun extractVideoFrame(file: File): Bitmap? {
        return try {
            MediaMetadataRetriever().use { retriever ->
                retriever.setDataSource(file.absolutePath)
                val frame = retriever.getFrameAtTime(-1, MediaMetadataRetriever.OPTION_CLOSEST_SYNC) ?: return null
                scaleDown(frame, TARGET_SIZE)
            }
        } catch (e: Exception) {
            null
        }
    }

    private fun extractAlbumArt(file: File): Bitmap? {
        return try {
            MediaMetadataRetriever().use { retriever ->
                retriever.setDataSource(file.absolutePath)
                val art = retriever.embeddedPicture ?: return null
                val bitmap = BitmapFactory.decodeByteArray(art, 0, art.size) ?: return null
                scaleDown(bitmap, TARGET_SIZE)
            }
        } catch (e: Exception) {
            null
        }
    }

    private fun scaleDown(bitmap: Bitmap, targetSize: Int): Bitmap {
        val ratio = minOf(targetSize.toFloat() / bitmap.width, targetSize.toFloat() / bitmap.height)
        if (ratio >= 1f) return bitmap
        val width = (bitmap.width * ratio).toInt().coerceAtLeast(1)
        val height = (bitmap.height * ratio).toInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(bitmap, width, height, true)
    }

    /** Total on-disk size of all cached thumbnails, for a settings/debug display if ever needed. */
    fun cacheSizeBytes(context: Context): Long =
        cacheDirFor(context).listFiles()?.sumOf { it.length() } ?: 0L

    /** Deletes least-recently-used thumbnails until the folder is under [maxBytes]. */
    fun trimTo(context: Context, maxBytes: Long) {
        val files = cacheDirFor(context).listFiles()?.toMutableList() ?: return
        var total = files.sumOf { it.length() }
        if (total <= maxBytes) return
        files.sortBy { it.lastModified() }
        for (f in files) {
            if (total <= maxBytes * 0.9) break
            total -= f.length()
            f.delete()
        }
    }

    fun clearCache(context: Context) {
        cacheDirFor(context).listFiles()?.forEach { it.delete() }
    }
}

// MediaMetadataRetriever implements Closeable only on API 29+; this extension
// keeps `use {}` working on our minSdk (26) too.
private inline fun MediaMetadataRetriever.use(block: (MediaMetadataRetriever) -> Bitmap?): Bitmap? {
    return try {
        block(this)
    } finally {
        release()
    }
}
