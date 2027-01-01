package com.infdev.storageclient.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.infdev.storageclient.ui.components.pressScale

/**
 * First start: three collapsible "how do I set up the server" guides (Windows, Linux, Termux on
 * Android), then the connection details. The internet part is optional and skipped by default;
 * it can be added any time in Settings -> Login details.
 */
@Composable
fun SetupScreen(
    onSave: (apiKey: String, loginCode: String, lanUrl: String, remoteUrl: String) -> Unit
) {
    var apiKey by remember { mutableStateOf("") }
    var loginCode by remember { mutableStateOf("") }
    var lanUrl by remember { mutableStateOf("") }
    var useInternet by remember { mutableStateOf(false) }
    var remoteUrl by remember { mutableStateOf("") }
    var open by remember { mutableStateOf<Int?>(null) } // which guide is expanded

    Column(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .padding(horizontal = 24.dp)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Spacer(Modifier.height(16.dp))
        Text("Welcome to localStorage", style = MaterialTheme.typography.headlineSmall)
        Text(
            "Your files live on a computer (or phone) that you control. First set up the server there, " +
                "then enter its details below.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        Text("1. Set up the server", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium)
        GuideBox("Windows", open == 0, { open = if (open == 0) null else 0 }, listOf(
            "Download localStorage-Setup from the project's Releases page on GitHub.",
            "Run it and follow the wizard: choose the folder to share, a PIN (6 digits or more) and, if you like, a storage limit.",
            "Keep \"Start automatically when Windows starts\" ticked.",
            "At the end it saves your API key and PIN to a file on your Desktop. Enter them below, then delete the file.",
            "Find your PC's address: open Command Prompt, type ipconfig and look for IPv4 Address, e.g. 192.168.1.35. Your LAN URL is http://192.168.1.35:8000"
        ))
        GuideBox("Linux", open == 1, { open = if (open == 1) null else 1 }, listOf(
            "Download localstorage-linux-x86_64.tar.xz from the Releases page and unpack it:  tar -xJf localstorage-linux-x86_64.tar.xz",
            "Run:  sudo ./localstorage/localstorage init --storage /srv/localstorage --pin 123456",
            "It prints your API key and PIN once. Enter them below.",
            "Start on boot:  sudo ./localstorage/localstorage autostart enable",
            "Find your address with:  hostname -I   then use http://<that address>:8000"
        ))
        GuideBox("Termux (Android phone as server)", open == 2, { open = if (open == 2) null else 2 }, listOf(
            "Install Termux from F-Droid (not the Play Store version).",
            "In Termux run:  pkg install -y git",
            "Then:  git clone https://github.com/infdev-0/localStorage",
            "Then:  bash localStorage/server/install-termux.sh   (takes a few minutes)",
            "It prints your API key and PIN once. Enter them below.",
            "To keep it running: install the Termux:Boot app, open it once, and run  localstorage autostart enable",
            "Find the phone's address with:  ifconfig   (look for wlan0), then use http://<address>:8000"
        ))

        Text("2. Enter the connection details", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium)

        OutlinedTextField(
            value = apiKey,
            onValueChange = { apiKey = it },
            label = { Text("API key") },
            visualTransformation = PasswordVisualTransformation(),
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        OutlinedTextField(
            value = loginCode,
            onValueChange = { loginCode = it },
            label = { Text("PIN") },
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        OutlinedTextField(
            value = lanUrl,
            onValueChange = { lanUrl = it },
            label = { Text("Home network address") },
            placeholder = { Text("http://192.168.1.35:8000") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )

        // ---- optional internet part: skipped unless switched on ----
        OutlinedCard(border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline), modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Use it away from home too", fontWeight = FontWeight.Medium)
                        Text(
                            if (useInternet) "Enter the internet address of your server."
                            else "Skipped for now. Add it later in Settings → Login details.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(checked = useInternet, onCheckedChange = { useInternet = it })
                }
                AnimatedVisibility(visible = useInternet, enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) {
                    OutlinedTextField(
                        value = remoteUrl,
                        onValueChange = { remoteUrl = it },
                        label = { Text("Internet address") },
                        placeholder = { Text("https://storage.example.com or http://100.x.y.z:8000") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }

        val source = remember { MutableInteractionSource() }
        Button(
            onClick = { onSave(apiKey.trim(), loginCode.trim(), lanUrl.trim(), if (useInternet) remoteUrl.trim() else "") },
            enabled = apiKey.isNotBlank() && loginCode.isNotBlank() && lanUrl.isNotBlank(),
            interactionSource = source,
            modifier = Modifier.fillMaxWidth().pressScale(source)
        ) {
            Text("Save and continue")
        }
        Spacer(Modifier.height(24.dp))
    }
}

/** Collapsible guide card: tap the header to open or close. */
@Composable
private fun GuideBox(title: String, expanded: Boolean, onToggle: () -> Unit, steps: List<String>) {
    val source = remember { MutableInteractionSource() }
    val sign by animateFloatAsState(if (expanded) 1f else 0f, label = "guide-sign")
    OutlinedCard(
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier.fillMaxWidth().pressScale(source, 0.985f)
    ) {
        Column(Modifier.clickable(interactionSource = source, indication = null, onClick = onToggle).padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(title, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                Text(if (sign > 0.5f) "−" else "+", style = MaterialTheme.typography.titleLarge, fontFamily = FontFamily.Monospace)
            }
            AnimatedVisibility(visible = expanded, enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) {
                Column(Modifier.padding(top = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    steps.forEachIndexed { i, step ->
                        Text("${i + 1}. $step", style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
    }
}
