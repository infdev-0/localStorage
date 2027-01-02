package com.infdev.storageclient.ui.components

import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.infdev.storageclient.backup.BackupPreferences
import com.infdev.storageclient.data.ConnectionType
import com.infdev.storageclient.engine.EngineHolder
import uniffi.storage_engine.Phase

/** Top-bar cloud icon reflecting live backup state; tapping it opens the Backup tab. */
@Composable
fun SyncStatusButton(connectionType: ConnectionType?, onClick: () -> Unit) {
    val context = LocalContext.current
    val preferences = remember { BackupPreferences(context) }
    val paused = preferences.isPaused()

    val status by EngineHolder.status.collectAsState()
    val isRunning = status?.phase == Phase.SYNCING || status?.phase == Phase.RECONCILING
    val isOffline = connectionType == ConnectionType.OFFLINE
    val showSpinner = isRunning && !paused && !isOffline
    val rotation = rememberSyncRotation(active = showSpinner)

    IconButton(onClick = onClick) {
        when {
            showSpinner -> SyncArrows(rotation = rotation, size = 20.dp, color = MaterialTheme.colorScheme.onBackground, strokeWidth = 2.dp)
            paused || isOffline -> Icon(Icons.Filled.CloudOff, contentDescription = "Backup status")
            else -> Icon(Icons.Filled.CloudDone, contentDescription = "Backup status")
        }
    }
}
