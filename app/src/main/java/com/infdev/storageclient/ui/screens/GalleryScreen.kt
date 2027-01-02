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
import androidx.compose.material.icons.filled.CloudUpload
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
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.res.painterResource
import com.infdev.storageclient.R
import com.infdev.storageclient.data.OpType
import com.infdev.storageclient.data.Outbox
import com.infdev.storageclient.data.SecureCredentialStore
import com.infdev.storageclient.engine.FreeSpace
import androidx.compose.ui.unit.IntOffset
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
    var servers: Set<String> = emptySet()
    var lastScanAt: Long = 0L
}

private val thumbGate = Semaphore(3) // at most 3 thumbnails decoded at once: smooth flings, flat memory

private fun toLocal(item: MediaItem, forThumb: Boolean): LocalMediaItem = LocalMediaItem(
    file = File(item.localPath),
    kind = if (item.isVideo) MediaKind.VIDEO else MediaKind.IMAGE,
    sizeBytes = item.size,
    lastModified = if (forThumb) item.takenMs + item.size else item.takenMs // thumb key changes if the file is edited
)

/** One server feeding the timeline. */
private data class Source(val id: String, val name: String, val engine: Engine)

/** Merged ids carry the server index in the low bits: rawId * 16 + index. */
private const val ID_SLOTS = 16L

/** Several servers shown together: the same file appears once, with the servers that hold it. */
private class Merged(val layout: Layout, val pages: Map<Int, List<MediaItem>>, val holders: Map<String, List<String>>)

private fun merge(sources: List<Source>): Merged {
    val now = System.currentTimeMillis()
    val offset = java.util.TimeZone.getDefault().getOffset(now).toLong()
    val labels = HashMap<Long, String>()
    val copies = LinkedHashMap<String, ArrayList<Pair<Source, MediaItem>>>()
    sources.take(ID_SLOTS.toInt()).forEachIndexed { index, source ->
        source.engine.sections(now).forEach { labels[it.day] = it.label }
        FreeSpace.readAll(source.engine).forEach {
            copies.getOrPut(it.remotePath) { ArrayList() }.add(source to it.copy(id = it.id * ID_SLOTS + index))
        }
    }
    val holders = HashMap<String, List<String>>()
    val items = copies.map { (path, list) ->
        val best = (list.firstOrNull { it.second.onDevice } ?: list.first()).second
        val synced = list.filter { it.second.state == SyncState.SYNCED || !it.second.onDevice }
        if (synced.isNotEmpty()) holders[path] = synced.map { it.first.name }
        val states = list.map { it.second.state }
        val state = when {
            SyncState.PENDING in states -> SyncState.PENDING
            SyncState.FAILED in states -> SyncState.FAILED
            SyncState.SYNCED in states -> SyncState.SYNCED
            else -> SyncState.EXCLUDED
        }
        best.copy(state = state)
    }.sortedByDescending { it.takenMs }

    val sections = ArrayList<Section>()
    var start = 0
    while (start < items.size) {
        val day = Math.floorDiv(items[start].takenMs + offset, 86_400_000L)
        var end = start + 1
        while (end < items.size && Math.floorDiv(items[end].takenMs + offset, 86_400_000L) == day) end++
        val label = labels[day] ?: java.text.SimpleDateFormat("d MMM yyyy", java.util.Locale.getDefault()).format(java.util.Date(items[start].takenMs))
        sections.add(Section(day = day, label = label, count = (end - start).toUInt(), start = start.toUInt()))
        start = end
    }
    val pages = items.chunked(PAGE).mapIndexed { i, page -> i to page }.toMap()
    return Merged(Layout(sections), pages, holders)
}

private fun prefs(context: Context) = context.getSharedPreferences("gallery_prefs", Context.MODE_PRIVATE)

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun GalleryScreen(
    backupStateStore: BackupStateStore,
    fileRepository: FileRepository,
    shownIds: Set<String>,
    refreshKey: Int,
    onRefresh: () -> Unit
) {
    val context = LocalContext.current
    val appContext = context.applicationContext
    val scope = rememberCoroutineScope()

    val sourcesState by produceState<List<Source>?>(null, shownIds) {
        value = null
        value = withContext(Dispatchers.IO) {
            val store = SecureCredentialStore(appContext)
            val ids = shownIds.ifEmpty { setOfNotNull(store.activeId()) }
            store.servers().filter { it.id in ids }.mapNotNull { p ->
                EngineHolder.get(appContext, p.id)?.let { Source(p.id, p.name, it) }
            }
        }
    }
    val sources = sourcesState.orEmpty()
    val merged = sources.size > 1
    val status by EngineHolder.status.collectAsState()

    val sameServers = GalleryCache.servers == shownIds
    var layout by remember(shownIds) { mutableStateOf(if (sameServers) GalleryCache.layout else Layout.EMPTY) }
    var pages by remember(shownIds) { mutableStateOf(if (sameServers) GalleryCache.pages else emptyMap()) }
    var loaded by remember(shownIds) { mutableStateOf(sameServers && GalleryCache.layout !== Layout.EMPTY) }
    var holders by remember(shownIds) { mutableStateOf(mapOf<String, List<String>>()) }
    var generation by remember { mutableIntStateOf(0) }

    var columns by remember { mutableIntStateOf(prefs(appContext).getInt("columns", 3).coerceIn(2, 5)) }
    var selected by remember(shownIds) { mutableStateOf(mapOf<Long, MediaItem>()) }
    // Timeline position the viewer is near, so a refresh keeps that part loaded.
    val viewerAt = remember { intArrayOf(0) }
    var openedIndex by remember(shownIds) { mutableStateOf<Int?>(null) }
    var openedBounds by remember { mutableStateOf<Rect?>(null) }
    var busy by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }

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
        val from = sourcesState ?: return
        val range = visiblePageRange(layout)
        val opened = if (openedIndex != null) viewerAt[0] else null
        val result = try {
            withContext(Dispatchers.IO) {
                when {
                    from.isEmpty() -> Merged(Layout.EMPTY, emptyMap(), emptyMap())
                    from.size > 1 -> merge(from)
                    else -> {
                        val e = from.first().engine
                        val lay = Layout(e.sections(System.currentTimeMillis()))
                        val maxPage = if (lay.total == 0) -1 else (lay.total - 1) / PAGE
                        val wanted = range.toMutableSet()
                        if (opened != null) wanted.addAll((opened / PAGE - 1)..(opened / PAGE + 1))
                        val map = HashMap<Int, List<MediaItem>>()
                        for (p in wanted) if (p in 0..maxPage) map[p] = e.page((p * PAGE).toUInt(), PAGE.toUInt())
                        Merged(lay, map, emptyMap())
                    }
                }
            }
        } catch (t: kotlinx.coroutines.CancellationException) {
            throw t
        } catch (t: Throwable) {
            return // keep showing the last good state; the next version bump retries
        }
        layout = result.layout
        pages = result.pages
        holders = result.holders
        generation++
        loaded = true
        GalleryCache.layout = result.layout
        GalleryCache.pages = result.pages
        GalleryCache.servers = shownIds
    }

    suspend fun scanAndRefresh(reconcile: Boolean) {
        val from = sourcesState ?: return
        withContext(Dispatchers.IO) {
            EngineHolder.scan(appContext)
            GalleryCache.lastScanAt = System.currentTimeMillis()
            if (reconcile) from.forEach { try { it.engine.reconcileNow() } catch (_: Throwable) {} }
        }
        refresh()
    }

    /** Loads the timeline page holding [index] if it is not in memory (the viewer swipes past the grid). */
    fun need(index: Int) {
        viewerAt[0] = index
        if (merged) return
        val e = sources.firstOrNull()?.engine ?: return
        val p = index / PAGE
        if (p in pages) return
        scope.launch {
            val rows = try {
                withContext(Dispatchers.IO) { e.page((p * PAGE).toUInt(), PAGE.toUInt()) }
            } catch (t: kotlinx.coroutines.CancellationException) {
                throw t
            } catch (t: Throwable) {
                return@launch
            }
            pages = pages + (p to rows)
        }
    }

    // First paint from the index immediately, then a cheap incremental scan.
    LaunchedEffect(sourcesState) {
        if (sourcesState == null) return@LaunchedEffect
        refresh()
        EngineHolder.startSync(appContext)
        scanAndRefresh(reconcile = false)
    }

    // Anything changed in the index (upload finished, scan, reconcile): refresh once, debounced.
    LaunchedEffect(sourcesState, status?.version) {
        if (sourcesState == null || !loaded) return@LaunchedEffect
        delay(250)
        refresh()
    }

    // Tab switch: only rescan if it has been a while - never a spinner, never network.
    LaunchedEffect(refreshKey) {
        if (refreshKey != 0 && System.currentTimeMillis() - GalleryCache.lastScanAt > 5_000) scanAndRefresh(reconcile = false)
    }

    // Page window: load what is on screen +/- 1 page, keep a bounded LRU around it.
    LaunchedEffect(sourcesState) {
        val e = sources.singleOrNull()?.engine ?: return@LaunchedEffect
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

    // Authenticated thumbnails for cloud-only tiles, one login per shown server.
    val auths by produceState<Map<Int, RemoteAuth>>(emptyMap(), sourcesState) {
        val from = sourcesState ?: return@produceState
        while (true) {
            value = withContext(Dispatchers.IO) {
                from.mapIndexedNotNull { i, source ->
                    try { i to source.engine.remoteAuth() } catch (_: Throwable) { null }
                }.toMap()
            }
            delay(if (value.size < from.size) 20_000L else 40 * 60_000L)
        }
    }

    fun sourceIndex(item: MediaItem): Int = if (merged) (item.id % ID_SLOTS).toInt() else 0
    fun authFor(item: MediaItem): RemoteAuth? = auths[sourceIndex(item)]
    fun inCloud(item: MediaItem): Boolean =
        if (merged) holders.containsKey(item.remotePath) else item.state == SyncState.SYNCED || !item.onDevice
    fun serversFor(item: MediaItem): String =
        if (merged) holders[item.remotePath].orEmpty().joinToString(", ") else sources.firstOrNull()?.name.orEmpty()

    /** Applied to the index at once; anything the server must hear is queued and sent in the background. */
    fun act(action: ViewerAction, items: List<MediaItem>) {
        val from = sources
        if (from.isEmpty() || items.isEmpty()) return
        val cloud = items.filter { inCloud(it) }
        busy = true
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    fun removeFromCloud() = from.forEach { s ->
                        cloud.forEach { Outbox.enqueue(s.id, OpType.DELETE, it.remotePath) }
                    }
                    fun deleteFiles(list: List<MediaItem>) {
                        val gone = list.filter { it.onDevice && File(it.localPath).delete() }.map { it.localPath }
                        if (gone.isNotEmpty()) MediaScannerConnection.scanFile(appContext, gone.toTypedArray(), null, null)
                    }
                    when (action) {
                        ViewerAction.BACK_UP -> from.forEach { s ->
                            s.engine.allowUpload(items.filter { it.onDevice }.map { it.localPath })
                            s.engine.syncNow()
                        }
                        // Only ever removes copies that are safely on the server.
                        ViewerAction.DELETE_PHONE -> deleteFiles(items.filter { it.state == SyncState.SYNCED })
                        ViewerAction.DELETE_CLOUD -> {
                            removeFromCloud()
                            val (kept, cloudOnly) = cloud.partition { it.onDevice }
                            from.forEach { s ->
                                s.engine.holdOffCloud(kept.map { it.localPath })
                                s.engine.forget(cloudOnly.map { it.localPath })
                            }
                        }
                        ViewerAction.DELETE_FOREVER -> {
                            removeFromCloud()
                            deleteFiles(items)
                            from.forEach { s -> s.engine.forget(items.map { it.localPath }) }
                        }
                    }
                }
            } catch (t: kotlinx.coroutines.CancellationException) {
                throw t
            } catch (_: Throwable) {
            }
            busy = false
            selected = emptyMap()
            scanAndRefresh(reconcile = false)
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
                sourcesState == null && !loaded -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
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
                                    auth = item?.let { authFor(it) },
                                    thumbPx = if (columns <= 2) 512 else 320,
                                    modifier = Modifier.animateItemPlacement(),
                                    onClick = { bounds ->
                                        if (item != null) {
                                            if (selectionMode) toggle(item)
                                            else {
                                                openedBounds = bounds
                                                viewerAt[0] = idx
                                                openedIndex = idx
                                            }
                                        }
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

                GalleryBatchAction(icon = rememberVectorPainter(Icons.Default.CloudUpload), label = "Back up now", busy = busy) {
                    act(ViewerAction.BACK_UP, items)
                }
                GalleryBatchAction(icon = painterResource(R.drawable.ic_delete_phone), label = "Delete from phone", busy = busy) {
                    act(ViewerAction.DELETE_PHONE, items)
                }
                GalleryBatchAction(icon = painterResource(R.drawable.ic_delete_cloud), label = "Delete from cloud", busy = busy) {
                    act(ViewerAction.DELETE_CLOUD, items)
                }
                GalleryBatchAction(icon = painterResource(R.drawable.ic_delete_forever), label = "Delete permanently", busy = busy) {
                    confirmDelete = true
                }
            }
        }
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete ${selected.size} permanently?") },
            text = { Text("They are removed from this phone and from the server.") },
            confirmButton = {
                TextButton(onClick = { confirmDelete = false; act(ViewerAction.DELETE_FOREVER, selected.values.toList()) }) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } }
        )
    }

    openedIndex?.let { start ->
        PhotoViewer(
            total = layout.total,
            startIndex = start,
            startBounds = openedBounds,
            generation = generation,
            itemAt = { pages[it / PAGE]?.getOrNull(it % PAGE) },
            indexOfPath = { path ->
                pages.entries.firstNotNullOfOrNull { (p, list) ->
                    list.indexOfFirst { it.localPath == path }.takeIf { it >= 0 }?.let { p * PAGE + it }
                }
            },
            onNeed = { need(it) },
            authFor = { authFor(it) },
            serversFor = { serversFor(it) },
            inCloud = { inCloud(it) },
            onAction = { action, item -> act(action, listOf(item)) },
            onRestore = { item ->
                val source = sources.getOrNull(sourceIndex(item))
                val rawId = if (merged) item.id / ID_SLOTS else item.id
                val result = withContext(Dispatchers.IO) { runCatching { source!!.engine.restoreItem(rawId) } }
                result.onSuccess {
                    MediaScannerConnection.scanFile(appContext, arrayOf(it), null, null)
                    scanAndRefresh(reconcile = false)
                }
                result.map { }
            },
            onDismiss = { openedIndex = null }
        )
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
    onClick: (Rect?) -> Unit,
    onLongClick: () -> Unit
) {
    val context = LocalContext.current
    val scale by animateFloatAsState(if (selected) 0.86f else 1f, tween(160), label = "tile-scale")
    val shape = RoundedCornerShape(if (selected) corner + 6.dp else corner)
    val pressSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    val haptic = androidx.compose.ui.platform.LocalHapticFeedback.current
    // Where this tile sits, so the viewer can grow out of it. Not state: no recomposition while scrolling.
    val bounds = remember { arrayOfNulls<Rect>(1) }

    Box(
        modifier = modifier
            .aspectRatio(1f)
            .onGloballyPositioned { bounds[0] = it.boundsInWindow() }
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
                    onClick(bounds[0])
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
private fun GalleryBatchAction(icon: Painter, label: String, busy: Boolean, onClick: () -> Unit) {
    IconButton(onClick = onClick, enabled = !busy) {
        Icon(painter = icon, contentDescription = label, tint = MaterialTheme.colorScheme.background)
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
