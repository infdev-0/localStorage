package com.infdev.storageclient.backup

import android.content.Context
import android.content.SharedPreferences

/**
 * Folders the user has explicitly excluded from Gallery auto-backup
 * (e.g. a screenshots folder, a WhatsApp media folder). Stores absolute
 * folder paths. Manual backup from Music/Documents is unaffected - this
 * only gates the Gallery auto-backup worker/service.
 */
class ExcludedFoldersStore(context: Context, serverId: String) {

    private val prefs: SharedPreferences =
        context.getSharedPreferences("excluded_folders_$serverId", Context.MODE_PRIVATE)

    fun getExcludedFolders(): Set<String> = prefs.getStringSet(KEY_FOLDERS, emptySet()) ?: emptySet()

    fun setExcludedFolders(folders: Set<String>) {
        prefs.edit().putStringSet(KEY_FOLDERS, folders).apply()
    }

    /** False until the user has seen the folder list for this server; nothing uploads before that. */
    fun isConfirmed(): Boolean = prefs.getBoolean("confirmed", false)

    fun confirm() = prefs.edit().putBoolean("confirmed", true).apply()

    fun isExcluded(filePath: String, excluded: Set<String> = getExcludedFolders()): Boolean =
        excluded.any { folder -> filePath.startsWith("$folder/") || filePath == folder }

    companion object {
        private const val KEY_FOLDERS = "excluded_folder_paths"
    }
}
