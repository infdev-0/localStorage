package com.infdev.storageclient.media

import java.io.File

/**
 * Computes a lightweight "signature" of a folder tree by walking directory
 * entries only (never opening/reading file contents, never decoding
 * images) and combining each directory's lastModified() with its path.
 * Comparing two signatures answers "did anything change under here?" far
 * more cheaply than re-scanning and re-classifying every file, which is
 * what previously made tab-switching feel laggy - every switch triggered a
 * full rescan (and for Gallery, a full remote re-listing) even when
 * nothing on disk had actually changed since the last check.
 *
 * Not perfectly exhaustive (a file replaced with identical size/mtime
 * inside an already-unchanged directory could theoretically be missed),
 * but directory mtimes reliably update whenever a file is added, removed,
 * or renamed within that directory on Android's filesystem, which covers
 * the overwhelming majority of real changes (new photos, deleted songs,
 * etc).
 */
object DirectoryChangeDetector {

    private const val MAX_DEPTH = 6

    fun computeSignature(roots: List<File>): Long {
        var signature = 0L

        fun walk(dir: File, depth: Int) {
            if (depth > MAX_DEPTH || !dir.exists()) return
            signature = signature xor (dir.absolutePath.hashCode().toLong() shl 1) xor dir.lastModified()
            val children = dir.listFiles() ?: return
            for (child in children) {
                if (child.isDirectory) walk(child, depth + 1)
            }
        }

        roots.forEach { walk(it, 0) }
        return signature
    }
}
