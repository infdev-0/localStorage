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
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.infdev.storageclient.backup.BackupEvents
import com.infdev.storageclient.backup.BackupStateStore
import com.infdev.storageclient.data.FileRepository
import com.infdev.storageclient.media.DirectoryChangeDetector
import com.infdev.storageclient.media.LocalMediaItem
import com.infdev.storageclient.media.MediaScanner
import com.infdev.storageclient.media.openFileWithSystemPicker
import com.infdev.storageclient.ui.components.PullToRefreshWrapper
import com.infdev.storageclient.ui.components.pressScale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private object DocumentsCache {
    var items: List<LocalMediaItem>? = null
    var signature: Long = 0L
}

private fun documentsRootFolder(): File = File(Environment.getExternalStorageDirectory(), "Documents")

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun DocumentsScreen(
    fileRepository: FileRepository,
    backupStateStore: BackupStateStore,
    refreshKey: Int,
    onRefresh: () -> Unit
) {
    val context = LocalContext.current
    var items by remember { mutableStateOf(DocumentsCache.items ?: emptyList()) }
    var loading by remember { mutableStateOf(DocumentsCache.items == null) }
    var selected by remember { mutableStateOf(setOf<String>()) }
    var uploading by remember { mutableStateOf(false) }
    var showCloud by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    suspend fun reload(force: Boolean) {
        if (!force) {
            val newSignature = withContext(Dispatchers.IO) { DirectoryChangeDetector.computeSignature(listOf(documentsRootFolder())) }
            if (newSignature == DocumentsCache.signature && DocumentsCache.items != null) return
            DocumentsCache.signature = newSignature
        }
        val scanned = withContext(Dispatchers.IO) { MediaScanner.scanDocumentItems() }
        if (force) {
            DocumentsCache.signature = withContext(Dispatchers.IO) { DirectoryChangeDetector.computeSignature(listOf(documentsRootFolder())) }
        }
        items = scanned
        DocumentsCache.items = scanned
        loading = false
    }

    LaunchedEffect(Unit) {
        if (DocumentsCache.items == null) {
            loading = true
            reload(force = true)
        } else {
            reload(force = false)
        }
    }

    LaunchedEffect(refreshKey) {
        if (refreshKey != 0) reload(force = false)
    }

    // Box layout (not Column): a ColumnScope receiver makes AnimatedVisibility below ambiguous.
    Box(Modifier.fillMaxSize()) {
    // Allotted-directory control: add/delete non-media files in the server's Documents folder.
    TextButton(
        onClick = { showCloud = true },
        modifier = Modifier.align(Alignment.TopEnd).padding(horizontal = 8.dp)
    ) { Text("Cloud documents") }
    if (showCloud) CloudDocumentsSheet(fileRepository) { showCloud = false }
    Box(Modifier.fillMaxSize().padding(top = 48.dp)) {
    PullToRefreshWrapper(onRefresh = { reload(force = true) }) {
        Box(Modifier.fillMaxSize()) {
            when {
                loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = MaterialTheme.colorScheme.onBackground)
                }
                items.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text("No files found in your Documents folder", color = MaterialTheme.colorScheme.onSurfaceVariant)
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
                            leadingContent = { Icon(Icons.Default.Description, contentDescription = null) },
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
                                        remoteFolder = "Documents",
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
                                val result = fileRepository.uploadFile("Documents/${item.name}", item.file)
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
                                val result = fileRepository.deleteFile("Documents/${item.name}")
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
                                fileRepository.deleteFile("Documents/${item.name}")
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
    }
}
