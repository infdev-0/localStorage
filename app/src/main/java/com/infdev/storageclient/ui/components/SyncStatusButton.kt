package com.infdev.storageclient.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.CloudSync
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.PauseCircle
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.work.WorkInfo
import com.infdev.storageclient.backup.BackgroundSyncService
import com.infdev.storageclient.backup.BackupEngine
import com.infdev.storageclient.backup.BackupEvents
import com.infdev.storageclient.backup.BackupPreferences
import com.infdev.storageclient.backup.BackupStateStore
import com.infdev.storageclient.backup.GalleryBackupWorker
import com.infdev.storageclient.data.ConnectionType
import com.infdev.storageclient.media.MediaScanner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Top-right cloud icon reflecting live backup state: spinning arrows while a
 * backup pass is actually running (from either the continuous service or
 * the periodic fallback worker), a checkmark once everything's synced, and
 * a paused/warning glyph when offline or manually paused. Tapping it opens
 * the full sync status sheet with progress, totals, Pause/Resume, and
 * folder-exclusion management.
 */
@Composable
fun SyncStatusButton(backupStateStore: BackupStateStore, connectionType: ConnectionType?) {
    val context = LocalContext.current
    var showSheet by remember { mutableStateOf(false) }
    val preferences = remember { BackupPreferences(context) }
    var paused by remember { mutableStateOf(preferences.isPaused()) }

    val workInfos by GalleryBackupWorker.observeWorkState(context)
        .collectAsState(initial = emptyList())
    val engineRunning by BackupEngine.isRunning.collectAsState()
    val isRunning = engineRunning || workInfos.any { it.state == WorkInfo.State.RUNNING }
    val isOffline = connectionType == ConnectionType.OFFLINE

    val infiniteTransition = rememberInfiniteTransition(label = "sync-spin")
    val rotation by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(tween(1400, easing = LinearEasing), RepeatMode.Restart),
        label = "rotation"
    )

    val icon = when {
        paused || isOffline -> Icons.Filled.CloudOff
        isRunning -> Icons.Filled.CloudSync
        else -> Icons.Filled.CloudDone
    }

    IconButton(onClick = { showSheet = true }) {
        Icon(
            imageVector = icon,
            contentDescription = "Backup status",
            modifier = if (isRunning && !paused && !isOffline) Modifier.rotate(rotation) else Modifier
        )
    }

    if (showSheet) {
        SyncStatusSheet(
            backupStateStore = backupStateStore,
            connectionType = connectionType,
            paused = paused,
            onPausedChange = {
                paused = it
                preferences.setPaused(it)
                // Nudge the running service to reflect the change within seconds
                // instead of waiting for its next idle-interval tick.
                BackgroundSyncService.wake(context)
                if (!it) GalleryBackupWorker.runNow(context)
            },
            onDismiss = { showSheet = false }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SyncStatusSheet(
    backupStateStore: BackupStateStore,
    connectionType: ConnectionType?,
    paused: Boolean,
    onPausedChange: (Boolean) -> Unit,
    onDismiss: () -> Unit
) {
    var pendingCount by remember { mutableStateOf<Int?>(null) }
    var totalCount by remember { mutableStateOf(0) }
    var totalUploadedBytes by remember { mutableStateOf(0L) }
    var showExcludedFolders by remember { mutableStateOf(false) }

    // Re-checks whenever anything backs up/unbacks-up anywhere in the app
    // (this sheet open or not), so the numbers here are always current
    // without needing to close and reopen the sheet.
    val backupVersion by BackupEvents.version.collectAsState()

    LaunchedEffect(backupVersion) {
        withContext(Dispatchers.IO) {
            val items = MediaScanner.scanGalleryItems()
            val pending = items.count { !backupStateStore.isBackedUp(it.file.absolutePath, it.lastModified) }
            pendingCount = pending
            totalCount = items.size
            totalUploadedBytes = backupStateStore.getTotalUploadedBytes()
        }
    }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(modifier = Modifier.padding(24.dp).fillMaxWidth()) {
            Text("Backup", style = MaterialTheme.typography.headlineSmall)
            Spacer(Modifier.height(4.dp))
            Text(
                connectionStatusText(connectionType),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(20.dp))

            val pending = pendingCount
            if (pending == null) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            } else {
                val backedUp = totalCount - pending
                val progress = if (totalCount == 0) 1f else backedUp / totalCount.toFloat()

                LinearProgressIndicator(
                    progress = { progress },
                    modifier = Modifier.fillMaxWidth().height(6.dp),
                    color = MaterialTheme.colorScheme.onBackground,
                    trackColor = MaterialTheme.colorScheme.surfaceVariant
                )
                Spacer(Modifier.height(12.dp))
                Text(
                    if (pending == 0) "All photos and videos backed up"
                    else "$pending of $totalCount remaining in queue",
                    style = MaterialTheme.typography.bodyLarge
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    "$backedUp total items backed up · ${formatBytes(totalUploadedBytes)} uploaded",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Spacer(Modifier.height(24.dp))
            Divider(color = MaterialTheme.colorScheme.outline)
            Spacer(Modifier.height(16.dp))

            Button(
                onClick = { onPausedChange(!paused) },
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.onBackground,
                    contentColor = MaterialTheme.colorScheme.background
                )
            ) {
                Icon(
                    if (paused) Icons.Filled.PlayCircle else Icons.Filled.PauseCircle,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.width(8.dp))
                Text(if (paused) "Resume Backup" else "Pause Backup")
            }

            Spacer(Modifier.height(8.dp))

            OutlinedButton(
                onClick = { showExcludedFolders = true },
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.Filled.CreateNewFolder, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("Exclude folders from backup")
            }

            Spacer(Modifier.height(12.dp))
        }
    }

    if (showExcludedFolders) {
        ExcludedFoldersSheet(onDismiss = { showExcludedFolders = false })
    }
}

private fun connectionStatusText(connectionType: ConnectionType?): String = when (connectionType) {
    ConnectionType.LOCAL_WIFI -> "Server connected · Local WiFi"
    ConnectionType.INTERNET -> "Server connected · Internet"
    ConnectionType.OFFLINE -> "Server offline, waiting for response"
    null -> "Checking connection..."
}

private fun formatBytes(bytes: Long): String {
    val kb = bytes / 1024.0
    val mb = kb / 1024.0
    val gb = mb / 1024.0
    return when {
        gb >= 1 -> "%.2f GB".format(gb)
        mb >= 1 -> "%.1f MB".format(mb)
        kb >= 1 -> "%.1f KB".format(kb)
        else -> "$bytes B"
    }
}
