package com.infdev.storageclient.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.infdev.storageclient.data.FileEntry
import com.infdev.storageclient.data.FileRepository
import com.infdev.storageclient.media.ManageThumbnailResolver
import com.infdev.storageclient.media.ThumbnailCache
import com.infdev.storageclient.ui.components.PullToRefreshWrapper
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private enum class ClipboardMode { CUT, COPY }
private data class ClipboardState(val path: String, val name: String, val mode: ClipboardMode)

@OptIn(ExperimentalMaterial3Api::class, androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
fun ManageScreen(
    fileRepository: FileRepository,
    refreshKey: Int,
    onRefresh: () -> Unit
) {
    val scope = rememberCoroutineScope()

    var currentPath by remember { mutableStateOf("") }
    var entries by remember { mutableStateOf<List<FileEntry>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var refreshing by remember { mutableStateOf(false) }
    var syncing by remember { mutableStateOf(false) } // true while a mutating op (mkdir/rename/move/copy/delete) is committing in the background
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var selected by remember { mutableStateOf(setOf<String>()) }
    var clipboard by remember { mutableStateOf<ClipboardState?>(null) }

    var showNewFolderDialog by remember { mutableStateOf(false) }
    var newFolderName by remember { mutableStateOf("") }
    var renameTarget by remember { mutableStateOf<FileEntry?>(null) }
    var renameValue by remember { mutableStateOf("") }

    fun loadFresh(path: String = currentPath) {
        loading = true
        errorMessage = null
        scope.launch {
            val result = fileRepository.listFiles(path)
            loading = false
            result.onSuccess {
                entries = it
                currentPath = path
                selected = emptySet()
            }.onFailure {
                errorMessage = it.message
            }
        }
    }

    LaunchedEffect(refreshKey) {
        // Manage lists REMOTE server folders - there's no cheap local-only
        // signature check possible (unlike Gallery/Music/Documents), so
        // unlike those tabs, switching to Manage does NOT trigger a network
        // call here. Reloading only happens on initial mount, folder
        // navigation, or an explicit manual pull-to-refresh - this is what
        // keeps tab switching fast.
        if (refreshKey == 0) {
            loadFresh("")
        }
    }

    Scaffold(
        topBar = {
            if (selected.isNotEmpty()) {
                TopAppBar(
                    title = { Text("${selected.size} selected") },
                    navigationIcon = {
                        IconButton(onClick = { selected = emptySet() }) {
                            Icon(Icons.Default.Close, contentDescription = "Clear selection")
                        }
                    },
                    actions = {
                        if (selected.size == 1) {
                            IconButton(onClick = {
                                val entry = entries.first { it.path in selected }
                                clipboard = ClipboardState(entry.path, entry.name, ClipboardMode.CUT)
                                selected = emptySet()
                            }) { Icon(Icons.Default.ContentCut, contentDescription = "Cut") }

                            IconButton(onClick = {
                                val entry = entries.first { it.path in selected }
                                clipboard = ClipboardState(entry.path, entry.name, ClipboardMode.COPY)
                                selected = emptySet()
                            }) { Icon(Icons.Default.ContentCopy, contentDescription = "Copy") }

                            IconButton(onClick = {
                                val entry = entries.first { it.path in selected }
                                renameTarget = entry
                                renameValue = entry.name
                            }) { Icon(Icons.Default.DriveFileRenameOutline, contentDescription = "Rename") }
                        }
                        IconButton(onClick = {
                            // Optimistic delete: remove from the visible list immediately,
                            // commit to the server in the background, roll back on failure.
                            val toDelete = entries.filter { it.path in selected }
                            entries = entries.filterNot { it.path in selected }
                            val deletedPaths = selected
                            selected = emptySet()
                            syncing = true
                            scope.launch {
                                var anyFailed = false
                                deletedPaths.forEach { path ->
                                    val result = fileRepository.deleteFile(path)
                                    if (result.isFailure) anyFailed = true
                                }
                                syncing = false
                                if (anyFailed) {
                                    errorMessage = "Some items couldn't be deleted"
                                    entries = entries + toDelete
                                }
                            }
                        }) { Icon(Icons.Default.Delete, contentDescription = "Delete") }
                    }
                )
            } else {
                TopAppBar(
                    title = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(if (currentPath.isEmpty()) "root" else "root/$currentPath")
                            if (syncing) {
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    "Syncing...",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                )
            }
        },
        floatingActionButton = {
            Column(horizontalAlignment = Alignment.End) {
                AnimatedVisibility(visible = clipboard != null, enter = slideInVertically { it }, exit = slideOutVertically { it }) {
                    ExtendedFloatingActionButton(
                        onClick = {
                            val clip = clipboard ?: return@ExtendedFloatingActionButton
                            clipboard = null
                            val destination = if (currentPath.isEmpty()) clip.name else "$currentPath/${clip.name}"

                            // Optimistic: show the pasted item in the current folder right away.
                            // We don't know its size/is_dir for certain ahead of the server
                            // confirming, so this is a lightweight placeholder that gets
                            // replaced by the real entry on the next natural refresh, and
                            // removed entirely if the operation actually fails.
                            val tempEntry = FileEntry(name = clip.name, path = destination, is_dir = false, size = null, modified = System.currentTimeMillis() / 1000.0)
                            entries = entries + tempEntry
                            syncing = true
                            scope.launch {
                                val result = if (clip.mode == ClipboardMode.CUT) {
                                    fileRepository.move(clip.path, destination)
                                } else {
                                    fileRepository.copy(clip.path, destination)
                                }
                                syncing = false
                                result.onSuccess {
                                    // Refresh quietly in the background to pick up correct
                                    // metadata (size, is_dir) without a visible loading flicker.
                                    val fresh = fileRepository.listFiles(currentPath)
                                    fresh.onSuccess { entries = it }
                                }.onFailure {
                                    entries = entries.filterNot { it.path == destination }
                                    errorMessage = it.message
                                }
                            }
                        },
                        icon = { Icon(Icons.Default.ContentPaste, contentDescription = null) },
                        text = { Text("Paste ${clipboard?.name.orEmpty()}") },
                        containerColor = MaterialTheme.colorScheme.onBackground,
                        contentColor = MaterialTheme.colorScheme.background,
                        modifier = Modifier.padding(bottom = 8.dp)
                    )
                }
                FloatingActionButton(
                    onClick = { showNewFolderDialog = true },
                    containerColor = MaterialTheme.colorScheme.onBackground,
                    contentColor = MaterialTheme.colorScheme.background
                ) {
                    Icon(Icons.Default.CreateNewFolder, contentDescription = "New folder")
                }
            }
        }
    ) { padding ->
        PullToRefreshWrapper(onRefresh = { val r = fileRepository.listFiles(currentPath); r.onSuccess { entries = it } }) {
            Column(modifier = Modifier.padding(padding).fillMaxSize()) {

                if (currentPath.isNotEmpty()) {
                    TextButton(onClick = {
                        val parent = currentPath.substringBeforeLast("/", "")
                        loadFresh(parent)
                    }) { Text("← Back") }
                }

                when {
                    loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(color = MaterialTheme.colorScheme.onBackground)
                    }
                    errorMessage != null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text("Error: $errorMessage")
                    }
                    entries.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text("This folder is empty", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    else -> LazyColumn(contentPadding = PaddingValues(bottom = 96.dp)) {
                        items(entries, key = { it.path }) { entry ->
                            val isSelected = selected.contains(entry.path)
                            ListItem(
                                headlineContent = { Text(entry.name) },
                                supportingContent = {
                                    if (!entry.is_dir && entry.size != null) Text(formatSize(entry.size))
                                },
                                leadingContent = {
                                    if (entry.is_dir) {
                                        Icon(Icons.Default.Folder, contentDescription = null)
                                    } else {
                                        ManageFileThumbnail(entry = entry)
                                    }
                                },
                                trailingContent = {
                                    if (isSelected) {
                                        Icon(Icons.Default.CheckCircle, contentDescription = null)
                                    }
                                },
                                modifier = Modifier.combinedClickable(
                                    onClick = {
                                        if (selected.isNotEmpty()) {
                                            selected = if (isSelected) selected - entry.path else selected + entry.path
                                        } else if (entry.is_dir) {
                                            loadFresh(entry.path)
                                        }
                                    },
                                    onLongClick = {
                                        selected = if (isSelected) selected - entry.path else selected + entry.path
                                    }
                                )
                            )
                            Divider(color = MaterialTheme.colorScheme.outline)
                        }
                    }
                }
            }
        }
    }

    if (showNewFolderDialog) {
        AlertDialog(
            onDismissRequest = { showNewFolderDialog = false },
            title = { Text("New folder") },
            text = {
                OutlinedTextField(
                    value = newFolderName,
                    onValueChange = { newFolderName = it },
                    label = { Text("Folder name") },
                    singleLine = true
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    val name = newFolderName.trim()
                    if (name.isNotEmpty()) {
                        val path = if (currentPath.isEmpty()) name else "$currentPath/$name"
                        // Optimistic add: show the new folder immediately, roll back on failure.
                        val tempEntry = FileEntry(name = name, path = path, is_dir = true, size = null, modified = System.currentTimeMillis() / 1000.0)
                        entries = entries + tempEntry
                        newFolderName = ""
                        showNewFolderDialog = false
                        syncing = true
                        scope.launch {
                            val result = fileRepository.mkdir(path)
                            syncing = false
                            result.onFailure {
                                entries = entries.filterNot { it.path == path }
                                errorMessage = it.message
                            }
                        }
                    }
                }) { Text("Create") }
            },
            dismissButton = {
                TextButton(onClick = { showNewFolderDialog = false; newFolderName = "" }) { Text("Cancel") }
            }
        )
    }

    renameTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { renameTarget = null },
            title = { Text("Rename") },
            text = {
                OutlinedTextField(
                    value = renameValue,
                    onValueChange = { renameValue = it },
                    label = { Text("New name") },
                    singleLine = true
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    val newName = renameValue.trim()
                    if (newName.isNotEmpty()) {
                        renameTarget = null

                        // Optimistic: rename in the visible list right away, revert if the
                        // server call fails.
                        val previousEntries = entries
                        val parentPrefix = target.path.substringBeforeLast("/", "")
                        val newPath = if (parentPrefix.isEmpty()) newName else "$parentPrefix/$newName"
                        entries = entries.map {
                            if (it.path == target.path) it.copy(name = newName, path = newPath) else it
                        }

                        syncing = true
                        scope.launch {
                            val result = fileRepository.rename(target.path, newName)
                            syncing = false
                            result.onFailure {
                                entries = previousEntries
                                errorMessage = it.message
                            }
                        }
                    }
                }) { Text("Rename") }
            },
            dismissButton = {
                TextButton(onClick = { renameTarget = null }) { Text("Cancel") }
            }
        )
    }
}

private fun formatSize(bytes: Long): String {
    val kb = bytes / 1024.0
    val mb = kb / 1024.0
    return when {
        mb >= 1 -> "%.1f MB".format(mb)
        kb >= 1 -> "%.1f KB".format(kb)
        else -> "$bytes B"
    }
}

/**
 * Shows a cached thumbnail when this remote file cross-references a local
 * file this app uploaded (see ManageThumbnailResolver) - reusing
 * ThumbnailCache's existing cache, no duplicate thumbnail generated or
 * stored. Falls back to a plain file icon for anything else (files
 * created directly via Manage, or whose local copy is gone).
 */
@Composable
private fun ManageFileThumbnail(entry: FileEntry) {
    val context = LocalContext.current
    var thumbnailFile by remember(entry.path) { mutableStateOf<java.io.File?>(null) }
    var resolved by remember(entry.path) { mutableStateOf(false) }

    LaunchedEffect(entry.path) {
        val localItem = ManageThumbnailResolver.resolveLocalFile(entry.path)
        if (localItem != null) {
            thumbnailFile = ThumbnailCache.getOrCreate(context, localItem)
        }
        resolved = true
    }

    if (thumbnailFile != null) {
        AsyncImage(
            model = thumbnailFile,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.size(40.dp).clip(RoundedCornerShape(4.dp))
        )
    } else {
        Icon(Icons.Default.InsertDriveFile, contentDescription = null)
    }
}
