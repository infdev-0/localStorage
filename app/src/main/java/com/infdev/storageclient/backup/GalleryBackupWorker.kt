package com.infdev.storageclient.backup

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import java.util.concurrent.TimeUnit

private const val WORKER_NOTIFICATION_CHANNEL_ID = "backup_worker_status"
private const val WORKER_NOTIFICATION_ID = 1001
private const val COMPLETE_NOTIFICATION_ID = 1002

/**
 * Periodic (every 15 min - WorkManager's minimum) fallback that guarantees
 * a backup pass runs even if BackgroundSyncService got killed and the app
 * hasn't been reopened. Promotes itself to a foreground-visible task via
 * setForeground() while it runs - the officially sanctioned WorkManager
 * pattern for important background work, and legal to call from here
 * (unlike manually starting a separate Service from background execution).
 *
 * All the actual upload logic lives in BackupEngine, shared with
 * BackgroundSyncService so both stay behaviorally identical.
 */
class GalleryBackupWorker(
    private val appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        return try {
            setForeground(createForegroundInfo("Checking for changes..."))

            val result = BackupEngine.runBackupPass(applicationContext)

            if (result.uploadedCount > 0) {
                notifyBatchComplete(applicationContext, result.uploadedCount)
            }

            when {
                result.skippedReason == "offline" -> Result.retry()
                result.hadFailure -> Result.retry()
                else -> Result.success()
            }
        } catch (e: Exception) {
            // WorkManager generally catches exceptions from doWork() itself,
            // but being explicit here keeps behavior consistent and makes the
            // failure mode (retry) obvious rather than implicit.
            Result.retry()
        }
    }

    override suspend fun getForegroundInfo(): ForegroundInfo = createForegroundInfo("Backing up...")

    private fun createForegroundInfo(statusText: String): ForegroundInfo {
        createChannelIfNeeded()
        val notification = NotificationCompat.Builder(appContext, WORKER_NOTIFICATION_CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentTitle("localStorage")
            .setContentText(statusText)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .build()

        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(WORKER_NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            ForegroundInfo(WORKER_NOTIFICATION_ID, notification)
        }
    }

    private fun createChannelIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = appContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val channel = NotificationChannel(
                WORKER_NOTIFICATION_CHANNEL_ID, "Backup", NotificationManager.IMPORTANCE_MIN
            )
            manager.createNotificationChannel(channel)
        }
    }

    private fun notifyBatchComplete(context: Context, count: Int) {
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val notification: Notification = NotificationCompat.Builder(context, WORKER_NOTIFICATION_CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_upload_done)
            .setContentTitle("Backup complete")
            .setContentText(if (count == 1) "1 item backed up" else "$count items backed up")
            .setAutoCancel(true)
            .build()
        manager.notify(COMPLETE_NOTIFICATION_ID, notification)
    }

    companion object {
        private const val WORK_NAME = "gallery_auto_backup"

        /** (Re)schedules the periodic fallback according to the current network rule. */
        fun schedule(context: Context) {
            val mode = BackupPreferences(context).getMode()
            val networkType = when (mode) {
                BackupMode.WIFI_ONLY -> NetworkType.UNMETERED
                BackupMode.CELLULAR_ONLY -> NetworkType.CONNECTED
                BackupMode.BOTH -> NetworkType.CONNECTED
            }
            val constraints = Constraints.Builder().setRequiredNetworkType(networkType).build()

            val request = PeriodicWorkRequestBuilder<GalleryBackupWorker>(15, TimeUnit.MINUTES)
                .setConstraints(constraints)
                .build()

            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                WORK_NAME,
                ExistingPeriodicWorkPolicy.REPLACE,
                request
            )
        }

        /** Trigger an immediate one-off pass, e.g. right after pairing. */
        fun runNow(context: Context) {
            val preferences = BackupPreferences(context)
            if (preferences.isPaused()) return

            val mode = preferences.getMode()
            val networkType = when (mode) {
                BackupMode.WIFI_ONLY -> NetworkType.UNMETERED
                BackupMode.CELLULAR_ONLY -> NetworkType.CONNECTED
                BackupMode.BOTH -> NetworkType.CONNECTED
            }

            val request = OneTimeWorkRequestBuilder<GalleryBackupWorker>()
                .setConstraints(Constraints.Builder().setRequiredNetworkType(networkType).build())
                .build()
            WorkManager.getInstance(context).enqueue(request)
        }

        /** Flow of current WorkInfo for the periodic backup job, for a live syncing indicator. */
        fun observeWorkState(context: Context) =
            WorkManager.getInstance(context).getWorkInfosForUniqueWorkFlow(WORK_NAME)
    }
}
