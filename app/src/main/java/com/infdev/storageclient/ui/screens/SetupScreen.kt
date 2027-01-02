package com.infdev.storageclient.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning
import com.infdev.storageclient.data.SecureCredentialStore
import com.infdev.storageclient.data.ServerProfile
import com.infdev.storageclient.data.normalizeServerUrl
import com.infdev.storageclient.ui.components.FluidSwitch
import com.infdev.storageclient.ui.components.pressScale

/**
 * Adds servers, by QR code (or the link inside it) or by hand. Used on first start and from
 * Settings. [onDone] runs once at least one server exists and the user is finished.
 */
@Composable
fun SetupScreen(
    credentialStore: SecureCredentialStore,
    firstRun: Boolean,
    onDone: () -> Unit,
    onCancel: (() -> Unit)? = null
) {
    val context = LocalContext.current
    var servers by remember { mutableStateOf(credentialStore.servers()) }
    val initialIds = remember { servers.map { it.id }.toSet() }
    var message by remember { mutableStateOf<String?>(null) }
    var link by remember { mutableStateOf("") }
    var manual by remember { mutableStateOf(false) }
    var open by remember { mutableStateOf<Int?>(null) }

    fun add(p: ServerProfile) {
        // Scanning the same server again updates it instead of adding a twin.
        val twin = credentialStore.servers().firstOrNull { old -> old.lanUrls.intersect(p.lanUrls.toSet()).isNotEmpty() }
        credentialStore.upsert(if (twin != null) p.copy(id = twin.id, name = twin.name) else p)
        servers = credentialStore.servers()
        message = if (twin != null) "Updated ${twin.name}." else "Added ${p.name}."
    }

    fun addLink(text: String) {
        val p = SecureCredentialStore.parsePairingLink(text)
        if (p == null) message = "That is not a localStorage QR code." else { add(p); link = "" }
    }

    fun scan() {
        val options = GmsBarcodeScannerOptions.Builder().setBarcodeFormats(Barcode.FORMAT_QR_CODE).build()
        GmsBarcodeScanning.getClient(context, options).startScan()
            .addOnSuccessListener { addLink(it.rawValue.orEmpty()) }
            .addOnFailureListener { message = "Scanner unavailable (it needs Google Play services). Paste the link or type the details." }
    }

    if (onCancel != null) BackHandler { onCancel() }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .statusBarsPadding()
            .padding(horizontal = 24.dp)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Spacer(Modifier.height(16.dp))
        Text(if (firstRun) "Welcome to localStorage" else "Add a server", style = MaterialTheme.typography.headlineSmall)
        Text(
            "Run setup on your server, then scan the QR code it shows. On the server you can show it again with: localstorage qr",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        val scanSource = remember { MutableInteractionSource() }
        Button(
            onClick = { scan() },
            interactionSource = scanSource,
            modifier = Modifier.fillMaxWidth().height(54.dp).pressScale(scanSource)
        ) {
            Icon(Icons.Default.QrCodeScanner, contentDescription = null)
            Spacer(Modifier.width(10.dp))
            Text("Scan QR code")
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = link, onValueChange = { link = it }, singleLine = true,
                label = { Text("or paste the link") }, visualTransformation = PasswordVisualTransformation(),
                modifier = Modifier.weight(1f)
            )
            TextButton(onClick = { addLink(link) }, enabled = link.isNotBlank()) { Text("Add") }
        }
        message?.let { Text(it, style = MaterialTheme.typography.bodySmall) }

        TextButton(onClick = { manual = !manual }) { Text(if (manual) "Hide manual entry" else "Type the details instead") }
        AnimatedVisibility(manual, enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) {
            ManualEntry { add(it); manual = false }
        }

        if (servers.isNotEmpty()) {
            Text("Your servers", style = MaterialTheme.typography.titleMedium)
            Column(Modifier.animateContentSize(spring(stiffness = 300f)), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                servers.forEach { server ->
                    key(server.id) {
                        var name by remember { mutableStateOf(server.name) }
                        OutlinedTextField(
                            value = name,
                            onValueChange = {
                                name = it
                                val current = credentialStore.servers().firstOrNull { s -> s.id == server.id }
                                if (current != null && it.isNotBlank()) {
                                    credentialStore.upsert(current.copy(name = it.trim()))
                                    servers = credentialStore.servers()
                                }
                            },
                            label = { Text("Name on this phone") },
                            singleLine = true,
                            trailingIcon = if (server.id !in initialIds) {
                                {
                                    IconButton(onClick = { credentialStore.remove(server.id); servers = credentialStore.servers() }) {
                                        Icon(Icons.Default.Close, contentDescription = "Remove")
                                    }
                                }
                            } else null,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }
            val source = remember { MutableInteractionSource() }
            Button(onClick = onDone, interactionSource = source, modifier = Modifier.fillMaxWidth().pressScale(source)) {
                Text("Continue")
            }
        }
        if (onCancel != null && servers.size == initialIds.size) {
            TextButton(onClick = onCancel) { Text("Cancel") }
        }

        if (firstRun) {
            Text("How to set up a server", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium)
            GuideBox("Windows", open == 0, { open = if (open == 0) null else 0 }, listOf(
                "Download localStorage-Setup from the project's Releases page on GitHub and run it.",
                "Choose the folder to share, a PIN of 6 digits or more and, if you like, a storage limit.",
                "When it finishes, open the pairing page and scan the QR code with the button above.",
                "Later: Start menu > Connect a phone (QR code)."
            ))
            GuideBox("Linux", open == 1, { open = if (open == 1) null else 1 }, listOf(
                "Download localstorage-linux-x86_64.tar.xz from the Releases page and unpack it:  tar -xJf localstorage-linux-x86_64.tar.xz",
                "Run:  sudo ./localstorage/localstorage setup   (add --gui for a page in the browser)",
                "Start it on boot:  sudo ./localstorage/localstorage autostart enable",
                "Scan the QR code it printed. Later:  sudo ./localstorage/localstorage qr"
            ))
            GuideBox("Termux (Android phone as server)", open == 2, { open = if (open == 2) null else 2 }, listOf(
                "Install Termux from F-Droid, then run:  pkg install -y git",
                "git clone https://github.com/infdev-0/localStorage",
                "bash localStorage/server/install-termux.sh   (takes a few minutes)",
                "localstorage start",
                "Scan the QR code from another phone, or copy the link it prints and paste it above."
            ))
        }
        Spacer(Modifier.navigationBarsPadding().height(24.dp))
    }
}

@Composable
private fun ManualEntry(onAdd: (ServerProfile) -> Unit) {
    var name by remember { mutableStateOf("") }
    var apiKey by remember { mutableStateOf("") }
    var pin by remember { mutableStateOf("") }
    var lan by remember { mutableStateOf("") }
    var useInternet by remember { mutableStateOf(true) }
    var remote by remember { mutableStateOf("") }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(name, { name = it }, label = { Text("Name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(
            apiKey, { apiKey = it }, label = { Text("API key") }, singleLine = true,
            visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth()
        )
        OutlinedTextField(
            pin, { pin = it }, label = { Text("PIN") }, singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword), modifier = Modifier.fillMaxWidth()
        )
        OutlinedTextField(
            lan, { lan = it }, label = { Text("Home network address") }, placeholder = { Text("http://192.168.1.35:8000") },
            singleLine = true, modifier = Modifier.fillMaxWidth()
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Use it away from home too", Modifier.weight(1f))
            FluidSwitch(useInternet, { useInternet = it })
        }
        AnimatedVisibility(useInternet, enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) {
            OutlinedTextField(
                remote, { remote = it }, label = { Text("Internet address (optional)") },
                placeholder = { Text("https://storage.example.com") }, singleLine = true, modifier = Modifier.fillMaxWidth()
            )
        }
        val net = if (useInternet) normalizeServerUrl(remote).orEmpty() else ""
        OutlinedButton(
            onClick = {
                onAdd(
                    ServerProfile(
                        name = name.trim().ifEmpty { "Server" }, apiKey = apiKey.trim(), pin = pin.trim(),
                        lanUrls = listOfNotNull(normalizeServerUrl(lan)), internetUrl = net
                    )
                )
            },
            enabled = apiKey.isNotBlank() && pin.isNotBlank() && (normalizeServerUrl(lan) != null || net.isNotEmpty()),
            modifier = Modifier.fillMaxWidth()
        ) { Text("Add server") }
    }
}

/** Collapsible guide card: tap the header to open or close. */
@Composable
private fun GuideBox(title: String, expanded: Boolean, onToggle: () -> Unit, steps: List<String>) {
    val source = remember { MutableInteractionSource() }
    OutlinedCard(
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier.fillMaxWidth().pressScale(source, 0.985f)
    ) {
        Column(Modifier.clickable(interactionSource = source, indication = null, onClick = onToggle).padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(title, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                Text(if (expanded) "−" else "+", style = MaterialTheme.typography.titleLarge)
            }
            AnimatedVisibility(visible = expanded, enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) {
                Column(Modifier.padding(top = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    steps.forEachIndexed { i, step -> Text("${i + 1}. $step", style = MaterialTheme.typography.bodySmall) }
                }
            }
        }
    }
}
