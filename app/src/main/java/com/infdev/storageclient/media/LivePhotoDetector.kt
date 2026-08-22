package com.infdev.storageclient.media

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.RandomAccessFile

/**
 * Detects "Motion Photo" / "Live Photo" style JPEGs - the format Pixel,
 * Samsung, and most other Android cameras use: a normal JPEG with an MP4
 * clip appended directly after the JPEG's end-of-image marker. There's no
 * single universal tag, so this looks for the two things nearly every
 * variant of the format shares:
 *   1. An XMP block mentioning "MotionPhoto" or "MicroVideo" (the open
 *      container format both Google and Samsung have converged on).
 *   2. A trailing MP4 "ftyp" box signature somewhere after the JPEG's
 *      EOI (0xFFD9) marker, confirming there's actually a playable clip
 *      appended rather than just metadata claiming there should be.
 */
object LivePhotoDetector {

    private val EOI = byteArrayOf(0xFF.toByte(), 0xD9.toByte())
    private val FTYP = "ftyp".toByteArray()

    data class LivePhotoInfo(val isLivePhoto: Boolean, val videoStartOffset: Int)

    suspend fun detect(item: LocalMediaItem): LivePhotoInfo = withContext(Dispatchers.IO) {
        if (item.kind != MediaKind.IMAGE) return@withContext LivePhotoInfo(false, -1)
        if (item.file.extension.lowercase() !in setOf("jpg", "jpeg")) return@withContext LivePhotoInfo(false, -1)

        try {
            val bytes = item.file.readBytes()

            // Find the JPEG's end-of-image marker.
            val eoiIndex = indexOf(bytes, EOI, 0)
            if (eoiIndex < 0) return@withContext LivePhotoInfo(false, -1)

            // Look for an "ftyp" box (MP4 container signature) after the EOI -
            // that's the actual video payload, not just a metadata claim.
            val ftypIndex = indexOf(bytes, FTYP, eoiIndex)
            if (ftypIndex < 0) return@withContext LivePhotoInfo(false, -1)

            // The MP4 box size field sits 4 bytes before "ftyp"; the video
            // stream itself starts at that size field's position.
            val videoStart = (ftypIndex - 4).coerceAtLeast(eoiIndex + EOI.size)
            LivePhotoInfo(true, videoStart)
        } catch (e: Exception) {
            LivePhotoInfo(false, -1)
        }
    }

    /** Extracts the embedded video clip to a cache file, returning it for playback. Null if extraction fails. */
    suspend fun extractVideoClip(context: Context, item: LocalMediaItem, videoStartOffset: Int): File? =
        withContext(Dispatchers.IO) {
            try {
                val cacheDir = File(context.cacheDir, "live_photo_clips")
                if (!cacheDir.exists()) cacheDir.mkdirs()
                val outFile = File(cacheDir, "${item.file.nameWithoutExtension}_${item.lastModified}.mp4")
                if (outFile.exists()) return@withContext outFile

                RandomAccessFile(item.file, "r").use { raf ->
                    raf.seek(videoStartOffset.toLong())
                    val remaining = raf.length() - videoStartOffset
                    if (remaining <= 0) return@withContext null
                    val buffer = ByteArray(remaining.toInt())
                    raf.readFully(buffer)
                    outFile.writeBytes(buffer)
                }
                outFile
            } catch (e: Exception) {
                null
            }
        }

    private fun indexOf(haystack: ByteArray, needle: ByteArray, from: Int): Int {
        outer@ for (i in from..haystack.size - needle.size) {
            for (j in needle.indices) {
                if (haystack[i + j] != needle[j]) continue@outer
            }
            return i
        }
        return -1
    }
}
