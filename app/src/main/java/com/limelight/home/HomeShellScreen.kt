package com.limelight.home

import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.easytier.jni.EasyTierVpnService
import com.limelight.R
import com.limelight.preferences.StreamSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Green used for "this node is reachable".
 *
 * Deliberately a fixed colour instead of `colorScheme.primary`: the app's primary is the warm
 * Moonlight accent, which turns the status dot into what looks like a warning light.
 */
internal val OnlineIndicator = Color(0xFF34C759)

/**
 * The reworked home screen.
 *
 * [onSignOut] is the "switch network" action: the host activity stops the tunnel asynchronously and
 * reopens the sign-in form, so it arrives here as `signingOut` while the teardown is in flight.
 * [hostClient] is handed to the detail page, which is the only place that talks to Moonlight's
 * host database.
 */
@Composable
internal fun HomeShellScreen(
    hostClient: HostClient,
    signingOut: Boolean,
    onSignOut: () -> Unit,
) {
    var selectedIndex by rememberSaveable { mutableIntStateOf(0) }
    // The virtual IP is the identity used across restarts (peer ids change, offline rows have none).
    var selectedKey by rememberSaveable { mutableStateOf<String?>(null) }
    var allDevices by rememberSaveable { mutableStateOf(false) }

    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    // Both properties are Compose state on the service side: EasyTierManager republishes
    // latestNetworkInfoJson every ~3 s, so the list redraws itself without polling here. When the
    // tunnel is down both are null and only the cached roster remains.
    val manager = EasyTierVpnService.manager
    val json = manager?.latestNetworkInfoJson
    val snapshot = remember(json) { NetworkSnapshotParser.parse(json) }

    // Devices seen in previous sessions. Loaded once so the screen has content before the mesh
    // answers, then rewritten every time a snapshot confirms someone is online.
    var roster by remember { mutableStateOf<List<CachedDevice>>(emptyList()) }
    var rosterLoaded by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        val loaded = withContext(Dispatchers.IO) { DeviceRegistry.load(context) }
        // A snapshot may have landed first (it starts the tunnel on entry); never overwrite it with
        // the stale disk copy.
        if (!rosterLoaded && roster.isEmpty()) {
            roster = loaded
        }
        rosterLoaded = true
    }
    LaunchedEffect(json) {
        val fresh = snapshot ?: return@LaunchedEffect
        roster = withContext(Dispatchers.IO) { DeviceRegistry.record(context, fresh.peers) }
    }

    val rows = remember(snapshot, roster) {
        DeviceRegistry.merge(
            online = snapshot?.peers.orEmpty(),
            roster = roster,
            selfIp = snapshot?.virtualIp
        )
    }

    // A row can disappear while its detail page is open (deleted, or the roster was cleared).
    val openPeer = selectedKey?.let { key -> rows.firstOrNull { it.key == key } }

    // The detail page and the all-devices list are states of this activity, not activities of their
    // own, so without this the system back button would finish the whole app from a sub-page.
    // Dialogs opened inside the detail page register their own handler later, so they win first.
    BackHandler(enabled = openPeer != null || allDevices) {
        when {
            openPeer != null -> selectedKey = null
            allDevices -> allDevices = false
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        Box(modifier = Modifier.weight(1f)) {
            when {
                openPeer != null -> DeviceDetailScreen(
                    peer = openPeer,
                    hostClient = hostClient,
                    onBack = { selectedKey = null },
                    onDeleted = {
                        val ip = openPeer.virtualIp
                        selectedKey = null
                        if (ip != null) {
                            scope.launch {
                                roster = withContext(Dispatchers.IO) {
                                    DeviceRegistry.remove(context, ip)
                                }
                            }
                        }
                    }
                )

                allDevices -> AllDevicesScreen(
                    snapshot = snapshot,
                    devices = rows,
                    onOpenPeer = { selectedKey = it.key },
                    onBack = { allDevices = false }
                )

                selectedIndex == 0 -> DevicesTab(
                    snapshot = snapshot,
                    devices = rows,
                    signingOut = signingOut,
                    onOpenPeer = { selectedKey = it.key },
                    onOpenAll = { allDevices = true },
                    onSignOut = onSignOut,
                    onOpenNetwork = { selectedIndex = 1 }
                )

                else -> NetworkDebugTab()
            }
        }
        HomeBottomBar(
            selectedIndex = selectedIndex,
            onSelect = {
                selectedIndex = it
                selectedKey = null
                allDevices = false
            },
            onOpenSettings = {
                // The classic settings screen is a plain PreferenceActivity (`StreamSettings`), the
                // very page PcView's top-left wheel opens. It cannot be embedded as a tab body, so
                // this entry launches it and keeps the current tab selected underneath — backing out
                // of settings returns to whatever list the user was on.
                context.startActivity(Intent(context, StreamSettings::class.java))
            }
        )
    }
}

// ---------------------------------------------------------------- devices tab

@Composable
private fun DevicesTab(
    snapshot: NetworkSnapshot?,
    devices: List<PeerDevice>,
    signingOut: Boolean,
    onOpenPeer: (PeerDevice) -> Unit,
    onOpenAll: () -> Unit,
    onSignOut: () -> Unit,
    onOpenNetwork: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val onlineCount = devices.count { it.online }
    val offlineCount = devices.size - onlineCount
    val subtitle = when {
        snapshot == null && devices.isNotEmpty() ->
            stringResource(R.string.home_devices_cached_hint)

        snapshot == null -> stringResource(R.string.home_shell_devices_subtitle)
        offlineCount > 0 ->
            stringResource(R.string.home_devices_count_both, onlineCount, offlineCount)

        else -> stringResource(R.string.home_devices_online_count, onlineCount)
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .windowInsetsPadding(WindowInsets.statusBars.only(WindowInsetsSides.Top))
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp)
    ) {
        Spacer(Modifier.height(24.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                TabHeader(
                    title = stringResource(R.string.home_shell_devices_title),
                    subtitle = subtitle
                )
            }
            TextButton(onClick = onOpenAll, enabled = !signingOut) {
                Text(
                    text = stringResource(R.string.home_shell_devices_all),
                    style = MaterialTheme.typography.labelLarge
                )
            }
            TextButton(onClick = onSignOut, enabled = !signingOut) {
                Text(
                    text = stringResource(
                        if (signingOut) {
                            R.string.home_shell_devices_switching
                        } else {
                            R.string.home_shell_devices_sign_out
                        }
                    ),
                    style = MaterialTheme.typography.labelLarge
                )
            }
        }

        Spacer(Modifier.height(24.dp))

        when {
            // Nothing is running and nothing was ever cached: the only useful action is the tunnel.
            snapshot == null && devices.isEmpty() -> NotRunningCard(onOpenNetwork = onOpenNetwork)

            devices.isEmpty() -> EmptyDevicesCard()

            else -> {
                if (snapshot == null) {
                    CachedHintRow(onOpenNetwork = onOpenNetwork)
                    Spacer(Modifier.height(10.dp))
                }
                devices.forEachIndexed { index, peer ->
                    if (index > 0) {
                        Spacer(Modifier.height(10.dp))
                    }
                    PeerCard(peer = peer, onClick = { onOpenPeer(peer) })
                }
            }
        }

        Spacer(Modifier.height(24.dp))
    }
}

/**
 * One row of the peer list: hostname + virtual IP on the left, link quality on the right.
 *
 * The right column shows EasyTier's own route value (`p2p` / `relay(N)`) and the latency that
 * belongs to it. Rows restored from the roster are drawn dimmed and marked offline — with no
 * second line at all, because there is no link state to report and a "last seen" clock would be
 * stale the moment it is drawn.
 */
@Composable
internal fun PeerCard(peer: PeerDevice, onClick: () -> Unit) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface,
            // Offline rows stay readable but recede: they are memory, not current state.
            contentColor = if (peer.online) {
                MaterialTheme.colorScheme.onSurface
            } else {
                MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f)
            }
        )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            DeviceAvatar(peer)
            Spacer(Modifier.width(14.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = peer.hostname,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = if (peer.online) {
                        MaterialTheme.colorScheme.onSurface
                    } else {
                        MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f)
                    },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = peer.virtualIp ?: stringResource(R.string.home_shell_network_unknown),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Spacer(Modifier.width(12.dp))
            // The relay hop name and "relay(N)" can be long; capping the column keeps the device
            // name readable instead of letting the annotation squeeze it to "DESKTOP-QIR…".
            Column(
                horizontalAlignment = Alignment.End,
                modifier = Modifier.widthIn(max = 148.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(7.dp)
                            .clip(CircleShape)
                            .background(
                                if (peer.online) {
                                    OnlineIndicator
                                } else {
                                    MaterialTheme.colorScheme.outline
                                }
                            )
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = if (peer.online) {
                            peer.routeLabel ?: stringResource(R.string.home_shell_network_unknown)
                        } else {
                            stringResource(R.string.home_devices_offline)
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                // An offline row carries no time any more: "3 分钟前" reads as a live countdown
                // that the screen never refreshes, so the row just says 离线.
                val detail = when {
                    !peer.online -> null

                    peer.latencyMs != null -> formatLatencyValue(peer.latencyMs)
                        ?.let { stringResource(R.string.home_devices_latency, it) }

                    peer.nextHopHostname != null ->
                        stringResource(R.string.home_devices_via, peer.nextHopHostname)

                    else -> null
                }
                if (detail != null) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = detail,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

/** Shown above a list that came entirely from the roster: the tunnel is not up yet. */
@Composable
private fun CachedHintRow(onOpenNetwork: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = stringResource(R.string.home_devices_cached_banner),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f)
        )
        TextButton(onClick = onOpenNetwork) {
            Text(
                text = stringResource(R.string.home_devices_not_running_action),
                style = MaterialTheme.typography.labelMedium
            )
        }
    }
}

/**
 * Circular glyph for a peer: a monitor for PCs, a phone for nodes on the Android binding.
 *
 * Shared with the detail page so the same device keeps its identity when opened.
 */
@Composable
internal fun DeviceAvatar(peer: PeerDevice, size: Dp = 44.dp, glyphSize: Dp = 22.dp) {
    Box(
        modifier = Modifier
            .size(size)
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.primaryContainer),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            painter = painterResource(
                if (peer.kind == PeerKind.PHONE) {
                    R.drawable.ic_home_phone
                } else {
                    R.drawable.ic_home_devices
                }
            ),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(glyphSize)
        )
    }
}

/** Shown when no tunnel is running: the peer list needs the native instance to answer. */
@Composable
private fun NotRunningCard(onOpenNetwork: () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp, vertical = 28.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = stringResource(R.string.home_devices_not_running_title),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface
            )
            Spacer(Modifier.height(8.dp))
            Text(
                text = stringResource(R.string.home_devices_not_running_body),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
            Spacer(Modifier.height(20.dp))
            Button(onClick = onOpenNetwork) {
                Text(stringResource(R.string.home_devices_not_running_action))
            }
        }
    }
}

@Composable
private fun EmptyDevicesCard() {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp, vertical = 32.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Box(
                modifier = Modifier
                    .size(72.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.surface),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_home_devices),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(34.dp)
                )
            }
            Spacer(Modifier.height(18.dp))
            Text(
                text = stringResource(R.string.home_shell_devices_empty_title),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface
            )
            Spacer(Modifier.height(8.dp))
            Text(
                text = stringResource(R.string.home_shell_devices_empty_body),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
            Spacer(Modifier.height(22.dp))
            Button(onClick = { /* placeholder: pick a device to pair */ }) {
                Text(stringResource(R.string.home_shell_devices_add))
            }
        }
    }
}

// ---------------------------------------------------------------- network tab

@Composable
private fun NetworkDebugTab(modifier: Modifier = Modifier) {
    val unknown = stringResource(R.string.home_shell_network_unknown)

    Column(
        modifier = modifier
            .fillMaxSize()
            .windowInsetsPadding(WindowInsets.statusBars.only(WindowInsetsSides.Top))
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp)
    ) {
        Spacer(Modifier.height(24.dp))
        TabHeader(
            title = stringResource(R.string.home_shell_network_title),
            subtitle = stringResource(R.string.home_shell_network_subtitle)
        )
        Spacer(Modifier.height(24.dp))

        // Connection state — placeholder for the EasyTier instance state.
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(24.dp),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceVariant
            )
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 18.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(10.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.outline)
                    )
                    Spacer(Modifier.width(10.dp))
                    Text(
                        text = stringResource(R.string.home_shell_network_status_disconnected),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = { /* placeholder: open EasyTier config */ }) {
                        Text(stringResource(R.string.home_shell_network_configure))
                    }
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    text = stringResource(R.string.home_shell_network_status_body),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        Spacer(Modifier.height(14.dp))
        SectionCard(title = stringResource(R.string.home_shell_network_section_local)) {
            InfoRow(stringResource(R.string.home_shell_network_label_virtual_ip), unknown)
            RowDivider()
            InfoRow(stringResource(R.string.home_shell_network_label_network), unknown)
            RowDivider()
            InfoRow(stringResource(R.string.home_shell_network_label_mtu), unknown)
        }

        Spacer(Modifier.height(14.dp))
        SectionCard(title = stringResource(R.string.home_shell_network_section_diagnostics)) {
            InfoRow(stringResource(R.string.home_shell_network_label_nat), unknown)
            RowDivider()
            InfoRow(stringResource(R.string.home_shell_network_label_punch), unknown)
            RowDivider()
            InfoRow(stringResource(R.string.home_shell_network_label_relay), unknown)
        }

        Spacer(Modifier.height(24.dp))
    }
}

// ---------------------------------------------------------------- shared bits

@Composable
private fun TabHeader(title: String, subtitle: String) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = title,
            style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = subtitle,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
internal fun SectionCard(title: String, content: @Composable ColumnScope.() -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 18.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.primary
            )
            Spacer(Modifier.height(10.dp))
            content()
        }
    }
}

@Composable
internal fun InfoRow(label: String, value: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f)
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurface,
            textAlign = TextAlign.End,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
    }
}

@Composable
internal fun RowDivider() {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(1.dp)
            .background(MaterialTheme.colorScheme.outlineVariant)
    )
}

@Composable
private fun HomeBottomBar(
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    onOpenSettings: () -> Unit,
) {
    val itemColors = NavigationBarItemDefaults.colors(
        selectedIconColor = MaterialTheme.colorScheme.primary,
        selectedTextColor = MaterialTheme.colorScheme.primary,
        indicatorColor = MaterialTheme.colorScheme.primaryContainer,
        unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
        unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant
    )

    NavigationBar(
        containerColor = MaterialTheme.colorScheme.surface,
        tonalElevation = 0.dp
    ) {
        NavigationBarItem(
            selected = selectedIndex == 0,
            onClick = { onSelect(0) },
            icon = {
                Icon(
                    painter = painterResource(R.drawable.ic_home_devices),
                    contentDescription = null,
                    modifier = Modifier.size(24.dp)
                )
            },
            label = { Text(stringResource(R.string.home_shell_tab_devices)) },
            colors = itemColors
        )
        NavigationBarItem(
            selected = selectedIndex == 1,
            onClick = { onSelect(1) },
            icon = {
                Icon(
                    painter = painterResource(R.drawable.ic_network_control),
                    contentDescription = null,
                    modifier = Modifier.size(24.dp)
                )
            },
            label = { Text(stringResource(R.string.home_shell_tab_network)) },
            colors = itemColors
        )
        // Not a tab: it is an action that leaves this activity. `selected` stays false so it never
        // looks like the current page, and the index does not move, so coming back from the
        // settings screen lands on the same list.
        NavigationBarItem(
            selected = false,
            onClick = onOpenSettings,
            icon = {
                Icon(
                    painter = painterResource(R.drawable.ic_home_settings),
                    contentDescription = null,
                    modifier = Modifier.size(24.dp)
                )
            },
            label = { Text(stringResource(R.string.home_shell_tab_settings)) },
            colors = itemColors
        )
    }
}
