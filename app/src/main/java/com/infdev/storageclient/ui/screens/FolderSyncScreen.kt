package com.infdev.storageclient.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.infdev.storageclient.backup.ExcludedFoldersStore
import com.infdev.storageclient.data.SecureCredentialStore
import com.infdev.storageclient.engine.EngineHolder
import com.infdev.storageclient.media.DiscoverableFolder
import com.infdev.storageclient.media.FolderDiscovery
import com.infdev.storageclient.media.LocalMediaItem
import com.infdev.storageclient.media.MediaKind
import com.infdev.storageclient.media.MediaScanner
import com.infdev.storageclient.media.ThumbnailCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Which folders back up to which server. Shown before a new server syncs anything, and any time
 * from the Backup tab.
 */
@Composable
fun FolderSyncScreen(onDone: () -> Unit) {
    val context = LocalContext.current.applicationContext
    val servers = remember { SecureCredentialStore(context).servers() }
    val stores = remember { servers.associate { it.id to ExcludedFoldersStore(context, it.id) } }
    var excluded by remember { mutableStateOf(stores.mapValues { it.value.getExcludedFolders() }) }
    var folders by remember { mutableStateOf<List<DiscoverableFolder>?>(null) }

    LaunchedEffect(Unit) { folders = withContext(Dispatchers.IO) { FolderDiscovery.discoverGalleryFolders() } }

    fun finish() {
        stores.values.forEach { it.confirm() }
        kotlin.concurrent.thread {
            EngineHolder.scan(context)
            EngineHolder.startSync(context)
        }
        onDone()
    }
    BackHandler { finish() }

    Column(Modifier.fillMaxSize().background(Color.Black).statusBarsPadding().padding(horizontal = 20.dp)) {
        Spacer(Modifier.height(16.dp))
        Text("What should be backed up?", style = MaterialTheme.typography.headlineSmall)
        Text(
            "A filled name means the folder syncs to that server. Nothing uploads from a new server until you continue.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(12.dp))
        val list = folders
        if (list == null) {
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = Color.White)
            }
        } else {
            LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                if (list.isEmpty()) item { Text("No photo or video folders found yet.") }
                items(list, key = { it.absolutePath }) { folder ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        FolderThumbnail(folder.absolutePath)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(folder.displayName, style = MaterialTheme.typography.bodyLarge, maxLines = 1)
                            val targets = servers.filter { folder.absolutePath !in excluded[it.id].orEmpty() }
                            Text(
                                "${folder.itemCount} item${if (folder.itemCount == 1) "" else "s"} · " +
                                    if (targets.isEmpty()) "not synced" else "syncing to " + targets.joinToString { it.name },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Row(Modifier.horizontalScroll(rememberScrollState()).padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                servers.forEach { server ->
                                    val current = excluded[server.id].orEmpty()
                                    val on = folder.absolutePath !in current
                                    FillChip(server.name, on) {
                                        val next = if (on) current + folder.absolutePath else current - folder.absolutePath
                                        stores[server.id]?.setExcludedFolders(next)
                                        excluded = excluded + (server.id to next)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        Button(onClick = { finish() }, modifier = Modifier.fillMaxWidth().navigationBarsPadding().padding(vertical = 12.dp)) {
            Text("Continue")
        }
    }
}

/** A name box that fills light white when selected. */
@Composable
fun FillChip(text: String, selected: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val fill by animateColorAsState(if (selected) Color(0xFFE8E8E8) else Color.Transparent, spring(stiffness = 300f), label = "fill")
    val ink by animateColorAsState(if (selected) Color.Black else Color.White, spring(stiffness = 300f), label = "ink")
    Text(
        text,
        color = ink,
        maxLines = 1,
        style = MaterialTheme.typography.labelMedium,
        modifier = modifier
            .clip(RoundedCornerShape(50))
            .background(fill)
            .border(1.dp, Color(0xFF555555), RoundedCornerShape(50))
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 7.dp)
    )
}

@Composable
private fun FolderThumbnail(path: String) {
    val context = LocalContext.current
    val thumb by produceState<File?>(null, path) {
        value = withContext(Dispatchers.IO) {
            val newest = File(path).listFiles()
                ?.filter { it.isFile && !it.name.startsWith(".") }
                ?.filter { MediaScanner.kindForExtension(it.extension).let { k -> k == MediaKind.IMAGE || k == MediaKind.VIDEO } }
                ?.maxByOrNull { it.lastModified() }
            newest?.let {
                ThumbnailCache.getOrCreate(
                    context,
                    LocalMediaItem(it, MediaScanner.kindForExtension(it.extension), it.length(), it.lastModified())
                )
            }
        }
    }
    Box(Modifier.size(64.dp).clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceVariant)) {
        thumb?.let { AsyncImage(model = it, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()) }
    }
}
