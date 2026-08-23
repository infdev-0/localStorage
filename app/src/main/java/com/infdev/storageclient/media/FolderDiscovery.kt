package com.infdev.storageclient.media

import android.os.Environment
import java.io.File

/** A folder the user could choose to exclude from Gallery auto-backup. */
data class DiscoverableFolder(val absolutePath: String, val displayName: String, val itemCount: Int)

object FolderDiscovery {

    private const val MAX_DEPTH = 4

    /** Finds every folder (at any depth, bounded) under DCIM/Pictures/Movies that directly contains at least one photo or video. */
    fun discoverGalleryFolders(): List<DiscoverableFolder> {
        val root = Environment.getExternalStorageDirectory()
        val bases = listOf(File(root, "DCIM"), File(root, "Pictures"), File(root, "Movies"))

        val counts = LinkedHashMap<String, Int>()

        fun walk(dir: File, depth: Int) {
            if (depth > MAX_DEPTH) return
            val children = dir.listFiles() ?: return
            var mediaHere = 0
            for (child in children) {
                if (child.isDirectory) {
                    walk(child, depth + 1)
                } else {
                    val kind = MediaScanner.kindForExtension(child.extension)
                    if (kind == MediaKind.IMAGE || kind == MediaKind.VIDEO) mediaHere++
                }
            }
            if (mediaHere > 0) {
                counts[dir.absolutePath] = mediaHere
            }
        }

        bases.forEach { if (it.exists()) walk(it, 0) }

        val rootPath = root.absolutePath
        return counts.entries
            .sortedByDescending { it.value }
            .map { (path, count) ->
                val display = path.removePrefix(rootPath).trimStart('/', '\\')
                DiscoverableFolder(path, display.ifEmpty { "(root)" }, count)
            }
    }
}
