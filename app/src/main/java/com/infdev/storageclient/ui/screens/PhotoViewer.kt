package com.infdev.storageclient.ui.screens

import android.net.Uri
import android.os.Build
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.VideoView
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.infdev.storageclient.R
import com.infdev.storageclient.media.LivePhotoDetector
import com.infdev.storageclient.media.LocalMediaItem
import com.infdev.storageclient.media.MediaKind
import com.infdev.storageclient.media.ThumbnailCache
import kotlinx.coroutines.launch
import uniffi.storage_engine.MediaItem
import uniffi.storage_engine.RemoteAuth
import uniffi.storage_engine.SyncState
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class ViewerAction { BACK_UP, DELETE_PHONE, DELETE_CLOUD, DELETE_FOREVER }

private const val MAX_ZOOM = 6f

/** Zoom/pan of the page on screen. Read only inside graphicsLayer, so gestures never recompose. */
private class ZoomState {
    var scale by mutableFloatStateOf(1f)
    var offset by mutableStateOf(Offset.Zero)
    var box = IntSize.Zero
    /** Intrinsic size of the picture, used to stop panning at its real edges. */
    var content = Size.Unspecified

    fun reset() { scale = 1f; offset = Offset.Zero }

    fun clamp(o: Offset, s: Float): Offset {
        if (box == IntSize.Zero) return Offset.Zero
        var w = box.width.toFloat()
        var h = box.height.toFloat()
        if (content != Size.Unspecified && content.width > 0 && content.height > 0) {
            val fit = minOf(w / content.width, h / content.height)
            w = content.width * fit
            h = content.height * fit
        }
        val maxX = ((w * s - box.width) / 2f).coerceAtLeast(0f)
        val maxY = ((h * s - box.height) / 2f).coerceAtLeast(0f)
        return Offset(o.x.coerceIn(-maxX, maxX), o.y.coerceIn(-maxY, maxY))
    }

    suspend fun animateTo(targetScale: Float, focus: Offset) {
        val fromScale = scale
        val fromOffset = offset
        val centred = focus - Offset(box.width / 2f, box.height / 2f)
        val toOffset = if (targetScale <= 1f) Offset.Zero else clamp(centred * (1f - targetScale), targetScale)
        animate(0f, 1f, animationSpec = spring(dampingRatio = 0.9f, stiffness = Spring.StiffnessMediumLow)) { t, _ ->
            scale = fromScale + (targetScale - fromScale) * t
            offset = fromOffset + (toOffset - fromOffset) * t
        }
    }
}

/**
 * Full-screen photo and video viewer on solid black. The picture grows out of the tapped tile,
 * swipes sideways through the timeline, pinch/double-tap zooms, and a downward drag closes it.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun PhotoViewer(
    total: Int,
    startIndex: Int,
    startBounds: Rect?,
    generation: Int,
    itemAt: (Int) -> MediaItem?,
    indexOfPath: (String) -> Int?,
    onNeed: (Int) -> Unit,
    authFor: (MediaItem) -> RemoteAuth?,
    serversFor: (MediaItem) -> String,
    inCloud: (MediaItem) -> Boolean,
    onAction: (ViewerAction, MediaItem) -> Unit,
    onRestore: suspend (MediaItem) -> Result<Unit>,
    onDismiss: () -> Unit
) {
    if (total <= 0) {
        LaunchedEffect(Unit) { onDismiss() }
        return
    }
    val scope = rememberCoroutineScope()
    val pager = rememberPagerState(initialPage = startIndex.coerceIn(0, total - 1), pageCount = { total })
    val zoom = remember { ZoomState() }
    var chrome by remember { mutableStateOf(true) }
    var info by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var closing by remember { mutableStateOf(false) }
    val open = remember { Animatable(0f) }
    var drag by remember { mutableFloatStateOf(0f) }

    LaunchedEffect(Unit) { open.animateTo(1f, spring(dampingRatio = 0.9f, stiffness = Spring.StiffnessMediumLow)) }

    fun close() {
        if (closing) return
        closing = true
        scope.launch {
            zoom.reset()
            open.animateTo(0f, spring(dampingRatio = 1f, stiffness = Spring.StiffnessMedium))
            onDismiss()
        }
    }

    val current = itemAt(pager.currentPage)

    // Neighbouring pages of the timeline are fetched before they are swiped to.
    LaunchedEffect(pager.currentPage, generation) {
        listOf(pager.currentPage, pager.currentPage + 1, pager.currentPage - 1)
            .filter { it in 0 until total }
            .forEach(onNeed)
    }
    LaunchedEffect(pager.settledPage) { zoom.reset() }

    // Stay on the same picture when the timeline shifts underneath (new photos, deletions).
    var anchor by remember { mutableStateOf<String?>(null) }
    var seenGeneration by remember { mutableIntStateOf(generation) }
    LaunchedEffect(generation, current?.localPath) {
        val path = current?.localPath
        if (generation != seenGeneration) {
            seenGeneration = generation
            val moved = anchor?.let(indexOfPath)
            if (moved != null && moved != pager.currentPage) pager.scrollToPage(moved)
            else if (path != null) anchor = path
        } else if (path != null) {
            anchor = path
        }
    }

    Dialog(
        onDismissRequest = { if (info) info = false else close() },
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)
    ) {
        val view = LocalView.current
        val window = (view.parent as? DialogWindowProvider)?.window
        val bars = chrome
        SideEffect {
            window?.let { w ->
                w.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                w.setBackgroundDrawableResource(android.R.color.transparent)
                w.setDimAmount(0f)
                w.setWindowAnimations(0)
                if (Build.VERSION.SDK_INT >= 28) {
                    w.attributes = w.attributes.also {
                        it.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                    }
                }
                WindowCompat.setDecorFitsSystemWindows(w, false)
                val controller = WindowInsetsControllerCompat(w, w.decorView)
                controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                if (bars) controller.show(WindowInsetsCompat.Type.systemBars())
                else controller.hide(WindowInsetsCompat.Type.systemBars())
            }
        }

        var screen by remember { mutableStateOf(IntSize.Zero) }
        Box(Modifier.fillMaxSize().onSizeChanged { screen = it; zoom.box = it }) {
            // Everything behind the picture resolves to black as it opens.
            Box(
                Modifier.fillMaxSize()
                    .graphicsLayer {
                        val dragFade = 1f - (drag / (size.height * 0.5f)).coerceIn(0f, 1f)
                        alpha = (open.value * dragFade).coerceIn(0f, 1f)
                    }
                    .background(Color.Black)
            )

            HorizontalPager(
                state = pager,
                beyondBoundsPageCount = 1,
                pageSpacing = 16.dp,
                modifier = Modifier.fillMaxSize().graphicsLayer {
                    val p = open.value
                    val from = startBounds
                    if (from != null && screen.width > 0 && pager.currentPage == startIndex) {
                        val s0 = from.width / screen.width
                        val s = s0 + (1f - s0) * p
                        scaleX = s
                        scaleY = s
                        translationX = (from.center.x - screen.width / 2f) * (1f - p)
                        translationY = (from.center.y - screen.height / 2f) * (1f - p)
                    } else {
                        scaleX = 0.9f + 0.1f * p
                        scaleY = 0.9f + 0.1f * p
                        alpha = p.coerceIn(0f, 1f)
                    }
                    translationY += drag
                }
            ) { page ->
                val item = itemAt(page)
                val active = page == pager.currentPage
                Box(
                    Modifier.fillMaxSize()
                        .pointerInput(page) {
                            detectTapGestures(
                                onTap = { if (info) info = false else chrome = !chrome },
                                onDoubleTap = { at -> scope.launch { zoom.animateTo(if (zoom.scale > 1.05f) 1f else 2.5f, at) } }
                            )
                        }
                        .pointerInput(page) {
                            awaitEachGesture {
                                awaitFirstDown(requireUnconsumed = false)
                                var swipe = Offset.Zero
                                var dismissing = false
                                do {
                                    val event = awaitPointerEvent()
                                    val fingers = event.changes.count { it.pressed }
                                    if (fingers >= 2 || (zoom.scale > 1.01f && !dismissing)) {
                                        val z = event.calculateZoom()
                                        val pan = event.calculatePan()
                                        val centroid = event.calculateCentroid(useCurrent = false)
                                        val newScale = (zoom.scale * z).coerceIn(1f, MAX_ZOOM)
                                        var next = zoom.offset + pan
                                        if (centroid != Offset.Unspecified) {
                                            val c = centroid - Offset(zoom.box.width / 2f, zoom.box.height / 2f)
                                            next = (zoom.offset - c) * (newScale / zoom.scale) + c + pan
                                        }
                                        val clamped = zoom.clamp(next, newScale)
                                        // At the picture's edge a one-finger swipe moves on to the next photo.
                                        val atEdge = fingers == 1 && kotlin.math.abs(pan.x) > kotlin.math.abs(pan.y) &&
                                            kotlin.math.abs(clamped.x - zoom.offset.x) < 0.5f
                                        zoom.scale = newScale
                                        zoom.offset = clamped
                                        if (!atEdge) event.changes.forEach { if (it.positionChanged()) it.consume() }
                                    } else if (fingers == 1) {
                                        swipe += event.calculatePan()
                                        if (!dismissing && !event.changes.any { it.isConsumed } &&
                                            swipe.y > viewConfiguration.touchSlop && swipe.y > kotlin.math.abs(swipe.x) * 1.5f
                                        ) dismissing = true
                                        if (dismissing) {
                                            drag = (swipe.y - viewConfiguration.touchSlop).coerceAtLeast(0f)
                                            event.changes.forEach { it.consume() }
                                        }
                                    }
                                } while (event.changes.any { it.pressed })
                                if (dismissing) {
                                    if (drag > size.height * 0.14f) close()
                                    else scope.launch { animate(drag, 0f, animationSpec = spring(dampingRatio = 0.85f)) { v, _ -> drag = v } }
                                }
                            }
                        },
                    contentAlignment = Alignment.Center
                ) {
                    if (item != null) {
                        ViewerPage(
                            item = item,
                            auth = authFor(item),
                            playVideo = page == pager.settledPage && !closing,
                            zoomModifier = if (active) Modifier.graphicsLayer {
                                scaleX = zoom.scale
                                scaleY = zoom.scale
                                translationX = zoom.offset.x
                                translationY = zoom.offset.y
                            } else Modifier,
                            onContentSize = { if (page == pager.currentPage) zoom.content = it }
                        )
                    } else {
                        CircularProgressIndicator(color = Color.White, strokeWidth = 2.dp)
                    }
                }
            }

            if (current != null) {
                AnimatedVisibility(chrome && !closing && drag == 0f, enter = fadeIn(), exit = fadeOut(), modifier = Modifier.align(Alignment.TopCenter)) {
                    Row(
                        Modifier.fillMaxWidth().background(Color.Black.copy(alpha = 0.45f)).statusBarsPadding().padding(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(onClick = { close() }) { Icon(Icons.Default.ArrowBack, "Back", tint = Color.White) }
                        Text(
                            remember(current.takenMs) { SimpleDateFormat("d MMM yyyy", Locale.getDefault()).format(Date(current.takenMs)) },
                            color = Color.White, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f)
                        )
                        IconButton(onClick = { info = !info }) { Icon(Icons.Default.Info, "Info", tint = Color.White) }
                    }
                }

                AnimatedVisibility(chrome && !info && !closing && drag == 0f, enter = fadeIn(), exit = fadeOut(), modifier = Modifier.align(Alignment.BottomCenter)) {
                    ViewerActions(
                        item = current,
                        inCloud = inCloud(current),
                        onAction = { if (it == ViewerAction.DELETE_FOREVER) confirmDelete = true else onAction(it, current) },
                        onRestore = onRestore
                    )
                }

                AnimatedVisibility(
                    visible = info && !closing,
                    enter = slideInVertically(spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessMediumLow)) { it } + fadeIn(),
                    exit = slideOutVertically(spring(stiffness = Spring.StiffnessMedium)) { it } + fadeOut(),
                    modifier = Modifier.align(Alignment.BottomCenter)
                ) {
                    InfoPanel(current, zoom.content, serversFor(current), inCloud(current))
                }
            }

            if (confirmDelete && current != null) {
                AlertDialog(
                    onDismissRequest = { confirmDelete = false },
                    title = { Text("Delete permanently?") },
                    text = { Text("It is removed from this phone and from the server.") },
                    confirmButton = {
                        TextButton(onClick = { confirmDelete = false; onAction(ViewerAction.DELETE_FOREVER, current) }) { Text("Delete") }
                    },
                    dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } }
                )
            }
        }
    }
}

@Composable
private fun ViewerPage(
    item: MediaItem,
    auth: RemoteAuth?,
    playVideo: Boolean,
    zoomModifier: Modifier,
    onContentSize: (Size) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val local = remember(item.localPath, item.size, item.takenMs, item.onDevice) {
        if (item.onDevice) LocalMediaItem(
            file = File(item.localPath),
            kind = if (item.isVideo) MediaKind.VIDEO else MediaKind.IMAGE,
            sizeBytes = item.size,
            lastModified = item.takenMs
        ) else null
    }
    var motionOffset by remember(item.localPath) { mutableIntStateOf(-1) }
    var motionClip by remember(item.localPath) { mutableStateOf<File?>(null) }
    LaunchedEffect(item.localPath, playVideo) {
        if (!playVideo) motionClip = null
        else if (local != null && !item.isVideo) {
            val found = LivePhotoDetector.detect(local)
            motionOffset = if (found.isLivePhoto) found.videoStartOffset else -1
        }
    }
    val clip = motionClip
    val onPainter: (Painter) -> Unit = { onContentSize(it.intrinsicSize) }

    Box(Modifier.fillMaxSize().then(zoomModifier), contentAlignment = Alignment.Center) {
        when {
            clip != null -> VideoPage(Uri.fromFile(clip), onCompleted = { motionClip = null })
            item.isVideo && local != null && playVideo -> VideoPage(Uri.fromFile(local.file), onCompleted = {})
            local != null -> {
                // The grid thumbnail is on screen at once; the full picture replaces it when decoded.
                val thumb = remember(local) {
                    ThumbnailCache.cachedFile(context, local.copy(lastModified = item.takenMs + item.size))
                }
                var ready by remember(local) { mutableStateOf(false) }
                if (thumb != null && !ready) {
                    AsyncImage(thumb, null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit, onSuccess = { onPainter(it.painter) })
                }
                if (!item.isVideo) {
                    val request = remember(local) { ImageRequest.Builder(context).data(local.file).size(3072).build() }
                    AsyncImage(
                        request, local.name, Modifier.fillMaxSize(), contentScale = ContentScale.Fit,
                        onSuccess = { ready = true; onPainter(it.painter) }
                    )
                }
            }
            !item.isVideo && auth != null -> {
                val url = "${auth.baseUrl}/thumb?path=${Uri.encode(item.remotePath)}&size=1024"
                val request = remember(url, auth.bearer) {
                    ImageRequest.Builder(context).data(url).addHeader("Authorization", auth.bearer).crossfade(150).build()
                }
                AsyncImage(request, null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit, onSuccess = { onPainter(it.painter) })
            }
            else -> Text(
                if (item.onDevice) "Video" else "Only on the server. Download it to view.",
                color = Color.White.copy(alpha = 0.7f)
            )
        }

        if (motionOffset >= 0 && motionClip == null && local != null && playVideo) {
            Text(
                "● Motion", color = Color.White, style = MaterialTheme.typography.labelMedium,
                modifier = Modifier.align(Alignment.TopStart).statusBarsPadding().padding(top = 72.dp, start = 16.dp)
                    .background(Color.Black.copy(alpha = 0.5f), RoundedCornerShape(50))
                    .clickable {
                        scope.launch { motionClip = LivePhotoDetector.extractVideoClip(context, local, motionOffset) }
                    }
                    .padding(horizontal = 10.dp, vertical = 6.dp)
            )
        }
    }
}

@Composable
private fun VideoPage(uri: Uri, onCompleted: () -> Unit) {
    var view by remember { mutableStateOf<VideoView?>(null) }
    var playing by remember(uri) { mutableStateOf(true) }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        key(uri) {
            AndroidView(
                modifier = Modifier.fillMaxWidth(),
                factory = { ctx ->
                    VideoView(ctx).also { v ->
                        view = v
                        v.setZOrderMediaOverlay(true)
                        v.setVideoURI(uri)
                        v.setOnPreparedListener { v.start() }
                        v.setOnCompletionListener { playing = false; onCompleted() }
                    }
                },
                onRelease = { it.stopPlayback() }
            )
        }
        if (!playing) {
            IconButton(
                onClick = { view?.start(); playing = true },
                modifier = Modifier.size(72.dp).background(Color.Black.copy(alpha = 0.5f), RoundedCornerShape(50))
            ) { Icon(Icons.Default.PlayArrow, "Play", tint = Color.White, modifier = Modifier.size(40.dp)) }
        }
    }
}

@Composable
private fun ViewerActions(
    item: MediaItem,
    inCloud: Boolean,
    onAction: (ViewerAction) -> Unit,
    onRestore: suspend (MediaItem) -> Result<Unit>
) {
    val scope = rememberCoroutineScope()
    var busy by remember(item.localPath) { mutableStateOf(false) }
    var error by remember(item.localPath) { mutableStateOf<String?>(null) }
    Column(
        Modifier.fillMaxWidth().background(Color.Black.copy(alpha = 0.45f)).navigationBarsPadding().padding(vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        error?.let { Text(it, color = Color.White, style = MaterialTheme.typography.bodySmall) }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            if (!item.onDevice) {
                ViewerButton("Download", enabled = !busy, onClick = {
                    busy = true
                    error = null
                    scope.launch {
                        onRestore(item).onFailure { error = it.message ?: "Download failed" }
                        busy = false
                    }
                }) {
                    if (busy) CircularProgressIndicator(Modifier.size(22.dp), color = Color.White, strokeWidth = 2.dp)
                    else Icon(Icons.Default.CloudDownload, null, tint = Color.White)
                }
            } else {
                if (item.state != SyncState.SYNCED) {
                    ViewerButton("Back up", onClick = { onAction(ViewerAction.BACK_UP) }) {
                        Icon(Icons.Default.CloudUpload, null, tint = Color.White)
                    }
                }
                ViewerButton("From phone", enabled = item.state == SyncState.SYNCED, onClick = { onAction(ViewerAction.DELETE_PHONE) }) {
                    Icon(painterResource(R.drawable.ic_delete_phone), null, tint = Color.White)
                }
            }
            if (inCloud) {
                ViewerButton("From cloud", onClick = { onAction(ViewerAction.DELETE_CLOUD) }) {
                    Icon(painterResource(R.drawable.ic_delete_cloud), null, tint = Color.White)
                }
            }
            ViewerButton("Permanently", onClick = { onAction(ViewerAction.DELETE_FOREVER) }) {
                Icon(painterResource(R.drawable.ic_delete_forever), null, tint = Color.White)
            }
        }
    }
}

@Composable
private fun ViewerButton(label: String, enabled: Boolean = true, onClick: () -> Unit, icon: @Composable () -> Unit) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .graphicsLayer { alpha = if (enabled) 1f else 0.4f }
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp)
    ) {
        Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) { icon() }
        Spacer(Modifier.height(4.dp))
        Text(label, color = Color.White, style = MaterialTheme.typography.labelSmall)
    }
}

@Composable
private fun InfoPanel(item: MediaItem, pixels: Size, servers: String, inCloud: Boolean) {
    Column(
        Modifier.fillMaxWidth()
            .heightIn(max = 420.dp)
            .background(Color(0xFF111111), RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp))
            // Taps on the panel must not fall through to the picture.
            .clickable(remember { MutableInteractionSource() }, indication = null) {}
            .verticalScroll(rememberScrollState())
            .navigationBarsPadding()
            .padding(24.dp)
    ) {
        Text("Details", color = Color.White, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Medium)
        Spacer(Modifier.height(12.dp))
        InfoLine("Name", item.localPath.substringAfterLast('/'))
        InfoLine("Taken", SimpleDateFormat("EEEE, d MMMM yyyy · HH:mm", Locale.getDefault()).format(Date(item.takenMs)))
        InfoLine("Size", formatStorageSize(item.size))
        // Pixel size of the picture as loaded (large originals are reduced for display).
        if (pixels != Size.Unspecified && pixels.width > 0) InfoLine("Shown at", "${pixels.width.toInt()} × ${pixels.height.toInt()}")
        InfoLine(if (item.onDevice) "On this phone" else "Will download to", item.localPath)
        InfoLine("Server", if (inCloud && servers.isNotEmpty()) "$servers\n${item.remotePath}" else "Not backed up")
    }
}

@Composable
private fun InfoLine(label: String, value: String) {
    Column(Modifier.padding(vertical = 6.dp)) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = Color.White.copy(alpha = 0.6f))
        Text(value, style = MaterialTheme.typography.bodyMedium, color = Color.White)
    }
}
