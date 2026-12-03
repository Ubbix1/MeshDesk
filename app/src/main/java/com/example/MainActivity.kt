package com.example

import android.Manifest
import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionConfig
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.net.toUri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DesktopWindows
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Hub
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.rounded.AccessibilityNew
import androidx.compose.material.icons.rounded.DesktopWindows
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Hub
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.NavigationDrawerItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.host.RemoteHostService
import com.example.network.ClientConnectionState
import com.example.ui.MeshDeskViewModel
import com.example.ui.components.AccessibilityDisclosureDialog
import com.example.ui.components.AuthChallengeDialog
import com.example.ui.components.IncomingApprovalDialog
import com.example.ui.components.StatusPillBadge
import com.example.ui.screens.ActivityLogsScreen
import com.example.ui.screens.DeskHomeScreen
import com.example.ui.screens.RemoteViewportScreen
import com.example.ui.screens.SecuritySettingsScreen
import com.example.ui.screens.TailnetScreen
import com.example.ui.theme.MeshDeskTheme
import com.example.ui.theme.MeshDeskThemeTokens
import kotlinx.coroutines.launch

private enum class DeskTab(
    val route: String,
    val labelRes: Int,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
) {
    DESK("desk", R.string.nav_home, Icons.Rounded.DesktopWindows, Icons.Outlined.DesktopWindows),
    TAILNET("tailnet", R.string.nav_tailnet, Icons.Rounded.Hub, Icons.Outlined.Hub),
    ACTIVITY("activity", R.string.nav_history, Icons.Rounded.History, Icons.Outlined.History),
    SECURITY("security", R.string.nav_security, Icons.Rounded.Shield, Icons.Outlined.Shield),
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            MeshDeskTheme {
                MeshDeskAppRoot()
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MeshDeskAppRoot() {
    val context = LocalContext.current
    val viewModel: MeshDeskViewModel = viewModel(
        factory = MeshDeskViewModel.provideFactory(context.applicationContext as Application)
    )
    val snackbarHostState = remember { SnackbarHostState() }
    val drawerState = rememberDrawerState(initialValue = DrawerValue.Closed)
    val scope = rememberCoroutineScope()

    val networkSnapshot by viewModel.networkSnapshot.collectAsStateWithLifecycle()
    val tailscaleInviteCode by viewModel.tailscaleInviteCode.collectAsStateWithLifecycle()
    val sessionPin by viewModel.sessionPin.collectAsStateWithLifecycle()
    val isHosting by viewModel.isHosting.collectAsStateWithLifecycle()
    val hostStatus by viewModel.hostStatus.collectAsStateWithLifecycle()
    val accessibilityReady by viewModel.accessibilityReady.collectAsStateWithLifecycle()
    val pendingIncoming by viewModel.pendingIncoming.collectAsStateWithLifecycle()
    val savedPeers by viewModel.savedPeers.collectAsStateWithLifecycle()
    val sessionLogs by viewModel.sessionLogs.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val tailnetState by viewModel.tailnetState.collectAsStateWithLifecycle()
    val diagnosticState by viewModel.diagnosticState.collectAsStateWithLifecycle()
    val isSyncingGist by viewModel.isSyncingGist.collectAsStateWithLifecycle()
    val clientState by viewModel.clientConnectionState.collectAsStateWithLifecycle()
    val remoteFrame by viewModel.remoteFrame.collectAsStateWithLifecycle()
    val h264Dimensions by viewModel.h264Dimensions.collectAsStateWithLifecycle()
    val telemetry by viewModel.telemetry.collectAsStateWithLifecycle()

    var currentTab by rememberSaveable { mutableStateOf(DeskTab.DESK) }
    var showAccessibilityDisclosure by remember { mutableStateOf(false) }
    var showTailscaleRequiredDialog by remember { mutableStateOf(false) }

    DisposableEffect(isHosting, settings.keepAwakeWhileHosting) {
        val window = (context as? Activity)?.window
        val keepOn = isHosting && settings.keepAwakeWhileHosting
        if (keepOn) {
            window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        onDispose {
            window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    LaunchedEffect(Unit) {
        viewModel.uiMessages.collect { message ->
            snackbarHostState.showSnackbar(message)
        }
    }

    LaunchedEffect(clientState) {
        if (clientState is ClientConnectionState.Error) {
            val msg = (clientState as ClientConnectionState.Error).message
            snackbarHostState.showSnackbar(msg)
            viewModel.cancelConnectingOrAuth()
        }
    }

    val mediaProjectionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK && result.data != null) {
            val intent = RemoteHostService.startIntent(
                context = context,
                resultCode = result.resultCode,
                data = result.data!!,
                port = settings.listenPort,
            )
            ContextCompat.startForegroundService(context, intent)
            viewModel.notifyMessage("Screen hosting started on port ${settings.listenPort}")
        } else {
            viewModel.notifyMessage("Screen capture permission declined")
        }
    }

    fun launchMediaProjectionPrompt() {
        val mpm = context.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        val captureIntent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            mpm.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay())
        } else {
            mpm.createScreenCaptureIntent()
        }
        mediaProjectionLauncher.launch(captureIntent)
    }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) {
        launchMediaProjectionPrompt()
    }

    fun startHostingFlow() {
        if (!networkSnapshot.isTailscaleReady) {
            showTailscaleRequiredDialog = true
            return
        }
        val granted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.POST_NOTIFICATIONS
        ) == PackageManager.PERMISSION_GRANTED
        if (!granted) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            return
        }
        launchMediaProjectionPrompt()
    }

    if (clientState is ClientConnectionState.Connected ||
        clientState is ClientConnectionState.Reconnecting
    ) {
        RemoteViewportScreen(
            connectionState = clientState,
            remoteFrame = remoteFrame,
            h264Dimensions = h264Dimensions,
            telemetry = telemetry,
            onAttachVideoSurface = { viewModel.attachVideoSurface(it) },
            onDetachVideoSurface = { viewModel.detachVideoSurface(it) },
            onSendInput = { viewModel.sendRemoteInput(it) },
            onPushClipboard = { viewModel.pushLocalClipboardToRemote() },
            onChangeQuality = { viewModel.setStreamQualityPreset(it) },
            onDisconnect = { viewModel.disconnectControllerSession() },
        )
        return
    }

    pendingIncoming?.let { req ->
        IncomingApprovalDialog(
            request = req,
            accessibilityReady = accessibilityReady,
            onAccept = { allowTouch, allowClip ->
                viewModel.resolveIncomingRequest(true, allowTouch, allowClip)
            },
            onReject = {
                viewModel.resolveIncomingRequest(false, allowTouch = false, allowClipboard = false)
            },
        )
    }

    if (clientState is ClientConnectionState.Connecting ||
        clientState is ClientConnectionState.AwaitingAuth ||
        clientState is ClientConnectionState.WaitingHostApproval
    ) {
        AuthChallengeDialog(
            state = clientState,
            onSubmitSecret = { mode, secret -> viewModel.submitAuthSecret(mode, secret) },
            onCancel = { viewModel.cancelConnectingOrAuth() },
        )
    }

    if (showAccessibilityDisclosure) {
        AccessibilityDisclosureDialog(
            onOpenSettings = {
                showAccessibilityDisclosure = false
                context.startActivity(
                    Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                )
            },
            onDismiss = { showAccessibilityDisclosure = false },
        )
    }

    if (showTailscaleRequiredDialog) {
        AlertDialog(
            onDismissRequest = { showTailscaleRequiredDialog = false },
            title = { Text("Tailscale VPN Required") },
            text = {
                Text(
                    "Tailscale-Only Access is enabled. Connect both devices to the same Tailscale account first so this device gets a 100.x.y.z mesh IP and 9-digit Invite Code."
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showTailscaleRequiredDialog = false
                        openTailscaleApp(context)
                    },
                ) {
                    Text("Open Tailscale")
                }
            },
            dismissButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(
                        onClick = {
                            viewModel.refreshNetworkStatus()
                            showTailscaleRequiredDialog = false
                        }
                    ) {
                        Text("Refresh")
                    }
                    TextButton(
                        onClick = {
                            showTailscaleRequiredDialog = false
                            currentTab = DeskTab.SECURITY
                        }
                    ) {
                        Text("Settings")
                    }
                }
            },
        )
    }

    val ext = MeshDeskThemeTokens.extended

    ModalNavigationDrawer(
        drawerState = drawerState,
        drawerContent = {
            ModalDrawerSheet(
                drawerContainerColor = MaterialTheme.colorScheme.surface,
            ) {
                // AnyDesk-inspired Red Drawer Header
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.primary)
                        .padding(horizontal = 20.dp, vertical = 22.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = "MeshDesk",
                        style = MaterialTheme.typography.headlineMedium,
                        color = Color.White,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = "ID: ${tailscaleInviteCode ?: viewModel.deskId}",
                        style = MaterialTheme.typography.labelLarge,
                        color = Color.White.copy(alpha = 0.92f),
                    )
                    Text(
                        text = networkSnapshot.tailscaleIp ?: "Tailscale Offline (${networkSnapshot.primaryReachableIp})",
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White.copy(alpha = 0.8f),
                    )
                }
                Spacer(Modifier.height(10.dp))
                DeskTab.entries.forEach { tab ->
                    NavigationDrawerItem(
                        label = { Text(stringResource(tab.labelRes)) },
                        selected = currentTab == tab,
                        onClick = {
                            currentTab = tab
                            scope.launch { drawerState.close() }
                        },
                        icon = {
                            Icon(
                                imageVector = if (currentTab == tab) tab.selectedIcon else tab.unselectedIcon,
                                contentDescription = null,
                            )
                        },
                        colors = NavigationDrawerItemDefaults.colors(
                            selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                            selectedIconColor = MaterialTheme.colorScheme.primary,
                            selectedTextColor = MaterialTheme.colorScheme.onPrimaryContainer,
                        ),
                        modifier = Modifier.padding(NavigationDrawerItemDefaults.ItemPadding),
                    )
                }
                HorizontalDivider(
                    modifier = Modifier.padding(vertical = 10.dp),
                    color = ext.hairlineBorder,
                )
                NavigationDrawerItem(
                    label = {
                        Text(
                            if (accessibilityReady) "Touch Control: Active" else "Enable Touch Control"
                        )
                    },
                    selected = false,
                    onClick = {
                        scope.launch { drawerState.close() }
                        showAccessibilityDisclosure = true
                    },
                    icon = {
                        Icon(
                            imageVector = Icons.Rounded.AccessibilityNew,
                            contentDescription = null,
                            tint = if (accessibilityReady) ext.emerald else ext.amber,
                        )
                    },
                    modifier = Modifier.padding(NavigationDrawerItemDefaults.ItemPadding),
                )
            }
        },
    ) {
        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val useNavRail = maxWidth >= 600.dp
            val isExpandedWidth = maxWidth >= 840.dp

            Scaffold(
                modifier = Modifier.fillMaxSize(),
                contentWindowInsets = WindowInsets.safeDrawing,
                containerColor = MaterialTheme.colorScheme.background,
                snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
                topBar = {
                    TopAppBar(
                        navigationIcon = {
                            IconButton(
                                onClick = { scope.launch { drawerState.open() } },
                                modifier = Modifier.testTag("open_nav_drawer_button"),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Menu,
                                    contentDescription = "Open navigation menu",
                                )
                            }
                        },
                        title = {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = "MeshDesk",
                                    style = MaterialTheme.typography.headlineMedium,
                                )
                                Spacer(Modifier.width(10.dp))
                                StatusPillBadge(
                                    label = if (isHosting) "HOST LIVE"
                                    else if (networkSnapshot.isTailscaleReady) "MESH READY"
                                    else "LOCAL",
                                    dotColor = when {
                                        isHosting -> MaterialTheme.colorScheme.primary
                                        networkSnapshot.isTailscaleReady -> ext.emerald
                                        else -> ext.amber
                                    },
                                    containerColor = MaterialTheme.colorScheme.surfaceVariant,
                                    contentColor = MaterialTheme.colorScheme.onSurface,
                                )
                            }
                        },
                        colors = TopAppBarDefaults.topAppBarColors(
                            containerColor = MaterialTheme.colorScheme.surface,
                            titleContentColor = MaterialTheme.colorScheme.onSurface,
                        ),
                    )
                },
                bottomBar = {
                    if (!useNavRail) {
                        NavigationBar(
                            containerColor = MaterialTheme.colorScheme.surface,
                        ) {
                            DeskTab.entries.forEach { tab ->
                                val selected = currentTab == tab
                                NavigationBarItem(
                                    selected = selected,
                                    onClick = { currentTab = tab },
                                    icon = {
                                        Icon(
                                            imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                            contentDescription = stringResource(tab.labelRes),
                                        )
                                    },
                                    label = { Text(stringResource(tab.labelRes)) },
                                    modifier = Modifier.testTag("nav_tab_${tab.route}"),
                                )
                            }
                        }
                    }
                },
            ) { innerPadding ->
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding),
                ) {
                    if (useNavRail) {
                        NavigationRail(
                            containerColor = MaterialTheme.colorScheme.surface,
                        ) {
                            DeskTab.entries.forEach { tab ->
                                val selected = currentTab == tab
                                NavigationRailItem(
                                    selected = selected,
                                    onClick = { currentTab = tab },
                                    icon = {
                                        Icon(
                                            imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                            contentDescription = stringResource(tab.labelRes),
                                        )
                                    },
                                    label = { Text(stringResource(tab.labelRes)) },
                                    modifier = Modifier.testTag("nav_rail_${tab.route}"),
                                )
                            }
                        }
                    }

                    Box(modifier = Modifier.weight(1f)) {
                        when (currentTab) {
                            DeskTab.DESK -> DeskHomeScreen(
                                isExpandedWidth = isExpandedWidth,
                                deskId = viewModel.deskId,
                                tailscaleInviteCode = tailscaleInviteCode,
                                deviceName = viewModel.deviceName,
                                sessionPin = sessionPin,
                                networkSnapshot = networkSnapshot,
                                isHosting = isHosting,
                                hostStatus = hostStatus,
                                accessibilityReady = accessibilityReady,
                                savedPeers = savedPeers,
                                tailnetState = tailnetState,
                                diagnosticState = diagnosticState,
                                listenPort = settings.listenPort,
                                onCopyText = { label, value -> viewModel.copyToClipboard(label, value) },
                                onShareInvite = { inviteText -> shareInviteText(context, inviteText) },
                                onUpdateListenPort = { newPort -> viewModel.saveListenPort(newPort) },
                                onOpenTailscaleApp = { openTailscaleApp(context) },
                                onRotatePin = { viewModel.rotatePin() },
                                onRefreshNetwork = { viewModel.refreshNetworkStatus() },
                                onStartHosting = { startHostingFlow() },
                                onStopHosting = {
                                    context.startService(RemoteHostService.stopIntent(context))
                                    viewModel.notifyMessage("Screen hosting stopped")
                                },
                                onDisconnectHostClient = { viewModel.disconnectActiveHostClient() },
                                onUpdateHostPermissions = { touch, clip ->
                                    viewModel.updateHostPermissions(touch, clip)
                                },
                                onRequestAccessibility = { showAccessibilityDisclosure = true },
                                onConnectPeer = { addr, port -> viewModel.connectToPeer(addr, port) },
                                onDiagnosePeer = { addr, port -> viewModel.diagnoseConnection(addr, port) },
                                onDismissDiagnostic = { viewModel.dismissDiagnostic() },
                                onSavePeer = { alias, dId, ip, port, os ->
                                    viewModel.saveManualPeer(alias, dId, ip, port, os)
                                },
                                onRenamePeer = { id, alias -> viewModel.renameSavedPeer(id, alias) },
                                onResetPeerFingerprint = { id -> viewModel.resetPeerTrustedFingerprint(id) },
                                onToggleFavorite = { viewModel.toggleFavoritePeer(it) },
                                onDeletePeer = { viewModel.deletePeer(it) },
                                onNavigateToTailnet = { currentTab = DeskTab.TAILNET },
                            )

                            DeskTab.TAILNET -> TailnetScreen(
                                settings = settings,
                                tailnetState = tailnetState,
                                onSyncTailnet = { token, tailnet ->
                                    viewModel.syncTailnetDevices(token, tailnet)
                                },
                                onConnectPeer = { peer ->
                                    viewModel.connectToPeer(peer.tailscaleIpv4, settings.listenPort)
                                },
                                onBookmarkPeer = { peer -> viewModel.bookmarkTailnetPeer(peer) },
                            )

                            DeskTab.ACTIVITY -> ActivityLogsScreen(
                                logs = sessionLogs,
                                onClearLogs = { viewModel.clearSessionLogs() },
                            )

                            DeskTab.SECURITY -> SecuritySettingsScreen(
                                settings = settings,
                                isSyncingGist = isSyncingGist,
                                onSaveUnattended = { enabled, pw -> viewModel.saveUnattendedSettings(enabled, pw) },
                                onSaveDefaultPermissions = { t, c -> viewModel.saveDefaultPermissions(t, c) },
                                onSaveKeepAwake = { viewModel.saveKeepAwakeWhileHosting(it) },
                                onSaveListenPort = { viewModel.saveListenPort(it) },
                                onSaveDefaultQuality = { viewModel.saveDefaultQuality(it) },
                                onExportGist = { pat, gId -> viewModel.exportPeersToGist(pat, gId) },
                                onImportGist = { pat, gId -> viewModel.importPeersFromGist(pat, gId) },
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun openTailscaleApp(context: Context) {
    val launchIntent = context.packageManager.getLaunchIntentForPackage("com.tailscale.ipn")
    if (launchIntent != null) {
        launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(launchIntent)
    } else {
        val playIntent = Intent(
            Intent.ACTION_VIEW,
            "https://play.google.com/store/apps/details?id=com.tailscale.ipn".toUri()
        ).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(playIntent)
    }
}

private fun shareInviteText(context: Context, inviteText: String) {
    val sendIntent = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_SUBJECT, "MeshDesk Tailscale Remote Invite")
        putExtra(Intent.EXTRA_TEXT, inviteText)
    }
    val chooser = Intent.createChooser(sendIntent, "Share Remote Invite").apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    context.startActivity(chooser)
}
