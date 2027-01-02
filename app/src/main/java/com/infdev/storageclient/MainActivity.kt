package com.infdev.storageclient

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.Settings
import androidx.activity.ComponentActivity
import android.widget.Toast
import androidx.activity.compose.setContent
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Settings
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.lifecycleScope
import com.infdev.storageclient.backup.BackupStateStore
import com.infdev.storageclient.backup.ExcludedFoldersStore
import com.infdev.storageclient.ui.components.SplashHero
import com.infdev.storageclient.ui.screens.FolderSyncScreen
import com.infdev.storageclient.ui.screens.FullScreenDialog
import com.infdev.storageclient.ui.screens.ServersSection
import com.infdev.storageclient.backup.GalleryBackupWorker
import com.infdev.storageclient.data.*
import com.infdev.storageclient.ui.screens.MainAppScaffold
import com.infdev.storageclient.ui.screens.SetupScreen
import com.infdev.storageclient.ui.theme.StorageClientTheme
import kotlinx.coroutines.launch

private sealed class Screen {
    object Permissions : Screen()
    object Setup : Screen()
    object Folders : Screen()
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
        preferHighRefreshRate()

        setContent {
            StorageClientTheme {
                Surface(color = MaterialTheme.colorScheme.background) {
                    AppRoot()
                }
            }
        }
    }

    /** Ask for the fastest refresh rate the screen offers at its current resolution. */
    private fun preferHighRefreshRate() {
        try {
            @Suppress("DEPRECATION")
            val display = windowManager.defaultDisplay
            val current = display.mode
            val best = display.supportedModes
                .filter { it.physicalWidth == current.physicalWidth && it.physicalHeight == current.physicalHeight }
                .maxByOrNull { it.refreshRate } ?: return
            window.attributes = window.attributes.apply { preferredDisplayModeId = best.modeId }
        } catch (_: Throwable) {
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

    private fun startBackup() {
        GalleryBackupWorker.schedule(applicationContext)
        com.infdev.storageclient.backup.BackgroundSyncService.start(applicationContext)
        Outbox.kick()
    }

    private fun needsFolderChoice(): Boolean =
        credentialStore.servers().any { !ExcludedFoldersStore(applicationContext, it.id).isConfirmed() }

    private fun firstScreen(): Screen = when {
        !hasAllFilesAccess() -> Screen.Permissions
        !credentialStore.isPaired() -> Screen.Setup
        needsFolderChoice() -> Screen.Folders
        else -> Screen.Locked
    }

    @Composable
    fun AppRoot() {
        // The screen is kept across returns to the app; only leaving the permission page re-evaluates.
        var screen by remember { mutableStateOf(firstScreen()) }
        LaunchedEffect(permissionCheckTrigger) {
            if (screen == Screen.Permissions && hasAllFilesAccess()) screen = firstScreen()
        }
        var splashDone by rememberSaveable { mutableStateOf(false) }
        var unlocked by remember { mutableStateOf(false) }
        var errorMessage by remember { mutableStateOf<String?>(null) }
        var editLogin by remember { mutableStateOf(false) }
        val scope = rememberCoroutineScope()

        fun unlock(passwordOnly: Boolean) {
            errorMessage = null
            biometricHelper.authenticate(
                passwordOnly = passwordOnly,
                onSuccess = {
                    // Open at once; signing in to the server happens behind the interface.
                    unlocked = true
                    screen = Screen.Browser
                    startBackup()
                    scope.launch {
                        sessionRepository.login().onFailure {
                            if (!sessionRepository.lastFailureWasOffline) {
                                Toast.makeText(applicationContext, "Sign-in failed. Check this server's login details.", Toast.LENGTH_LONG).show()
                            }
                        }
                    }
                },
                onError = { errorMessage = it }
            )
        }

        fun editDetails() {
            biometricHelper.authenticate(onSuccess = { editLogin = true }, onError = { errorMessage = it })
        }

        // Face or fingerprint is offered while the splash is still playing.
        LaunchedEffect(Unit) { if (screen == Screen.Locked) unlock(false) }

        Box(Modifier.fillMaxSize()) {
            when (screen) {
                Screen.Permissions -> PermissionScreen {
                    startActivity(
                        Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION).apply {
                            data = Uri.parse("package:$packageName")
                        }
                    )
                }

                Screen.Setup -> SetupScreen(
                    credentialStore = credentialStore,
                    firstRun = true,
                    onDone = { screen = Screen.Folders }
                )

                Screen.Folders -> FolderSyncScreen {
                    startBackup()
                    screen = Screen.Locked
                    unlock(false)
                }

                Screen.Locked -> LockedScreen(errorMessage, { unlock(false) }, { unlock(true) }, { editDetails() })

                Screen.Browser -> {
                    // While offline (no session token yet) keep trying to sign in quietly.
                    LaunchedEffect(Unit) {
                        while (true) {
                            kotlinx.coroutines.delay(8_000)
                            if (!sessionRepository.isLoggedIn()) sessionRepository.login()
                        }
                    }
                    MainAppScaffold(
                        fileRepository = fileRepository,
                        backupStateStore = backupStateStore,
                        networkClient = networkClient,
                        credentialStore = credentialStore,
                        onLock = {
                            sessionRepository.logout()
                            unlocked = false
                            screen = Screen.Locked
                        },
                        onActiveChanged = { scope.launch { sessionRepository.login() } }
                    )
                }
            }

            if (!splashDone) {
                SplashHero(unlocked = unlocked) { splashDone = true }
                if (!unlocked && (screen == Screen.Locked || screen == Screen.Browser)) {
                    UnlockButtons(
                        Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 24.dp),
                        { unlock(true) }, { editDetails() }
                    )
                }
            }
        }

        if (editLogin) {
            FullScreenDialog({ editLogin = false }) {
                Column(Modifier.statusBarsPadding().verticalScroll(rememberScrollState()).padding(24.dp)) {
                    ServersSection(credentialStore) { sessionRepository.logout() }
                    TextButton(onClick = { editLogin = false }) { Text("Done") }
                }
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

    /** Small white "Use password" button plus a gear for the login details. */
    @Composable
    private fun UnlockButtons(modifier: Modifier, onPassword: () -> Unit, onSettings: () -> Unit) {
        Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Button(
                onClick = onPassword,
                colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Color.Black)
            ) { Text("Use password") }
            IconButton(onClick = onSettings) {
                Icon(Icons.Default.Settings, contentDescription = "Login details", tint = Color.White)
            }
        }
    }

    @Composable
    fun LockedScreen(errorMessage: String?, onUnlock: () -> Unit, onPassword: () -> Unit, onSettings: () -> Unit) {
        Box(Modifier.fillMaxSize().padding(24.dp)) {
            Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                Text("Storage is locked", style = MaterialTheme.typography.headlineSmall)
                Spacer(modifier = Modifier.height(16.dp))
                Button(onClick = onUnlock) { Text("Unlock") }
                errorMessage?.let {
                    Spacer(modifier = Modifier.height(16.dp))
                    Text(it, color = MaterialTheme.colorScheme.error)
                }
            }
            UnlockButtons(Modifier.align(Alignment.BottomCenter).navigationBarsPadding(), onPassword, onSettings)
        }
    }
}
