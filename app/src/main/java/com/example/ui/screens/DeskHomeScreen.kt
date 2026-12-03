package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.AccessibilityNew
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Cast
import androidx.compose.material.icons.rounded.CastConnected
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Hub
import androidx.compose.material.icons.rounded.KeyOff
import androidx.compose.material.icons.rounded.LinkOff
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.NetworkCheck
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.StarOutline
import androidx.compose.material.icons.rounded.StopCircle
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material.icons.rounded.VpnLock
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.SecondaryTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.SavedPeerEntity
import com.example.network.HostConnectionStatus
import com.example.network.LocalNetworkSnapshot
import com.example.network.TailnetPeer
import com.example.ui.DiagnosticUiState
import com.example.ui.TailnetDiscoveryState
import com.example.ui.components.AddPeerDialog
import com.example.ui.components.StatusPillBadge
import com.example.ui.components.osIconFor
import com.example.ui.theme.MeshDeskThemeTokens

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DeskHomeScreen(
    isExpandedWidth: Boolean,
    deskId: String,
    tailscaleInviteCode: String?,
    deviceName: String,
    sessionPin: String,
    networkSnapshot: LocalNetworkSnapshot,
    isHosting: Boolean,
    hostStatus: HostConnectionStatus,
    accessibilityReady: Boolean,
    savedPeers: List<SavedPeerEntity>,
    tailnetState: TailnetDiscoveryState,
    diagnosticState: DiagnosticUiState,
    listenPort: Int,
    onCopyText: (label: String, value: String) -> Unit,
    onShareInvite: (inviteText: String) -> Unit,
    onUpdateListenPort: (Int) -> Unit,
    onOpenTailscaleApp: () -> Unit,
    onRotatePin: () -> Unit,
    onRefreshNetwork: () -> Unit,
    onStartHosting: () -> Unit,
    onStopHosting: () -> Unit,
    onDisconnectHostClient: () -> Unit,
    onUpdateHostPermissions: (allowTouch: Boolean, allowClipboard: Boolean) -> Unit,
    onRequestAccessibility: () -> Unit,
    onConnectPeer: (addressOrId: String, port: Int) -> Unit,
    onDiagnosePeer: (addressOrId: String, port: Int) -> Unit,
    onDismissDiagnostic: () -> Unit,
    onSavePeer: (alias: String, deskId: String, ip: String, port: Int, osType: String) -> Unit,
    onRenamePeer: (id: Long, newAlias: String) -> Unit,
    onResetPeerFingerprint: (id: Long) -> Unit,
    onToggleFavorite: (SavedPeerEntity) -> Unit,
    onDeletePeer: (Long) -> Unit,
    onNavigateToTailnet: () -> Unit,
) {
    var remoteAddressInput by rememberSaveable { mutableStateOf("") }
    var remotePortInput by rememberSaveable(listenPort) { mutableStateOf(listenPort.toString()) }
    var showPin by rememberSaveable { mutableStateOf(true) }
    var showAddPeerDialog by remember { mutableStateOf(false) }
    var showEditPortDialog by remember { mutableStateOf(false) }
    var peerToRename by remember { mutableStateOf<SavedPeerEntity?>(null) }
    var selectedSessionTab by rememberSaveable { mutableIntStateOf(0) } // 0=Recent, 1=Favorites, 2=Discovered

    val recentPeers = savedPeers
    val favoritePeers = remember(savedPeers) { savedPeers.filter { it.isFavorite } }
    val discoveredPeers = remember(tailnetState) {
        (tailnetState as? TailnetDiscoveryState.Loaded)?.peers.orEmpty()
    }

    if (showAddPeerDialog) {
        AddPeerDialog(
            onSave = { alias, dId, ip, port, os ->
                onSavePeer(alias, dId, ip, port, os)
                showAddPeerDialog = false
            },
            onDismiss = { showAddPeerDialog = false },
        )
    }

    if (showEditPortDialog) {
        var portDraft by remember(listenPort) { mutableStateOf(listenPort.toString()) }
        val parsedDraft = portDraft.toIntOrNull()
        val isPortValid = parsedDraft != null && parsedDraft in 1024..65535
        AlertDialog(
            onDismissRequest = { showEditPortDialog = false },
            title = { Text("Host TCP Port") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Peers on your Tailscale account connect to this port from outside networks (1024–65535).",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    OutlinedTextField(
                        value = portDraft,
                        onValueChange = { portDraft = it.filter { ch -> ch.isDigit() }.take(5) },
                        label = { Text("Port") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("quick_port_dialog_input"),
                    )
                }
            },
            confirmButton = {
                Button(
                    enabled = isPortValid,
                    onClick = {
                        if (parsedDraft != null) {
                            onUpdateListenPort(parsedDraft)
                        }
                        showEditPortDialog = false
                    },
                    modifier = Modifier.testTag("quick_port_dialog_save"),
                ) {
                    Text("Save Port")
                }
            },
            dismissButton = {
                TextButton(onClick = { showEditPortDialog = false }) {
                    Text("Cancel")
                }
            },
        )
    }

    peerToRename?.let { target ->
        var aliasDraft by remember(target.id) { mutableStateOf(target.alias) }
        AlertDialog(
            onDismissRequest = { peerToRename = null },
            title = { Text("Rename Peer") },
            text = {
                OutlinedTextField(
                    value = aliasDraft,
                    onValueChange = { aliasDraft = it },
                    label = { Text("Device Nickname") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("rename_peer_input"),
                )
            },
            confirmButton = {
                Button(
                    enabled = aliasDraft.isNotBlank(),
                    onClick = {
                        onRenamePeer(target.id, aliasDraft)
                        peerToRename = null
                    },
                    modifier = Modifier.testTag("rename_peer_confirm"),
                ) {
                    Text("Save")
                }
            },
            dismissButton = {
                TextButton(onClick = { peerToRename = null }) {
                    Text("Cancel")
                }
            },
        )
    }

    if (diagnosticState !is DiagnosticUiState.Idle) {
        DiagnosticReportDialog(
            state = diagnosticState,
            onDismiss = onDismissDiagnostic,
        )
    }

    val columns = if (isExpandedWidth) 3 else 2

    LazyVerticalGrid(
        columns = GridCells.Fixed(columns),
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // 1. AnyDesk "Your Address" Banner Card
        item(span = { GridItemSpan(columns) }) {
            AnyDeskYourAddressCard(
                deskId = deskId,
                tailscaleInviteCode = tailscaleInviteCode,
                deviceName = deviceName,
                sessionPin = sessionPin,
                showPin = showPin,
                onTogglePinVisibility = { showPin = !showPin },
                networkSnapshot = networkSnapshot,
                isHosting = isHosting,
                hostStatus = hostStatus,
                accessibilityReady = accessibilityReady,
                listenPort = listenPort,
                onCopyText = onCopyText,
                onShareInvite = onShareInvite,
                onEditPort = { showEditPortDialog = true },
                onOpenTailscaleApp = onOpenTailscaleApp,
                onRotatePin = onRotatePin,
                onRefreshNetwork = onRefreshNetwork,
                onStartHosting = onStartHosting,
                onStopHosting = onStopHosting,
                onDisconnectHostClient = onDisconnectHostClient,
                onUpdateHostPermissions = onUpdateHostPermissions,
                onRequestAccessibility = onRequestAccessibility,
            )
        }

        // 2. AnyDesk "Remote Address" Prominent Connect Row with Port, Diagnose & Red Action Square
        item(span = { GridItemSpan(columns) }) {
            val resolvedPort = remotePortInput.toIntOrNull()?.coerceIn(1024, 65535) ?: listenPort
            AnyDeskRemoteAddressBar(
                addressInput = remoteAddressInput,
                onAddressChange = { remoteAddressInput = it },
                portInput = remotePortInput,
                onPortChange = { remotePortInput = it.filter { ch -> ch.isDigit() }.take(5) },
                resolvedPort = resolvedPort,
                onConnect = { onConnectPeer(remoteAddressInput, resolvedPort) },
                onDiagnose = { onDiagnosePeer(remoteAddressInput, resolvedPort) },
            )
        }

        // 3. AnyDesk Classic Horizontal Tabs (Recent | Favorites | Discovered) + Add Button
        item(span = { GridItemSpan(columns) }) {
            Column {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "Sessions",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    TextButton(
                        onClick = { showAddPeerDialog = true },
                        modifier = Modifier.testTag("open_add_peer_dialog_button"),
                    ) {
                        Icon(
                            Icons.Rounded.Add,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                            tint = MaterialTheme.colorScheme.primary,
                        )
                        Spacer(Modifier.width(4.dp))
                        Text("New Peer", color = MaterialTheme.colorScheme.primary)
                    }
                }
                SecondaryTabRow(
                    selectedTabIndex = selectedSessionTab,
                    containerColor = MaterialTheme.colorScheme.background,
                    contentColor = MaterialTheme.colorScheme.primary,
                ) {
                    Tab(
                        selected = selectedSessionTab == 0,
                        onClick = { selectedSessionTab = 0 },
                        text = { Text("Recent (${recentPeers.size})") },
                        modifier = Modifier.testTag("tab_recent_sessions"),
                    )
                    Tab(
                        selected = selectedSessionTab == 1,
                        onClick = { selectedSessionTab = 1 },
                        text = { Text("Favorites (${favoritePeers.size})") },
                        modifier = Modifier.testTag("tab_favorite_sessions"),
                    )
                    Tab(
                        selected = selectedSessionTab == 2,
                        onClick = { selectedSessionTab = 2 },
                        text = { Text("Discovered (${discoveredPeers.size})") },
                        modifier = Modifier.testTag("tab_discovered_sessions"),
                    )
                }
            }
        }

        // 4. Tabbed 2-Column AnyDesk Device Cards
        when (selectedSessionTab) {
            0 -> {
                if (recentPeers.isEmpty()) {
                    item(span = { GridItemSpan(columns) }) {
                        AnyDeskEmptyGridCard(
                            title = "No Recent Sessions",
                            subtitle = "Enter a peer's Tailscale IP (100.x.y.z) above or add a workstation to connect.",
                            actionLabel = "Add Workstation",
                            onAction = { showAddPeerDialog = true },
                        )
                    }
                } else {
                    items(recentPeers, key = { "recent_${it.id}" }) { peer ->
                        AnyDeskPeerTile(
                            peer = peer,
                            onConnect = { onConnectPeer(peer.tailscaleIp, peer.port) },
                            onDiagnose = { onDiagnosePeer(peer.tailscaleIp, peer.port) },
                            onRename = { peerToRename = peer },
                            onResetTrustedKey = { onResetPeerFingerprint(peer.id) },
                            onToggleFavorite = { onToggleFavorite(peer) },
                            onDelete = { onDeletePeer(peer.id) },
                        )
                    }
                }
            }

            1 -> {
                if (favoritePeers.isEmpty()) {
                    item(span = { GridItemSpan(columns) }) {
                        AnyDeskEmptyGridCard(
                            title = "No Favorite Desks",
                            subtitle = "Star any peer card to pin it here for one-tap unattended access.",
                            actionLabel = "Add Peer",
                            onAction = { showAddPeerDialog = true },
                        )
                    }
                } else {
                    items(favoritePeers, key = { "fav_${it.id}" }) { peer ->
                        AnyDeskPeerTile(
                            peer = peer,
                            onConnect = { onConnectPeer(peer.tailscaleIp, peer.port) },
                            onDiagnose = { onDiagnosePeer(peer.tailscaleIp, peer.port) },
                            onRename = { peerToRename = peer },
                            onResetTrustedKey = { onResetPeerFingerprint(peer.id) },
                            onToggleFavorite = { onToggleFavorite(peer) },
                            onDelete = { onDeletePeer(peer.id) },
                        )
                    }
                }
            }

            else -> {
                if (discoveredPeers.isEmpty()) {
                    item(span = { GridItemSpan(columns) }) {
                        AnyDeskEmptyGridCard(
                            title = "No Tailnet Peers Synced",
                            subtitle = "Link your free Tailscale API token in the Tailnet tab to auto-discover every device on your mesh.",
                            actionLabel = "Open Tailnet Sync",
                            onAction = onNavigateToTailnet,
                        )
                    }
                } else {
                    items(discoveredPeers, key = { "ts_${it.id}" }) { tsPeer ->
                        AnyDeskTailnetTile(
                            peer = tsPeer,
                            onConnect = { onConnectPeer(tsPeer.tailscaleIpv4, listenPort) },
                            onBookmark = {
                                onSavePeer(
                                    tsPeer.hostname,
                                    "--- --- ---",
                                    tsPeer.tailscaleIpv4,
                                    listenPort,
                                    tsPeer.os,
                                )
                            },
                        )
                    }
                }
            }
        }

        item(span = { GridItemSpan(columns) }) {
            Spacer(Modifier.height(14.dp))
        }
    }
}

@Composable
private fun AnyDeskYourAddressCard(
    deskId: String,
    tailscaleInviteCode: String?,
    deviceName: String,
    sessionPin: String,
    showPin: Boolean,
    onTogglePinVisibility: () -> Unit,
    networkSnapshot: LocalNetworkSnapshot,
    isHosting: Boolean,
    hostStatus: HostConnectionStatus,
    accessibilityReady: Boolean,
    listenPort: Int,
    onCopyText: (String, String) -> Unit,
    onShareInvite: (String) -> Unit,
    onEditPort: () -> Unit,
    onOpenTailscaleApp: () -> Unit,
    onRotatePin: () -> Unit,
    onRefreshNetwork: () -> Unit,
    onStartHosting: () -> Unit,
    onStopHosting: () -> Unit,
    onDisconnectHostClient: () -> Unit,
    onUpdateHostPermissions: (Boolean, Boolean) -> Unit,
    onRequestAccessibility: () -> Unit,
) {
    val ext = MeshDeskThemeTokens.extended
    val displayInviteCode = tailscaleInviteCode ?: deskId
    val inviteSharePayload = buildString {
        appendLine("MeshDesk Remote Invite")
        appendLine("Invite Code: $displayInviteCode")
        if (networkSnapshot.tailscaleIp != null) {
            appendLine("Tailscale Endpoint: ${networkSnapshot.tailscaleIp}:$listenPort")
        } else {
            appendLine("Port: $listenPort")
        }
        append("Session PIN: $sessionPin")
    }

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(
            width = 1.dp,
            color = if (isHosting) MaterialTheme.colorScheme.primary else ext.hairlineBorder,
        ),
        tonalElevation = 2.dp,
    ) {
        Column {
            // Iconic AnyDesk Red Accent Strip at top of "Your Address" card
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(
                        Brush.horizontalGradient(
                            colors = listOf(
                                MaterialTheme.colorScheme.primary,
                                MaterialTheme.colorScheme.primary.copy(alpha = 0.80f),
                            )
                        )
                    )
                    .padding(horizontal = 16.dp, vertical = 10.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.CastConnected,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(18.dp),
                        )
                        Text(
                            text = if (tailscaleInviteCode != null) "TAILSCALE INVITE CODE" else "YOUR ADDRESS",
                            style = MaterialTheme.typography.labelLarge,
                            color = Color.White,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = Color.Black.copy(alpha = 0.28f),
                        ) {
                            Row(
                                modifier = Modifier
                                    .clickable { onRefreshNetwork() }
                                    .padding(horizontal = 8.dp, vertical = 4.dp)
                                    .testTag("refresh_network_button"),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(7.dp)
                                        .clip(CircleShape)
                                        .background(
                                            if (networkSnapshot.isTailscaleReady) ext.emerald else ext.amber
                                        )
                                )
                                Text(
                                    text = networkSnapshot.tailscaleIp ?: "Tailscale Offline",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = Color.White,
                                )
                                Icon(
                                    imageVector = Icons.Rounded.Refresh,
                                    contentDescription = "Refresh Tailscale mesh",
                                    tint = Color.White,
                                    modifier = Modifier.size(13.dp),
                                )
                            }
                        }
                    }
                }
            }

            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                // Big AnyDesk-style spaced 9-digit Invite Code + Share/Copy buttons
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .clickable { onCopyText("Invite Code", displayInviteCode) }
                        .padding(vertical = 2.dp)
                        .testTag("copy_desk_id_row"),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = displayInviteCode,
                            style = MaterialTheme.typography.displaySmall.copy(
                                fontSize = 30.sp,
                                letterSpacing = 1.8.sp,
                            ),
                            color = MaterialTheme.colorScheme.primary,
                        )
                        Text(
                            text = if (networkSnapshot.tailscaleIp != null) {
                                "$deviceName • ${networkSnapshot.tailscaleIp}:$listenPort"
                            } else {
                                "$deviceName • Connect Tailscale VPN (same account)"
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                        IconButton(
                            onClick = { onShareInvite(inviteSharePayload) },
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("share_invite_button"),
                        ) {
                            Icon(
                                Icons.Rounded.Share,
                                contentDescription = "Share Invite Code",
                                tint = MaterialTheme.colorScheme.primary,
                            )
                        }
                        if (networkSnapshot.tailscaleIp != null) {
                            IconButton(
                                onClick = {
                                    onCopyText(
                                        "Tailscale Endpoint",
                                        "${networkSnapshot.tailscaleIp}:$listenPort"
                                    )
                                },
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("copy_tailscale_ip_button"),
                            ) {
                                Icon(
                                    Icons.Rounded.VpnLock,
                                    contentDescription = "Copy Tailscale IP and Port",
                                    tint = MaterialTheme.colorScheme.secondary,
                                )
                            }
                        }
                        IconButton(
                            onClick = { onCopyText("Invite Code", displayInviteCode) },
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("copy_desk_id_button"),
                        ) {
                            Icon(
                                Icons.Rounded.ContentCopy,
                                contentDescription = "Copy Invite Code",
                                tint = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                    }
                }

                // Firewall, Port, and Tailscale Quick Action Strip
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        border = BorderStroke(1.dp, ext.hairlineBorder),
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .clickable(onClick = onEditPort)
                            .testTag("edit_host_port_button"),
                    ) {
                        Text(
                            text = "Port :$listenPort",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.secondary,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                        )
                    }
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = ext.emeraldContainer.copy(alpha = 0.55f),
                    ) {
                        Text(
                            text = "Strict Tailscale-Only",
                            style = MaterialTheme.typography.labelSmall,
                            color = ext.onEmeraldContainer,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                        )
                    }
                    if (!networkSnapshot.isTailscaleReady) {
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = MaterialTheme.colorScheme.primaryContainer,
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .clickable(onClick = onOpenTailscaleApp)
                                .testTag("open_tailscale_chip"),
                        ) {
                            Text(
                                text = "Open Tailscale",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                            )
                        }
                    }
                }

                // Compact Session PIN + Accessibility Touch Control row
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Surface(
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        border = BorderStroke(1.dp, ext.hairlineBorder),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column {
                                Text(
                                    text = "SESSION PIN",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Text(
                                    text = if (showPin) sessionPin else "••••••",
                                    style = MaterialTheme.typography.titleMedium.copy(
                                        fontFamily = MaterialTheme.typography.labelMedium.fontFamily
                                    ),
                                    color = MaterialTheme.colorScheme.secondary,
                                )
                            }
                            Row {
                                IconButton(
                                    onClick = onTogglePinVisibility,
                                    modifier = Modifier.size(34.dp),
                                ) {
                                    Icon(
                                        imageVector = if (showPin) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                        contentDescription = "Toggle PIN",
                                        modifier = Modifier.size(17.dp),
                                    )
                                }
                                IconButton(
                                    onClick = onRotatePin,
                                    modifier = Modifier
                                        .size(34.dp)
                                        .testTag("rotate_pin_button"),
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Refresh,
                                        contentDescription = "Rotate PIN",
                                        modifier = Modifier.size(17.dp),
                                    )
                                }
                            }
                        }
                    }

                    Surface(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { onRequestAccessibility() }
                            .testTag("accessibility_status_card"),
                        shape = RoundedCornerShape(10.dp),
                        color = if (accessibilityReady) ext.emeraldContainer.copy(alpha = 0.65f)
                        else MaterialTheme.colorScheme.surfaceVariant,
                        border = BorderStroke(
                            1.dp,
                            if (accessibilityReady) ext.emerald.copy(alpha = 0.5f) else ext.hairlineBorder
                        ),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.AccessibilityNew,
                                contentDescription = "Touch control permission",
                                tint = if (accessibilityReady) ext.emerald else ext.amber,
                                modifier = Modifier.size(20.dp),
                            )
                            Column {
                                Text(
                                    "TOUCH INPUT",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Text(
                                    text = if (accessibilityReady) "Active" else "Enable",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = if (accessibilityReady) ext.onEmeraldContainer else ext.amber,
                                )
                            }
                        }
                    }
                }

                // Start / Stop Incoming Session Hosting CTA
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (!isHosting) {
                        Button(
                            onClick = onStartHosting,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(46.dp)
                                .testTag("start_hosting_button"),
                            shape = RoundedCornerShape(10.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.primary
                            ),
                        ) {
                            Icon(Icons.Rounded.Cast, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("Allow Incoming Sessions (:$listenPort)")
                        }
                    } else {
                        Button(
                            onClick = onStopHosting,
                            modifier = Modifier
                                .weight(1f)
                                .height(46.dp)
                                .testTag("stop_hosting_button"),
                            shape = RoundedCornerShape(10.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.error
                            ),
                        ) {
                            Icon(Icons.Rounded.StopCircle, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("Stop Sharing")
                        }
                        if (hostStatus.activePeerName != null) {
                            OutlinedButton(
                                onClick = onDisconnectHostClient,
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier
                                    .height(46.dp)
                                    .testTag("disconnect_viewer_button"),
                            ) {
                                Icon(Icons.Rounded.LinkOff, contentDescription = "Disconnect viewer")
                            }
                        }
                    }
                }

                AnimatedVisibility(visible = isHosting) {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = MaterialTheme.colorScheme.background.copy(alpha = 0.75f),
                        border = BorderStroke(1.dp, ext.hairlineBorder),
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 10.dp, vertical = 7.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                val label = when {
                                    hostStatus.activePeerName != null ->
                                        "Streaming to ${hostStatus.activePeerName} (${hostStatus.activePeerIp})"
                                    !hostStatus.isListening ->
                                        "Listener paused — waiting for Tailscale 100.x IP"
                                    else ->
                                        "Waiting on ${networkSnapshot.tailscaleIp ?: hostStatus.boundIp}:${hostStatus.port}"
                                }
                                Text(
                                    text = label,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = when {
                                        hostStatus.activePeerName != null -> ext.emerald
                                        !hostStatus.isListening -> ext.amber
                                        else -> ext.cyan
                                    },
                                    modifier = Modifier.weight(1f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                if (hostStatus.activePeerName != null) {
                                    val rttText = if (hostStatus.avgRttMs > 0L) " • ${hostStatus.avgRttMs}ms" else ""
                                    Text(
                                        text = "${hostStatus.fpsSent} FPS • ${hostStatus.kbpsSent} kbps$rttText",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                            if (hostStatus.activePeerName != null) {
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    FilterChip(
                                        selected = hostStatus.allowTouch,
                                        enabled = accessibilityReady,
                                        onClick = {
                                            onUpdateHostPermissions(
                                                !hostStatus.allowTouch,
                                                hostStatus.allowClipboard,
                                            )
                                        },
                                        label = {
                                            Text(
                                                if (hostStatus.allowTouch) "Touch: Allowed" else "Touch: Revoked",
                                                style = MaterialTheme.typography.labelSmall,
                                            )
                                        },
                                        modifier = Modifier.testTag("live_toggle_touch_chip"),
                                    )
                                    FilterChip(
                                        selected = hostStatus.allowClipboard,
                                        onClick = {
                                            onUpdateHostPermissions(
                                                hostStatus.allowTouch,
                                                !hostStatus.allowClipboard,
                                            )
                                        },
                                        label = {
                                            Text(
                                                if (hostStatus.allowClipboard) "Clipboard: On" else "Clipboard: Off",
                                                style = MaterialTheme.typography.labelSmall,
                                            )
                                        },
                                        modifier = Modifier.testTag("live_toggle_clipboard_chip"),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AnyDeskRemoteAddressBar(
    addressInput: String,
    onAddressChange: (String) -> Unit,
    portInput: String,
    onPortChange: (String) -> Unit,
    resolvedPort: Int,
    onConnect: () -> Unit,
    onDiagnose: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MeshDeskThemeTokens.extended.hairlineBorder),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "REMOTE ADDRESS",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text = "Diagnose",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.secondary,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .clickable(enabled = addressInput.isNotBlank(), onClick = onDiagnose)
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                            .testTag("diagnose_peer_button"),
                    )
                    Text(
                        text = "Tailscale VPN Only",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.secondary,
                    )
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OutlinedTextField(
                    value = addressInput,
                    onValueChange = onAddressChange,
                    singleLine = true,
                    placeholder = { Text("Invite Code or 100.x.y.z") },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                    keyboardActions = KeyboardActions(onGo = { onConnect() }),
                    shape = RoundedCornerShape(10.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = MaterialTheme.colorScheme.primary,
                        unfocusedBorderColor = MeshDeskThemeTokens.extended.hairlineBorder,
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("remote_address_input"),
                )
                OutlinedTextField(
                    value = portInput,
                    onValueChange = onPortChange,
                    singleLine = true,
                    placeholder = { Text("7070") },
                    label = { Text("Port") },
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Number,
                        imeAction = ImeAction.Go,
                    ),
                    keyboardActions = KeyboardActions(onGo = { onConnect() }),
                    shape = RoundedCornerShape(10.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = MaterialTheme.colorScheme.primary,
                        unfocusedBorderColor = MeshDeskThemeTokens.extended.hairlineBorder,
                    ),
                    modifier = Modifier
                        .width(88.dp)
                        .testTag("remote_port_input"),
                )
                Button(
                    onClick = onConnect,
                    enabled = addressInput.isNotBlank(),
                    shape = RoundedCornerShape(10.dp),
                    contentPadding = PaddingValues(0.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.primary
                    ),
                    modifier = Modifier
                        .size(54.dp)
                        .testTag("connect_peer_button"),
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.ArrowForward,
                        contentDescription = "Connect on port $resolvedPort",
                        tint = Color.White,
                    )
                }
            }
        }
    }
}

private fun osBannerGradient(osType: String): Pair<Color, Color> = when (osType.lowercase()) {
    "android" -> Color(0xFF0F766E) to Color(0xFF10B981)
    "windows" -> Color(0xFF1D4ED8) to Color(0xFF38BDF8)
    "macos", "darwin" -> Color(0xFF475569) to Color(0xFF94A3B8)
    "linux" -> Color(0xFFB45309) to Color(0xFFF59E0B)
    else -> Color(0xFF991B1B) to Color(0xFFEF443B)
}

@Composable
private fun AnyDeskPeerTile(
    peer: SavedPeerEntity,
    onConnect: () -> Unit,
    onDiagnose: () -> Unit,
    onRename: () -> Unit,
    onResetTrustedKey: () -> Unit,
    onToggleFavorite: () -> Unit,
    onDelete: () -> Unit,
) {
    val ext = MeshDeskThemeTokens.extended
    val (c1, c2) = osBannerGradient(peer.osType)
    var menuExpanded by remember { mutableStateOf(false) }

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, ext.hairlineBorder),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onConnect)
            .testTag("saved_peer_card_${peer.id}"),
    ) {
        Column {
            // Iconic AnyDesk OS-colored desk preview banner
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(74.dp)
                    .background(Brush.linearGradient(listOf(c1, c2)))
                    .padding(10.dp),
            ) {
                Icon(
                    imageVector = osIconFor(peer.osType),
                    contentDescription = peer.osType,
                    tint = Color.White.copy(alpha = 0.92f),
                    modifier = Modifier
                        .size(34.dp)
                        .align(Alignment.Center),
                )
                IconButton(
                    onClick = onToggleFavorite,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .size(28.dp),
                ) {
                    Icon(
                        imageVector = if (peer.isFavorite) Icons.Rounded.Star else Icons.Rounded.StarOutline,
                        contentDescription = "Favorite peer",
                        tint = if (peer.isFavorite) Color(0xFFFDE047) else Color.White.copy(alpha = 0.85f),
                        modifier = Modifier.size(18.dp),
                    )
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 10.dp, end = 2.dp, top = 8.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = peer.alias,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "${peer.tailscaleIp}:${peer.port}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.secondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (peer.deskId != "--- --- ---") {
                        Text(
                            text = peer.deskId,
                            style = MaterialTheme.typography.labelSmall,
                            color = ext.textMuted,
                            maxLines = 1,
                        )
                    }
                }
                Box {
                    IconButton(
                        onClick = { menuExpanded = true },
                        modifier = Modifier.size(36.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.MoreVert,
                            contentDescription = "Peer actions",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                    DropdownMenu(
                        expanded = menuExpanded,
                        onDismissRequest = { menuExpanded = false },
                    ) {
                        DropdownMenuItem(
                            text = { Text("Connect") },
                            onClick = {
                                menuExpanded = false
                                onConnect()
                            },
                        )
                        DropdownMenuItem(
                            text = { Text("Diagnose Reachability") },
                            leadingIcon = {
                                Icon(Icons.Rounded.NetworkCheck, contentDescription = null)
                            },
                            onClick = {
                                menuExpanded = false
                                onDiagnose()
                            },
                        )
                        DropdownMenuItem(
                            text = { Text("Rename") },
                            leadingIcon = {
                                Icon(Icons.Rounded.Edit, contentDescription = null)
                            },
                            onClick = {
                                menuExpanded = false
                                onRename()
                            },
                        )
                        DropdownMenuItem(
                            text = { Text(if (peer.isFavorite) "Unpin Favorite" else "Pin Favorite") },
                            onClick = {
                                menuExpanded = false
                                onToggleFavorite()
                            },
                        )
                        if (peer.hostIdentityFingerprint.isNotBlank()) {
                            DropdownMenuItem(
                                text = { Text("Forget Trusted Key") },
                                leadingIcon = {
                                    Icon(Icons.Rounded.KeyOff, contentDescription = null)
                                },
                                onClick = {
                                    menuExpanded = false
                                    onResetTrustedKey()
                                },
                            )
                        }
                        DropdownMenuItem(
                            text = { Text("Remove", color = MaterialTheme.colorScheme.error) },
                            leadingIcon = {
                                Icon(
                                    Icons.Rounded.DeleteOutline,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.error,
                                )
                            },
                            onClick = {
                                menuExpanded = false
                                onDelete()
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DiagnosticReportDialog(
    state: DiagnosticUiState,
    onDismiss: () -> Unit,
) {
    val ext = MeshDeskThemeTokens.extended
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = {
            Icon(
                imageVector = Icons.Rounded.NetworkCheck,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.secondary,
            )
        },
        title = { Text("Tailscale Reachability Check") },
        text = {
            when (state) {
                is DiagnosticUiState.Running -> {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.5.dp)
                        Text("Probing ${state.target} over Tailscale…")
                    }
                }
                is DiagnosticUiState.Ready -> {
                    val report = state.report
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(
                            text = report.summary,
                            style = MaterialTheme.typography.bodyMedium,
                            color = if (report.reachable) ext.emerald else MaterialTheme.colorScheme.error,
                            fontWeight = FontWeight.Medium,
                        )
                        report.steps.forEach { step ->
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.Top,
                            ) {
                                Icon(
                                    imageVector = if (step.passed) Icons.Rounded.CheckCircle else Icons.Rounded.ErrorOutline,
                                    contentDescription = null,
                                    tint = if (step.passed) ext.emerald else MaterialTheme.colorScheme.error,
                                    modifier = Modifier.size(18.dp),
                                )
                                Column {
                                    Text(step.title, style = MaterialTheme.typography.labelLarge)
                                    Text(
                                        text = step.detail,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }
                }
                DiagnosticUiState.Idle -> Unit
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Close")
            }
        },
    )
}

@Composable
private fun AnyDeskTailnetTile(
    peer: TailnetPeer,
    onConnect: () -> Unit,
    onBookmark: () -> Unit,
) {
    val ext = MeshDeskThemeTokens.extended
    val (c1, c2) = osBannerGradient(peer.os)

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, ext.hairlineBorder),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onConnect),
    ) {
        Column {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(68.dp)
                    .background(Brush.linearGradient(listOf(c1, c2)))
                    .padding(8.dp),
            ) {
                Icon(
                    imageVector = osIconFor(peer.os),
                    contentDescription = peer.os,
                    tint = Color.White,
                    modifier = Modifier
                        .size(30.dp)
                        .align(Alignment.Center),
                )
                Box(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .size(10.dp)
                        .clip(CircleShape)
                        .background(if (peer.isRecentlyActive) ext.emerald else ext.textMuted)
                )
                IconButton(
                    onClick = onBookmark,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .size(28.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Add,
                        contentDescription = "Save to Address Book",
                        tint = Color.White,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
            Column(
                modifier = Modifier.padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = peer.hostname,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = peer.tailscaleIpv4,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.secondary,
                )
            }
        }
    }
}

@Composable
private fun AnyDeskEmptyGridCard(
    title: String,
    subtitle: String,
    actionLabel: String,
    onAction: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
        border = BorderStroke(1.dp, MeshDeskThemeTokens.extended.hairlineBorder),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                imageVector = Icons.Rounded.Hub,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(30.dp),
            )
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(2.dp))
            OutlinedButton(onClick = onAction) {
                Text(actionLabel)
            }
        }
    }
}
