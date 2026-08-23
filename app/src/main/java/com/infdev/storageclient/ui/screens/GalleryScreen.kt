package com.infdev.storageclient.ui.screens

import android.net.Uri
import android.os.Environment
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.DeleteForever
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.infdev.storageclient.backup.BackupEvents
import com.infdev.storageclient.backup.BackupStateStore
import com.infdev.storageclient.media.DownloadHelper
import com.infdev.storageclient.data.FileRepository
import com.infdev.storageclient.media.DirectoryChangeDetector
import com.infdev.storageclient.media.GalleryDisplayItem
import com.infdev.storageclient.media.GalleryMerger
import com.infdev.storageclient.media.LocalMediaItem
import com.infdev.storageclient.media.MediaKind
import com.infdev.storageclient.media.MediaScanner
import com.infdev.storageclient.media.ThumbnailCache
import com.infdev.storageclient.ui.components.PullToRefreshWrapper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private sealed class GalleryRow {
    data class Header(val label: String) : GalleryRow()
    data class Media(val display: GalleryDisplayItem) : GalleryRow()
}

/**
 * Survives tab switches (unlike remembered Composable state, which can be
 * disposed when a HorizontalPager page scrolls out of the composed range).
 * Holding the last-known list and directory signature here is what lets
 * switching back to Gallery show instantly instead of re-scanning.
 */
private object GalleryCache {
    var items: List<GalleryDisplayItem>? = null
    var localSignature: Long = 0L
}

private fun galleryRootFolders(): List<File> {
    val root = Environment.getExternalStorageDirectory()
    return listOf(File(root, "DCIM"), File(root, "Pictures"), File(root, "Movies"))
}

private fun remotePathFor(item: LocalMediaItem): String {
    val root = Environment.getExternalStorageDirectory().absolutePath
    val relative = item.file.absolutePath.removePrefix(root).trimStart('/', '\\')
    return "Photos and Videos/$relative".replace("\\", "/")
}

/**
 * Google-Photos-style grid of photos/videos, merging local on-device files
 * with anything backed up to the server and since removed from the phone
 * (Cloud-Only). Grouped under date headers, with a draggable fast-scroll
 * slider. Long-press enters multi-select for batch actions.
 *
 * Performance design: switching to this tab does a cheap directory-mtime
 * signature check (no file classification, no network calls) and only
 * does a real rescan if something actually changed on disk. The more
 * expensive cloud-only merge (which needs a recursive remote listing) only
 * runs on manual pull-to-refresh or the very first load, not on every tab
 * switch - this is what removes the switching lag.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun GalleryScreen(
    backupStateStore: BackupStateStore,
    fileRepository: FileRepository,
    refreshKey: Int,
    onRefresh: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var displayItems by remember { mutableStateOf(GalleryCache.items ?: emptyList()) }
    var loading by remember { mutableStateOf(GalleryCache.items == null) }
    var openedItem by remember { mutableStateOf<GalleryDisplayItem?>(null) }
    var selected by remember { mutableStateOf(setOf<String>()) }
    var busy by remember { mutableStateOf(false) }

    fun keyOf(display: GalleryDisplayItem): String = when (display) {
        is GalleryDisplayItem.Local -> display.item.file.absolutePath
        is GalleryDisplayItem.CloudOnly -> display.remotePath
    }

    suspend fun reload(force: Boolean) {
        if (!force) {
            val newSignature = withContext(Dispatchers.IO) { DirectoryChangeDetector.computeSignature(galleryRootFolders()) }
            if (newSignature == GalleryCache.localSignature && GalleryCache.items != null) {
                return // nothing changed on disk - skip the expensive rescan entirely
            }
            GalleryCache.localSignature = newSignature
        }

        val localItems = withContext(Dispatchers.IO) { MediaScanner.scanGalleryItems() }

        val merged = if (force) {
            // Manual pull (or first-ever load): worth the recursive remote
            // listing to catch Cloud-Only files too.
            GalleryMerger.buildMergedList(localItems, fileRepository)
        } else {
            // Silent local-change check: keep previously known Cloud-Only
            // entries as-is rather than re-fetching the remote listing.
            val previousCloudOnly = (GalleryCache.items ?: emptyList()).filterIsInstance<GalleryDisplayItem.CloudOnly>()
            localItems.map { GalleryDisplayItem.Local(it) } + previousCloudOnly
        }

        if (force) {
            GalleryCache.localSignature = withContext(Dispatchers.IO) { DirectoryChangeDetector.computeSignature(galleryRootFolders()) }
        }
        displayItems = merged
        GalleryCache.items = merged
        loading = false
    }

    LaunchedEffect(Unit) {
        if (GalleryCache.items == null) {
            loading = true
            reload(force = true)
        } else {
            reload(force = false) // instant display from cache, cheap check in background
        }
    }

    LaunchedEffect(refreshKey) {
        if (refreshKey != 0) reload(force = false) // tab-switch quick sync: cheap check only, no spinner, no network
    }

    val dateFormat = remember { SimpleDateFormat("d MMM", Locale.getDefault()) }
    val rows = remember(displayItems) {
        val sorted = displayItems.sortedByDescending { it.lastModified }
        val grouped = sorted.groupBy { dateFormat.format(Date(it.lastModified)) }
        buildList {
            grouped.forEach { (label, group) ->
                add(GalleryRow.Header(label))
                group.forEach { add(GalleryRow.Media(it)) }
            }
        }
    }
    val gridState = rememberLazyGridState()

    Box(Modifier.fillMaxSize()) {
        PullToRefreshWrapper(onRefresh = { reload(force = true) }) {
            when {
                loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = MaterialTheme.colorScheme.onBackground)
                }
                displayItems.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text("No photos or videos found", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                else -> LazyVerticalGrid(
                    state = gridState,
                    columns = GridCells.Fixed(3),
                    contentPadding = PaddingValues(bottom = 96.dp, start = 2.dp, end = 2.dp, top = 2.dp),
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                    modifier = Modifier.fillMaxSize()
                ) {
                    rows.forEach { row ->
                        when (row) {
                            is GalleryRow.Header -> item(span = { GridItemSpan(maxLineSpan) }) {
                                Text(
                                    text = row.label,
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Medium,
                                    color = MaterialTheme.colorScheme.onBackground,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 10.dp)
                                )
                            }
                            is GalleryRow.Media -> item(key = keyOf(row.display)) {
                                val key = keyOf(row.display)
                                val isSelected = selected.contains(key)
                                GalleryThumbnail(
                                    display = row.display,
                                    backupStateStore = backupStateStore,
                                    isSelected = isSelected,
                                    selectionMode = selected.isNotEmpty(),
                                    onClick = {
                                        if (selected.isNotEmpty()) {
                                            selected = if (isSelected) selected - key else selected + key
                                        } else {
                                            openedItem = row.display
                                        }
                                    },
                                    onLongClick = {
                                        selected = if (isSelected) selected - key else selected + key
                                    }
                                )
                            }
                        }
                    }
                }
            }
        }

        if (!loading && displayItems.isNotEmpty()) {
            FastScrollSlider(
                rows = rows,
                gridState = gridState,
                modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight().padding(vertical = 4.dp)
            )
        }

        AnimatedVisibility(
            visible = selected.isNotEmpty(),
            enter = slideInVertically { it },
            exit = slideOutVertically { it },
            modifier = Modifier.align(Alignment.BottomCenter)
        ) {
            Row(
                modifier = Modifier
                    .padding(16.dp)
                    .clip(RoundedCornerShape(24.dp))
                    .background(MaterialTheme.colorScheme.onBackground)
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                val selectedLocal = displayItems.filterIsInstance<GalleryDisplayItem.Local>()
                    .filter { keyOf(it).let { k -> selected.contains(k) } }

                GalleryBatchAction(icon = Icons.Default.CloudUpload, label = "Back up now", busy = busy) {
                    busy = true
                    scope.launch {
                        for (display in selectedLocal) {
                            val item = display.item
                            val result = fileRepository.uploadFile(remotePathFor(item), item.file)
                            if (result.isSuccess) {
                                backupStateStore.markBackedUp(item.file.absolutePath, item.lastModified)
                                backupStateStore.addUploadedBytes(item.sizeBytes)
                            }
                        }
                        busy = false
                        selected = emptySet()
                    }
                }
                GalleryBatchAction(icon = Icons.Default.PhoneAndroid, label = "Delete from Phone", busy = busy) {
                    busy = true
                    scope.launch {
                        for (display in selectedLocal) {
                            val item = display.item
                            if (backupStateStore.isBackedUp(item.file.absolutePath, item.lastModified)) {
                                item.file.delete()
                            }
                        }
                        busy = false
                        selected = emptySet()
                        reload(force = false)
                    }
                }
                GalleryBatchAction(icon = Icons.Default.CloudOff, label = "Delete from Cloud", busy = busy) {
                    busy = true
                    scope.launch {
                        for (display in selectedLocal) {
                            val item = display.item
                            val result = fileRepository.deleteFile(remotePathFor(item))
                            if (result.isSuccess) {
                                backupStateStore.unmarkBackedUp(item.file.absolutePath, item.lastModified)
                            }
                        }
                        busy = false
                        selected = emptySet()
                    }
                }
                GalleryBatchAction(icon = Icons.Default.DeleteForever, label = "Delete Permanently", busy = busy) {
                    busy = true
                    scope.launch {
                        for (display in selectedLocal) {
                            val item = display.item
                            fileRepository.deleteFile(remotePathFor(item))
                            item.file.delete()
                        }
                        busy = false
                        selected = emptySet()
                        reload(force = false)
                    }
                }
            }
        }
    }

    openedItem?.let { display ->
        when (display) {
            is GalleryDisplayItem.Local -> FullScreenMediaViewer(
                item = display.item,
                backupStateStore = backupStateStore,
                fileRepository = fileRepository,
                remotePath = remotePathFor(display.item),
                onDismiss = { openedItem = null },
                onDeleted = { scope.launch { reload(force = false) } }
            )
            is GalleryDisplayItem.CloudOnly -> CloudOnlyViewer(
                display = display,
                fileRepository = fileRepository,
                backupStateStore = backupStateStore,
                onDismiss = { openedItem = null },
                onDownloaded = { scope.launch { reload(force = false) } }
            )
        }
    }
}

@Composable
private fun CloudOnlyViewer(
    display: GalleryDisplayItem.CloudOnly,
    fileRepository: FileRepository,
    backupStateStore: BackupStateStore,
    onDismiss: () -> Unit,
    onDownloaded: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var downloading by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    androidx.compose.ui.window.Dialog(onDismissRequest = onDismiss) {
        Box(
            modifier = Modifier.fillMaxSize().background(Color.Black),
            contentAlignment = Alignment.Center
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(Icons.Default.Cloud, contentDescription = null, tint = Color.White, modifier = Modifier.size(64.dp))
                Spacer(Modifier.height(12.dp))
                Text(display.name, color = Color.White, style = MaterialTheme.typography.titleMedium)
                Text(
                    "Only on the cloud - not on this device",
                    color = Color.White.copy(alpha = 0.7f),
                    style = MaterialTheme.typography.bodySmall
                )
                Spacer(Modifier.height(20.dp))
                Button(
                    onClick = {
                        downloading = true
                        errorMessage = null
                        scope.launch {
                            val root = Environment.getExternalStorageDirectory()
                            val relative = display.remotePath.removePrefix("Photos and Videos/")
                            val destination = File(root, relative)
                            val result = DownloadHelper.downloadToDevice(
                                context, fileRepository, backupStateStore, display.remotePath, destination
                            )
                            downloading = false
                            result.onSuccess {
                                onDownloaded()
                                onDismiss()
                            }.onFailure {
                                errorMessage = it.message
                            }
                        }
                    },
                    enabled = !downloading
                ) {
                    if (downloading) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                    } else {
                        Icon(Icons.Default.CloudDownload, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Download to view")
                    }
                }
                errorMessage?.let {
                    Spacer(Modifier.height(8.dp))
                    Text(it, color = Color.White, style = MaterialTheme.typography.bodySmall)
                }
            }
            IconButton(onClick = onDismiss, modifier = Modifier.align(Alignment.TopStart).padding(12.dp)) {
                Icon(Icons.Default.CloudOff, contentDescription = "Close", tint = Color.White)
            }
        }
    }
}

@Composable
private fun GalleryBatchAction(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, busy: Boolean, onClick: () -> Unit) {
    IconButton(onClick = onClick, enabled = !busy) {
        Icon(icon, contentDescription = label, tint = MaterialTheme.colorScheme.background)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun GalleryThumbnail(
    display: GalleryDisplayItem,
    backupStateStore: BackupStateStore,
    isSelected: Boolean,
    selectionMode: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit
) {
    val context = LocalContext.current
    var visible by remember { mutableStateOf(false) }
    var thumbnailFile by remember(display) { mutableStateOf<java.io.File?>(null) }

    val isLocal = display is GalleryDisplayItem.Local

    // Reacts to BackupEvents so the checkmark appears the instant a file
    // finishes uploading (from the foreground app, the worker, or the
    // background service) - no rescan, no tab switch needed, just a cheap
    // SharedPreferences read triggered by the shared event bus ticking.
    val backupVersion by BackupEvents.version.collectAsState()
    val backedUp = remember(display, backupVersion) {
        when (display) {
            is GalleryDisplayItem.Local -> backupStateStore.isBackedUp(display.item.file.absolutePath, display.item.lastModified)
            is GalleryDisplayItem.CloudOnly -> true
        }
    }

    LaunchedEffect(display) {
        if (display is GalleryDisplayItem.Local) {
            thumbnailFile = ThumbnailCache.getOrCreate(context, display.item)
        }
        visible = true
    }

    AnimatedVisibility(visible = visible, enter = fadeIn(animationSpec = tween(200))) {
        Box(
            modifier = Modifier
                .aspectRatio(1f)
                .clip(RoundedCornerShape(2.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant)
                .combinedClickable(onClick = onClick, onLongClick = onLongClick)
        ) {
            when (display) {
                is GalleryDisplayItem.Local -> {
                    AsyncImage(
                        model = thumbnailFile ?: Uri.fromFile(display.item.file),
                        contentDescription = display.name,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                    if (display.item.kind == MediaKind.VIDEO) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.Center)
                                .clip(RoundedCornerShape(50))
                                .background(Color.Black.copy(alpha = 0.45f))
                                .padding(4.dp)
                        ) {
                            Icon(Icons.Default.PlayArrow, contentDescription = "Video", tint = Color.White)
                        }
                    }
                }
                is GalleryDisplayItem.CloudOnly -> {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Icon(Icons.Default.Cloud, contentDescription = "Cloud only", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }

            Row(
                modifier = Modifier.align(Alignment.BottomEnd).padding(4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (isLocal) {
                    Icon(
                        Icons.Default.PhoneAndroid,
                        contentDescription = "On device",
                        tint = Color.White,
                        modifier = Modifier.size(14.dp)
                    )
                    Spacer(Modifier.width(2.dp))
                }
                if (backedUp) {
                    Icon(
                        Icons.Default.CheckCircle,
                        contentDescription = "Backed up",
                        tint = Color.White,
                        modifier = Modifier.size(14.dp)
                    )
                }
            }

            if (selectionMode) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(4.dp)
                        .clip(RoundedCornerShape(50))
                        .background(if (isSelected) Color.White else Color.Black.copy(alpha = 0.4f))
                        .size(20.dp),
                    contentAlignment = Alignment.Center
                ) {
                    if (isSelected) {
                        Icon(Icons.Default.CheckCircle, contentDescription = null, tint = Color.Black, modifier = Modifier.size(16.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun FastScrollSlider(
    rows: List<GalleryRow>,
    gridState: LazyGridState,
    modifier: Modifier = Modifier
) {
    var dragging by remember { mutableStateOf(false) }
    var dragFraction by remember { mutableStateOf(0f) }
    val scope = rememberCoroutineScope()

    if (rows.isEmpty()) return

    Box(
        modifier = modifier
            .width(28.dp)
            .pointerInputVerticalDrag(
                onDragStart = { dragging = true },
                onDrag = { fraction ->
                    dragFraction = fraction
                    val targetIndex = (fraction * (rows.size - 1)).toInt().coerceIn(0, rows.size - 1)
                    scope.launch { gridState.scrollToItem(targetIndex) }
                },
                onDragEnd = { dragging = false }
            )
    ) {
        AnimatedVisibility(
            visible = dragging,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.CenterEnd).padding(end = 32.dp)
        ) {
            val index = (dragFraction * (rows.size - 1)).toInt().coerceIn(0, rows.size - 1)
            val label = (rows.getOrNull(index) as? GalleryRow.Header)?.label
                ?: rows.take(index + 1).lastOrNull { it is GalleryRow.Header }?.let { (it as GalleryRow.Header).label }
                ?: ""
            if (label.isNotEmpty()) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(MaterialTheme.colorScheme.onBackground)
                        .padding(horizontal = 12.dp, vertical = 6.dp)
                ) {
                    Text(label, color = MaterialTheme.colorScheme.background, style = MaterialTheme.typography.labelSmall)
                }
            }
        }
    }
}

private fun Modifier.pointerInputVerticalDrag(
    onDragStart: () -> Unit,
    onDrag: (fraction: Float) -> Unit,
    onDragEnd: () -> Unit
): Modifier = this.then(
    Modifier.pointerInput(Unit) {
        var trackHeight = size.height.toFloat()
        detectVerticalDragGestures(
            onDragStart = { offset ->
                trackHeight = size.height.toFloat()
                onDragStart()
                onDrag((offset.y / trackHeight).coerceIn(0f, 1f))
            },
            onDragEnd = { onDragEnd() },
            onDragCancel = { onDragEnd() },
            onVerticalDrag = { change, _ ->
                onDrag((change.position.y / trackHeight).coerceIn(0f, 1f))
            }
        )
    }
)
