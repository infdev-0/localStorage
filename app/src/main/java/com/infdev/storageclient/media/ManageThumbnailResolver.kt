package com.infdev.storageclient.media

import android.os.Environment
import java.io.File

/**
 * The Manage tab lists files living on the PC server, not on the phone -
 * but many of those files got there via this app's own uploads (Gallery
 * auto-backup, Music/Documents manual backup), which use predictable
 * remote path prefixes. This resolver reverses that mapping: given a
 * remote path, it checks whether a matching local file still exists, and
 * if so returns a LocalMediaItem for it - which lets Manage reuse
 * ThumbnailCache's existing cached thumbnail (same key: local path +
 * lastModified) instead of downloading the file or storing a second
 * thumbnail copy.
 *
 * Files with no local counterpart (created directly via Manage, or
 * whose local copy was since deleted) simply return null - Manage falls
 * back to a plain folder/file icon for those, same as before.
 */
object ManageThumbnailResolver {

    private val THUMBNAIL_KINDS = setOf(MediaKind.IMAGE, MediaKind.VIDEO, MediaKind.AUDIO)

    fun resolveLocalFile(remotePath: String): LocalMediaItem? {
        val externalRoot = Environment.getExternalStorageDirectory()

        val candidate: File = when {
            remotePath.startsWith("Photos and Videos/") ->
                File(externalRoot, remotePath.removePrefix("Photos and Videos/"))
            remotePath.startsWith("Music/") ->
                File(externalRoot, remotePath) // uploads use "Music/<filename>" directly under externalRoot/Music
            remotePath.startsWith("Documents/") ->
                File(externalRoot, remotePath)
            else -> return null // created directly via Manage - no known local mapping
        }

        if (!candidate.exists() || !candidate.isFile) return null

        val kind = MediaScanner.kindForExtension(candidate.extension)
        if (kind !in THUMBNAIL_KINDS) return null

        return LocalMediaItem(candidate, kind, candidate.length(), candidate.lastModified())
    }
}
