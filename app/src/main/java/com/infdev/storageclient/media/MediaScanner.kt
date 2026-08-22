package com.infdev.storageclient.media

import android.os.Environment
import java.io.File

enum class MediaKind { IMAGE, VIDEO, AUDIO, DOCUMENT, OTHER }

data class LocalMediaItem(
    val file: File,
    val kind: MediaKind,
    val sizeBytes: Long,
    val lastModified: Long
) {
    val name: String get() = file.name
}

private val IMAGE_EXT = setOf("jpg", "jpeg", "png", "gif", "webp", "heic", "heif", "bmp")
private val VIDEO_EXT = setOf("mp4", "mkv", "mov", "3gp", "webm", "avi")
private val AUDIO_EXT = setOf("mp3", "m4a", "wav", "flac", "ogg", "aac")

/**
 * Scans real folders on device storage directly (not via MediaStore) since
 * the app requests MANAGE_EXTERNAL_STORAGE (justified - this is a file
 * manager app with a Manage tab). This keeps Gallery/Music/Documents
 * scanning logic simple and consistent with the rest of the app.
 */
object MediaScanner {

    /** Public so other screens (e.g. Manage) can classify a file by extension without duplicating the lists. */
    fun kindForExtension(extension: String): MediaKind {
        val ext = extension.lowercase()
        return when {
            ext in IMAGE_EXT -> MediaKind.IMAGE
            ext in VIDEO_EXT -> MediaKind.VIDEO
            ext in AUDIO_EXT -> MediaKind.AUDIO
            else -> MediaKind.OTHER
        }
    }

    private fun kindFor(file: File): MediaKind = kindForExtension(file.extension)

    private fun scanFolder(folder: File, wantedKinds: Set<MediaKind>): List<LocalMediaItem> {
        if (!folder.exists() || !folder.isDirectory) return emptyList()
        val results = mutableListOf<LocalMediaItem>()

        fun walk(dir: File) {
            val children = dir.listFiles() ?: return
            for (child in children) {
                if (child.isDirectory) {
                    walk(child)
                } else {
                    val kind = kindFor(child)
                    if (kind in wantedKinds) {
                        results.add(LocalMediaItem(child, kind, child.length(), child.lastModified()))
                    }
                }
            }
        }
        walk(folder)
        return results
    }

    /** Photos + videos from the standard camera/picture/movie folders, newest first. */
    fun scanGalleryItems(): List<LocalMediaItem> {
        val root = Environment.getExternalStorageDirectory()
        val folders = listOf(
            File(root, "DCIM"),
            File(root, "Pictures"),
            File(root, "Movies")
        )
        val items = folders.flatMap { scanFolder(it, setOf(MediaKind.IMAGE, MediaKind.VIDEO)) }
        return items.sortedByDescending { it.lastModified }.distinctBy { it.file.absolutePath }
    }

    /** Songs from the device Music folder. */
    fun scanMusicItems(): List<LocalMediaItem> {
        val root = Environment.getExternalStorageDirectory()
        return scanFolder(File(root, "Music"), setOf(MediaKind.AUDIO))
            .sortedBy { it.name.lowercase() }
    }

    /** Files from the device Documents folder. */
    fun scanDocumentItems(): List<LocalMediaItem> {
        val root = Environment.getExternalStorageDirectory()
        return scanFolder(File(root, "Documents"), MediaKind.entries.toSet())
            .sortedBy { it.name.lowercase() }
    }
}
