package com.infdev.storageclient.ui.screens

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.outlined.CloudUpload
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.MusicNote
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material3.*
import androidx.compose.material3.TabRowDefaults.tabIndicatorOffset
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.infdev.storageclient.backup.BackupStateStore
import com.infdev.storageclient.data.ConnectionType
import com.infdev.storageclient.data.FileRepository
import com.infdev.storageclient.data.NetworkClient
import com.infdev.storageclient.data.SecureCredentialStore
import com.infdev.storageclient.ui.components.LocalhostLogo
import com.infdev.storageclient.ui.components.ServerSwitcher
import com.infdev.storageclient.ui.components.SyncStatusButton
import com.infdev.storageclient.ui.components.connectionName
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private enum class AppTab(val label: String) {
    Gallery("Gallery"),
    Music("Music"),
    Documents("Documents"),
    Manage("Manage"),
    Backup("Backup")
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun MainAppScaffold(
    fileRepository: FileRepository,
    backupStateStore: BackupStateStore,
    networkClient: NetworkClient,
    credentialStore: SecureCredentialStore,
    onLock: () -> Unit,
    onActiveChanged: () -> Unit
) {
    var showSettings by remember { mutableStateOf(false) }
    var servers by remember { mutableStateOf(credentialStore.servers()) }
    var activeId by remember { mutableStateOf(credentialStore.activeId()) }
    var shownIds by remember { mutableStateOf(credentialStore.shownIds()) }
    fun reloadServers() {
        servers = credentialStore.servers()
        activeId = credentialStore.activeId()
        shownIds = credentialStore.shownIds()
        onActiveChanged()
    }
    androidx.activity.compose.BackHandler(enabled = showSettings) { showSettings = false }
    val connectionType by networkClient.connectionType.collectAsState()
    // Remaining allotted storage, shown next to the connection label ("... · 120 GB free").
    var freeText by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(connectionType, activeId) {
        freeText = if (connectionType == ConnectionType.OFFLINE || connectionType == null) null
        else fileRepository.quota().getOrNull()?.let { formatStorageSize(it.free) + " free" }
    }
    val pagerState = rememberPagerState(pageCount = { AppTab.entries.size })
    val scope = rememberCoroutineScope()

    // Refresh keys per tab, bumped by pull-to-refresh to trigger a fresh scan/list in that screen.
    var galleryRefreshKey by remember { mutableStateOf(0) }
    var musicRefreshKey by remember { mutableStateOf(0) }
    var documentsRefreshKey by remember { mutableStateOf(0) }
    var manageRefreshKey by remember { mutableStateOf(0) }

    // Active-app polling: while this screen is on-screen, keep checking server
    // reachability every 15s so the offline banner clears itself as soon as
    // the server comes back, without waiting for the next user action.
    LaunchedEffect(Unit) {
        while (true) {
            networkClient.refreshConnectionStatus()
            delay(15_000)
        }
    }

    // Tab-switch quick sync: every time the visible page changes, do a
    // lightweight connectivity check so the header status is current.
    // Tab-switch quick sync: check connectivity AND actually re-fetch the tab
    // just switched to, so stale listings don't linger after coming back to it.
    LaunchedEffect(pagerState.currentPage) {
        networkClient.refreshConnectionStatus()
        when (AppTab.entries[pagerState.currentPage]) {
            AppTab.Gallery -> galleryRefreshKey++
            AppTab.Music -> musicRefreshKey++
            AppTab.Documents -> documentsRefreshKey++
            AppTab.Manage -> manageRefreshKey++
            AppTab.Backup -> {}
        }
    }

    Scaffold(
        topBar = {
            Column {
                TopAppBar(
                    title = {
                        Column {
                            LocalhostLogo()
                            ConnectionStatusLabel(servers.firstOrNull { it.id == activeId }?.name, connectionType, freeText)
                        }
                    },
                    navigationIcon = {
                        if (showSettings) {
                            IconButton(onClick = { showSettings = false }) {
                                Icon(Icons.Default.ArrowBack, contentDescription = "Back")
                            }
                        } else {
                            IconButton(onClick = { showSettings = true }) {
                                Icon(Icons.Default.Settings, contentDescription = "Settings")
                            }
                        }
                    },
                    actions = {
                        ServerSwitcher(servers, activeId, shownIds) { active, shown ->
                            val switched = active != activeId
                            credentialStore.setActive(active)
                            credentialStore.setShownIds(shown)
                            activeId = active
                            shownIds = shown
                            if (switched) {
                                onActiveChanged()
                                scope.launch { networkClient.refreshConnectionStatus() }
                            }
                        }
                        SyncStatusButton(connectionType) {
                            showSettings = false
                            scope.launch { pagerState.animateScrollToPage(AppTab.Backup.ordinal) }
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.background
                    )
                )
                if (!showSettings) {
                    TabRow(
                        selectedTabIndex = pagerState.currentPage,
                        containerColor = MaterialTheme.colorScheme.background,
                        contentColor = MaterialTheme.colorScheme.onBackground,
                        indicator = { positions ->
                            TabRowDefaults.Indicator(
                                Modifier.tabIndicatorOffset(positions[pagerState.currentPage]),
                                height = 2.dp,
                                color = MaterialTheme.colorScheme.onBackground
                            )
                        }
                    ) {
                        AppTab.entries.forEachIndexed { index, tab ->
                            Tab(
                                selected = pagerState.currentPage == index,
                                onClick = { scope.launch { pagerState.animateScrollToPage(index) } },
                                text = { Text(tab.label, style = MaterialTheme.typography.labelSmall) },
                                icon = { Icon(iconFor(tab), contentDescription = tab.label) },
                                selectedContentColor = MaterialTheme.colorScheme.onBackground,
                                unselectedContentColor = MaterialTheme.colorScheme.outline
                            )
                        }
                    }
                }
            }
        }
    ) { padding ->
        Box(modifier = Modifier.padding(padding).fillMaxSize()) {
            if (showSettings) {
                SettingsScreen(
                    credentialStore = credentialStore,
                    fileRepository = fileRepository,
                    onServersChanged = { reloadServers() },
                    onLock = onLock
                )
            } else {
                // Horizontal swipe between tabs - the TabRow above stays in sync via pagerState.
                HorizontalPager(state = pagerState, modifier = Modifier.fillMaxSize()) { page ->
                    // Documents, Music and Manage belong to one server: rebuild them when it changes.
                    key(activeId) {
                    when (AppTab.entries[page]) {
                        AppTab.Gallery -> GalleryScreen(
                            shownIds = shownIds,
                            backupStateStore = backupStateStore,
                            fileRepository = fileRepository,
                            refreshKey = galleryRefreshKey,
                            onRefresh = { galleryRefreshKey++ }
                        )
                        AppTab.Music -> MusicScreen(
                            fileRepository = fileRepository,
                            backupStateStore = backupStateStore,
                            refreshKey = musicRefreshKey,
                            onRefresh = { musicRefreshKey++ }
                        )
                        AppTab.Documents -> DocumentsScreen(
                            fileRepository = fileRepository,
                            backupStateStore = backupStateStore,
                            refreshKey = documentsRefreshKey,
                            onRefresh = { documentsRefreshKey++ }
                        )
                        AppTab.Manage -> ManageScreen(
                            fileRepository = fileRepository,
                            refreshKey = manageRefreshKey,
                            onRefresh = { manageRefreshKey++ }
                        )
                        AppTab.Backup -> BackupScreen()
                    }
                    }
                }
            }
        }
    }
}

@Composable
private fun ConnectionStatusLabel(serverName: String?, connectionType: ConnectionType?, freeText: String?) {
    val label = (serverName?.let { "$it · " } ?: "") + connectionName(connectionType)
    val full = if (freeText != null) "$label · $freeText" else label
    // Quiet cross-fade when the status changes (connected <-> offline).
    androidx.compose.animation.Crossfade(targetState = full, animationSpec = androidx.compose.animation.core.tween(220), label = "status") { text ->
        Text(
            text = text,
            fontSize = 11.sp,
            fontWeight = if (connectionType == ConnectionType.OFFLINE) FontWeight.SemiBold else FontWeight.Normal,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

private fun iconFor(tab: AppTab) = when (tab) {
    AppTab.Gallery -> Icons.Outlined.PhotoLibrary
    AppTab.Music -> Icons.Outlined.MusicNote
    AppTab.Documents -> Icons.Outlined.Description
    AppTab.Manage -> Icons.Outlined.Folder
    AppTab.Backup -> Icons.Outlined.CloudUpload
}
