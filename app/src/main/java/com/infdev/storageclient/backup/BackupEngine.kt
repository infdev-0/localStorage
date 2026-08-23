package com.infdev.storageclient.backup

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Environment
import com.infdev.storageclient.data.FileRepository
import com.infdev.storageclient.data.NetworkClient
import com.infdev.storageclient.data.SecureCredentialStore
import com.infdev.storageclient.data.SessionRepository
import com.infdev.storageclient.media.GalleryMerger
import com.infdev.storageclient.media.MediaScanner
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class BackupPassResult(
    val ranAt: Long = System.currentTimeMillis(),
    val uploadedCount: Int = 0,
    val skippedAlreadyOnServer: Int = 0,
    val pendingCount: Int = 0,
    val totalCount: Int = 0,
    val hadFailure: Boolean = false,
    val skippedReason: String? = null // e.g. "paused", "offline", "wrong network"
)

/**
 * The actual backup logic, shared by GalleryBackupWorker (periodic
 * WorkManager fallback) and BackgroundSyncService (continuous foreground
 * service) so both stay in sync and there's only one place this is
 * implemented.
 *
 * Reinstall-safe by design: before uploading anything, it fetches one
 * recursive listing of what's already on the server and skips re-uploading
 * any local file that's already there (matched by the same relative path
 * derivation used for uploads). This means reinstalling the app - which
 * wipes BackupStateStore's local "already uploaded" record - doesn't cause
 * duplicate uploads; the first backup pass after reinstall just quietly
 * re-marks everything already present as backed-up instead of re-sending it.
 */
object BackupEngine {

    private const val REMOTE_GALLERY_ROOT = "Photos and Videos"

    private val _isRunning = MutableStateFlow(false)
    /** True only while a backup pass is actively executing - whichever component (service or worker) is running it. */
    val isRunning: StateFlow<Boolean> = _isRunning.asStateFlow()

    suspend fun runBackupPass(context: Context): BackupPassResult {
        _isRunning.value = true
        try {
            return runBackupPassInternal(context)
        } finally {
            _isRunning.value = false
        }
    }

    private suspend fun runBackupPassInternal(context: Context): BackupPassResult {
        val preferences = BackupPreferences(context)
        if (preferences.isPaused()) {
            return BackupPassResult(skippedReason = "paused")
        }
        if (preferences.getMode() == BackupMode.CELLULAR_ONLY && isOnWifi(context)) {
            return BackupPassResult(skippedReason = "wrong network")
        }

        val credentialStore = SecureCredentialStore(context)
        if (!credentialStore.isPaired()) {
            return BackupPassResult(skippedReason = "not paired")
        }

        val networkClient = NetworkClient(credentialStore)
        val session = SessionRepository(credentialStore, networkClient)
        val fileRepository = FileRepository(networkClient, session)
        val backupState = BackupStateStore(context)
        val excludedFolders = ExcludedFoldersStore(context).getExcludedFolders()

        val loginResult = session.login()
        if (loginResult.isFailure) {
            return BackupPassResult(skippedReason = "offline")
        }

        val rootPath = Environment.getExternalStorageDirectory().absolutePath
        val allItems = MediaScanner.scanGalleryItems()
        val items = allItems.filter { item ->
            excludedFolders.none { folder -> item.file.absolutePath.startsWith("$folder/") }
        }

        val candidates = items.filter { !backupState.isBackedUp(it.file.absolutePath, it.lastModified) }
        if (candidates.isEmpty()) {
            return BackupPassResult(pendingCount = 0, totalCount = items.size)
        }

        // One recursive remote listing up front, reused for every candidate's
        // duplicate check below - this is what makes reinstall-reconciliation
        // and the general duplicate check cheap (one listing pass, not one
        // network round-trip per file).
        val remoteFiles = try {
            GalleryMerger.listRemoteFilesRecursivePublic(fileRepository, REMOTE_GALLERY_ROOT)
        } catch (e: Exception) {
            emptyList()
        }
        val remotePaths = remoteFiles.map { it.path }.toHashSet()

        var uploadedCount = 0
        var skippedAlreadyOnServer = 0
        var anyFailure = false

        for (item in candidates) {
            val relativeToRoot = item.file.absolutePath.removePrefix(rootPath).trimStart('/', '\\')
            val remotePath = "$REMOTE_GALLERY_ROOT/$relativeToRoot".replace("\\", "/")

            if (remotePaths.contains(remotePath)) {
                // Already on the server (e.g. re-installed the app) - just record it, don't re-send.
                backupState.markBackedUp(item.file.absolutePath, item.lastModified)
                skippedAlreadyOnServer++
                continue
            }

            val result = fileRepository.uploadFile(remotePath, item.file)
            if (result.isSuccess) {
                backupState.markBackedUp(item.file.absolutePath, item.lastModified)
                backupState.addUploadedBytes(item.sizeBytes)
                uploadedCount++
            } else {
                anyFailure = true
            }
        }

        val remainingPending = items.count { !backupState.isBackedUp(it.file.absolutePath, it.lastModified) }

        return BackupPassResult(
            uploadedCount = uploadedCount,
            skippedAlreadyOnServer = skippedAlreadyOnServer,
            pendingCount = remainingPending,
            totalCount = items.size,
            hadFailure = anyFailure
        )
    }

    private fun isOnWifi(context: Context): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val network = cm.activeNetwork ?: return false
        val capabilities = cm.getNetworkCapabilities(network) ?: return false
        return capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
    }
}
