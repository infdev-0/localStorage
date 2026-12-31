package com.infdev.storageclient.ui.components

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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.infdev.storageclient.backup.BackgroundSyncService
import com.infdev.storageclient.backup.BackupPreferences
import com.infdev.storageclient.backup.BackupStateStore
import com.infdev.storageclient.backup.GalleryBackupWorker
import com.infdev.storageclient.engine.EngineHolder
import uniffi.storage_engine.Phase
import uniffi.storage_engine.Route
import com.infdev.storageclient.data.ConnectionType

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

    val status by EngineHolder.status.collectAsState()
    val isRunning = status?.phase == Phase.SYNCING || status?.phase == Phase.RECONCILING
    val isOffline = connectionType == ConnectionType.OFFLINE
    val showSpinner = isRunning && !paused && !isOffline
    val rotation = rememberSyncRotation(active = showSpinner)

    IconButton(onClick = { showSheet = true }) {
        when {
            showSpinner -> SyncArrows(rotation = rotation, size = 20.dp, color = MaterialTheme.colorScheme.onBackground, strokeWidth = 2.dp)
            paused || isOffline -> Icon(Icons.Filled.CloudOff, contentDescription = "Backup status")
            else -> Icon(Icons.Filled.CloudDone, contentDescription = "Backup status")
        }
    }

    if (showSheet) {
        SyncStatusSheet(
            connectionType = connectionType,
            paused = paused,
            onPausedChange = {
                paused = it
                preferences.setPaused(it)
                EngineHolder.applyConditions(context)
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
    connectionType: ConnectionType?,
    paused: Boolean,
    onPausedChange: (Boolean) -> Unit,
    onDismiss: () -> Unit
) {
    var showExcludedFolders by remember { mutableStateOf(false) }
    val status by EngineHolder.status.collectAsState()

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(modifier = Modifier.padding(24.dp).fillMaxWidth()) {
            Text("Backup", style = MaterialTheme.typography.headlineSmall)
            Spacer(Modifier.height(4.dp))
            Text(
                connectionStatusText(connectionType, status?.route),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(20.dp))

            val st = status
            if (st == null) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            } else {
                val total = st.totalLocal.toInt() - st.excluded.toInt()
                val pending = st.pending.toInt()
                val backedUp = (total - pending).coerceAtLeast(0)
                val progress = if (total <= 0) 1f else backedUp / total.toFloat()

                LinearProgressIndicator(
                    progress = { progress },
                    modifier = Modifier.fillMaxWidth().height(6.dp),
                    color = MaterialTheme.colorScheme.onBackground,
                    trackColor = MaterialTheme.colorScheme.surfaceVariant
                )
                Spacer(Modifier.height(12.dp))
                Text(EngineHolder.describe(st), style = MaterialTheme.typography.bodyLarge)
                Spacer(Modifier.height(4.dp))
                Text(
                    "$backedUp of $total on this phone backed up" +
                        (if (st.failed.toInt() > 0) " · ${st.failed} will retry" else "") +
                        (if (st.excluded.toInt() > 0) " · ${st.excluded} excluded" else ""),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (st.phase == Phase.SYNCING && st.currentPath.isNotEmpty()) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        st.currentPath.substringAfterLast('/'),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1
                    )
                }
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

private fun connectionStatusText(connectionType: ConnectionType?, route: Route?): String = when {
    route == Route.LAN -> "Server connected · Local WiFi"
    route == Route.INTERNET -> "Server connected · Internet"
    connectionType == ConnectionType.LOCAL_WIFI -> "Server connected · Local WiFi"
    connectionType == ConnectionType.INTERNET -> "Server connected · Internet"
    connectionType == ConnectionType.OFFLINE -> "Server offline, waiting for response"
    else -> "Checking connection..."
}
