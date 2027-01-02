package com.infdev.storageclient.ui.screens

import android.content.Context
import android.content.ContextWrapper
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import com.infdev.storageclient.data.BiometricAuthHelper
import com.infdev.storageclient.data.FileRepository
import com.infdev.storageclient.data.Outbox
import com.infdev.storageclient.data.SecureCredentialStore
import com.infdev.storageclient.data.ServerProfile
import com.infdev.storageclient.data.normalizeServerUrl
import com.infdev.storageclient.engine.EngineHolder
import com.infdev.storageclient.ui.components.BinarySaveButton

const val APP_BUILD_VERSION = "4.0.0-pre1"

@Composable
fun SettingsScreen(
    credentialStore: SecureCredentialStore,
    fileRepository: FileRepository,
    onServersChanged: () -> Unit,
    onLock: () -> Unit
) {
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        ServersSection(credentialStore, onServersChanged)
        SectionDivider()
        ServerStorageSection(fileRepository)
        SectionDivider()
        CacheSection()
        SectionDivider()
        KeepAliveSection()
        SectionDivider()
        OutlinedButton(onClick = onLock, modifier = Modifier.fillMaxWidth()) { Text("Lock now") }
        Text("Version $APP_BUILD_VERSION", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Server list. Login details stay hidden until face, fingerprint or screen lock says it is you. */
@Composable
fun ServersSection(credentialStore: SecureCredentialStore, onServersChanged: () -> Unit) {
    val context = LocalContext.current
    // Inside a dialog the context is a themed wrapper, not the activity itself.
    val auth = remember { BiometricAuthHelper(context.findActivity()) }
    var servers by remember { mutableStateOf(credentialStore.servers()) }
    var revealed by remember { mutableStateOf(false) }
    var adding by remember { mutableStateOf(false) }
    var folders by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    fun changed() {
        servers = credentialStore.servers()
        EngineHolder.reloadConfig(context.applicationContext)
        onServersChanged()
    }

    Text("Servers", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium)
    Text(servers.joinToString { it.name }, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick = { adding = true }) { Text("Add server") }
        OutlinedButton(onClick = {
            error = null
            if (revealed) revealed = false
            else auth.authenticate(onSuccess = { revealed = true }, onError = { error = it })
        }) { Text(if (revealed) "Hide login details" else "Show login details") }
    }
    error?.let { Text(it, style = MaterialTheme.typography.bodySmall) }

    AnimatedVisibility(revealed, enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            servers.forEach { server ->
                key(server.id) {
                    ServerEditor(
                        server = server,
                        onSave = { edited ->
                            val current = credentialStore.servers().firstOrNull { it.id == edited.id }
                            if (current == null || current == edited) false
                            else { credentialStore.upsert(edited); changed(); true }
                        },
                        onRemove = if (servers.size > 1) {
                            { credentialStore.remove(server.id); Outbox.dropServer(server.id); changed() }
                        } else null
                    )
                }
            }
        }
    }

    // Full-screen flows sit above the app, scaffold included.
    if (adding) FullScreenDialog({ adding = false }) {
        SetupScreen(
            credentialStore = credentialStore,
            firstRun = false,
            onDone = { adding = false; changed(); folders = true },
            onCancel = { adding = false; changed() }
        )
    }
    if (folders) FullScreenDialog({ folders = false }) { FolderSyncScreen { folders = false } }
}

private tailrec fun Context.findActivity(): FragmentActivity =
    this as? FragmentActivity ?: (this as ContextWrapper).baseContext.findActivity()

@Composable
private fun ServerEditor(server: ServerProfile, onSave: (ServerProfile) -> Boolean, onRemove: (() -> Unit)?) {
    var name by remember(server) { mutableStateOf(server.name) }
    var key by remember(server) { mutableStateOf(server.apiKey) }
    var pin by remember(server) { mutableStateOf(server.pin) }
    var lan by remember(server) { mutableStateOf(server.lanUrls.joinToString(", ")) }
    var net by remember(server) { mutableStateOf(server.internetUrl) }
    var confirmRemove by remember { mutableStateOf(false) }

    OutlinedCard(shape = RoundedCornerShape(20.dp), border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(name, { name = it }, label = { Text("Name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(key, { key = it }, label = { Text("API key") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(pin, { pin = it }, label = { Text("PIN") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(lan, { lan = it }, label = { Text("Home network address(es)") }, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(net, { net = it }, label = { Text("Internet address (optional)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            // One save for the whole box, on the right.
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                if (onRemove != null) TextButton(onClick = { confirmRemove = true }) { Text("Remove") }
                Spacer(Modifier.weight(1f))
                BinarySaveButton {
                    onSave(
                        server.copy(
                            name = name.trim().ifEmpty { server.name },
                            apiKey = key.trim().ifEmpty { server.apiKey },
                            pin = pin.trim().ifEmpty { server.pin },
                            lanUrls = lan.split(',').mapNotNull { normalizeServerUrl(it) },
                            internetUrl = normalizeServerUrl(net).orEmpty()
                        )
                    )
                }
            }
        }
    }
    if (confirmRemove && onRemove != null) {
        AlertDialog(
            onDismissRequest = { confirmRemove = false },
            title = { Text("Remove ${server.name}?") },
            text = { Text("The app forgets this server. Files on the server stay.") },
            confirmButton = { TextButton(onClick = { confirmRemove = false; onRemove() }) { Text("Remove") } },
            dismissButton = { TextButton(onClick = { confirmRemove = false }) { Text("Cancel") } }
        )
    }
}

@Composable
fun FullScreenDialog(onDismiss: () -> Unit, content: @Composable () -> Unit) {
    androidx.compose.ui.window.Dialog(
        onDismissRequest = onDismiss,
        properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { content() }
    }
}

@Composable
private fun SectionDivider() {
    Spacer(modifier = Modifier.height(16.dp))
    Divider(color = MaterialTheme.colorScheme.outline)
    Spacer(modifier = Modifier.height(16.dp))
}
