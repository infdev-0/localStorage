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
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import com.infdev.storageclient.MainActivity
import com.infdev.storageclient.engine.EngineHolder
import kotlinx.coroutines.delay
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

private const val NOTIFICATION_CHANNEL_ID = "background_sync_status"
private const val NOTIFICATION_ID = 3001
private const val SAFETY_SCAN_INTERVAL_MS = 10 * 60_000L // MediaStore observer handles new photos instantly; this is only a backstop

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
    private val scope = CoroutineScope(job + kotlinx.coroutines.Dispatchers.IO + exceptionHandler)
    private val wakeSignal = Channel<Unit>(Channel.CONFLATED)

    override fun onCreate() {
        super.onCreate()
        try {
            createChannelIfNeeded()
            startForegroundCompat(buildNotification("Starting..."))
            registerMediaObserver()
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
            EngineHolder.applyConditions(applicationContext)
            wakeSignal.trySend(Unit)
        }
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        try { contentResolver.unregisterContentObserver(mediaObserver) } catch (e: Throwable) {}
        job.cancel()
        super.onDestroy()
    }

    /**
     * The Rust engine runs its own upload thread; this loop only (1) triggers incremental
     * scans - instantly when MediaStore reports a new photo, plus a slow safety net - and
     * (2) mirrors engine status into the silent notification, updating it only when the
     * text actually changes.
     */
    private suspend fun runLoop() {
        val ctx = applicationContext
        EngineHolder.startSync(ctx)
        var lastScan = 0L
        var lastText = ""
        while (job.isActive) {
            try {
                val requested = scanRequested.getAndSet(false)
                if (requested) delay(2500) // let the camera finish writing
                val now = System.currentTimeMillis()
                if (requested || lastScan == 0L || now - lastScan > SAFETY_SCAN_INTERVAL_MS) {
                    EngineHolder.scan(ctx)
                    lastScan = now
                }
                val text = EngineHolder.describe(EngineHolder.get(ctx)?.status())
                if (text != lastText) {
                    lastText = text
                    updateNotification(text)
                }
            } catch (e: Throwable) {
                // One bad tick must never kill the loop or the process.
            }
            withTimeoutOrNull(if (lastText.startsWith("Backing up")) 2_000L else 15_000L) { wakeSignal.receive() }
        }
    }

    private val scanRequested = java.util.concurrent.atomic.AtomicBoolean(false)

    private val mediaObserver = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) {
            scanRequested.set(true)
            wakeSignal.trySend(Unit)
        }
    }

    private fun registerMediaObserver() {
        try {
            contentResolver.registerContentObserver(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, true, mediaObserver)
            contentResolver.registerContentObserver(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, true, mediaObserver)
        } catch (e: Throwable) {
            // Falls back to the safety-net scan interval.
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

        /** Stop the keep-alive service (Settings -> Keep alive off). */
        fun stop(context: Context) {
            try { context.stopService(Intent(context, BackgroundSyncService::class.java)) } catch (_: Throwable) {}
        }

        /** Start the service - safe to call even if already running (Android just reuses it). */
        /** Start the service - safe to call even if already running (Android just reuses it). Never throws - a failed start (rare OEM/Doze edge cases) degrades to the periodic WorkManager fallback instead of crashing the app. */
        fun start(context: Context) {
            if (!BackupPreferences(context).isKeepAlive()) return // user turned the silent keep-alive off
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
