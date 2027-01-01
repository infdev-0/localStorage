package com.infdev.storageclient.ui.screens

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.infdev.storageclient.data.DocumentItem
import com.infdev.storageclient.data.FileRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.RequestBody
import okio.BufferedSink
import okio.source

/**
 * "Cloud documents" - the allotted-directory control.
 *
 * Add or delete NON-photo/video files inside the server's Documents folder only. The server
 * enforces the scope (path confinement, media rejected with 415, optional delete lock), so this
 * screen simply reflects it. Text-only controls: no new icons.
 */

/** Streams a content:// Uri straight to the network - nothing is copied into app storage. */
private class UriRequestBody(
    private val context: Context,
    private val uri: Uri,
    private val length: Long
) : RequestBody() {
    override fun contentType(): MediaType? = "application/octet-stream".toMediaTypeOrNull()
    override fun contentLength(): Long = length
    override fun writeTo(sink: BufferedSink) {
        val input = context.contentResolver.openInputStream(uri) ?: error("Cannot open file")
        input.source().use { sink.writeAll(it) }
    }
}

private fun displayInfo(context: Context, uri: Uri): Pair<String, Long> {
    var name = uri.lastPathSegment?.substringAfterLast('/') ?: "file"
    var size = -1L
    context.contentResolver.query(uri, null, null, null, null)?.use { c ->
        if (c.moveToFirst()) {
            val n = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            val s = c.getColumnIndex(OpenableColumns.SIZE)
            if (n >= 0) name = c.getString(n) ?: name
            if (s >= 0 && !c.isNull(s)) size = c.getLong(s)
        }
    }
    return name to size
}

private fun prettySize(b: Long?): String = when {
    b == null -> ""
    b < 1024 -> "$b B"
    b < 1024 * 1024 -> "${b / 1024} KB"
    else -> "%.1f MB".format(b / 1024.0 / 1024.0)
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun CloudDocumentsSheet(fileRepository: FileRepository, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var items by remember { mutableStateOf<List<DocumentItem>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var busy by remember { mutableStateOf(false) }
    var allowDelete by remember { mutableStateOf(true) }
    var message by remember { mutableStateOf<String?>(null) }
    var pendingDelete by remember { mutableStateOf<DocumentItem?>(null) }
    var newFolder by remember { mutableStateOf<String?>(null) }

    suspend fun refresh() {
        fileRepository.documentsInfo().onSuccess { allowDelete = it.allow_delete }
        fileRepository.listDocuments()
            .onSuccess { items = it; message = null }
            .onFailure { message = it.message ?: "Could not load documents." }
        loading = false
    }

    LaunchedEffect(Unit) { refresh() }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        busy = true
        scope.launch {
            var ok = 0
            var error: String? = null
            for (uri in uris) {
                val (name, size) = withContext(Dispatchers.IO) { displayInfo(context, uri) }
                val r = fileRepository.uploadDocument(name, name, UriRequestBody(context, uri, size))
                if (r.isSuccess) ok++ else error = "$name: ${r.exceptionOrNull()?.message}"
            }
            message = error ?: "Added $ok file${if (ok == 1) "" else "s"}."
            busy = false
            refresh()
        }
    }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 24.dp)) {
            Text("Cloud documents", style = MaterialTheme.typography.titleLarge)
            Text(
                "Only the Documents folder on your server. Photos and videos stay in the Gallery.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { picker.launch(arrayOf("*/*")) }, enabled = !busy) { Text("Add files") }
                OutlinedButton(onClick = { newFolder = "" }, enabled = !busy) { Text("New folder") }
            }
            message?.let {
                Spacer(Modifier.height(8.dp))
                Text(it, style = MaterialTheme.typography.bodySmall)
            }
            if (!allowDelete) {
                Text(
                    "Deleting is turned off on the server.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 8.dp))
            Spacer(Modifier.height(8.dp))
            when {
                loading -> Box(Modifier.fillMaxWidth().height(120.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = MaterialTheme.colorScheme.onBackground)
                }
                items.isEmpty() -> Text(
                    "Nothing here yet.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 24.dp)
                )
                else -> LazyColumn(Modifier.heightIn(max = 420.dp)) {
                    items(items, key = { it.path }) { doc ->
                        ListItem(
                            modifier = Modifier.animateItemPlacement(),
                            headlineContent = {
                                Text(if (doc.is_dir) doc.path + "/" else doc.path, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            },
                            supportingContent = { if (!doc.is_dir) Text(prettySize(doc.size)) },
                            trailingContent = {
                                if (allowDelete) TextButton(onClick = { pendingDelete = doc }, enabled = !busy) { Text("Delete") }
                            }
                        )
                        Divider(color = MaterialTheme.colorScheme.outline)
                    }
                }
            }
        }
    }

    pendingDelete?.let { doc ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text("Delete from cloud?") },
            text = { Text("\"${doc.path}\" will be removed from your server's Documents folder. This can't be undone." +
                if (doc.is_dir) " Folders must be empty." else "") },
            confirmButton = {
                TextButton(onClick = {
                    pendingDelete = null
                    busy = true
                    scope.launch {
                        fileRepository.deleteDocument(doc.path)
                            .onSuccess { message = "Deleted ${doc.path}." }
                            .onFailure { message = it.message }
                        busy = false
                        refresh()
                    }
                }) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { pendingDelete = null }) { Text("Cancel") } }
        )
    }

    newFolder?.let { name ->
        AlertDialog(
            onDismissRequest = { newFolder = null },
            title = { Text("New folder") },
            text = { OutlinedTextField(value = name, onValueChange = { newFolder = it }, singleLine = true, label = { Text("Name") }) },
            confirmButton = {
                TextButton(enabled = name.isNotBlank(), onClick = {
                    val n = name.trim()
                    newFolder = null
                    busy = true
                    scope.launch {
                        fileRepository.mkdirDocument(n)
                            .onSuccess { message = "Created $n." }
                            .onFailure { message = it.message }
                        busy = false
                        refresh()
                    }
                }) { Text("Create") }
            },
            dismissButton = { TextButton(onClick = { newFolder = null }) { Text("Cancel") } }
        )
    }
}
