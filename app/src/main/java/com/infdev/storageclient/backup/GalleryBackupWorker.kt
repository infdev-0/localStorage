package com.infdev.storageclient.backup

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.os.Environment
import androidx.core.app.NotificationCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.infdev.storageclient.data.FileRepository
import com.infdev.storageclient.data.NetworkClient
import com.infdev.storageclient.data.SecureCredentialStore
import com.infdev.storageclient.data.SessionRepository
import com.infdev.storageclient.media.MediaScanner
import java.util.concurrent.TimeUnit

private const val NOTIFICATION_CHANNEL_ID = "backup_status"

/**
 * Automatically uploads any photo/video not yet backed up. Respects the
 * user's BackupPreferences network rule (Wi-Fi only / Cellular only / Both)
 * and the separate Pause/Resume flag from the Cloud Status popup - checked
 * both at schedule time (via WorkManager constraints, where possible) and
 * again inside doWork() as a safety net.
 *
 * Logs in directly with the stored api_key/login_code rather than requiring
 * a fresh fingerprint check, since WorkManager can run with the app fully
 * closed - the fingerprint gate protects the foreground UI, not this
 * background sync, matching how most auto-backup apps handle this.
 */
class GalleryBackupWorker(
    private val appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val preferences = BackupPreferences(applicationContext)
        if (preferences.isPaused()) return Result.success()

        // WorkManager has no native "cellular only" constraint, so we check
        // the active transport manually for that specific mode.
        if (preferences.getMode() == BackupMode.CELLULAR_ONLY && isOnWifi(applicationContext)) {
            return Result.success()
        }

        val credentialStore = SecureCredentialStore(applicationContext)
        if (!credentialStore.isPaired()) return Result.success()

        val networkClient = NetworkClient(credentialStore)
        val session = SessionRepository(credentialStore, networkClient)
        val fileRepository = FileRepository(networkClient, session)
        val backupState = BackupStateStore(applicationContext)

        val loginResult = session.login()
        if (loginResult.isFailure) return Result.retry()

        val rootPath = Environment.getExternalStorageDirectory().absolutePath
        val items = MediaScanner.scanGalleryItems()

        var anyFailure = false
        var uploadedCount = 0

        for (item in items) {
            if (backupState.isBackedUp(item.file.absolutePath, item.lastModified)) continue

            val relativeToRoot = item.file.absolutePath
                .removePrefix(rootPath)
                .trimStart('/', '\\')
            val remotePath = "Photos and Videos/$relativeToRoot".replace("\\", "/")

            val result = fileRepository.uploadFile(remotePath, item.file)
            if (result.isSuccess) {
                backupState.markBackedUp(item.file.absolutePath, item.lastModified)
                backupState.addUploadedBytes(item.sizeBytes)
                uploadedCount++
            } else {
                anyFailure = true
            }
        }

        if (uploadedCount > 0) {
            notifyBatchComplete(applicationContext, uploadedCount)
        }

        return if (anyFailure) Result.retry() else Result.success()
    }

    private fun isOnWifi(context: Context): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val network = cm.activeNetwork ?: return false
        val capabilities = cm.getNetworkCapabilities(network) ?: return false
        return capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
    }

    private fun notifyBatchComplete(context: Context, count: Int) {
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                NOTIFICATION_CHANNEL_ID,
                "Backup status",
                NotificationManager.IMPORTANCE_LOW
            )
            manager.createNotificationChannel(channel)
        }

        val notification = NotificationCompat.Builder(context, NOTIFICATION_CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_upload_done)
            .setContentTitle("Backup complete")
            .setContentText(if (count == 1) "1 item backed up" else "$count items backed up")
            .setAutoCancel(true)
            .build()

        manager.notify(1001, notification)
    }

    companion object {
        private const val WORK_NAME = "gallery_auto_backup"

        /**
         * (Re)schedules the periodic backup according to the current
         * BackupPreferences network rule. Safe to call any time the rule
         * or pause state changes.
         */
        fun schedule(context: Context) {
            val mode = BackupPreferences(context).getMode()

            // CELLULAR_ONLY has no direct WorkManager constraint equivalent,
            // so we just require any connection and filter manually in doWork().
            val networkType = when (mode) {
                BackupMode.WIFI_ONLY -> NetworkType.UNMETERED
                BackupMode.CELLULAR_ONLY -> NetworkType.CONNECTED
                BackupMode.BOTH -> NetworkType.CONNECTED
            }
            val constraints = Constraints.Builder().setRequiredNetworkType(networkType).build()

            // 15 minutes is WorkManager's minimum periodic interval - this also
            // doubles as the background heartbeat that detects the server
            // coming back online and auto-resumes backup.
            val request = PeriodicWorkRequestBuilder<GalleryBackupWorker>(15, TimeUnit.MINUTES)
                .setConstraints(constraints)
                .build()

            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                WORK_NAME,
                ExistingPeriodicWorkPolicy.REPLACE,
                request
            )
        }

        /** Trigger an immediate one-off backup pass, e.g. when the Gallery tab opens or Resume is tapped. */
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
