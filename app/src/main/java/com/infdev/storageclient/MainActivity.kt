package com.infdev.storageclient

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.lifecycleScope
import com.infdev.storageclient.backup.BackupStateStore
import com.infdev.storageclient.backup.GalleryBackupWorker
import com.infdev.storageclient.data.*
import com.infdev.storageclient.ui.screens.MainAppScaffold
import com.infdev.storageclient.ui.screens.SetupScreen
import com.infdev.storageclient.ui.theme.StorageClientTheme
import kotlinx.coroutines.launch

private sealed class Screen {
    object Permissions : Screen()
    object Setup : Screen()
    object Locked : Screen()
    object Browser : Screen()
}

// Extends FragmentActivity (not plain ComponentActivity) because
// BiometricPrompt requires a FragmentActivity to attach its dialog fragment to.
class MainActivity : FragmentActivity() {

    private lateinit var credentialStore: SecureCredentialStore
    private lateinit var networkClient: NetworkClient
    private lateinit var sessionRepository: SessionRepository
    private lateinit var fileRepository: FileRepository
    private lateinit var backupStateStore: BackupStateStore
    private lateinit var biometricHelper: BiometricAuthHelper

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        credentialStore = SecureCredentialStore(applicationContext)
        networkClient = NetworkClient(credentialStore)
        sessionRepository = SessionRepository(credentialStore, networkClient)
        fileRepository = FileRepository(networkClient, sessionRepository)
        backupStateStore = BackupStateStore(applicationContext)
        biometricHelper = BiometricAuthHelper(this)

        setContent {
            StorageClientTheme {
                Surface(color = MaterialTheme.colorScheme.background) {
                    // The real first screen is composed underneath; the splash dissolves away to reveal it.
                    var splashDone by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
                    Box(Modifier.fillMaxSize()) {
                        AppRoot()
                        if (!splashDone) com.infdev.storageclient.ui.components.SplashHero { splashDone = true }
                    }
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        com.infdev.storageclient.engine.EngineHolder.inForeground = true
    }

    override fun onStop() {
        com.infdev.storageclient.engine.EngineHolder.inForeground = false
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        // If the user just came back from the "All files access" settings screen,
        // this lets the UI re-check permission state automatically.
        permissionCheckTrigger++
    }

    private var permissionCheckTrigger by mutableStateOf(0)

    private fun hasAllFilesAccess(): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) Environment.isExternalStorageManager() else true

    @Composable
    fun AppRoot() {
        // Re-evaluate whenever permissionCheckTrigger changes (e.g. returning from Settings).
        val trigger = permissionCheckTrigger
        var screen by remember(trigger) {
            mutableStateOf(
                when {
                    !hasAllFilesAccess() -> Screen.Permissions
                    !credentialStore.isPaired() -> Screen.Setup
                    else -> Screen.Locked
                }
            )
        }
        var errorMessage by remember { mutableStateOf<String?>(null) }
        var loading by remember { mutableStateOf(false) }

        when (screen) {
            is Screen.Permissions -> PermissionScreen(
                onGrantClick = {
                    val intent = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION).apply {
                        data = Uri.parse("package:$packageName")
                    }
                    startActivity(intent)
                }
            )

            is Screen.Setup -> SetupScreen(
                onSave = { apiKey, loginCode, lanUrl, remoteUrl ->
                    credentialStore.saveCredentials(apiKey, loginCode, lanUrl, remoteUrl)
                    GalleryBackupWorker.schedule(applicationContext)
                    com.infdev.storageclient.backup.BackgroundSyncService.start(applicationContext)
                    screen = Screen.Locked
                }
            )

            is Screen.Locked -> LockedScreen(
                errorMessage = errorMessage,
                loading = loading,
                onUnlockClick = {
                    errorMessage = null
                    biometricHelper.authenticate(
                        onSuccess = {
                            loading = true
                            lifecycleScope.launch {
                                val result = sessionRepository.login()
                                loading = false
                                result.onSuccess {
                                    GalleryBackupWorker.schedule(applicationContext)
                                    com.infdev.storageclient.backup.BackgroundSyncService.start(applicationContext)
                                    screen = Screen.Browser
                                }.onFailure {
                                    if (sessionRepository.lastFailureWasOffline) {
                                        // Server unreachable: open anyway (local Gallery etc. still work).
                                        // The header shows "offline" and we keep retrying in the background.
                                        GalleryBackupWorker.schedule(applicationContext)
                                        com.infdev.storageclient.backup.BackgroundSyncService.start(applicationContext)
                                        screen = Screen.Browser
                                    } else {
                                        errorMessage = it.message ?: "Login failed"
                                    }
                                }
                            }
                        },
                        onError = { message -> errorMessage = message }
                    )
                }
            )

            is Screen.Browser -> {
                // While offline (no session token yet) keep trying to log in quietly.
                LaunchedEffect(Unit) {
                    while (!sessionRepository.isLoggedIn()) {
                        kotlinx.coroutines.delay(8_000)
                        sessionRepository.login()
                    }
                }
                MainAppScaffold(
                fileRepository = fileRepository,
                backupStateStore = backupStateStore,
                networkClient = networkClient,
                credentialStore = credentialStore,
                onLock = {
                    sessionRepository.logout()
                    screen = Screen.Locked
                }
                )
            }
        }
    }

    @Composable
    fun PermissionScreen(onGrantClick: () -> Unit) {
        Column(
            modifier = Modifier.fillMaxSize().padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Text("Storage access needed", style = MaterialTheme.typography.headlineSmall)
            Spacer(modifier = Modifier.height(12.dp))
            Text(
                "This app manages your files directly (Gallery, Music, Documents, and " +
                    "full folder browsing), so it needs \"All files access\" to read and " +
                    "back up the right folders.",
                style = MaterialTheme.typography.bodyMedium
            )
            Spacer(modifier = Modifier.height(24.dp))
            Button(onClick = onGrantClick) { Text("Grant access") }
        }
    }

    @Composable
    fun LockedScreen(errorMessage: String?, loading: Boolean, onUnlockClick: () -> Unit) {
        Column(
            modifier = Modifier.fillMaxSize().padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Text("Storage is locked", style = MaterialTheme.typography.headlineSmall)
            Spacer(modifier = Modifier.height(16.dp))

            if (loading) {
                CircularProgressIndicator(color = MaterialTheme.colorScheme.onBackground)
            } else {
                Button(onClick = onUnlockClick) { Text("Unlock") }
            }

            errorMessage?.let {
                Spacer(modifier = Modifier.height(16.dp))
                Text(it, color = MaterialTheme.colorScheme.error)
            }
        }
    }
}
