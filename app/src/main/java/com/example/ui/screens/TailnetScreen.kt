package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BookmarkAdd
import androidx.compose.material.icons.rounded.CloudSync
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.VpnKey
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.MeshDeskSettings
import com.example.network.TailnetPeer
import com.example.ui.TailnetDiscoveryState
import com.example.ui.components.StatusPillBadge
import com.example.ui.components.WorkstationCard
import com.example.ui.components.osIconFor
import com.example.ui.theme.MeshDeskThemeTokens

private enum class TailnetFilter(val label: String) {
    ALL("All"),
    ONLINE("Online"),
    MOBILE("Mobile"),
    DESKTOP("Desktop"),
}

@Composable
fun TailnetScreen(
    settings: MeshDeskSettings,
    tailnetState: TailnetDiscoveryState,
    onSyncTailnet: (token: String, tailnet: String) -> Unit,
    onConnectPeer: (TailnetPeer) -> Unit,
    onBookmarkPeer: (TailnetPeer) -> Unit,
) {
    val ext = MeshDeskThemeTokens.extended
    var tokenInput by rememberSaveable(settings.tailscaleApiToken) {
        mutableStateOf(settings.tailscaleApiToken)
    }
    var tailnetInput by rememberSaveable(settings.tailscaleTailnet) {
        mutableStateOf(settings.tailscaleTailnet.ifBlank { "-" })
    }
    var filter by rememberSaveable { mutableStateOf(TailnetFilter.ALL) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item {
            WorkstationCard(modifier = Modifier.fillMaxWidth()) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.VpnKey,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.secondary,
                    )
                    Text(
                        text = "Tailscale Mesh Discovery (API v2)",
                        style = MaterialTheme.typography.titleLarge,
                    )
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "Optionally link a free Tailscale API access token to list your live Tailnet nodes and 100.x.y.z mesh IPs automatically.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(12.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedTextField(
                        value = tailnetInput,
                        onValueChange = { tailnetInput = it },
                        label = { Text("Tailnet") },
                        placeholder = { Text("- or org") },
                        singleLine = true,
                        modifier = Modifier
                            .weight(0.35f)
                            .testTag("tailnet_org_input"),
                    )
                    OutlinedTextField(
                        value = tokenInput,
                        onValueChange = { tokenInput = it },
                        label = { Text("API Token (tskey-api-…)") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier
                            .weight(0.65f)
                            .testTag("tailnet_token_input"),
                    )
                }
                Spacer(Modifier.height(12.dp))
                Button(
                    onClick = { onSyncTailnet(tokenInput, tailnetInput) },
                    enabled = tailnetState !is TailnetDiscoveryState.Loading,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("sync_tailnet_button"),
                ) {
                    if (tailnetState is TailnetDiscoveryState.Loading) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onPrimary,
                        )
                        Spacer(Modifier.width(8.dp))
                        Text("Querying Tailscale API…")
                    } else {
                        Icon(Icons.Rounded.CloudSync, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text("Sync Tailnet Devices")
                    }
                }
            }
        }

        when (tailnetState) {
            is TailnetDiscoveryState.Idle -> {
                item {
                    WorkstationCard(
                        modifier = Modifier.fillMaxWidth(),
                        containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
                    ) {
                        Image(
                            painter = painterResource(id = R.drawable.img_mesh_hero_1796245081520),
                            contentDescription = "Tailscale peer-to-peer mesh diagram",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(150.dp)
                                .clip(MaterialTheme.shapes.medium),
                        )
                        Spacer(Modifier.height(12.dp))
                        Text(
                            text = "Direct WireGuard Mesh Ready",
                            style = MaterialTheme.typography.titleMedium,
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = "Generate a read-only API token in the Tailscale Admin Console under Settings → Keys, or connect directly by 100.x.y.z IP from the Desk tab without an API token.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            is TailnetDiscoveryState.Loading -> Unit

            is TailnetDiscoveryState.Error -> {
                item {
                    WorkstationCard(
                        modifier = Modifier.fillMaxWidth(),
                        borderColor = MaterialTheme.colorScheme.error.copy(alpha = 0.5f),
                    ) {
                        Text(
                            text = "Sync Error",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.error,
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = tailnetState.message,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            is TailnetDiscoveryState.Loaded -> {
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        TailnetFilter.entries.forEach { option ->
                            FilterChip(
                                selected = filter == option,
                                onClick = { filter = option },
                                label = { Text(option.label) },
                            )
                        }
                    }
                }
                val visible = tailnetState.peers.filter { peer ->
                    when (filter) {
                        TailnetFilter.ALL -> true
                        TailnetFilter.ONLINE -> peer.isRecentlyActive
                        TailnetFilter.MOBILE -> peer.os.lowercase() in setOf("android", "ios")
                        TailnetFilter.DESKTOP -> peer.os.lowercase() !in setOf("android", "ios")
                    }
                }
                if (visible.isEmpty()) {
                    item {
                        WorkstationCard(modifier = Modifier.fillMaxWidth()) {
                            Text(
                                text = "No devices match the selected filter.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                } else {
                    items(visible, key = { it.id }) { peer ->
                        Surface(
                            shape = MaterialTheme.shapes.medium,
                            color = MaterialTheme.colorScheme.surface,
                            border = BorderStroke(1.dp, ext.hairlineBorder),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(
                                modifier = Modifier.padding(14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = MaterialTheme.colorScheme.surfaceVariant,
                                    modifier = Modifier.size(44.dp),
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(
                                            imageVector = osIconFor(peer.os),
                                            contentDescription = peer.os,
                                            tint = MaterialTheme.colorScheme.secondary,
                                        )
                                    }
                                }
                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(3.dp),
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        Text(
                                            text = peer.hostname,
                                            style = MaterialTheme.typography.titleMedium,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f, fill = false),
                                        )
                                        StatusPillBadge(
                                            label = if (peer.isRecentlyActive) "Active" else "Idle",
                                            dotColor = if (peer.isRecentlyActive) ext.emerald else ext.textMuted,
                                            containerColor = if (peer.isRecentlyActive) ext.emeraldContainer else MaterialTheme.colorScheme.surfaceVariant,
                                            contentColor = if (peer.isRecentlyActive) ext.onEmeraldContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                    Text(
                                        text = peer.tailscaleIpv4,
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.secondary,
                                    )
                                    if (peer.magicDnsName.isNotBlank()) {
                                        Text(
                                            text = peer.magicDnsName,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = ext.textMuted,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                                IconButton(
                                    onClick = { onBookmarkPeer(peer) },
                                    modifier = Modifier.minimumInteractiveComponentSize(),
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.BookmarkAdd,
                                        contentDescription = "Save to Address Book",
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                IconButton(
                                    onClick = { onConnectPeer(peer) },
                                    modifier = Modifier.minimumInteractiveComponentSize(),
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.PlayArrow,
                                        contentDescription = "Connect to ${peer.hostname}",
                                        tint = MaterialTheme.colorScheme.primary,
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
