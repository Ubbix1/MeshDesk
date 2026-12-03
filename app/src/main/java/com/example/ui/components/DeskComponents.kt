package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccessibilityNew
import androidx.compose.material.icons.rounded.Android
import androidx.compose.material.icons.rounded.Computer
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.DesktopWindows
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.LaptopMac
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.TouchApp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.network.AuthMode
import com.example.network.ClientConnectionState
import com.example.network.PendingIncomingRequest
import com.example.network.WireProtocol
import com.example.ui.theme.MeshDeskThemeTokens

@Composable
fun WorkstationCard(
    modifier: Modifier = Modifier,
    containerColor: Color = MaterialTheme.colorScheme.surface,
    borderColor: Color = MeshDeskThemeTokens.extended.hairlineBorder,
    content: @Composable ColumnScope.() -> Unit,
) {
    Surface(
        modifier = modifier,
        shape = MaterialTheme.shapes.large,
        color = containerColor,
        border = BorderStroke(1.dp, borderColor),
        tonalElevation = 2.dp,
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            content = content,
        )
    }
}

@Composable
fun StatusPillBadge(
    label: String,
    dotColor: Color,
    containerColor: Color,
    contentColor: Color,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(999.dp),
        color = containerColor,
        border = BorderStroke(1.dp, dotColor.copy(alpha = 0.35f)),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(dotColor)
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = contentColor,
            )
        }
    }
}

fun osIconFor(osType: String): ImageVector = when (osType.lowercase()) {
    "android" -> Icons.Rounded.Android
    "ios" -> Icons.Rounded.PhoneAndroid
    "macos", "darwin" -> Icons.Rounded.LaptopMac
    "windows" -> Icons.Rounded.DesktopWindows
    else -> Icons.Rounded.Computer
}

@Composable
fun IncomingApprovalDialog(
    request: PendingIncomingRequest,
    accessibilityReady: Boolean,
    onAccept: (allowTouch: Boolean, allowClipboard: Boolean) -> Unit,
    onReject: () -> Unit,
) {
    var allowTouch by remember(request.requestId) { mutableStateOf(accessibilityReady) }
    var allowClipboard by remember(request.requestId) { mutableStateOf(true) }

    AlertDialog(
        onDismissRequest = onReject,
        icon = {
            Icon(
                imageVector = Icons.Rounded.Security,
                contentDescription = "Incoming connection security prompt",
                tint = MaterialTheme.colorScheme.primary,
            )
        },
        title = {
            Text(
                text = "Incoming Remote Session",
                style = MaterialTheme.typography.titleLarge,
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Surface(
                    shape = MaterialTheme.shapes.medium,
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    border = BorderStroke(1.dp, MeshDeskThemeTokens.extended.hairlineBorder),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            text = request.clientName,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = "IP: ${request.clientIp}  •  ID: ${request.clientDeskId}",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.secondary,
                        )
                    }
                }
                Text(
                    text = "Grant session permissions:",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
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
                            imageVector = Icons.Rounded.TouchApp,
                            contentDescription = "Touch control permission",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp),
                        )
                        Column {
                            Text("Remote Touch Control", style = MaterialTheme.typography.bodyMedium)
                            if (!accessibilityReady) {
                                Text(
                                    "Accessibility disabled (View-Only)",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MeshDeskThemeTokens.extended.amber,
                                )
                            }
                        }
                    }
                    Switch(
                        checked = allowTouch && accessibilityReady,
                        onCheckedChange = { allowTouch = it },
                        enabled = accessibilityReady,
                        modifier = Modifier.testTag("incoming_allow_touch_switch"),
                    )
                }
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
                            imageVector = Icons.Rounded.ContentPaste,
                            contentDescription = "Clipboard sync permission",
                            tint = MaterialTheme.colorScheme.secondary,
                            modifier = Modifier.size(18.dp),
                        )
                        Text("Clipboard Sync", style = MaterialTheme.typography.bodyMedium)
                    }
                    Switch(
                        checked = allowClipboard,
                        onCheckedChange = { allowClipboard = it },
                        modifier = Modifier.testTag("incoming_allow_clipboard_switch"),
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onAccept(allowTouch && accessibilityReady, allowClipboard) },
                colors = ButtonDefaults.buttonColors(containerColor = MeshDeskThemeTokens.extended.emerald),
                modifier = Modifier.testTag("accept_incoming_session_button"),
            ) {
                Text("Accept", color = MaterialTheme.colorScheme.onTertiary)
            }
        },
        dismissButton = {
            OutlinedButton(
                onClick = onReject,
                modifier = Modifier.testTag("reject_incoming_session_button"),
            ) {
                Text("Decline", color = MaterialTheme.colorScheme.error)
            }
        },
    )
}

@Composable
fun AuthChallengeDialog(
    state: ClientConnectionState,
    onSubmitSecret: (AuthMode, String) -> Unit,
    onCancel: () -> Unit,
) {
    val awaiting = state as? ClientConnectionState.AwaitingAuth
    val waitingApproval = state as? ClientConnectionState.WaitingHostApproval
    val connecting = state as? ClientConnectionState.Connecting

    var selectedMode by remember(awaiting?.challenge?.nonceHex) { mutableStateOf(AuthMode.PIN) }
    var secretInput by remember(awaiting?.challenge?.nonceHex) { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onCancel,
        icon = {
            Icon(
                imageVector = Icons.Rounded.Lock,
                contentDescription = "Peer authentication dialog",
                tint = MaterialTheme.colorScheme.primary,
            )
        },
        title = {
            Text(
                text = when {
                    connecting != null -> "Opening Mesh Tunnel…"
                    waitingApproval != null -> "Awaiting Host Approval"
                    awaiting != null -> "Authenticate ${awaiting.challenge.hostName}"
                    else -> "Connecting"
                },
                style = MaterialTheme.typography.titleLarge,
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (connecting != null) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.5.dp)
                        Text(
                            text = "Dialing ${connecting.targetHost}:${connecting.port}…",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                } else if (waitingApproval != null) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.5.dp)
                        Text(
                            text = "Waiting for ${waitingApproval.hostName} to accept your session…",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                } else if (awaiting != null) {
                    Text(
                        text = "${awaiting.targetHost} • ID ${awaiting.challenge.hostDeskId}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.secondary,
                    )
                    SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                        SegmentedButton(
                            selected = selectedMode == AuthMode.PIN,
                            onClick = {
                                selectedMode = AuthMode.PIN
                                secretInput = ""
                            },
                            shape = SegmentedButtonDefaults.itemShape(0, 2),
                            modifier = Modifier.testTag("auth_mode_pin_tab"),
                        ) {
                            Text("Session PIN")
                        }
                        SegmentedButton(
                            selected = selectedMode == AuthMode.UNATTENDED,
                            enabled = awaiting.challenge.unattendedAvailable,
                            onClick = {
                                selectedMode = AuthMode.UNATTENDED
                                secretInput = ""
                            },
                            shape = SegmentedButtonDefaults.itemShape(1, 2),
                            modifier = Modifier.testTag("auth_mode_unattended_tab"),
                        ) {
                            Text("Unattended")
                        }
                    }
                    OutlinedTextField(
                        value = secretInput,
                        onValueChange = { secretInput = it },
                        singleLine = true,
                        label = {
                            Text(
                                if (selectedMode == AuthMode.PIN) "6-Digit Session PIN"
                                else "Unattended Password"
                            )
                        },
                        leadingIcon = {
                            Icon(Icons.Rounded.Key, contentDescription = null)
                        },
                        visualTransformation = if (selectedMode == AuthMode.UNATTENDED) {
                            PasswordVisualTransformation()
                        } else {
                            androidx.compose.ui.text.input.VisualTransformation.None
                        },
                        keyboardOptions = KeyboardOptions(
                            keyboardType = if (selectedMode == AuthMode.PIN) KeyboardType.Number else KeyboardType.Password
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("auth_secret_input"),
                    )
                    if (!awaiting.challenge.unattendedAvailable) {
                        Text(
                            text = "Unattended access is not configured on this host.",
                            style = MaterialTheme.typography.labelSmall,
                            color = MeshDeskThemeTokens.extended.textMuted,
                        )
                    }
                }
            }
        },
        confirmButton = {
            if (awaiting != null) {
                Button(
                    onClick = { onSubmitSecret(selectedMode, secretInput) },
                    enabled = secretInput.isNotBlank(),
                    modifier = Modifier.testTag("auth_submit_button"),
                ) {
                    Text("Verify & Connect")
                }
            }
        },
        dismissButton = {
            TextButton(
                onClick = onCancel,
                modifier = Modifier.testTag("auth_cancel_button"),
            ) {
                Text("Cancel")
            }
        },
    )
}

@Composable
fun AccessibilityDisclosureDialog(
    onOpenSettings: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = {
            Icon(
                imageVector = Icons.Rounded.AccessibilityNew,
                contentDescription = "Accessibility permission disclosure",
                tint = MaterialTheme.colorScheme.secondary,
            )
        },
        title = {
            Text(stringResource(R.string.accessibility_disclosure_title))
        },
        text = {
            Text(
                text = stringResource(R.string.accessibility_disclosure_body),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        },
        confirmButton = {
            Button(
                onClick = onOpenSettings,
                modifier = Modifier.testTag("open_accessibility_settings_button"),
            ) {
                Text("Open Accessibility Settings")
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.testTag("dismiss_accessibility_dialog_button"),
            ) {
                Text("View-Only For Now")
            }
        },
    )
}

@Composable
fun AddPeerDialog(
    onSave: (alias: String, deskId: String, ip: String, port: Int, osType: String) -> Unit,
    onDismiss: () -> Unit,
) {
    var alias by remember { mutableStateOf("") }
    var ip by remember { mutableStateOf("") }
    var deskId by remember { mutableStateOf("") }
    var portStr by remember { mutableStateOf(WireProtocol.DEFAULT_PORT.toString()) }
    var osType by remember { mutableStateOf("android") }
    val osOptions = listOf("android", "linux", "macos", "windows")

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add Remote Peer") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = alias,
                    onValueChange = { alias = it },
                    label = { Text("Device Nickname") },
                    placeholder = { Text("Workstation / Pixel Tablet") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("add_peer_alias_input"),
                )
                OutlinedTextField(
                    value = ip,
                    onValueChange = { ip = it },
                    label = { Text("Tailscale IP or Hostname *") },
                    placeholder = { Text("100.88.14.21 or desk.ts.net") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("add_peer_ip_input"),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = deskId,
                        onValueChange = { deskId = it },
                        label = { Text("Desk ID (optional)") },
                        placeholder = { Text("123 456 789") },
                        singleLine = true,
                        modifier = Modifier
                            .weight(1.4f)
                            .testTag("add_peer_desk_id_input"),
                    )
                    OutlinedTextField(
                        value = portStr,
                        onValueChange = { portStr = it.filter { ch -> ch.isDigit() } },
                        label = { Text("Port") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier
                            .weight(0.7f)
                            .testTag("add_peer_port_input"),
                    )
                }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    osOptions.forEach { os ->
                        FilterChip(
                            selected = osType == os,
                            onClick = { osType = os },
                            label = { Text(os.replaceFirstChar { it.uppercase() }) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                                selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
                            ),
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    onSave(
                        alias,
                        deskId,
                        ip,
                        portStr.toIntOrNull() ?: WireProtocol.DEFAULT_PORT,
                        osType,
                    )
                },
                enabled = ip.isNotBlank(),
                modifier = Modifier.testTag("save_peer_confirm_button"),
            ) {
                Text("Save Peer")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        },
    )
}
