package com.limelight.home

import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.limelight.R
import kotlinx.coroutines.launch

/**
 * Detail page for one node of the virtual network, opened by tapping a card in the device list.
 *
 * Modelled on `easy-remote-client/src/pages/device/[id].vue`: a header with the device name, its
 * online/offline badge and the one-line link summary, then two information blocks (identity, link)
 * and the actions.
 *
 * The actions are the interesting part. Nothing here re-implements GameStream: [HostClient] adds
 * the peer to Moonlight's host database by its tunnel IP (which also proves a Sunshine server is
 * listening there), runs the normal pairing handshake and then launches the desktop app through
 * [com.limelight.utils.ServerHelper]. A row restored from the roster has no route at all, so its
 * actions are disabled instead of failing later.
 */
@Composable
internal fun DeviceDetailScreen(
    peer: PeerDevice,
    hostClient: HostClient,
    onBack: () -> Unit,
    onDeleted: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val unknown = stringResource(R.string.home_shell_network_unknown)
    val scope = rememberCoroutineScope()

    // The two actions run inside a coroutine, where `stringResource` is not callable, so every
    // message they can produce is resolved during composition and closed over as a plain String.
    val unreachableText = stringResource(R.string.home_device_detail_unreachable)
    val pairOkText = stringResource(R.string.home_device_detail_pair_ok)
    val pairAlreadyText = stringResource(R.string.home_device_detail_pair_already)
    val pairBusyText = stringResource(R.string.home_device_detail_pair_in_progress)
    val pairCredsText = stringResource(R.string.home_device_detail_pair_creds_rejected)
    val pairNoPendingText = stringResource(R.string.home_device_detail_pair_no_pending)
    val pairPinText = stringResource(R.string.home_device_detail_pair_pin_rejected)
    val pairTimeoutText = stringResource(R.string.home_device_detail_pair_timeout)
    val pairFailedText = stringResource(R.string.home_device_detail_pair_failed)
    val streamNotPairedText = stringResource(R.string.home_device_detail_stream_not_paired)
    val deleteFailedText = stringResource(R.string.home_device_detail_delete_failed)

    var busy by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    var confirmingDelete by remember { mutableStateOf(false) }
    var pin by remember { mutableStateOf<String?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    var failed by remember { mutableStateOf(false) }

    // Both actions start the same way: resolve the peer into a host record. Sharing the helper
    // keeps the two buttons from drifting apart.
    val withHost: (suspend (com.limelight.nvstream.http.ComputerDetails) -> Unit) -> Unit =
        { action ->
            if (!busy && peer.online) {
                busy = true
                message = null
                failed = false
                scope.launch {
                    try {
                        val host = hostClient.resolve(peer)
                        if (host == null) {
                            failed = true
                            message = unreachableText
                        } else {
                            action(host)
                        }
                    } finally {
                        busy = false
                    }
                }
            }
        }

    val pair: () -> Unit = {
        withHost { host ->
            val outcome = hostClient.pair(host) { value -> pin = value }
            pin = null
            when (outcome) {
                PairOutcome.Success -> message = pairOkText
                PairOutcome.AlreadyPaired -> message = pairAlreadyText
                PairOutcome.InProgress -> {
                    failed = true
                    message = pairBusyText
                }

                // Each failure names the step that failed, so the message points at a specific
                // thing to check on the PC instead of a generic "pairing failed".
                PairOutcome.CredsRejected -> {
                    failed = true
                    message = pairCredsText
                }

                PairOutcome.NoPendingRequest -> {
                    failed = true
                    message = pairNoPendingText
                }

                PairOutcome.PinRejected -> {
                    failed = true
                    message = pairPinText
                }

                PairOutcome.Timeout -> {
                    failed = true
                    message = pairTimeoutText
                }

                is PairOutcome.Failed -> {
                    failed = true
                    message = outcome.reason?.takeIf { it.isNotBlank() } ?: pairFailedText
                }
            }
        }
    }

    val stream: () -> Unit = {
        withHost { host ->
            if (hostClient.openDesktop(host)) {
                message = null
            } else {
                failed = true
                message = streamNotPairedText
            }
        }
    }

    val delete: () -> Unit = {
        if (!deleting) {
            confirmingDelete = false
            deleting = true
            message = null
            failed = false
            scope.launch {
                val ok = hostClient.forget(peer)
                deleting = false
                if (ok) {
                    onDeleted()
                } else {
                    failed = true
                    message = deleteFailedText
                }
            }
        }
    }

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
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = peer.hostname,
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    Spacer(Modifier.width(8.dp))
                    StatusBadge(online = peer.online)
                }
            }
            Spacer(Modifier.width(12.dp))
            DeviceAvatar(peer, size = 52.dp, glyphSize = 26.dp)
        }

        Spacer(Modifier.height(20.dp))

        SectionCard(title = stringResource(R.string.home_device_detail_section_device)) {
            InfoRow(
                label = stringResource(R.string.home_device_detail_label_name),
                value = peer.hostname
            )
            RowDivider()
            InfoRow(
                label = stringResource(R.string.home_shell_network_label_virtual_ip),
                value = peer.virtualIp ?: unknown
            )
            RowDivider()
            InfoRow(
                label = stringResource(R.string.home_device_detail_label_platform),
                value = stringResource(
                    if (peer.kind == PeerKind.PHONE) {
                        R.string.home_device_detail_platform_phone
                    } else {
                        R.string.home_device_detail_platform_pc
                    }
                )
            )
            RowDivider()
            InfoRow(
                label = stringResource(R.string.home_device_detail_label_version),
                value = peer.version ?: unknown
            )
            RowDivider()
            InfoRow(
                label = stringResource(R.string.home_device_detail_label_peer_id),
                // A roster row has no peer id: it is assigned when the node joins the mesh.
                value = if (peer.peerId >= 0) peer.peerId.toString() else unknown
            )
        }

        Spacer(Modifier.height(18.dp))

        SectionCard(title = stringResource(R.string.home_device_detail_section_link)) {
            InfoRow(
                label = stringResource(R.string.home_device_detail_label_route),
                // EasyTier's own value, not a translation: p2p / relay(N).
                value = peer.routeLabel ?: unknown
            )
            RowDivider()
            InfoRow(
                label = stringResource(R.string.home_device_detail_label_protocol),
                value = peer.protocol ?: unknown
            )
            RowDivider()
            InfoRow(
                label = stringResource(R.string.home_device_detail_label_latency),
                value = formatLatencyValue(peer.latencyMs)
                    ?.let { stringResource(R.string.home_devices_latency, it) }
                    ?: unknown
            )
        }

        Spacer(Modifier.height(22.dp))

        Row(modifier = Modifier.fillMaxWidth()) {
            Button(
                onClick = pair,
                enabled = !busy && !deleting && peer.online,
                modifier = Modifier.weight(1f)
            ) {
                Text(stringResource(R.string.home_device_detail_action_pair))
            }
            Spacer(Modifier.width(12.dp))
            OutlinedButton(
                onClick = stream,
                enabled = !busy && !deleting && peer.online,
                modifier = Modifier.weight(1f)
            ) {
                Text(stringResource(R.string.home_device_detail_action_stream))
            }
        }

        Spacer(Modifier.height(10.dp))

        OutlinedButton(
            onClick = { confirmingDelete = true },
            enabled = !busy && !deleting,
            colors = ButtonDefaults.outlinedButtonColors(
                contentColor = MaterialTheme.colorScheme.error
            ),
            modifier = Modifier.fillMaxWidth()
        ) {
            if (deleting) {
                CircularProgressIndicator(
                    modifier = Modifier.width(16.dp).height(16.dp),
                    strokeWidth = 2.dp,
                    color = MaterialTheme.colorScheme.error
                )
                Spacer(Modifier.width(8.dp))
            }
            Text(stringResource(R.string.home_device_detail_delete))
        }

        Spacer(Modifier.height(12.dp))

        Row(verticalAlignment = Alignment.CenterVertically) {
            if (busy) {
                CircularProgressIndicator(
                    modifier = Modifier.width(16.dp).height(16.dp),
                    strokeWidth = 2.dp,
                    color = MaterialTheme.colorScheme.primary
                )
                Spacer(Modifier.width(8.dp))
            }
            Text(
                text = message ?: when {
                    !peer.online -> stringResource(R.string.home_device_detail_offline_hint)
                    else -> stringResource(R.string.home_device_detail_hint)
                },
                style = MaterialTheme.typography.bodySmall,
                color = if (failed) {
                    MaterialTheme.colorScheme.error
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                textAlign = TextAlign.Start
            )
        }

        Spacer(Modifier.height(24.dp))
    }

    val currentPin = pin
    if (currentPin != null) {
        // Sunshine asks the user to retype this PIN in its own UI; there is no way to approve it
        // from the client, so the dialog is informational until the handshake returns.
        AlertDialog(
            onDismissRequest = { pin = null },
            title = { Text(stringResource(R.string.home_device_detail_pin_title)) },
            text = {
                Column {
                    Text(
                        text = currentPin,
                        style = MaterialTheme.typography.displaySmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.fillMaxWidth(),
                        textAlign = TextAlign.Center
                    )
                    Spacer(Modifier.height(12.dp))
                    Text(
                        text = stringResource(R.string.home_device_detail_pin_body),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { pin = null }) {
                    Text(stringResource(R.string.home_device_detail_pin_hide))
                }
            }
        )
    }

    if (confirmingDelete) {
        AlertDialog(
            onDismissRequest = { confirmingDelete = false },
            title = { Text(stringResource(R.string.home_device_detail_delete_title)) },
            text = { Text(stringResource(R.string.home_device_detail_delete_body)) },
            confirmButton = {
                TextButton(onClick = delete) {
                    Text(
                        text = stringResource(R.string.home_device_detail_delete_confirm),
                        color = MaterialTheme.colorScheme.error
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmingDelete = false }) {
                    Text(stringResource(R.string.home_device_detail_delete_cancel))
                }
            }
        )
    }
}

/** Online / offline pill, matching the tags the desktop client puts next to the device name. */
@Composable
private fun StatusBadge(online: Boolean) {
    val color = if (online) {
        OnlineIndicator
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }
    Text(
        text = stringResource(
            if (online) R.string.home_devices_online else R.string.home_devices_offline
        ),
        style = MaterialTheme.typography.labelSmall,
        color = color,
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(color.copy(alpha = 0.12f))
            .padding(horizontal = 8.dp, vertical = 2.dp)
    )
}
