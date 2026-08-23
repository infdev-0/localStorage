package com.infdev.storageclient.backup

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.infdev.storageclient.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

private const val NOTIFICATION_CHANNEL_ID = "background_sync_status"
private const val NOTIFICATION_ID = 3001
private const val IDLE_CHECK_INTERVAL_MS = 60_000L // how often it checks for new files while otherwise idle

/**
 * Keeps backup running continuously in the background via a genuine
 * foreground service - the only reliable way to survive Android's Doze
 * mode and per-OEM background-kill behavior long-term. Shows a silent
 * (no sound/vibration), low-priority, ongoing notification with the
 * current state, which is both required by Android for foreground
 * services and doubles as a visible "yes, it's actually running" signal.
 *
 * Only ever started from contexts Android explicitly allows starting a
 * foreground service from in the background: right after the user unlocks
 * the app (foreground/user-interactive), or on BOOT_COMPLETED (an
 * explicit platform exemption). It is deliberately never started from a
 * WorkManager background execution, which would risk a
 * BackgroundServiceStartNotAllowedException on Android 12+.
 */
class BackgroundSyncService : Service() {

    private val job = SupervisorJob()
    private val exceptionHandler = kotlinx.coroutines.CoroutineExceptionHandler { _, _ ->
        // Any unhandled exception inside the sync loop stops here instead of
        // crashing the app process - the periodic WorkManager fallback still
        // covers backup, and the service will simply be restarted (START_STICKY)
        // or on next app open.
    }
    private val scope = CoroutineScope(job + exceptionHandler)
    private val wakeSignal = Channel<Unit>(Channel.CONFLATED)

    override fun onCreate() {
        super.onCreate()
        try {
            createChannelIfNeeded()
            startForegroundCompat(buildNotification("Starting..."))
            scope.launch { runLoop() }
        } catch (e: Throwable) {
            // If foreground promotion itself fails (rare OEM/platform edge case),
            // stop cleanly rather than crashing the whole app process - the
            // periodic WorkManager fallback still covers backup either way.
            stopSelf()
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_WAKE) {
            wakeSignal.trySend(Unit)
        }
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        job.cancel()
        super.onDestroy()
    }

    private suspend fun runLoop() {
        while (job.isActive) {
            try {
                val preferences = BackupPreferences(applicationContext)

                if (preferences.isPaused()) {
                    updateNotification("Backup paused")
                } else {
                    updateNotification("Checking for changes...")
                    val result = BackupEngine.runBackupPass(applicationContext)
                    val statusText = when {
                        result.skippedReason == "offline" -> "Server is offline, waiting for response"
                        result.skippedReason == "wrong network" -> "Waiting for Wi-Fi"
                        result.skippedReason == "not paired" -> "Not set up yet"
                        result.uploadedCount > 0 -> "Backed up ${result.uploadedCount} item${if (result.uploadedCount == 1) "" else "s"}"
                        result.pendingCount > 0 -> "${result.pendingCount} of ${result.totalCount} pending"
                        else -> "All photos and videos backed up"
                    }
                    updateNotification(statusText)
                }
            } catch (e: Throwable) {
                // One bad pass (transient network error, unexpected file-system
                // state, etc.) shouldn't kill the whole loop - just try again
                // next tick.
                updateNotification("Retrying...")
            }

            // Wait for either the idle interval to elapse, or an explicit wake
            // signal (pause/resume tapped, app opened) to check again sooner -
            // this is what makes Pause/Resume feel instant instead of waiting
            // up to a full minute for the next natural loop tick.
            withTimeoutOrNull(IDLE_CHECK_INTERVAL_MS) { wakeSignal.receive() }
        }
    }

    private fun createChannelIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val channel = NotificationChannel(
                NOTIFICATION_CHANNEL_ID,
                "Background sync",
                NotificationManager.IMPORTANCE_MIN // silent and minimally intrusive - just a status line
            ).apply {
                setShowBadge(false)
            }
            manager.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(statusText: String): Notification {
        val openAppIntent = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, NOTIFICATION_CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentTitle("localStorage")
            .setContentText(statusText)
            .setOngoing(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .setContentIntent(openAppIntent)
            .build()
    }

    private fun updateNotification(statusText: String) {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.notify(NOTIFICATION_ID, buildNotification(statusText))
    }

    private fun startForegroundCompat(notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceCompat.startForeground(
                this,
                NOTIFICATION_ID,
                notification,
                android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    companion object {
        private const val ACTION_WAKE = "com.infdev.storageclient.ACTION_WAKE_SYNC"

        /** Start the service - safe to call even if already running (Android just reuses it). */
        /** Start the service - safe to call even if already running (Android just reuses it). Never throws - a failed start (rare OEM/Doze edge cases) degrades to the periodic WorkManager fallback instead of crashing the app. */
        fun start(context: Context) {
            try {
                val intent = Intent(context, BackgroundSyncService::class.java)
                ContextCompat.startForegroundService(context, intent)
            } catch (e: Throwable) {
                // Foreground service start can be refused in rare background-execution
                // edge cases even from otherwise-allowed contexts. GalleryBackupWorker's
                // periodic run still covers backup in that case - just less immediately.
            }
        }

        /** Nudges a running service to re-check immediately instead of waiting for its next idle tick - e.g. after Pause/Resume. */
        fun wake(context: Context) {
            try {
                val intent = Intent(context, BackgroundSyncService::class.java).setAction(ACTION_WAKE)
                ContextCompat.startForegroundService(context, intent)
            } catch (e: Throwable) {
                // Non-fatal - see start() above for why this can occasionally be refused.
            }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, BackgroundSyncService::class.java))
        }
    }
}
