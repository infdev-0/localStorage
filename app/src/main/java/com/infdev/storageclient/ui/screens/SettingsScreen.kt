package com.infdev.storageclient.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.infdev.storageclient.backup.BackupMode
import com.infdev.storageclient.backup.BackupPreferences
import com.infdev.storageclient.backup.GalleryBackupWorker
import com.infdev.storageclient.data.SecureCredentialStore

const val APP_BUILD_VERSION = "3.3.0-pre1"

@Composable
fun SettingsScreen(credentialStore: SecureCredentialStore, fileRepository: com.infdev.storageclient.data.FileRepository) {
    val context = LocalContext.current
    val preferences = remember { BackupPreferences(context) }
    var mode by remember { mutableStateOf(preferences.getMode()) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text("Build version", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium)
        Text(APP_BUILD_VERSION, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)

        SectionDivider()

        Text("Network rules", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium)
        Text(
            "Controls which networks auto-backup is allowed to use.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(modifier = Modifier.height(4.dp))

        NetworkRuleOption("Backup Only on Wi-Fi", mode == BackupMode.WIFI_ONLY) {
            mode = BackupMode.WIFI_ONLY
            preferences.setMode(BackupMode.WIFI_ONLY)
            com.infdev.storageclient.engine.EngineHolder.applyConditions(context)
            GalleryBackupWorker.schedule(context)
        }
        NetworkRuleOption("Backup Only on Cellular", mode == BackupMode.CELLULAR_ONLY) {
            mode = BackupMode.CELLULAR_ONLY
            preferences.setMode(BackupMode.CELLULAR_ONLY)
            com.infdev.storageclient.engine.EngineHolder.applyConditions(context)
            GalleryBackupWorker.schedule(context)
        }
        NetworkRuleOption("Backup on Both", mode == BackupMode.BOTH) {
            mode = BackupMode.BOTH
            preferences.setMode(BackupMode.BOTH)
            com.infdev.storageclient.engine.EngineHolder.applyConditions(context)
            GalleryBackupWorker.schedule(context)
        }

        SectionDivider()

        ServerStorageSection(fileRepository)

        SectionDivider()

        CacheSection()

        SectionDivider()

        KeepAliveSection()

        SectionDivider()

        Text("Login details", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium)
        Text(
            "Change these if you re-pair the server or move it to a new address.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(modifier = Modifier.height(8.dp))

        CredentialEditorField(
            label = "API key",
            initialValue = credentialStore.getApiKey().orEmpty(),
            sensitive = true,
            onSave = { credentialStore.updateApiKey(it); com.infdev.storageclient.engine.EngineHolder.reloadConfig(context) }
        )
        CredentialEditorField(
            label = "Login code (PIN)",
            initialValue = credentialStore.getLoginCode().orEmpty(),
            sensitive = true,
            onSave = { credentialStore.updateLoginCode(it); com.infdev.storageclient.engine.EngineHolder.reloadConfig(context) }
        )
        CredentialEditorField(
            label = "LAN URL",
            initialValue = credentialStore.getLanBaseUrl().orEmpty(),
            sensitive = false,
            placeholder = "http://192.168.1.35:8000",
            onSave = { credentialStore.updateLanBaseUrl(it); com.infdev.storageclient.engine.EngineHolder.reloadConfig(context) }
        )
        CredentialEditorField(
            label = "Internet URL (domain / tunnel)",
            initialValue = credentialStore.getRemoteBaseUrl().orEmpty(),
            sensitive = false,
            placeholder = "https://storage.infdev.me",
            onSave = { credentialStore.updateRemoteUrl(normalizeDomainInput(it)); com.infdev.storageclient.engine.EngineHolder.reloadConfig(context) }
        )

        Spacer(modifier = Modifier.height(8.dp))
    }
}

@Composable
private fun SectionDivider() {
    Spacer(modifier = Modifier.height(16.dp))
    Divider(color = MaterialTheme.colorScheme.outline)
    Spacer(modifier = Modifier.height(16.dp))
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

/**
 * A single editable credential field: hidden behind dots by default for
 * sensitive values (API key, login code), with an eye icon to reveal it
 * temporarily, plus its own Save button so each field commits
 * independently without needing one big form-wide save action.
 */
@Composable
private fun CredentialEditorField(
    label: String,
    initialValue: String,
    sensitive: Boolean,
    placeholder: String? = null,
    onSave: (String) -> Unit
) {
    var value by remember { mutableStateOf(initialValue) }
    var visible by remember { mutableStateOf(!sensitive) }
    var justSaved by remember { mutableStateOf(false) }

    Column(modifier = Modifier.padding(vertical = 6.dp)) {
        OutlinedTextField(
            value = value,
            onValueChange = { value = it; justSaved = false },
            label = { Text(label) },
            placeholder = placeholder?.let { { Text(it) } },
            singleLine = true,
            visualTransformation = if (sensitive && !visible) PasswordVisualTransformation() else VisualTransformation.None,
            trailingIcon = {
                if (sensitive) {
                    IconButton(onClick = { visible = !visible }) {
                        Icon(
                            if (visible) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                            contentDescription = if (visible) "Hide" else "Show"
                        )
                    }
                }
            },
            modifier = Modifier.fillMaxWidth()
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 4.dp)) {
            TextButton(onClick = {
                onSave(value.trim())
                justSaved = true
            }) { Text("Save") }
            if (justSaved) {
                Text(
                    "Saved",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.align(Alignment.CenterVertically)
                )
            }
        }
    }
}

private fun normalizeDomainInput(input: String): String {
    val trimmed = input.trim()
    return if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) trimmed
    else "https://$trimmed"
}
