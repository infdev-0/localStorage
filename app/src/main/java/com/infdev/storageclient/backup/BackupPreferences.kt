package com.infdev.storageclient.backup

import android.content.Context
import android.content.SharedPreferences

/** Which networks auto-backup is allowed to run on - set from the Settings tab. */
enum class BackupMode { WIFI_ONLY, CELLULAR_ONLY, BOTH }

class BackupPreferences(context: Context) {
    private val prefs: SharedPreferences =
        context.getSharedPreferences("backup_preferences", Context.MODE_PRIVATE)

    fun getMode(): BackupMode {
        val stored = prefs.getString(KEY_MODE, BackupMode.WIFI_ONLY.name)
        return try {
            BackupMode.valueOf(stored ?: BackupMode.WIFI_ONLY.name)
        } catch (e: IllegalArgumentException) {
            BackupMode.WIFI_ONLY
        }
    }

    fun setMode(mode: BackupMode) {
        prefs.edit().putString(KEY_MODE, mode.name).apply()
    }

    /**
     * Separate from the network-rule mode above - this is the explicit
     * Pause/Resume toggle from the Cloud Status popup. Paused means "don't
     * run backup right now" regardless of what network rule is set,
     * without discarding the user's chosen network preference.
     */
    fun isPaused(): Boolean = prefs.getBoolean(KEY_PAUSED, false)

    fun setPaused(paused: Boolean) {
        prefs.edit().putBoolean(KEY_PAUSED, paused).apply()
    }

    companion object {
        private const val KEY_MODE = "backup_mode"
        private const val KEY_PAUSED = "backup_paused"
    }
}
