package com.infdev.storageclient.ui.screens

import android.content.Context
import android.media.MediaScannerConnection
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.window.Dialog
import coil.compose.AsyncImage
import com.infdev.storageclient.ui.components.PixelReveal
import com.infdev.storageclient.ui.components.pressScale
import coil.request.ImageRequest
import com.infdev.storageclient.backup.BackupStateStore
import com.infdev.storageclient.data.FileRepository
import com.infdev.storageclient.engine.EngineHolder
import com.infdev.storageclient.media.LocalMediaItem
import com.infdev.storageclient.media.MediaKind
import com.infdev.storageclient.media.ThumbnailCache
import com.infdev.storageclient.ui.components.PullToRefreshWrapper
import com.infdev.storageclient.ui.components.SyncArrows
import com.infdev.storageclient.ui.components.rememberSyncRotation
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import uniffi.storage_engine.Engine
import uniffi.storage_engine.MediaItem
import uniffi.storage_engine.Phase
import uniffi.storage_engine.RemoteAuth
import uniffi.storage_engine.Section
import uniffi.storage_engine.SyncState
import java.io.File

// ------------------------------------------------------------------------------------------
// Timeline model. The Rust engine owns the data (SQLite); Kotlin only holds the section list
// (one entry per day) and a small window of pages around what is on screen.
// ------------------------------------------------------------------------------------------

private const val PAGE = 120
private const val MAX_PAGES = 36

/** Flat grid index space: [header, items..., header, items...]. */
private class Layout(val sections: List<Section>) {
    val total: Int = sections.sumOf { it.count.toInt() }
    val flatCount: Int = sections.size + total
    private val flatStarts = IntArray(sections.size) { sections[it].start.toInt() + it }

    /** Section index containing flat position [flat]. */
    fun sectionOf(flat: Int): Int {
        val i = flatStarts.binarySearch(flat)
        return if (i >= 0) i else (-i - 2).coerceAtLeast(0)
    }

    fun isHeader(flat: Int): Boolean = flatStarts.binarySearch(flat) >= 0

    /** Global item index for a non-header flat position; for a header, the first item of that day. */
    fun itemIndex(flat: Int): Int {
        val s = sectionOf(flat)
        return if (flatStarts[s] == flat) sections[s].start.toInt() else sections[s].start.toInt() + (flat - flatStarts[s] - 1)
    }

    fun key(flat: Int): Long {
        val s = sectionOf(flat)
        return if (flatStarts[s] == flat) sections[s].day else -1L - itemIndex(flat)
    }

    companion object {
        val EMPTY = Layout(emptyList())
    }
}

/** Survives tab switches so returning to Gallery paints instantly from the last known state. */
private object GalleryCache {
    var layout: Layout = Layout.EMPTY
    var pages: Map<Int, List<MediaItem>> = emptyMap()
    var lastScanAt: Long = 0L
}

private val thumbGate = Semaphore(3) // at most 3 thumbnails decoded at once: smooth flings, flat memory

private fun toLocal(item: MediaItem, forThumb: Boolean): LocalMediaItem = LocalMediaItem(
    file = File(item.localPath),
    kind = if (item.isVideo) MediaKind.VIDEO else MediaKind.IMAGE,
    sizeBytes = item.size,
    lastModified = if (forThumb) item.takenMs + item.size else item.takenMs // thumb key changes if the file is edited
)

private fun prefs(context: Context) = context.getSharedPreferences("gallery_prefs", Context.MODE_PRIVATE)

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun GalleryScreen(
    backupStateStore: BackupStateStore,
    fileRepository: FileRepository,
    refreshKey: Int,
    onRefresh: () -> Unit
) {
    val context = LocalContext.current
    val appContext = context.applicationContext
    val scope = rememberCoroutineScope()

    val engine by produceState<Engine?>(null) { value = withContext(Dispatchers.IO) { EngineHolder.get(appContext) } }
    val status by EngineHolder.status.collectAsState()

    var layout by remember { mutableStateOf(GalleryCache.layout) }
    var pages by remember { mutableStateOf(GalleryCache.pages) }
    var loaded by remember { mutableStateOf(GalleryCache.layout !== Layout.EMPTY) }
    var generation by remember { mutableIntStateOf(0) }

    var columns by remember { mutableIntStateOf(prefs(appContext).getInt("columns", 3).coerceIn(2, 5)) }
    var selected by remember { mutableStateOf(mapOf<Long, MediaItem>()) }
    var openedItem by remember { mutableStateOf<MediaItem?>(null) }
    var busy by remember { mutableStateOf(false) }

    val gridState = rememberLazyGridState()

    fun visiblePageRange(lay: Layout): IntRange {
        val vis = gridState.layoutInfo.visibleItemsInfo
        if (vis.isEmpty() || lay.total == 0) return 0..0
        val a = lay.itemIndex(vis.first().index.coerceIn(0, lay.flatCount - 1))
        val b = lay.itemIndex(vis.last().index.coerceIn(0, lay.flatCount - 1))
        return (a / PAGE - 1).coerceAtLeast(0)..(b / PAGE + 1)
    }

    /** Re-reads day sections and the on-screen pages together, then swaps both in at once (no flicker). */
    suspend fun refresh() {
        val e = engine ?: return
        val range = visiblePageRange(layout)
        val (newLayout, newPages) = try {
            withContext(Dispatchers.IO) {
                val lay = Layout(e.sections(System.currentTimeMillis()))
                val maxPage = if (lay.total == 0) -1 else (lay.total - 1) / PAGE
                val map = HashMap<Int, List<MediaItem>>()
                for (p in range) if (p in 0..maxPage) map[p] = e.page((p * PAGE).toUInt(), PAGE.toUInt())
                lay to map
            }
        } catch (t: kotlinx.coroutines.CancellationException) {
            throw t
        } catch (t: Throwable) {
            return // keep showing the last good state; the next version bump retries
        }
        generation++
        layout = newLayout
        pages = newPages
        loaded = true
        GalleryCache.layout = newLayout
        GalleryCache.pages = newPages
    }

    suspend fun scanAndRefresh(reconcile: Boolean) {
        val e = engine ?: return
        withContext(Dispatchers.IO) {
            EngineHolder.scan(appContext)
            GalleryCache.lastScanAt = System.currentTimeMillis()
            if (reconcile) try { e.reconcileNow() } catch (_: Throwable) {}
        }
        refresh()
    }

    // First paint from the index immediately, then a cheap incremental scan.
    LaunchedEffect(engine) {
        if (engine == null) return@LaunchedEffect
        refresh()
        EngineHolder.startSync(appContext)
        scanAndRefresh(reconcile = false)
    }

    // Anything changed in the index (upload finished, scan, reconcile): refresh once, debounced.
    LaunchedEffect(engine, status?.version) {
        if (engine == null || !loaded) return@LaunchedEffect
        delay(250)
        refresh()
    }

    // Tab switch: only rescan if it has been a while - never a spinner, never network.
    LaunchedEffect(refreshKey) {
        if (refreshKey != 0 && System.currentTimeMillis() - GalleryCache.lastScanAt > 5_000) scanAndRefresh(reconcile = false)
    }

    // Page window: load what is on screen +/- 1 page, keep a bounded LRU around it.
    LaunchedEffect(engine) {
        val e = engine ?: return@LaunchedEffect
        snapshotFlow { visiblePageRange(layout) to generation }
            .distinctUntilChanged()
            .collect { (range, gen) ->
                val missing = range.filter { it !in pages }
                if (missing.isEmpty()) return@collect
                val loadedPages = try {
                    withContext(Dispatchers.IO) {
                        val maxPage = if (layout.total == 0) -1 else (layout.total - 1) / PAGE
                        missing.filter { it in 0..maxPage }.associateWith { e.page((it * PAGE).toUInt(), PAGE.toUInt()) }
                    }
                } catch (t: kotlinx.coroutines.CancellationException) {
                    throw t
                } catch (t: Throwable) {
                    return@collect
                }
                if (loadedPages.isEmpty() || gen != generation) return@collect // nothing new, or data moved on while loading
                var merged = pages + loadedPages
                if (merged.size > MAX_PAGES) {
                    val mid = (range.first + range.last) / 2
                    merged = merged.entries.sortedBy { kotlin.math.abs(it.key - mid) }.take(MAX_PAGES).associate { it.key to it.value }
                }
                pages = merged
            }
    }

    // Authenticated thumbnails for cloud-only tiles.
    val remoteAuth by produceState<RemoteAuth?>(null, engine) {
        val e = engine ?: return@produceState
        while (true) {
            value = try { withContext(Dispatchers.IO) { e.remoteAuth() } } catch (_: Throwable) { null }
            delay(if (value == null) 20_000L else 40 * 60_000L)
        }
    }

    val hasPending = (status?.pending?.toInt() ?: 0) > 0
    val rotation = rememberSyncRotation(active = hasPending && status?.phase != Phase.WAITING)
    val selectionMode = selected.isNotEmpty()

    BackHandler(enabled = selectionMode) { selected = emptyMap() }

    fun toggle(item: MediaItem) {
        selected = if (selected.containsKey(item.id)) selected - item.id else selected + (item.id to item)
    }

    Box(Modifier.fillMaxSize()) {
        PullToRefreshWrapper(onRefresh = { scanAndRefresh(reconcile = true) }) {
            when {
                engine == null && !loaded -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = MaterialTheme.colorScheme.onBackground)
                }
                loaded && layout.total == 0 -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text("No photos or videos found", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                else -> {
                    val gap = 3.dp
                    val corner = when (columns) { 2 -> 16.dp; 3 -> 11.dp; 4 -> 8.dp; else -> 5.dp }
                    LazyVerticalGrid(
                        state = gridState,
                        columns = GridCells.Fixed(columns),
                        contentPadding = PaddingValues(start = gap, end = gap, top = 48.dp, bottom = 96.dp),
                        horizontalArrangement = Arrangement.spacedBy(gap),
                        verticalArrangement = Arrangement.spacedBy(gap),
                        modifier = Modifier
                            .fillMaxSize()
                            .pinchToChangeDensity { delta -> columns = (columns + delta).coerceIn(2, 5).also { prefs(appContext).edit().putInt("columns", it).apply() } }
                    ) {
                        items(
                            count = layout.flatCount,
                            key = { layout.key(it) },
                            span = { GridItemSpan(if (layout.isHeader(it)) maxLineSpan else 1) },
                            contentType = { if (layout.isHeader(it)) 0 else 1 }
                        ) { flat ->
                            if (layout.isHeader(flat)) {
                                Text(
                                    text = layout.sections[layout.sectionOf(flat)].label,
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Medium,
                                    color = MaterialTheme.colorScheme.onBackground,
                                    modifier = Modifier.animateItemPlacement().padding(start = 8.dp, end = 8.dp, top = 14.dp, bottom = 6.dp)
                                )
                            } else {
                                val idx = layout.itemIndex(flat)
                                val item = pages[idx / PAGE]?.getOrNull(idx % PAGE)
                                MediaTile(
                                    item = item,
                                    corner = corner,
                                    selected = item != null && selected.containsKey(item.id),
                                    selectionMode = selectionMode,
                                    rotation = rotation,
                                    auth = remoteAuth,
                                    thumbPx = if (columns <= 2) 512 else 320,
                                    modifier = Modifier.animateItemPlacement(),
                                    onClick = {
                                        if (item != null) if (selectionMode) toggle(item) else openedItem = item
                                    },
                                    onLongClick = { if (item != null) toggle(item) }
                                )
                            }
                        }
                    }
                }
            }
        }

        if (loaded && layout.total > 0) {
            FastScroller(
                layout = layout,
                gridState = gridState,
                modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight().padding(top = 48.dp, bottom = 8.dp)
            )
        }

        // Slim "Backing up" pill, like Google Photos: only while there is something to say.
        val st = status
        AnimatedVisibility(
            visible = st != null && (st.pending.toInt() > 0) && !selectionMode,
            enter = fadeIn() + slideInVertically { -it },
            exit = fadeOut() + slideOutVertically { -it },
            modifier = Modifier.align(Alignment.TopCenter).padding(top = 8.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(MaterialTheme.colorScheme.surfaceVariant)
                    .padding(horizontal = 12.dp, vertical = 6.dp)
            ) {
                SyncArrows(rotation = rotation, size = 14.dp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.width(8.dp))
                Text(EngineHolder.describe(st), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }

        AnimatedVisibility(
            visible = selectionMode,
            enter = slideInVertically { it },
            exit = slideOutVertically { it },
            modifier = Modifier.align(Alignment.BottomCenter)
        ) {
            Row(
                modifier = Modifier
                    .padding(16.dp)
                    .clip(RoundedCornerShape(28.dp))
                    .background(MaterialTheme.colorScheme.onBackground)
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                val items = selected.values.toList()

                GalleryBatchAction(icon = Icons.Default.CloudUpload, label = "Back up now", busy = busy) {
                    engine?.syncNow()
                    selected = emptyMap()
                }
                GalleryBatchAction(icon = Icons.Default.PhoneAndroid, label = "Delete from Phone", busy = busy) {
                    busy = true
                    scope.launch {
                        withContext(Dispatchers.IO) {
                            // Only ever removes copies that are safely on the server.
                            items.filter { it.onDevice && it.state == SyncState.SYNCED }.forEach { File(it.localPath).delete() }
                        }
                        busy = false
                        selected = emptyMap()
                        scanAndRefresh(reconcile = false)
                    }
                }
                GalleryBatchAction(icon = Icons.Default.CloudOff, label = "Delete from Cloud", busy = busy) {
                    busy = true
                    scope.launch {
                        items.filter { it.state == SyncState.SYNCED }.forEach { fileRepository.deleteFile(it.remotePath) }
                        busy = false
                        selected = emptyMap()
                        scanAndRefresh(reconcile = true)
                    }
                }
                GalleryBatchAction(icon = Icons.Default.DeleteForever, label = "Delete Permanently", busy = busy) {
                    busy = true
                    scope.launch {
                        items.forEach { if (it.state == SyncState.SYNCED) fileRepository.deleteFile(it.remotePath) }
                        withContext(Dispatchers.IO) {
                            items.filter { it.onDevice }.forEach { File(it.localPath).delete() }
                            engine?.forget(items.map { it.localPath })
                        }
                        busy = false
                        selected = emptyMap()
                        scanAndRefresh(reconcile = true)
                    }
                }
            }
        }
    }

    openedItem?.let { item ->
        if (item.onDevice) {
            val local = remember(item.id) { toLocal(item, forThumb = false) }
            // The viewer reads sync state from BackupStateStore; mirror the engine's truth into it.
            remember(item.id) {
                if (item.state == SyncState.SYNCED) backupStateStore.markBackedUp(item.localPath, local.lastModified)
                true
            }
            FullScreenMediaViewer(
                item = local,
                backupStateStore = backupStateStore,
                fileRepository = fileRepository,
                remotePath = item.remotePath,
                onDismiss = { openedItem = null },
                onDeleted = { scope.launch { scanAndRefresh(reconcile = true) } }
            )
        } else {
            CloudOnlyViewer(
                item = item,
                engine = engine,
                auth = remoteAuth,
                onDismiss = { openedItem = null },
                onRestored = { path ->
                    MediaScannerConnection.scanFile(appContext, arrayOf(path), null, null)
                    scope.launch {
                        scanAndRefresh(reconcile = false)
                        openedItem = item.copy(onDevice = true, state = SyncState.SYNCED)
                    }
                }
            )
        }
    }
}

// ------------------------------------------------------------------------------------------
// Tile
// ------------------------------------------------------------------------------------------

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MediaTile(
    item: MediaItem?,
    corner: androidx.compose.ui.unit.Dp,
    selected: Boolean,
    selectionMode: Boolean,
    rotation: State<Float>,
    auth: RemoteAuth?,
    thumbPx: Int,
    modifier: Modifier,
    onClick: () -> Unit,
    onLongClick: () -> Unit
) {
    val context = LocalContext.current
    val scale by animateFloatAsState(if (selected) 0.86f else 1f, tween(160), label = "tile-scale")
    val shape = RoundedCornerShape(if (selected) corner + 6.dp else corner)
    val pressSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    val haptic = androidx.compose.ui.platform.LocalHapticFeedback.current

    Box(
        modifier = modifier
            .aspectRatio(1f)
            .pressScale(pressSource)
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .clip(shape)
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .combinedClickable(
                enabled = item != null,
                interactionSource = pressSource,
                indication = null,
                onClick = {
                    if (selectionMode) haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.TextHandleMove)
                    onClick()
                },
                onLongClick = {
                    haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress)
                    onLongClick()
                }
            )
    ) {
        if (item != null) {
            if (item.onDevice) {
                val local = remember(item.localPath, item.size, item.takenMs) { toLocal(item, forThumb = true) }
                // initialValue = instant cache hit, so already-seen tiles never flash blank while scrolling.
                val cachedAtStart = remember(local) { ThumbnailCache.cachedFile(context, local) }
                val thumb by produceState<File?>(cachedAtStart, local) {
                    if (value == null) value = thumbGate.withPermit { ThumbnailCache.getOrCreate(context, local) }
                }
                thumb?.let {
                    val request = remember(it, thumbPx) {
                        ImageRequest.Builder(context).data(it).size(thumbPx).crossfade(120).build()
                    }
                    AsyncImage(model = request, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                }
                // Newly generated thumbnail: resolve it in pixel blocks (cache hits skip this).
                PixelReveal(
                    active = thumb != null && cachedAtStart == null,
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    modifier = Modifier.fillMaxSize()
                )
            } else if (auth != null && !item.isVideo) {
                val url = "${auth.baseUrl}/thumb?path=${Uri.encode(item.remotePath)}&size=$thumbPx"
                val request = remember(url, auth.bearer) {
                    ImageRequest.Builder(context).data(url).addHeader("Authorization", auth.bearer)
                        .memoryCacheKey("cloud:${item.remotePath}:$thumbPx").diskCacheKey("cloud:${item.remotePath}:$thumbPx")
                        .crossfade(140).build()
                }
                AsyncImage(model = request, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            }

            if (item.isVideo) {
                Box(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .clip(CircleShape)
                        .background(Color.Black.copy(alpha = 0.45f))
                        .padding(4.dp)
                ) {
                    Icon(Icons.Default.PlayArrow, contentDescription = "Video", tint = Color.White, modifier = Modifier.size(20.dp))
                }
            }

            // Sync marker: two small spinning arrows while this photo still has to be backed up.
            val unsynced = item.onDevice && (item.state == SyncState.PENDING || item.state == SyncState.FAILED)
            if (unsynced || !item.onDevice) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(6.dp)
                        .size(20.dp)
                        .clip(CircleShape)
                        .background(Color.Black.copy(alpha = 0.45f)),
                    contentAlignment = Alignment.Center
                ) {
                    if (unsynced) SyncArrows(rotation = rotation, size = 12.dp, color = Color.White)
                    else Icon(Icons.Default.Cloud, contentDescription = "Cloud only", tint = Color.White, modifier = Modifier.size(12.dp))
                }
            }

            if (selectionMode) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(6.dp)
                        .size(22.dp)
                        .clip(CircleShape)
                        .background(if (selected) Color.White else Color.Black.copy(alpha = 0.4f)),
                    contentAlignment = Alignment.Center
                ) {
                    if (selected) Icon(Icons.Default.CheckCircle, contentDescription = null, tint = Color.Black, modifier = Modifier.size(18.dp))
                }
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

// ------------------------------------------------------------------------------------------
// Cloud-only viewer
// ------------------------------------------------------------------------------------------

@Composable
private fun CloudOnlyViewer(
    item: MediaItem,
    engine: Engine?,
    auth: RemoteAuth?,
    onDismiss: () -> Unit,
    onRestored: (String) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var downloading by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    Dialog(onDismissRequest = onDismiss) {
        Box(modifier = Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {
            if (auth != null && !item.isVideo) {
                val url = "${auth.baseUrl}/thumb?path=${Uri.encode(item.remotePath)}&size=1024"
                val request = remember(url, auth.bearer) {
                    ImageRequest.Builder(context).data(url).addHeader("Authorization", auth.bearer).crossfade(200).build()
                }
                AsyncImage(model = request, contentDescription = null, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
            }
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.align(Alignment.BottomCenter).padding(24.dp)
            ) {
                Text("Only on the cloud - not on this device", color = Color.White.copy(alpha = 0.75f), style = MaterialTheme.typography.bodySmall)
                Spacer(Modifier.height(12.dp))
                Button(
                    enabled = !downloading && engine != null,
                    onClick = {
                        downloading = true
                        errorMessage = null
                        scope.launch {
                            val result = withContext(Dispatchers.IO) { runCatching { engine!!.restoreItem(item.id) } }
                            downloading = false
                            result.onSuccess { onRestored(it) }.onFailure { errorMessage = it.message ?: "Download failed" }
                        }
                    }
                ) {
                    if (downloading) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                    } else {
                        Icon(Icons.Default.CloudDownload, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Download to phone")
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

// ------------------------------------------------------------------------------------------
// Interactions: pinch density + fast scroller
// ------------------------------------------------------------------------------------------

/** Two-finger pinch: spread = fewer, bigger tiles; pinch in = more, smaller tiles. One step per gesture. */
private fun Modifier.pinchToChangeDensity(onStep: (Int) -> Unit): Modifier = this.pointerInput(Unit) {
    awaitEachGesture {
        awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        var zoom = 1f
        var fired = false
        do {
            val event = awaitPointerEvent(PointerEventPass.Initial)
            if (event.changes.size >= 2) {
                zoom *= event.calculateZoom()
                if (!fired) {
                    if (zoom > 1.25f) { onStep(-1); fired = true }
                    else if (zoom < 0.8f) { onStep(+1); fired = true }
                }
                event.changes.forEach { it.consume() } // don't scroll while pinching
            }
        } while (event.changes.any { it.pressed })
    }
}

@Composable
private fun FastScroller(layout: Layout, gridState: LazyGridState, modifier: Modifier = Modifier) {
    var dragging by remember { mutableStateOf(false) }
    var dragFraction by remember { mutableFloatStateOf(0f) }
    var trackHeight by remember { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()
    val scrolling = gridState.isScrollInProgress
    var showHandle by remember { mutableStateOf(false) }
    LaunchedEffect(scrolling, dragging) {
        if (scrolling || dragging) showHandle = true else { delay(900); showHandle = false }
    }
    val handleAlpha by animateFloatAsState(if (showHandle) 1f else 0f, tween(200), label = "handle")

    Box(
        modifier = modifier
            .width(36.dp)
            .onSizeChanged { trackHeight = it.height }
            .pointerInput(layout) {
                detectVerticalDragGestures(
                    onDragStart = { dragging = true },
                    onDragEnd = { dragging = false },
                    onDragCancel = { dragging = false },
                    onVerticalDrag = { change, _ ->
                        val f = (change.position.y / size.height).coerceIn(0f, 1f)
                        dragFraction = f
                        val target = (f * (layout.flatCount - 1)).toInt().coerceIn(0, layout.flatCount - 1)
                        scope.launch { gridState.scrollToItem(target) }
                    }
                )
            }
    ) {
        // Thumb position is read in the layout phase: no recomposition while scrolling.
        Box(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(end = 4.dp)
                .offset {
                    val handle = 40.dp.roundToPx()
                    val usable = (trackHeight - handle).coerceAtLeast(0)
                    val fraction = if (dragging) dragFraction
                    else gridState.firstVisibleItemIndex / (layout.flatCount - 1).coerceAtLeast(1).toFloat()
                    IntOffset(0, (fraction.coerceIn(0f, 1f) * usable).toInt())
                }
                .graphicsLayer { alpha = handleAlpha }
                .width(5.dp)
                .height(40.dp)
                .clip(RoundedCornerShape(50))
                .background(MaterialTheme.colorScheme.onBackground.copy(alpha = 0.55f))
        )
        // Date showcase: a small bubble rides next to the handle whenever you scroll or drag.
        // The label is derived, so it only recomposes when the month/day section actually changes.
        val label by remember(layout) {
            derivedStateOf {
                val flat = if (dragging) (dragFraction * (layout.flatCount - 1)).toInt()
                else gridState.firstVisibleItemIndex
                layout.sections.getOrNull(layout.sectionOf(flat.coerceIn(0, (layout.flatCount - 1).coerceAtLeast(0))))?.label.orEmpty()
            }
        }
        if (label.isNotEmpty()) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .wrapContentWidth(Alignment.End, unbounded = true) // bubble is wider than the 36dp scroll track
                    .padding(end = 18.dp)
                    .offset {
                        val handle = 40.dp.roundToPx()
                        val usable = (trackHeight - handle).coerceAtLeast(0)
                        val fraction = if (dragging) dragFraction
                        else gridState.firstVisibleItemIndex / (layout.flatCount - 1).coerceAtLeast(1).toFloat()
                        IntOffset(0, (fraction.coerceIn(0f, 1f) * usable).toInt() + (handle - 34.dp.roundToPx()) / 2)
                    }
                    .graphicsLayer {
                        alpha = handleAlpha
                        // slides in from the handle as it appears
                        translationX = (1f - handleAlpha) * 16.dp.toPx()
                    }
                    .clip(RoundedCornerShape(14.dp))
                    .background(MaterialTheme.colorScheme.onBackground)
                    .padding(horizontal = 14.dp, vertical = 8.dp)
            ) {
                androidx.compose.animation.Crossfade(targetState = label, animationSpec = tween(120), label = "date") { l ->
                    Text(l, color = MaterialTheme.colorScheme.background, style = MaterialTheme.typography.labelLarge, maxLines = 1)
                }
            }
        }
    }
}
