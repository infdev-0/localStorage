package com.infdev.storageclient.ui.screens

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.infdev.storageclient.backup.BackgroundSyncService
import com.infdev.storageclient.backup.BackupMode
import com.infdev.storageclient.backup.BackupPreferences
import com.infdev.storageclient.backup.GalleryBackupWorker
import com.infdev.storageclient.data.Outbox
import com.infdev.storageclient.engine.EngineHolder
import com.infdev.storageclient.engine.FreeSpace
import com.infdev.storageclient.ui.components.FluidSwitch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Backup and sync: progress, network rules, folders, waiting changes and freeing phone space. */
@Composable
fun BackupScreen() {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    val prefs = remember { BackupPreferences(context) }
    val status by EngineHolder.status.collectAsState()
    val waiting by Outbox.pending.collectAsState()
    val refused by Outbox.failed.collectAsState()
    var paused by remember { mutableStateOf(prefs.isPaused()) }
    var mode by remember { mutableStateOf(prefs.getMode()) }
    var folders by remember { mutableStateOf(false) }
    var checking by remember { mutableStateOf(false) }
    var plan by remember { mutableStateOf<FreeSpace.Plan?>(null) }
    var result by remember { mutableStateOf<String?>(null) }

    if (folders) {
        FolderSyncScreen { folders = false }
        return
    }

    fun setMode(m: BackupMode) {
        mode = m
        prefs.setMode(m)
        EngineHolder.applyConditions(context)
        GalleryBackupWorker.schedule(context)
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp).animateContentSize(spring(stiffness = 300f)),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("Backup and sync", style = MaterialTheme.typography.headlineSmall)
        val st = status
        if (st != null) {
            val total = st.totalLocal.toInt() - st.excluded.toInt()
            val done = (total - st.pending.toInt()).coerceAtLeast(0)
            val progress by animateFloatAsState(if (total <= 0) 1f else done / total.toFloat(), spring(stiffness = 100f), label = "backup")
            LinearProgressIndicator(
                progress = { progress },
                modifier = Modifier.fillMaxWidth().height(6.dp),
                color = Color.White,
                trackColor = MaterialTheme.colorScheme.surfaceVariant
            )
            Text(EngineHolder.describe(st))
            Text(
                "$done of $total on this phone backed up" + if (st.failed.toInt() > 0) " · ${st.failed} will retry" else "",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Button(onClick = {
            EngineHolder.startSync(context)
            scope.launch(Dispatchers.IO) { EngineHolder.scan(context); EngineHolder.all(context).forEach { it.second.syncNow() } }
            Outbox.kick()
        }, modifier = Modifier.fillMaxWidth()) { Text("Back up now") }
        SwitchRow("Pause backup", null, paused) {
            paused = it
            prefs.setPaused(it)
            EngineHolder.applyConditions(context)
            BackgroundSyncService.wake(context)
        }
        SwitchRow("Use Wi-Fi", null, mode != BackupMode.CELLULAR_ONLY) {
            setMode(if (it) BackupMode.BOTH else BackupMode.CELLULAR_ONLY)
        }
        SwitchRow("Use mobile data", null, mode != BackupMode.WIFI_ONLY) {
            setMode(if (it) BackupMode.BOTH else BackupMode.WIFI_ONLY)
        }
        OutlinedButton(onClick = { folders = true }, modifier = Modifier.fillMaxWidth()) { Text("Choose folders and servers") }

        Divider(color = MaterialTheme.colorScheme.outline)
        Text("Free up space", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium)
        Text(
            "Removes photos and videos from this phone that every server they sync to already has. " +
                "Each server is checked first; if one can't be reached, nothing it should hold is removed.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        OutlinedButton(
            enabled = !checking,
            onClick = {
                checking = true
                result = null
                scope.launch {
                    val found = withContext(Dispatchers.IO) { FreeSpace.plan(context) }
                    checking = false
                    if (found.paths.isEmpty()) result = found.note ?: "Nothing to remove." else plan = found
                }
            },
            modifier = Modifier.fillMaxWidth()
        ) { Text(if (checking) "Checking servers…" else "Check what can be removed") }
        result?.let { Text(it, style = MaterialTheme.typography.bodySmall) }

        if (waiting.isNotEmpty() || refused.isNotEmpty()) {
            Divider(color = MaterialTheme.colorScheme.outline)
            if (waiting.isNotEmpty()) {
                Text("${waiting.size} change${if (waiting.size == 1) "" else "s"} waiting for the server")
            }
            refused.forEach { Text(it, style = MaterialTheme.typography.bodySmall) }
            if (refused.isNotEmpty()) TextButton(onClick = { Outbox.clearFailed() }) { Text("Dismiss") }
        }
    }

    plan?.let { p ->
        AlertDialog(
            onDismissRequest = { plan = null },
            title = { Text("Remove ${p.paths.size} item${if (p.paths.size == 1) "" else "s"}?") },
            text = { Text("Frees ${formatStorageSize(p.bytes)}. The copies on your servers stay." + (p.note?.let { "\n\n$it" } ?: "")) },
            confirmButton = {
                TextButton(onClick = {
                    plan = null
                    scope.launch {
                        val n = withContext(Dispatchers.IO) { FreeSpace.delete(context, p.paths) }
                        result = "Removed $n item${if (n == 1) "" else "s"} from this phone."
                    }
                }) { Text("Remove") }
            },
            dismissButton = { TextButton(onClick = { plan = null }) { Text("Cancel") } }
        )
    }
}

@Composable
fun SwitchRow(title: String, subtitle: String?, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.weight(1f)) {
            Text(title)
            if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        FluidSwitch(checked, onChange)
    }
}
