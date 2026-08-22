package com.infdev.storageclient.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp

/**
 * First-run setup: paste in the api_key you got from the /pair call on
 * your laptop, your login code (PIN), and the two server addresses
 * (LAN and internet/tunnel URL). All of this gets saved encrypted on
 * the device (see SecureCredentialStore) - it's entered once here and
 * never needs retyping unless you log out and re-pair.
 */
@Composable
fun SetupScreen(
    onSave: (apiKey: String, loginCode: String, lanUrl: String, remoteUrl: String) -> Unit
) {
    var apiKey by remember { mutableStateOf("") }
    var loginCode by remember { mutableStateOf("") }
    var lanUrl by remember { mutableStateOf("http://192.168.1.35:8000") }
    var remoteUrl by remember { mutableStateOf("") }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("Set up your storage connection", style = MaterialTheme.typography.headlineSmall)

        OutlinedTextField(
            value = apiKey,
            onValueChange = { apiKey = it },
            label = { Text("API key (from /pair on your laptop)") },
            visualTransformation = PasswordVisualTransformation(),
            modifier = Modifier.fillMaxWidth()
        )

        OutlinedTextField(
            value = loginCode,
            onValueChange = { loginCode = it },
            label = { Text("Login code (PIN)") },
            visualTransformation = PasswordVisualTransformation(),
            modifier = Modifier.fillMaxWidth()
        )

        OutlinedTextField(
            value = lanUrl,
            onValueChange = { lanUrl = it },
            label = { Text("LAN URL (e.g. http://192.168.1.35:8000)") },
            modifier = Modifier.fillMaxWidth()
        )

        OutlinedTextField(
            value = remoteUrl,
            onValueChange = { remoteUrl = it },
            label = { Text("Internet URL (Cloudflare Tunnel, e.g. https://xxxx.trycloudflare.com)") },
            modifier = Modifier.fillMaxWidth()
        )

        Spacer(modifier = Modifier.height(8.dp))

        Button(
            onClick = { onSave(apiKey.trim(), loginCode.trim(), lanUrl.trim(), remoteUrl.trim()) },
            enabled = apiKey.isNotBlank() && loginCode.isNotBlank() && lanUrl.isNotBlank(),
            modifier = Modifier.fillMaxWidth()
        ) {
            Text("Save and continue")
        }

        Text(
            "Tip: the internet URL can be left blank for now and added later " +
                "from Settings once Cloudflare Tunnel is set up.",
            style = MaterialTheme.typography.bodySmall
        )
    }
}
