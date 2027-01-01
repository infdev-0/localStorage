package com.infdev.storageclient.ui.screens

import android.os.Environment
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.DeleteForever
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.infdev.storageclient.backup.BackupEvents
import com.infdev.storageclient.backup.BackupStateStore
import com.infdev.storageclient.data.FileRepository
import com.infdev.storageclient.media.DirectoryChangeDetector
import com.infdev.storageclient.media.LocalMediaItem
import com.infdev.storageclient.media.MediaScanner
import com.infdev.storageclient.media.ThumbnailCache
import com.infdev.storageclient.media.openFileWithSystemPicker
import com.infdev.storageclient.ui.components.PullToRefreshWrapper
import com.infdev.storageclient.ui.components.pressScale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** Survives tab switches so re-entering Music shows instantly instead of re-scanning. */
private object MusicCache {
    var items: List<LocalMediaItem>? = null
    var signature: Long = 0L
}

private fun musicRootFolder(): File = File(Environment.getExternalStorageDirectory(), "Music")

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun MusicScreen(
    fileRepository: FileRepository,
    backupStateStore: BackupStateStore,
    refreshKey: Int,
    onRefresh: () -> Unit
) {
    val context = LocalContext.current
    var items by remember { mutableStateOf(MusicCache.items ?: emptyList()) }
    var loading by remember { mutableStateOf(MusicCache.items == null) }
    var selected by remember { mutableStateOf(setOf<String>()) }
    var uploading by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    suspend fun reload(force: Boolean) {
        if (!force) {
            val newSignature = withContext(Dispatchers.IO) { DirectoryChangeDetector.computeSignature(listOf(musicRootFolder())) }
            if (newSignature == MusicCache.signature && MusicCache.items != null) return
            MusicCache.signature = newSignature
        }
        val scanned = withContext(Dispatchers.IO) { MediaScanner.scanMusicItems() }
        if (force) {
            MusicCache.signature = withContext(Dispatchers.IO) { DirectoryChangeDetector.computeSignature(listOf(musicRootFolder())) }
        }
        items = scanned
        MusicCache.items = scanned
        loading = false
    }

    LaunchedEffect(Unit) {
        if (MusicCache.items == null) {
            loading = true
            reload(force = true)
        } else {
            reload(force = false)
        }
    }

    LaunchedEffect(refreshKey) {
        if (refreshKey != 0) reload(force = false)
    }

    PullToRefreshWrapper(onRefresh = { reload(force = true) }) {
        Box(Modifier.fillMaxSize()) {
            when {
                loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = MaterialTheme.colorScheme.onBackground)
                }
                items.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text("No music files found in your Music folder", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                else -> LazyColumn(contentPadding = PaddingValues(bottom = 88.dp)) {
                    items(items, key = { it.file.absolutePath }) { item ->
                        val backupVersion by BackupEvents.version.collectAsState()
                        val backedUp = remember(item, backupVersion) {
                            backupStateStore.isBackedUp(item.file.absolutePath, item.lastModified)
                        }
                        val isSelected = selected.contains(item.file.absolutePath)
                        val inSelectionMode = selected.isNotEmpty()

                        val rowSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
                        ListItem(
                            headlineContent = { Text(item.name) },
                            supportingContent = { Text(if (backedUp) "Already Backed Up" else "Not backed up") },
                            leadingContent = { AlbumArtThumbnail(item = item) },
                            trailingContent = {
                                if (inSelectionMode) {
                                    Icon(
                                        if (isSelected) Icons.Default.CheckCircle else Icons.Default.RadioButtonUnchecked,
                                        contentDescription = null,
                                        tint = if (isSelected) MaterialTheme.colorScheme.onBackground
                                               else MaterialTheme.colorScheme.outline
                                    )
                                } else {
                                    FileItemMenu(
                                        item = item,
                                        backedUp = backedUp,
                                        remoteFolder = "Music",
                                        fileRepository = fileRepository,
                                        backupStateStore = backupStateStore,
                                        onChanged = { }
                                    )
                                }
                            },
                            modifier = Modifier.pressScale(rowSource, 0.985f).combinedClickable(
                                interactionSource = rowSource,
                                indication = null,
                                onClick = {
                                    if (inSelectionMode) {
                                        selected = if (isSelected) selected - item.file.absolutePath
                                                   else selected + item.file.absolutePath
                                    } else {
                                        openFileWithSystemPicker(context, item)
                                    }
                                },
                                onLongClick = {
                                    selected = if (isSelected) selected - item.file.absolutePath
                                               else selected + item.file.absolutePath
                                }
                            )
                        )
                        Divider(color = MaterialTheme.colorScheme.outline)
                    }
                }
            }

            AnimatedVisibility(
                visible = selected.isNotEmpty(),
                enter = slideInVertically { it },
                exit = slideOutVertically { it },
                modifier = Modifier.align(Alignment.BottomCenter)
            ) {
                val selectedItems = items.filter { selected.contains(it.file.absolutePath) }

                Row(
                    modifier = Modifier
                        .padding(16.dp)
                        .clip(RoundedCornerShape(24.dp))
                        .background(MaterialTheme.colorScheme.onBackground)
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    BatchActionIcon(Icons.Default.CloudUpload, "Back up", uploading) {
                        uploading = true
                        scope.launch {
                            for (item in selectedItems) {
                                val result = fileRepository.uploadFile("Music/${item.name}", item.file)
                                if (result.isSuccess) backupStateStore.markBackedUp(item.file.absolutePath, item.lastModified)
                            }
                            uploading = false
                            selected = emptySet()
                        }
                    }
                    BatchActionIcon(Icons.Default.PhoneAndroid, "Delete from Phone", uploading) {
                        uploading = true
                        scope.launch {
                            for (item in selectedItems) {
                                if (backupStateStore.isBackedUp(item.file.absolutePath, item.lastModified)) item.file.delete()
                            }
                            uploading = false
                            selected = emptySet()
                            reload(force = false)
                        }
                    }
                    BatchActionIcon(Icons.Default.CloudOff, "Delete from Cloud", uploading) {
                        uploading = true
                        scope.launch {
                            for (item in selectedItems) {
                                val result = fileRepository.deleteFile("Music/${item.name}")
                                if (result.isSuccess) backupStateStore.unmarkBackedUp(item.file.absolutePath, item.lastModified)
                            }
                            uploading = false
                            selected = emptySet()
                        }
                    }
                    BatchActionIcon(Icons.Default.DeleteForever, "Delete Permanently", uploading) {
                        uploading = true
                        scope.launch {
                            for (item in selectedItems) {
                                fileRepository.deleteFile("Music/${item.name}")
                                item.file.delete()
                            }
                            uploading = false
                            selected = emptySet()
                            reload(force = false)
                        }
                    }
                }
            }
        }
    }
}

/** Shows cached album art if the file has embedded artwork, falling back to a plain music icon. */
@Composable
private fun AlbumArtThumbnail(item: LocalMediaItem) {
    val context = LocalContext.current
    var thumbnailFile by remember(item) { mutableStateOf<java.io.File?>(null) }

    LaunchedEffect(item) {
        thumbnailFile = ThumbnailCache.getOrCreate(context, item)
    }

    if (thumbnailFile != null) {
        AsyncImage(
            model = thumbnailFile,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .size(40.dp)
                .clip(RoundedCornerShape(4.dp))
        )
    } else {
        Icon(Icons.Default.MusicNote, contentDescription = null)
    }
}

/** Small icon button used in the batch-action bar for Music/Documents multi-select. */
@Composable
fun BatchActionIcon(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    busy: Boolean,
    onClick: () -> Unit
) {
    IconButton(onClick = onClick, enabled = !busy) {
        Icon(icon, contentDescription = label, tint = MaterialTheme.colorScheme.background)
    }
}

/**
 * Per-item three-dot menu shared by Music and Documents: Back Up (hidden if
 * already synced), Delete from Phone (disabled until synced), Delete from
 * Cloud, Delete Permanently. BackupStateStore firing BackupEvents means
 * callers no longer need to manually force a refresh after these actions.
 */
@Composable
fun FileItemMenu(
    item: LocalMediaItem,
    backedUp: Boolean,
    remoteFolder: String,
    fileRepository: FileRepository,
    backupStateStore: BackupStateStore,
    onChanged: () -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val remotePath = "$remoteFolder/${item.name}"

    IconButton(onClick = { expanded = true }) {
        Icon(Icons.Default.MoreVert, contentDescription = "More options")
    }

    DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
        if (!backedUp) {
            DropdownMenuItem(
                text = { Text("Back Up") },
                onClick = {
                    expanded = false
                    scope.launch {
                        val result = fileRepository.uploadFile(remotePath, item.file)
                        if (result.isSuccess) {
                            backupStateStore.markBackedUp(item.file.absolutePath, item.lastModified)
                            onChanged()
                        }
                    }
                }
            )
        }
        DropdownMenuItem(
            text = { Text("Delete from Phone Storage") },
            enabled = backedUp,
            onClick = {
                expanded = false
                item.file.delete()
                onChanged()
            }
        )
        DropdownMenuItem(
            text = { Text("Delete from Cloud") },
            enabled = backedUp,
            onClick = {
                expanded = false
                scope.launch {
                    val result = fileRepository.deleteFile(remotePath)
                    if (result.isSuccess) {
                        backupStateStore.unmarkBackedUp(item.file.absolutePath, item.lastModified)
                        onChanged()
                    }
                }
            }
        )
        DropdownMenuItem(
            text = { Text("Delete Permanently") },
            onClick = {
                expanded = false
                scope.launch {
                    if (backedUp) fileRepository.deleteFile(remotePath)
                    item.file.delete()
                    onChanged()
                }
            }
        )
    }
}
