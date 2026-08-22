package com.infdev.storageclient.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.infdev.storageclient.backup.BackupMode
import com.infdev.storageclient.backup.BackupPreferences
import com.infdev.storageclient.backup.GalleryBackupWorker

const val APP_BUILD_VERSION = "test_2.0.1-beta"

@Composable
fun SettingsScreen(
    currentDomain: String,
    onApplyDomain: (String) -> Unit
) {
    val context = LocalContext.current
    val preferences = remember { BackupPreferences(context) }
    var mode by remember { mutableStateOf(preferences.getMode()) }

    var domain by remember { mutableStateOf(currentDomain) }
    var justApplied by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text("Build version", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium)
        Text(APP_BUILD_VERSION, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)

        Spacer(modifier = Modifier.height(16.dp))
        Divider(color = MaterialTheme.colorScheme.outline)
        Spacer(modifier = Modifier.height(16.dp))

        Text("Network rules", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium)
        Text(
            "Controls which networks auto-backup is allowed to use.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(modifier = Modifier.height(4.dp))

        NetworkRuleOption(
            label = "Backup Only on Wi-Fi",
            selected = mode == BackupMode.WIFI_ONLY,
            onSelect = {
                mode = BackupMode.WIFI_ONLY
                preferences.setMode(BackupMode.WIFI_ONLY)
                GalleryBackupWorker.schedule(context)
            }
        )
        NetworkRuleOption(
            label = "Backup Only on Cellular",
            selected = mode == BackupMode.CELLULAR_ONLY,
            onSelect = {
                mode = BackupMode.CELLULAR_ONLY
                preferences.setMode(BackupMode.CELLULAR_ONLY)
                GalleryBackupWorker.schedule(context)
            }
        )
        NetworkRuleOption(
            label = "Backup on Both",
            selected = mode == BackupMode.BOTH,
            onSelect = {
                mode = BackupMode.BOTH
                preferences.setMode(BackupMode.BOTH)
                GalleryBackupWorker.schedule(context)
            }
        )

        Spacer(modifier = Modifier.height(16.dp))
        Divider(color = MaterialTheme.colorScheme.outline)
        Spacer(modifier = Modifier.height(16.dp))

        Text("Server domain", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium)
        Text(
            "Used automatically whenever the app can't reach your server over local WiFi, e.g. storage.infdev.me",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        Spacer(modifier = Modifier.height(8.dp))

        OutlinedTextField(
            value = domain,
            onValueChange = { domain = it; justApplied = false },
            label = { Text("Domain or URL") },
            placeholder = { Text("storage.infdev.me") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )

        Spacer(modifier = Modifier.height(8.dp))

        Button(
            onClick = {
                val normalized = normalizeDomainInput(domain.trim())
                onApplyDomain(normalized)
                domain = normalized
                justApplied = true
            },
            enabled = domain.isNotBlank(),
            modifier = Modifier.fillMaxWidth()
        ) {
            Text("Apply")
        }

        if (justApplied) {
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                "Saved. The app will use this whenever you're off local WiFi.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun NetworkRuleOption(label: String, selected: Boolean, onSelect: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onSelect)
            .padding(vertical = 8.dp)
    ) {
        RadioButton(
            selected = selected,
            onClick = onSelect,
            colors = RadioButtonDefaults.colors(
                selectedColor = MaterialTheme.colorScheme.onBackground,
                unselectedColor = MaterialTheme.colorScheme.outline
            )
        )
        Text(label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(start = 4.dp))
    }
}

private fun normalizeDomainInput(input: String): String {
    return if (input.startsWith("http://") || input.startsWith("https://")) input
    else "https://$input"
}
