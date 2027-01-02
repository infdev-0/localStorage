package com.infdev.storageclient.ui.screens

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.infdev.storageclient.backup.BackgroundSyncService
import com.infdev.storageclient.backup.BackupPreferences
import com.infdev.storageclient.data.FileRepository
import com.infdev.storageclient.data.QuotaInfo
import com.infdev.storageclient.media.CacheManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

/** Bytes -> "12.4 GB". */
fun formatStorageSize(bytes: Long): String {
    if (bytes < 1024) return "$bytes B"
    val units = arrayOf("KB", "MB", "GB", "TB")
    var v = bytes.toDouble() / 1024
    var i = 0
    while (v >= 1024 && i < units.lastIndex) { v /= 1024; i++ }
    return String.format(Locale.US, if (v >= 100) "%.0f %s" else "%.1f %s", v, units[i])
}

/** Server storage: how much of the space the server allots is used. Display only. */
@Composable
fun ServerStorageSection(fileRepository: FileRepository) {
    var quota by remember { mutableStateOf<QuotaInfo?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    suspend fun load() {
        fileRepository.quota()
            .onSuccess {
                quota = it; error = null
            }
            .onFailure { error = "Server offline. Showing nothing until it is reachable." }
    }
    LaunchedEffect(Unit) { load() }

    Text("Server storage", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium)
    val q = quota
    if (q == null) {
        Text(error ?: "Loading...", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    } else {
        val total = q.limit ?: q.disk_total
        val target = if (total > 0) (q.used.toFloat() / total).coerceIn(0f, 1f) else 0f
        val progress by animateFloatAsState(target, tween(450), label = "quota-progress")
        LinearProgressIndicator(
            progress = { progress },
            modifier = Modifier.fillMaxWidth().height(6.dp),
            color = MaterialTheme.colorScheme.onBackground,
            trackColor = MaterialTheme.colorScheme.surfaceVariant
        )
        Text(
            if (q.limit != null) "${formatStorageSize(q.used)} used of ${formatStorageSize(q.limit)} allotted · ${formatStorageSize(q.free)} left"
            else "${formatStorageSize(q.used)} used · no limit set · ${formatStorageSize(q.disk_free)} free on the server disk",
            style = MaterialTheme.typography.bodyMedium
        )
        Text(
            "The limit is set on the server (localstorage quota --set <GB>). When it is reached new uploads are refused; nothing is deleted.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

/** Thumbnail cache size limit + clear. Only small thumbnails (and video frames) are ever cached. */
@Composable
fun CacheSection() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var limit by remember { mutableStateOf(CacheManager.limitMb(context)) }
    var used by remember { mutableStateOf(0L) }
    var cleared by remember { mutableStateOf(false) }

    suspend fun measure() { used = withContext(Dispatchers.IO) { CacheManager.usedBytes(context) } }
    LaunchedEffect(Unit) { measure() }

    Text("Cache", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium)
    Text(
        "Photo and video thumbnails are kept so the Gallery opens instantly. Videos only cache a small preview frame, never the video itself.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
    Text("Using ${formatStorageSize(used)} of ${limit} MB", style = MaterialTheme.typography.bodyMedium)
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        for (mb in CacheManager.OPTIONS_MB) {
            val label = if (mb >= 1024) "${mb / 1024} GB" else "$mb MB"
            val pick = {
                limit = mb
                scope.launch(Dispatchers.IO) { CacheManager.setLimitMb(context, mb); measure() }
                Unit
            }
            if (mb == limit) Button(onClick = pick, contentPadding = PaddingValues(horizontal = 10.dp)) { Text(label, style = MaterialTheme.typography.labelMedium) }
            else OutlinedButton(onClick = pick, contentPadding = PaddingValues(horizontal = 10.dp)) { Text(label, style = MaterialTheme.typography.labelMedium) }
        }
    }
    OutlinedButton(onClick = {
        scope.launch {
            withContext(Dispatchers.IO) { CacheManager.clearAll(context) }
            measure()
            cleared = true
        }
    }) { Text(if (cleared) "Cache cleared" else "Clear cache") }
}

/** Silent foreground notification that keeps the sync service alive. */
@Composable
fun KeepAliveSection() {
    val context = LocalContext.current
    val prefs = remember { BackupPreferences(context) }
    var on by remember { mutableStateOf(prefs.isKeepAlive()) }

    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.weight(1f)) {
            Text("Keep alive", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium)
            Text(
                "Shows a silent notification so Android keeps backup running in the background.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        com.infdev.storageclient.ui.components.FluidSwitch(on, {
            on = it
            prefs.setKeepAlive(it)
            if (it) BackgroundSyncService.start(context) else BackgroundSyncService.stop(context)
        })
    }
}
