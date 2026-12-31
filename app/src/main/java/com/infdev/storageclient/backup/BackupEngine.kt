package com.infdev.storageclient.backup

import android.content.Context
import com.infdev.storageclient.engine.EngineHolder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import uniffi.storage_engine.Phase
import kotlin.coroutines.coroutineContext

data class BackupPassResult(
    val ranAt: Long = System.currentTimeMillis(),
    val uploadedCount: Int = 0,
    val skippedAlreadyOnServer: Int = 0,
    val pendingCount: Int = 0,
    val totalCount: Int = 0,
    val hadFailure: Boolean = false,
    val skippedReason: String? = null // "paused", "offline", "wrong network", "not paired"
)

/**
 * Thin, bounded wrapper used by the periodic WorkManager fallback. All real work (scan,
 * reconcile against the server, resumable chunked upload, retry/back-off, network policy)
 * happens inside the Rust engine; this just kicks it and waits for it to go idle, blocked
 * or for the time budget to run out. BackgroundSyncService does not use this - it lets the
 * engine run continuously.
 */
object BackupEngine {

    private const val BUDGET_MS = 8 * 60_000L // stay inside WorkManager's ~10 min limit

    suspend fun runBackupPass(context: Context): BackupPassResult = withContext(Dispatchers.IO) {
        if (BackupPreferences(context).isPaused()) return@withContext BackupPassResult(skippedReason = "paused")
        val engine = EngineHolder.get(context) ?: return@withContext BackupPassResult(skippedReason = "not paired")

        EngineHolder.scan(context)
        EngineHolder.startSync(context)
        val before = engine.status().synced.toInt()
        engine.syncNow()

        val deadline = System.currentTimeMillis() + BUDGET_MS
        var reason: String? = null
        delay(1500) // let the worker thread pick up the wake-up
        while (coroutineContext.isActive && System.currentTimeMillis() < deadline) {
            val s = engine.status()
            if (s.phase == Phase.WAITING) {
                reason = when {
                    s.waitingReason.contains("Wi-Fi") || s.waitingReason.contains("mobile") -> "wrong network"
                    s.waitingReason.contains("paused") -> "paused"
                    else -> "offline"
                }
                break
            }
            if (s.phase == Phase.IDLE && s.pending.toInt() == 0) break
            if (s.phase == Phase.IDLE && s.failed.toInt() == s.pending.toInt()) break // only back-off retries left
            delay(1000)
        }
        val s = engine.status()
        BackupPassResult(
            uploadedCount = (s.synced.toInt() - before).coerceAtLeast(0),
            pendingCount = s.pending.toInt(),
            totalCount = s.totalLocal.toInt(),
            hadFailure = s.failed.toInt() > 0,
            skippedReason = reason
        )
    }
}
