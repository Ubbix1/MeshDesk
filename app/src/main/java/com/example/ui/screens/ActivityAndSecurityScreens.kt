package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Backup
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.LockReset
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.example.data.MeshDeskSettings
import com.example.data.SessionLogEntity
import com.example.network.StreamQualityPreset
import com.example.security.CryptoAuth
import com.example.ui.components.StatusPillBadge
import com.example.ui.components.WorkstationCard
import com.example.ui.theme.MeshDeskThemeTokens
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun ActivityLogsScreen(
    logs: List<SessionLogEntity>,
    onClearLogs: () -> Unit,
) {
    val ext = MeshDeskThemeTokens.extended
    val formatter = remember { SimpleDateFormat("MMM d, HH:mm:ss", Locale.getDefault()) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Session Audit Trail",
                    style = MaterialTheme.typography.headlineMedium,
                )
                if (logs.isNotEmpty()) {
                    TextButton(
                        onClick = onClearLogs,
                        modifier = Modifier.testTag("clear_logs_button"),
                    ) {
                        Icon(Icons.Rounded.DeleteSweep, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Clear")
                    }
                }
            }
        }

        if (logs.isEmpty()) {
            item {
                WorkstationCard(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 18.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.History,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.secondary,
                            modifier = Modifier.size(34.dp),
                        )
                        Text("No Recorded Sessions", style = MaterialTheme.typography.titleMedium)
                        Text(
                            text = "Incoming and outgoing Tailscale remote sessions, PIN rejections, and durations appear here.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        } else {
            items(logs, key = { it.id }) { log ->
                val isCompleted = log.outcome == "COMPLETED"
                val isAuthFailed = log.outcome == "AUTH_FAILED"
                Surface(
                    shape = MaterialTheme.shapes.medium,
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, ext.hairlineBorder),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "${log.peerName} (${log.role})",
                                style = MaterialTheme.typography.titleMedium,
                            )
                            StatusPillBadge(
                                label = log.outcome,
                                dotColor = when {
                                    isCompleted -> ext.emerald
                                    isAuthFailed -> MaterialTheme.colorScheme.error
                                    else -> ext.amber
                                },
                                containerColor = when {
                                    isCompleted -> ext.emeraldContainer
                                    isAuthFailed -> MaterialTheme.colorScheme.errorContainer
                                    else -> ext.amberContainer
                                },
                                contentColor = when {
                                    isCompleted -> ext.onEmeraldContainer
                                    isAuthFailed -> MaterialTheme.colorScheme.onErrorContainer
                                    else -> ext.onAmberContainer
                                },
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = "${log.peerIp} • ${log.authMethod}",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.secondary,
                            )
                            Text(
                                text = formatter.format(Date(log.startedAtMs)),
                                style = MaterialTheme.typography.labelSmall,
                                color = ext.textMuted,
                            )
                        }
                        if (log.durationSeconds > 0L) {
                            Text(
                                text = "Duration: ${log.durationSeconds}s" +
                                    if (log.avgRttMs > 0L) " • RTT ${log.avgRttMs} ms" else "",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun SecuritySettingsScreen(
    settings: MeshDeskSettings,
    isSyncingGist: Boolean,
    onSaveUnattended: (enabled: Boolean, newPassword: String?) -> Unit,
    onSaveDefaultPermissions: (allowTouch: Boolean, allowClipboard: Boolean) -> Unit,
    onSaveKeepAwake: (Boolean) -> Unit,
    onSaveListenPort: (Int) -> Unit,
    onSaveDefaultQuality: (StreamQualityPreset) -> Unit,
    onExportGist: (pat: String, gistId: String) -> Unit,
    onImportGist: (pat: String, gistId: String) -> Unit,
) {
    var unattendedPasswordInput by rememberSaveable { mutableStateOf("") }
    var portInput by rememberSaveable(settings.listenPort) { mutableStateOf(settings.listenPort.toString()) }
    var githubPatInput by rememberSaveable(settings.githubPatToken) { mutableStateOf(settings.githubPatToken) }
    var gistIdInput by rememberSaveable(settings.githubGistId) { mutableStateOf(settings.githubGistId) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        item {
            Text(
                text = "Security & Mesh Sync",
                style = MaterialTheme.typography.headlineMedium,
            )
        }

        // Unattended Access
        item {
            WorkstationCard(modifier = Modifier.fillMaxWidth()) {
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
                            imageVector = Icons.Rounded.Shield,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                        )
                        Column {
                            Text("Unattended Access", style = MaterialTheme.typography.titleMedium)
                            Text(
                                text = if (settings.unattendedVerifierHex.isNotBlank()) "PBKDF2 password configured" else "No password set",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    Switch(
                        checked = settings.unattendedEnabled,
                        onCheckedChange = { enabled ->
                            onSaveUnattended(enabled, unattendedPasswordInput.takeIf { it.isNotBlank() })
                            if (enabled && CryptoAuth.isValidUnattendedPassword(unattendedPasswordInput)) {
                                unattendedPasswordInput = ""
                            }
                        },
                        modifier = Modifier.testTag("unattended_access_switch"),
                    )
                }
                Spacer(Modifier.height(10.dp))
                val passwordTooShort = unattendedPasswordInput.isNotEmpty() &&
                    !CryptoAuth.isValidUnattendedPassword(unattendedPasswordInput)
                OutlinedTextField(
                    value = unattendedPasswordInput,
                    onValueChange = { unattendedPasswordInput = it },
                    label = { Text("Set / Update Unattended Password (10+ chars)") },
                    isError = passwordTooShort,
                    supportingText = {
                        Text(
                            if (passwordTooShort) {
                                "Must be at least ${CryptoAuth.MIN_UNATTENDED_PASSWORD_LENGTH} characters (${unattendedPasswordInput.length}/${CryptoAuth.MIN_UNATTENDED_PASSWORD_LENGTH})."
                            } else {
                                "Minimum ${CryptoAuth.MIN_UNATTENDED_PASSWORD_LENGTH} characters • Protected with PBKDF2-HMAC-SHA256."
                            }
                        )
                    },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("unattended_password_input"),
                )
                Spacer(Modifier.height(10.dp))
                Button(
                    onClick = {
                        onSaveUnattended(true, unattendedPasswordInput)
                        unattendedPasswordInput = ""
                    },
                    enabled = CryptoAuth.isValidUnattendedPassword(unattendedPasswordInput),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("save_unattended_password_button"),
                ) {
                    Icon(Icons.Rounded.LockReset, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text("Save Password & Enable Unattended")
                }

                Spacer(Modifier.height(14.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Allow Touch Control (Unattended)", style = MaterialTheme.typography.bodyMedium)
                    Switch(
                        checked = settings.allowTouchDefault,
                        onCheckedChange = { onSaveDefaultPermissions(it, settings.allowClipboardDefault) },
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Allow Clipboard Sync (Unattended)", style = MaterialTheme.typography.bodyMedium)
                    Switch(
                        checked = settings.allowClipboardDefault,
                        onCheckedChange = { onSaveDefaultPermissions(settings.allowTouchDefault, it) },
                    )
                }
            }
        }

        // Transport, Tailscale Firewall & Quality
        item {
            WorkstationCard(modifier = Modifier.fillMaxWidth()) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Tune,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.secondary,
                    )
                    Text("Tailscale Mesh Firewall & Port", style = MaterialTheme.typography.titleMedium)
                }
                Spacer(Modifier.height(10.dp))
                val ext = MeshDeskThemeTokens.extended
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Strict Tailscale-Only Access", style = MaterialTheme.typography.bodyMedium)
                        Text(
                            text = "Locked to 100.64.0.0/10 mesh interface; non-Tailscale IPs rejected",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    StatusPillBadge(
                        label = "Enforced",
                        dotColor = ext.emerald,
                        containerColor = ext.emeraldContainer,
                        contentColor = ext.onEmeraldContainer,
                    )
                }
                Spacer(Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Keep Screen Awake While Hosting", style = MaterialTheme.typography.bodyMedium)
                        Text(
                            text = "Prevent display sleep while MeshDesk is open and sharing screen",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(
                        checked = settings.keepAwakeWhileHosting,
                        onCheckedChange = onSaveKeepAwake,
                        modifier = Modifier.testTag("keep_awake_switch"),
                    )
                }
                Spacer(Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedTextField(
                        value = portInput,
                        onValueChange = { portInput = it.filter { ch -> ch.isDigit() } },
                        label = { Text("Host TCP Port") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("host_port_input"),
                    )
                    OutlinedButton(
                        onClick = {
                            val parsed = portInput.toIntOrNull() ?: 7070
                            onSaveListenPort(parsed)
                        },
                        modifier = Modifier
                            .height(54.dp)
                            .testTag("save_port_button"),
                    ) {
                        Text("Apply")
                    }
                }
                Spacer(Modifier.height(12.dp))
                Text(
                    text = "Default Screen Share Preset",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(6.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    StreamQualityPreset.entries.forEach { preset ->
                        FilterChip(
                            selected = settings.defaultQuality == preset,
                            onClick = { onSaveDefaultQuality(preset) },
                            label = { Text(preset.label) },
                        )
                    }
                }
            }
        }

        // GitHub Gist Address Book Backup
        item {
            WorkstationCard(modifier = Modifier.fillMaxWidth()) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Backup,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.secondary,
                    )
                    Text("GitHub Gist Address Book Sync", style = MaterialTheme.typography.titleMedium)
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "Back up or restore your saved Tailscale peer directory using a free private GitHub Gist.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = githubPatInput,
                    onValueChange = { githubPatInput = it },
                    label = { Text("GitHub PAT (gist scope)") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("github_pat_input"),
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = gistIdInput,
                    onValueChange = { gistIdInput = it },
                    label = { Text("Gist ID (leave blank to create new)") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("github_gist_id_input"),
                )
                Spacer(Modifier.height(12.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Button(
                        onClick = { onExportGist(githubPatInput, gistIdInput) },
                        enabled = !isSyncingGist && githubPatInput.isNotBlank(),
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("export_gist_button"),
                    ) {
                        if (isSyncingGist) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        } else {
                            Icon(Icons.Rounded.Backup, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Export")
                        }
                    }
                    OutlinedButton(
                        onClick = { onImportGist(githubPatInput, gistIdInput) },
                        enabled = !isSyncingGist && gistIdInput.isNotBlank(),
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("import_gist_button"),
                    ) {
                        Icon(Icons.Rounded.CloudDownload, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Restore")
                    }
                }
            }
        }
        item { Spacer(Modifier.height(16.dp)) }
    }
}
