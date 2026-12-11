package com.limelight.home

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.limelight.R

/**
 * Every node of the mesh that is not a public server, this device included.
 *
 * The devices tab answers "what can I control"; this page answers "who is in the network". The
 * difference is the self row plus the connection details of this device. Offline nodes restored
 * from the roster are listed here as well, which makes this the page that still works before the
 * tunnel comes up.
 */
@Composable
internal fun AllDevicesScreen(
    snapshot: NetworkSnapshot?,
    devices: List<PeerDevice>,
    onOpenPeer: (PeerDevice) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val unknown = stringResource(R.string.home_shell_network_unknown)
    val context = LocalContext.current
    // The mesh values are authoritative once it is up; before that the sign-in form still knows the
    // node address and network name, so the card is never empty.
    val draft = remember(context) { LoginSession.draft(context) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .windowInsetsPadding(WindowInsets.statusBars.only(WindowInsetsSides.Top))
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp)
    ) {
        Spacer(Modifier.height(12.dp))

        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) {
                Icon(
                    painter = painterResource(R.drawable.ic_home_back),
                    contentDescription = stringResource(R.string.home_device_detail_back),
                    tint = MaterialTheme.colorScheme.onSurface
                )
            }
            Spacer(Modifier.width(4.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.home_devices_all_title),
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = stringResource(R.string.home_devices_all_subtitle, devices.size + 1),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        Spacer(Modifier.height(20.dp))

        SectionCard(title = stringResource(R.string.home_devices_info_title)) {
            InfoRow(
                label = stringResource(R.string.home_devices_info_mode),
                value = stringResource(R.string.home_devices_info_mode_direct)
            )
            RowDivider()
            InfoRow(
                label = stringResource(R.string.home_devices_info_node),
                value = draft.node.ifBlank { unknown }
            )
            RowDivider()
            InfoRow(
                label = stringResource(R.string.home_shell_network_label_network),
                value = draft.networkName.ifBlank { unknown }
            )
            RowDivider()
            InfoRow(
                label = stringResource(R.string.home_devices_info_self_ip),
                // Plain address, no CIDR suffix: the prefix is a property of the network, not of
                // this device, and the card is about the device.
                value = snapshot?.virtualIp ?: draft.virtualIp.ifBlank { unknown }
            )
        }

        Spacer(Modifier.height(18.dp))

        SelfCard(
            hostname = snapshot?.hostname ?: unknown,
            virtualIp = snapshot?.virtualIp ?: draft.virtualIp.ifBlank { unknown }
        )

        if (devices.isEmpty()) {
            Spacer(Modifier.height(14.dp))
            Text(
                text = stringResource(R.string.home_devices_all_empty),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth()
            )
        } else {
            devices.forEach { peer ->
                Spacer(Modifier.height(10.dp))
                PeerCard(peer = peer, onClick = { onOpenPeer(peer) })
            }
        }

        Spacer(Modifier.height(24.dp))
    }
}

/**
 * The local node. Visually a peer card with a "this device" badge, but not clickable: the detail
 * page describes a *remote* host, and offering it for the device you are holding is misleading.
 *
 * Nothing is shown on the right: route, protocol and latency describe a path and the local node
 * has none, and the NAT type is the phone's own outbound mapping — a diagnostic about this handset,
 * not something to compare with other devices in the list.
 */
@Composable
private fun SelfCard(hostname: String, virtualIp: String) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant
        )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.surface),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_home_phone),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(22.dp)
                )
            }
            Spacer(Modifier.width(14.dp))
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = hostname,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    Spacer(Modifier.width(8.dp))
                    Badge(text = stringResource(R.string.home_devices_self_badge))
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    text = virtualIp,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun Badge(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(MaterialTheme.colorScheme.primaryContainer)
            .padding(horizontal = 8.dp, vertical = 2.dp)
    )
}
