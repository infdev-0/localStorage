package com.infdev.storageclient.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.infdev.storageclient.backup.ExcludedFoldersStore
import com.infdev.storageclient.media.DiscoverableFolder
import com.infdev.storageclient.media.FolderDiscovery
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ExcludedFoldersSheet(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val store = remember { ExcludedFoldersStore(context) }

    var folders by remember { mutableStateOf<List<DiscoverableFolder>?>(null) }
    var excluded by remember { mutableStateOf(store.getExcludedFolders()) }

    LaunchedEffect(Unit) {
        folders = withContext(Dispatchers.IO) { FolderDiscovery.discoverGalleryFolders() }
    }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(modifier = Modifier.padding(24.dp).fillMaxWidth()) {
            Text("Exclude folders from backup", style = MaterialTheme.typography.headlineSmall)
            Spacer(Modifier.height(4.dp))
            Text(
                "Unchecked folders won't be auto-backed-up. This only affects automatic Gallery backup - you can still back them up manually.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(16.dp))

            when (val list = folders) {
                null -> Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = MaterialTheme.colorScheme.onBackground)
                }
                emptyList<DiscoverableFolder>() -> Text(
                    "No photo or video folders found",
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                else -> Column {
                    list.forEach { folder ->
                        val isExcluded = excluded.contains(folder.absolutePath)
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    excluded = if (isExcluded) excluded - folder.absolutePath else excluded + folder.absolutePath
                                    store.setExcludedFolders(excluded)
                                    kotlin.concurrent.thread { com.infdev.storageclient.engine.EngineHolder.scan(context.applicationContext) }
                                }
                                .padding(vertical = 8.dp)
                        ) {
                            Checkbox(
                                checked = !isExcluded,
                                onCheckedChange = {
                                    excluded = if (isExcluded) excluded - folder.absolutePath else excluded + folder.absolutePath
                                    store.setExcludedFolders(excluded)
                                    kotlin.concurrent.thread { com.infdev.storageclient.engine.EngineHolder.scan(context.applicationContext) }
                                },
                                colors = CheckboxDefaults.colors(checkedColor = MaterialTheme.colorScheme.onBackground)
                            )
                            Column(modifier = Modifier.padding(start = 4.dp)) {
                                Text(folder.displayName, style = MaterialTheme.typography.bodyLarge)
                                Text(
                                    "${folder.itemCount} item${if (folder.itemCount == 1) "" else "s"}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.height(16.dp))
        }
    }
}
