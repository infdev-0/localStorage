package com.infdev.storageclient.engine

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Environment
import com.infdev.storageclient.backup.BackupEvents
import com.infdev.storageclient.backup.BackupMode
import com.infdev.storageclient.backup.BackupPreferences
import com.infdev.storageclient.backup.ExcludedFoldersStore
import com.infdev.storageclient.data.SecureCredentialStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import uniffi.storage_engine.Conditions
import uniffi.storage_engine.Config
import uniffi.storage_engine.Engine
import uniffi.storage_engine.Phase
import uniffi.storage_engine.ScanResult
import uniffi.storage_engine.SyncStatus
import java.io.File
import java.util.TimeZone

/**
 * Single owner of the Rust engine (uniffi.storage_engine.Engine) for the whole process.
 *
 * The engine owns: media index (SQLite), incremental scan, day-grouped timeline, upload
 * queue, resumable chunked upload, LAN/internet route probing, server reconcile and
 * restore. Kotlin only (a) feeds it conditions (network type, pause, excluded folders),
 * (b) triggers scans, and (c) renders what it returns.
 *
 * Every public function is safe to call from any thread and never throws: if the native
 * library is missing or the engine fails to start, [get] returns null and callers degrade
 * to an empty state instead of crashing the app.
 */
object EngineHolder {

    const val REMOTE_ROOT = "Photos and Videos"

    private val lock = Any()
    /** One engine (own index and upload queue) per server. */
    private val engines = java.util.concurrent.ConcurrentHashMap<String, Engine>()
    @Volatile private var failedToLoad = false
    @Volatile private var networkRegistered = false
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var pollerStarted = false

    private val _status = MutableStateFlow<SyncStatus?>(null)
    /** Latest engine status, polled centrally (cheap) so no screen needs its own loop. */
    val status: StateFlow<SyncStatus?> = _status.asStateFlow()

    /** Set by MainActivity onStart/onStop: polls slower while the app is in the background. */
    @Volatile var inForeground: Boolean = false

    fun storageRoot(): String = Environment.getExternalStorageDirectory().absolutePath

    fun galleryRoots(): List<String> {
        val root = Environment.getExternalStorageDirectory()
        return listOf("DCIM", "Pictures", "Movies").map { File(root, it).absolutePath }
    }

    private fun tzMinutes(): Int = TimeZone.getDefault().getOffset(System.currentTimeMillis()) / 60_000

    private fun buildConfig(ctx: Context, cs: SecureCredentialStore) = Config(
        dbPath = dbFile(ctx, cs.profile()?.id ?: "none").absolutePath,
        lanUrl = com.infdev.storageclient.data.normalizeServerUrl(cs.getLanBaseUrl()).orEmpty(),
        remoteUrl = com.infdev.storageclient.data.normalizeServerUrl(cs.getRemoteBaseUrl()).orEmpty(),
        apiKey = cs.getApiKey().orEmpty(),
        loginCode = cs.getLoginCode().orEmpty(),
        remoteRoot = REMOTE_ROOT,
        storageRoot = storageRoot()
    )

    private fun dbFile(ctx: Context, id: String) = File(ctx.filesDir, "media_index_$id.db")

    /** Engine of the active server, created on first use. Null if not paired or the native lib can't load. */
    fun get(context: Context): Engine? {
        val id = SecureCredentialStore(context.applicationContext).activeId() ?: return null
        return get(context, id)
    }

    fun get(context: Context, serverId: String): Engine? {
        engines[serverId]?.let { return it }
        if (failedToLoad) return null
        synchronized(lock) {
            engines[serverId]?.let { return it }
            val ctx = context.applicationContext
            return try {
                val cs = SecureCredentialStore(ctx, serverId)
                if (cs.profile() == null) return null
                val e = Engine(buildConfig(ctx, cs))
                e.setTimezone(tzMinutes())
                e.setExcludedFolders(ExcludedFoldersStore(ctx, serverId).getExcludedFolders().toList())
                engines[serverId] = e
                if (!networkRegistered) {
                    networkRegistered = true
                    registerNetworkCallback(ctx)
                }
                startPoller()
                applyConditions(ctx)
                e
            } catch (t: Throwable) {
                // UnsatisfiedLinkError (lib missing for this ABI) or EngineException (db open failed).
                failedToLoad = t is UnsatisfiedLinkError
                null
            }
        }
    }

    /** Every configured server with its engine. */
    fun all(context: Context): List<Pair<String, Engine>> =
        SecureCredentialStore(context.applicationContext).servers().mapNotNull { p -> get(context, p.id)?.let { p.id to it } }

    /** Call after servers are added, edited or removed. */
    fun reloadConfig(context: Context) {
        val ctx = context.applicationContext
        val known = SecureCredentialStore(ctx).servers().map { it.id }.toSet()
        for ((id, e) in engines.entries.toList()) {
            try {
                if (id in known) {
                    e.updateConfig(buildConfig(ctx, SecureCredentialStore(ctx, id)))
                } else {
                    engines.remove(id)
                    // Stopping waits for the upload thread, so not on the caller's thread.
                    scope.launch {
                        try { e.stopSync(); e.close() } catch (_: Throwable) {}
                        dbFile(ctx, id).delete()
                    }
                }
            } catch (_: Throwable) {
            }
        }
    }

    /** Pushes pause state, backup-mode and the current network type into every engine's policy. */
    fun applyConditions(context: Context) {
        val ctx = context.applicationContext
        if (engines.isEmpty()) return
        try {
            val prefs = BackupPreferences(ctx)
            val mode = prefs.getMode()
            val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            val caps = cm.activeNetwork?.let { cm.getNetworkCapabilities(it) }
            val online = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
            val unmetered = caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true ||
                caps?.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) == true
            val conditions = Conditions(
                paused = prefs.isPaused(),
                online = online,
                onWifi = unmetered,
                allowWifi = mode != BackupMode.CELLULAR_ONLY,
                allowCellular = mode != BackupMode.WIFI_ONLY
            )
            engines.values.forEach { it.setConditions(conditions) }
        } catch (_: Throwable) {
        }
    }

    /** Incremental scan into every server's index (blocking; cheap when nothing changed). */
    fun scan(context: Context): ScanResult? {
        val ctx = context.applicationContext
        var result: ScanResult? = null
        val active = SecureCredentialStore(ctx).activeId()
        for ((id, e) in all(ctx)) {
            try {
                e.setTimezone(tzMinutes())
                e.setExcludedFolders(ExcludedFoldersStore(ctx, id).getExcludedFolders().toList())
                val r = e.scan(galleryRoots())
                if (id == active) result = r
            } catch (_: Throwable) {
            }
        }
        return result
    }

    /** Starts each engine's background sync thread (idempotent). */
    fun startSync(context: Context) {
        val list = all(context)
        applyConditions(context)
        val ctx = context.applicationContext
        list.forEach { (id, e) ->
            if (ExcludedFoldersStore(ctx, id).isConfirmed()) try { e.startSync() } catch (_: Throwable) {}
        }
    }

    private fun registerNetworkCallback(ctx: Context) {
        try {
            val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            cm.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    applyConditions(ctx)
                    com.infdev.storageclient.data.Outbox.kick()
                }
                override fun onLost(network: Network) = applyConditions(ctx)
                override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) = applyConditions(ctx)
            })
        } catch (_: Throwable) {
        }
    }

    private fun startPoller() {
        if (pollerStarted) return
        pollerStarted = true
        scope.launch {
            var lastVersion = -1L
            while (isActive) {
                var syncing = false
                try {
                    val all = engines.values.map { it.status() }
                    if (all.isNotEmpty()) {
                        // Show whichever server is busy; the version covers all of them.
                        val shown = all.firstOrNull { it.phase == Phase.SYNCING } ?: all.first()
                        var version = 0uL
                        all.forEach { version += it.version }
                        _status.value = shown.copy(version = version)
                        syncing = shown.phase == Phase.SYNCING
                        if (version.toLong() != lastVersion) {
                            lastVersion = version.toLong()
                            BackupEvents.notifyChanged()
                        }
                    }
                } catch (_: Throwable) {
                }
                delay(if (syncing) 500 else if (inForeground) 1200 else 6000)
            }
        }
    }

    /** One human-readable line for the notification and the status sheet. */
    fun describe(s: SyncStatus?): String {
        if (s == null) return "Starting..."
        val pending = s.pending.toInt()
        return when (s.phase) {
            Phase.SYNCING -> {
                val pct = if (s.currentTotal > 0u) (s.currentDone * 100u / s.currentTotal).toInt() else 0
                "Backing up $pending item${if (pending == 1) "" else "s"} · $pct%"
            }
            Phase.WAITING -> s.waitingReason.ifEmpty { "Waiting" }
            Phase.RECONCILING -> "Checking server..."
            else -> if (pending == 0) "All photos and videos backed up" else "$pending waiting to back up"
        }
    }
}
