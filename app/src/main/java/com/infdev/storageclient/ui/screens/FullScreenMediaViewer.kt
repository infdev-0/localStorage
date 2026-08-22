package com.infdev.storageclient.ui.screens

import android.net.Uri
import android.view.ViewGroup
import android.widget.VideoView
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import coil.compose.AsyncImage
import com.infdev.storageclient.backup.BackupStateStore
import com.infdev.storageclient.data.FileRepository
import com.infdev.storageclient.media.LivePhotoDetector
import com.infdev.storageclient.media.LocalMediaItem
import com.infdev.storageclient.media.MediaKind
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Edge-to-edge fullscreen viewer for a single Gallery item. Handles both
 * photos and videos, detects and plays Motion/Live Photo clips on
 * press-and-hold, and shows date/info/sync-status/delete overlays that
 * fade away on tap so the media itself stays unobstructed.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FullScreenMediaViewer(
    item: LocalMediaItem,
    backupStateStore: BackupStateStore,
    fileRepository: FileRepository,
    remotePath: String,
    onDismiss: () -> Unit,
    onDeleted: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var overlaysVisible by remember { mutableStateOf(true) }
    var showInfo by remember { mutableStateOf(false) }
    var showMenu by remember { mutableStateOf(false) }
    var playingLiveClip by remember { mutableStateOf(false) }
    var liveClipFile by remember { mutableStateOf<java.io.File?>(null) }
    var isLivePhoto by remember { mutableStateOf(false) }
    var livePhotoOffset by remember { mutableStateOf(-1) }

    val backedUp = remember(item) { backupStateStore.isBackedUp(item.file.absolutePath, item.lastModified) }
    val dateLabel = remember(item) { SimpleDateFormat("d MMM", Locale.getDefault()).format(Date(item.lastModified)) }

    LaunchedEffect(item) {
        if (item.kind == MediaKind.IMAGE) {
            val info = LivePhotoDetector.detect(item)
            isLivePhoto = info.isLivePhoto
            livePhotoOffset = info.videoStartOffset
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        // Make the dialog itself draw edge-to-edge with no letterboxing/margins,
        // and hide system bars for a true immersive view.
        val view = LocalView.current
        val dialogWindow = (view.parent as? androidx.compose.ui.window.DialogWindowProvider)?.window
        SideEffect {
            dialogWindow?.let { window ->
                WindowCompat.setDecorFitsSystemWindows(window, false)
                val controller = WindowInsetsControllerCompat(window, window.decorView)
                controller.hide(WindowInsetsCompat.Type.systemBars())
                controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black)
                .pointerInput(item) {
                    detectTapGestures(
                        onTap = { overlaysVisible = !overlaysVisible },
                        onLongPress = {
                            if (isLivePhoto && livePhotoOffset >= 0) {
                                scope.launch {
                                    val clip = LivePhotoDetector.extractVideoClip(context, item, livePhotoOffset)
                                    if (clip != null) {
                                        liveClipFile = clip
                                        playingLiveClip = true
                                        overlaysVisible = false
                                    }
                                }
                            }
                        }
                    )
                },
            contentAlignment = Alignment.Center
        ) {
            // Media content: photo, video file, or a playing live-photo clip.
            when {
                playingLiveClip && liveClipFile != null -> InlineVideoPlayer(
                    uri = Uri.fromFile(liveClipFile),
                    onCompleted = { playingLiveClip = false; overlaysVisible = true }
                )
                item.kind == MediaKind.VIDEO -> InlineVideoPlayer(
                    uri = Uri.fromFile(item.file),
                    onCompleted = { }
                )
                else -> AsyncImage(
                    model = Uri.fromFile(item.file),
                    contentDescription = item.name,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize()
                )
            }

            if (isLivePhoto && !playingLiveClip) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(top = 56.dp, start = 16.dp)
                        .background(Color.Black.copy(alpha = 0.5f), shape = androidx.compose.foundation.shape.RoundedCornerShape(4.dp))
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                ) {
                    Text("● Live", color = Color.White, style = MaterialTheme.typography.labelSmall)
                }
            }

            // Top overlay: date + info icon.
            AnimatedVisibility(
                visible = overlaysVisible,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier.align(Alignment.TopCenter)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(Color.Black.copy(alpha = 0.4f))
                        .padding(horizontal = 8.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Default.Close, contentDescription = "Close", tint = Color.White)
                    }
                    Text(dateLabel, color = Color.White, style = MaterialTheme.typography.titleMedium)
                    IconButton(onClick = { showInfo = true }) {
                        Icon(Icons.Default.Info, contentDescription = "Info", tint = Color.White)
                    }
                }
            }

            // Bottom overlay: sync status icons + three-dot menu.
            AnimatedVisibility(
                visible = overlaysVisible,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier.align(Alignment.BottomCenter)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(Color.Black.copy(alpha = 0.4f))
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        // Phone-storage icon always shows here since this viewer only opens
                        // items currently found on-device; cloud-only items aren't listed
                        // in Gallery yet (see README for that noted limitation).
                        Icon(Icons.Default.PhoneAndroid, contentDescription = "On device", tint = Color.White)
                        Spacer(Modifier.width(8.dp))
                        if (backedUp) {
                            Icon(Icons.Default.CheckCircle, contentDescription = "Backed up", tint = Color.White)
                        }
                    }

                    Box {
                        IconButton(onClick = { showMenu = true }) {
                            Icon(Icons.Default.MoreVert, contentDescription = "More options", tint = Color.White)
                        }
                        DropdownMenu(expanded = showMenu, onDismissRequest = { showMenu = false }) {
                            DropdownMenuItem(
                                text = {
                                    Column {
                                        Text("Delete from Phone Storage")
                                        if (!backedUp) {
                                            Text(
                                                "Waiting for sync",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    }
                                },
                                enabled = backedUp,
                                onClick = {
                                    showMenu = false
                                    item.file.delete()
                                    onDeleted()
                                    onDismiss()
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("Delete from Cloud") },
                                enabled = backedUp,
                                onClick = {
                                    showMenu = false
                                    scope.launch {
                                        val result = fileRepository.deleteFile(remotePath)
                                        if (result.isSuccess) {
                                            backupStateStore.unmarkBackedUp(item.file.absolutePath, item.lastModified)
                                            onDeleted()
                                        }
                                    }
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("Delete Permanently") },
                                onClick = {
                                    showMenu = false
                                    scope.launch {
                                        if (backedUp) fileRepository.deleteFile(remotePath)
                                        item.file.delete()
                                        onDeleted()
                                        onDismiss()
                                    }
                                }
                            )
                        }
                    }
                }
            }
        }
    }

    if (showInfo) {
        ModalBottomSheet(onDismissRequest = { showInfo = false }) {
            Column(modifier = Modifier.padding(24.dp).fillMaxWidth()) {
                Text("File info", style = MaterialTheme.typography.headlineSmall)
                Spacer(Modifier.height(16.dp))
                InfoRow("Name", item.name)
                InfoRow("Local path", item.file.absolutePath)
                InfoRow("Size", formatBytes(item.sizeBytes))
                InfoRow("Cloud backup", if (backedUp) "Backed up to $remotePath" else "Not backed up")
                if (isLivePhoto) InfoRow("Type", "Live Photo (Motion Photo)")
                Spacer(Modifier.height(12.dp))
            }
        }
    }
}

@Composable
private fun InfoRow(label: String, value: String) {
    Column(modifier = Modifier.padding(vertical = 6.dp)) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.bodyMedium)
    }
}

/** Minimal video playback using the platform VideoView - avoids adding a media3/ExoPlayer dependency for this one use. */
@Composable
private fun InlineVideoPlayer(uri: Uri, onCompleted: () -> Unit) {
    AndroidView(
        modifier = Modifier.fillMaxSize(),
        factory = { ctx ->
            VideoView(ctx).apply {
                layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                setVideoURI(uri)
                setOnPreparedListener { it.isLooping = false; start() }
                setOnCompletionListener { onCompleted() }
            }
        }
    )
}

private fun formatBytes(bytes: Long): String {
    val kb = bytes / 1024.0
    val mb = kb / 1024.0
    return when {
        mb >= 1 -> "%.1f MB".format(mb)
        kb >= 1 -> "%.1f KB".format(kb)
        else -> "$bytes B"
    }
}
