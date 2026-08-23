package com.infdev.storageclient.backup

import android.content.Context
import android.content.SharedPreferences

/**
 * Simple persisted set of "already backed up" file signatures (path + last
 * modified time, so an edited file is treated as new). Plain
 * SharedPreferences is fine here - this isn't sensitive data like the
 * credentials, just a dedupe list.
 */
class BackupStateStore(context: Context) {

    private val prefs: SharedPreferences =
        context.getSharedPreferences("backup_state", Context.MODE_PRIVATE)

    private fun signature(path: String, lastModified: Long) = "$path::$lastModified"

    fun isBackedUp(path: String, lastModified: Long): Boolean =
        prefs.getBoolean(signature(path, lastModified), false)

    fun markBackedUp(path: String, lastModified: Long) {
        prefs.edit().putBoolean(signature(path, lastModified), true).apply()
        BackupEvents.notifyChanged()
    }

    /** Called after "Delete from Cloud" - reverts the item back to Local-Only so it can be backed up again. */
    fun unmarkBackedUp(path: String, lastModified: Long) {
        prefs.edit().remove(signature(path, lastModified)).apply()
        BackupEvents.notifyChanged()
    }

    /** Adds to the running total of bytes ever uploaded, for the sync status display. */
    fun addUploadedBytes(bytes: Long) {
        val current = prefs.getLong(KEY_TOTAL_BYTES, 0L)
        prefs.edit().putLong(KEY_TOTAL_BYTES, current + bytes).apply()
        BackupEvents.notifyChanged()
    }

    fun getTotalUploadedBytes(): Long = prefs.getLong(KEY_TOTAL_BYTES, 0L)

    companion object {
        private const val KEY_TOTAL_BYTES = "total_uploaded_bytes"
    }
}
