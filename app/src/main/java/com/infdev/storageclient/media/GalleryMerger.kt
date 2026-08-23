package com.infdev.storageclient.media

import com.infdev.storageclient.data.FileEntry
import com.infdev.storageclient.data.FileRepository
import java.io.File

/**
 * A single Gallery entry, in one of three real states:
 *  - Local(item, backedUp = false): on-device only, not yet uploaded
 *  - Local(item, backedUp = true):  on-device AND uploaded (Synced)
 *  - CloudOnly: uploaded, then removed from the phone - only exists on the server
 */
sealed class GalleryDisplayItem {
    abstract val name: String
    abstract val lastModified: Long

    data class Local(val item: LocalMediaItem) : GalleryDisplayItem() {
        override val name get() = item.name
        override val lastModified get() = item.lastModified
    }

    data class CloudOnly(
        val remotePath: String,
        override val name: String,
        val sizeBytes: Long,
        override val lastModified: Long
    ) : GalleryDisplayItem()
}

/**
 * Merges the local on-device scan with a recursive listing of the server's
 * "Photos and Videos" folder, so files that were backed up and then deleted
 * from the phone still show up (as Cloud-Only) instead of just disappearing.
 *
 * Recursion is depth-bounded to avoid pathological folder structures
 * causing a very long chain of network calls - six levels comfortably
 * covers how deep DCIM/Pictures/Movies subfolders realistically nest.
 */
object GalleryMerger {

    private const val MAX_DEPTH = 6

    /** Public entry point for anything that needs the raw recursive remote file list (e.g. duplicate-check on backup). */
    suspend fun listRemoteFilesRecursivePublic(fileRepository: FileRepository, path: String): List<FileEntry> =
        listRemoteFilesRecursive(fileRepository, path, depth = 0)

    suspend fun buildMergedList(
        localItems: List<LocalMediaItem>,
        fileRepository: FileRepository
    ): List<GalleryDisplayItem> {
        val localByAbsolutePath = localItems.associateBy { it.file.absolutePath }
        val localDisplay = localItems.map { GalleryDisplayItem.Local(it) }

        val remoteFiles = try {
            listRemoteFilesRecursive(fileRepository, "Photos and Videos", depth = 0)
        } catch (e: Exception) {
            emptyList() // offline or folder doesn't exist yet - just show local items
        }

        val cloudOnly = remoteFiles.mapNotNull { entry ->
            val localCandidate = ManageThumbnailResolver.resolveLocalFile(entry.path)
            if (localCandidate != null && localByAbsolutePath.containsKey(localCandidate.file.absolutePath)) {
                null // already represented locally
            } else {
                GalleryDisplayItem.CloudOnly(
                    remotePath = entry.path,
                    name = entry.name,
                    sizeBytes = entry.size ?: 0L,
                    lastModified = (entry.modified * 1000).toLong()
                )
            }
        }

        return localDisplay + cloudOnly
    }

    private suspend fun listRemoteFilesRecursive(
        fileRepository: FileRepository,
        path: String,
        depth: Int
    ): List<FileEntry> {
        if (depth > MAX_DEPTH) return emptyList()
        val result = fileRepository.listFiles(path)
        val entries = result.getOrNull() ?: return emptyList()

        val files = entries.filter { !it.is_dir }
        val subfolders = entries.filter { it.is_dir }

        val nested = subfolders.flatMap { folder ->
            listRemoteFilesRecursive(fileRepository, folder.path, depth + 1)
        }

        return files + nested
    }
}
