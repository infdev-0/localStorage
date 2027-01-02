package com.infdev.storageclient.ui.components

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import com.infdev.storageclient.R
import com.infdev.storageclient.data.ConnectionType
import com.infdev.storageclient.data.NetworkClient
import com.infdev.storageclient.data.SecureCredentialStore
import com.infdev.storageclient.data.ServerProfile
import com.infdev.storageclient.ui.screens.FillChip
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

fun connectionName(type: ConnectionType?): String = when (type) {
    ConnectionType.LOCAL_WIFI -> "Local network"
    ConnectionType.INTERNET -> "Internet"
    ConnectionType.OFFLINE -> "Offline"
    null -> "Checking…"
}

/**
 * Top-bar menu: which servers are reachable and how, which one the app works on, and whose
 * photos the Gallery shows (the filled names).
 */
@Composable
fun ServerSwitcher(
    servers: List<ServerProfile>,
    activeId: String?,
    shownIds: Set<String>,
    onChange: (activeId: String, shownIds: Set<String>) -> Unit
) {
    val context = LocalContext.current.applicationContext
    var open by remember { mutableStateOf(false) }
    var states by remember { mutableStateOf(mapOf<String, ConnectionType?>()) }

    LaunchedEffect(open, servers) {
        if (!open) return@LaunchedEffect
        states = emptyMap()
        coroutineScope {
            servers.forEach { server ->
                launch(Dispatchers.IO) {
                    val net = NetworkClient(SecureCredentialStore(context, server.id))
                    net.refreshConnectionStatus()
                    states = states + (server.id to net.connectionType.value)
                }
            }
        }
    }

    Box {
        IconButton(onClick = { open = true }) {
            Icon(painterResource(R.drawable.ic_servers), contentDescription = "Servers")
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            Column(Modifier.padding(horizontal = 14.dp, vertical = 6.dp).widthIn(min = 260.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Filled names are shown in Gallery", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (servers.size > 1) {
                    FillChip("All photos", shownIds.size == servers.size) {
                        onChange(activeId ?: servers.first().id, servers.map { it.id }.toSet())
                    }
                }
                servers.forEach { server ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            FillChip(server.name, server.id in shownIds, Modifier.fillMaxWidth()) {
                                val next = if (server.id in shownIds) shownIds - server.id else shownIds + server.id
                                if (next.isNotEmpty()) {
                                    val active = if (activeId != null && activeId in next) activeId else next.first()
                                    onChange(active, next)
                                }
                            }
                            Text(
                                connectionName(states[server.id]),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(start = 14.dp, top = 2.dp)
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        if (server.id == activeId) {
                            Text("Current", style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(horizontal = 12.dp))
                        } else {
                            TextButton(onClick = {
                                onChange(server.id, if (shownIds.size == 1) setOf(server.id) else shownIds + server.id)
                                open = false
                            }) { Text("Use") }
                        }
                    }
                }
            }
        }
    }
}
