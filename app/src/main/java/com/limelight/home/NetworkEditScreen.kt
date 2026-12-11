package com.limelight.home

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.limelight.R
import com.limelight.utils.easytier.EasyTierConfigUiState

/**
 * Edit page for the local network — the Android counterpart of the desktop's config form.
 *
 * Field grouping mirrors `Config.vue` (identity / initial nodes / hostname+MTU / listeners /
 * proxy CIDRs / advanced flags). Everything the desktop exposes that has no Android equivalent is
 * left out on purpose: VPN portal, port forwards, ACL, SOCKS5, exit nodes, mapped listeners,
 * manual routes and the relay whitelist are all core-side features this JNI binding does not
 * configure, so showing them would only produce switches that never take effect.
 *
 * Saving never applies by itself: the caller decides between "save only" (takes effect on the next
 * start) and "save and restart" (stop the tunnel and bring it back up with the new TOML).
 */
@Composable
internal fun NetworkEditScreen(
    initial: EasyTierConfigUiState,
    busy: Boolean,
    statusText: String?,
    onSave: (EasyTierConfigUiState, Boolean) -> Unit,
    onReset: () -> Unit,
    onBack: () -> Unit,
) {
    var hostname by remember { mutableStateOf(initial.hostname) }
    var virtualIp by remember { mutableStateOf(initial.ipv4) }
    var prefix by remember { mutableStateOf(initial.prefixLength.toString()) }
    var networkName by remember { mutableStateOf(initial.networkName) }
    var networkSecret by remember { mutableStateOf(initial.networkSecret) }
    var secretVisible by remember { mutableStateOf(false) }
    var peers by remember { mutableStateOf(initial.peers) }
    var listeners by remember { mutableStateOf(initial.listeners) }
    var proxyCidrs by remember { mutableStateOf(initial.proxyCidrs) }
    var mtu by remember { mutableStateOf(initial.mtu.toString()) }
    var advanced by remember { mutableStateOf(false) }
    var errorRes by remember { mutableStateOf<Int?>(null) }

    // One state per flag: a single remembered copy would need manual invalidation on every write.
    var useSmoltcp by remember { mutableStateOf(initial.useSmoltcp) }
    var latencyFirst by remember { mutableStateOf(initial.latencyFirst) }
    var disableP2p by remember { mutableStateOf(initial.disableP2p) }
    var privateMode by remember { mutableStateOf(initial.privateMode) }
    var disableIpv6 by remember { mutableStateOf(initial.disableIpv6) }
    var enableKcpProxy by remember { mutableStateOf(initial.enableKcpProxy) }
    var disableKcpInput by remember { mutableStateOf(initial.disableKcpInput) }
    var enableQuicProxy by remember { mutableStateOf(initial.enableQuicProxy) }
    var disableQuicInput by remember { mutableStateOf(initial.disableQuicInput) }
    var proxyForwardBySystem by remember { mutableStateOf(initial.proxyForwardBySystem) }
    var disableEncryption by remember { mutableStateOf(initial.disableEncryption) }
    var disableUdpHolePunching by remember { mutableStateOf(initial.disableUdpHolePunching) }
    var disableSymHolePunching by remember { mutableStateOf(initial.disableSymHolePunching) }
    // The four flags the desktop client hard-codes. They are switches rather than constants so
    // that every value in the generated TOML can still be changed from this page.
    var useUdpProtocol by remember { mutableStateOf(initial.defaultProtocol != "tcp") }
    var disableRelayData by remember { mutableStateOf(initial.disableRelayData) }
    var relayAllPeerRpc by remember { mutableStateOf(initial.relayAllPeerRpc) }
    var disableUpnp by remember { mutableStateOf(initial.disableUpnp) }

    fun collect(): EasyTierConfigUiState? {
        val draft = initial.copy(
            hostname = hostname.trim(),
            ipv4 = virtualIp.trim(),
            prefixLength = prefix.trim().toIntOrNull() ?: 0,
            networkName = networkName.trim(),
            networkSecret = networkSecret,
            peers = peers,
            listeners = listeners,
            proxyCidrs = proxyCidrs,
            mtu = mtu.trim().toIntOrNull() ?: 0,
            defaultProtocol = if (useUdpProtocol) "udp" else "tcp",
            useSmoltcp = useSmoltcp,
            latencyFirst = latencyFirst,
            disableP2p = disableP2p,
            privateMode = privateMode,
            disableRelayData = disableRelayData,
            relayAllPeerRpc = relayAllPeerRpc,
            disableUpnp = disableUpnp,
            disableIpv6 = disableIpv6,
            enableKcpProxy = enableKcpProxy,
            disableKcpInput = disableKcpInput,
            enableQuicProxy = enableQuicProxy,
            disableQuicInput = disableQuicInput,
            proxyForwardBySystem = proxyForwardBySystem,
            disableEncryption = disableEncryption,
            disableUdpHolePunching = disableUdpHolePunching,
            disableSymHolePunching = disableSymHolePunching,
        )
        errorRes = when {
            draft.hostname.isEmpty() -> R.string.home_edit_error_device_missing
            draft.hostname.length > 32 -> R.string.home_edit_error_device_too_long
            !IPV4.matches(draft.ipv4) -> R.string.home_edit_error_ip_invalid
            draft.prefixLength !in 8..32 -> R.string.home_edit_error_prefix
            draft.networkName.isEmpty() -> R.string.home_edit_error_name_missing
            draft.networkSecret.isEmpty() -> R.string.home_edit_error_secret_missing
            draft.mtu !in 400..1380 -> R.string.home_edit_error_mtu
            hasInvalidPeerUrl(draft.peers) -> R.string.home_edit_error_peer_url
            else -> null
        }
        return if (errorRes == null) draft else null
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .windowInsetsPadding(WindowInsets.statusBars.only(WindowInsetsSides.Top))
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp)
    ) {
        Spacer(Modifier.height(12.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack, enabled = !busy) {
                Icon(
                    painter = painterResource(R.drawable.ic_home_back),
                    contentDescription = stringResource(R.string.home_edit_back),
                    tint = MaterialTheme.colorScheme.onSurface
                )
            }
            Spacer(Modifier.width(4.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.home_edit_title),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = stringResource(R.string.home_edit_subtitle),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        Spacer(Modifier.height(16.dp))

        SectionCard(title = stringResource(R.string.home_edit_section_identity)) {
            EditField(
                value = virtualIp,
                onValueChange = { virtualIp = it },
                label = stringResource(R.string.home_login_field_ip),
                supporting = stringResource(R.string.home_edit_ip_hint),
                enabled = !busy
            )
            Spacer(Modifier.height(10.dp))
            EditField(
                value = prefix,
                onValueChange = { prefix = it.filter { ch -> ch.isDigit() }.take(2) },
                label = stringResource(R.string.home_edit_field_prefix),
                supporting = stringResource(R.string.home_edit_prefix_hint),
                keyboardType = KeyboardType.Number,
                enabled = !busy
            )
            Spacer(Modifier.height(10.dp))
            EditField(
                value = networkName,
                onValueChange = { networkName = it },
                label = stringResource(R.string.home_login_field_name),
                supporting = stringResource(R.string.home_login_field_name_hint),
                enabled = !busy
            )
            Spacer(Modifier.height(10.dp))
            OutlinedTextField(
                value = networkSecret,
                onValueChange = { networkSecret = it },
                modifier = Modifier.fillMaxWidth(),
                enabled = !busy,
                singleLine = true,
                shape = RoundedCornerShape(16.dp),
                label = { Text(stringResource(R.string.home_login_field_secret)) },
                supportingText = { Text(stringResource(R.string.home_edit_secret_hint)) },
                visualTransformation = if (secretVisible) {
                    VisualTransformation.None
                } else {
                    PasswordVisualTransformation()
                },
                trailingIcon = {
                    TextButton(onClick = { secretVisible = !secretVisible }, enabled = !busy) {
                        Text(
                            text = stringResource(
                                if (secretVisible) {
                                    R.string.home_login_password_hide
                                } else {
                                    R.string.home_login_password_show
                                }
                            ),
                            style = MaterialTheme.typography.labelMedium
                        )
                    }
                },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password)
            )
            Spacer(Modifier.height(10.dp))
            EditField(
                value = hostname,
                onValueChange = { hostname = it },
                label = stringResource(R.string.home_login_field_device),
                supporting = stringResource(R.string.home_edit_hostname_hint),
                enabled = !busy
            )
            Spacer(Modifier.height(10.dp))
            MultiLineField(
                value = peers,
                onValueChange = { peers = it },
                label = stringResource(R.string.home_edit_field_initial_nodes),
                supporting = stringResource(R.string.home_edit_initial_nodes_hint),
                enabled = !busy
            )
        }

        Spacer(Modifier.height(14.dp))
        SectionCard(title = stringResource(R.string.home_edit_section_advanced)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { advanced = !advanced }
                    .padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = if (advanced) {
                        stringResource(R.string.home_edit_advanced_collapse)
                    } else {
                        stringResource(R.string.home_edit_advanced_expand)
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.weight(1f)
                )
            }
            if (advanced) {
                MultiLineField(
                    value = listeners,
                    onValueChange = { listeners = it },
                    label = stringResource(R.string.home_edit_field_listeners),
                    supporting = stringResource(R.string.home_edit_listeners_hint),
                    enabled = !busy
                )
                Spacer(Modifier.height(10.dp))
                MultiLineField(
                    value = proxyCidrs,
                    onValueChange = { proxyCidrs = it },
                    label = stringResource(R.string.home_edit_field_proxy_cidrs),
                    supporting = stringResource(R.string.home_edit_proxy_hint),
                    enabled = !busy
                )
                Spacer(Modifier.height(10.dp))
                EditField(
                    value = mtu,
                    onValueChange = { mtu = it.filter { ch -> ch.isDigit() }.take(4) },
                    label = stringResource(R.string.home_edit_field_mtu),
                    supporting = stringResource(R.string.home_edit_mtu_hint),
                    keyboardType = KeyboardType.Number,
                    enabled = !busy
                )
                Spacer(Modifier.height(6.dp))
                CompactSwitch(R.string.home_edit_flag_udp_protocol, useUdpProtocol, !busy) { useUdpProtocol = it }
                CompactSwitch(R.string.home_edit_flag_smoltcp, useSmoltcp, !busy) { useSmoltcp = it }
                CompactSwitch(R.string.home_edit_flag_latency_first, latencyFirst, !busy) { latencyFirst = it }
                CompactSwitch(R.string.home_edit_flag_disable_p2p, disableP2p, !busy) { disableP2p = it }
                CompactSwitch(R.string.home_edit_flag_private, privateMode, !busy) { privateMode = it }
                CompactSwitch(R.string.home_edit_flag_no_relay_data, disableRelayData, !busy) { disableRelayData = it }
                CompactSwitch(R.string.home_edit_flag_relay_rpc, relayAllPeerRpc, !busy) { relayAllPeerRpc = it }
                CompactSwitch(R.string.home_edit_flag_disable_upnp, disableUpnp, !busy) { disableUpnp = it }
                CompactSwitch(R.string.home_edit_flag_disable_ipv6, disableIpv6, !busy) { disableIpv6 = it }
                CompactSwitch(R.string.home_edit_flag_kcp_proxy, enableKcpProxy, !busy) { enableKcpProxy = it }
                CompactSwitch(R.string.home_edit_flag_kcp_input, disableKcpInput, !busy) { disableKcpInput = it }
                CompactSwitch(R.string.home_edit_flag_quic_proxy, enableQuicProxy, !busy) { enableQuicProxy = it }
                CompactSwitch(R.string.home_edit_flag_quic_input, disableQuicInput, !busy) { disableQuicInput = it }
                CompactSwitch(R.string.home_edit_flag_proxy_forward, proxyForwardBySystem, !busy) { proxyForwardBySystem = it }
                CompactSwitch(R.string.home_edit_flag_encryption, disableEncryption, !busy) { disableEncryption = it }
                CompactSwitch(R.string.home_edit_flag_udp_punch, disableUdpHolePunching, !busy) { disableUdpHolePunching = it }
                CompactSwitch(R.string.home_edit_flag_sym_punch, disableSymHolePunching, !busy) { disableSymHolePunching = it }
            }
        }

        val failure = errorRes
        if (failure != null) {
            Spacer(Modifier.height(12.dp))
            Text(
                text = stringResource(failure),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error
            )
        }
        if (!statusText.isNullOrEmpty()) {
            Spacer(Modifier.height(12.dp))
            Text(
                text = statusText,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        Spacer(Modifier.height(18.dp))
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            OutlinedButton(
                onClick = { collect()?.let { onSave(it, false) } },
                enabled = !busy,
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.weight(1f)
            ) {
                Text(stringResource(R.string.home_edit_save_only))
            }
            Spacer(Modifier.width(12.dp))
            Button(
                onClick = { collect()?.let { onSave(it, true) } },
                enabled = !busy,
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.weight(1f)
            ) {
                Text(stringResource(R.string.home_edit_save_and_restart))
            }
        }

        Spacer(Modifier.height(14.dp))
        OutlinedButton(
            onClick = onReset,
            enabled = !busy,
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier.fillMaxWidth(),
            colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error)
        ) {
            Text(stringResource(R.string.home_edit_reset))
        }

        Spacer(Modifier.height(28.dp))
    }
}

@Composable
private fun EditField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    supporting: String,
    enabled: Boolean,
    keyboardType: KeyboardType = KeyboardType.Text,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = Modifier.fillMaxWidth(),
        enabled = enabled,
        singleLine = true,
        shape = RoundedCornerShape(16.dp),
        label = { Text(label) },
        supportingText = { Text(supporting) },
        keyboardOptions = KeyboardOptions(keyboardType = keyboardType)
    )
}

@Composable
private fun MultiLineField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    supporting: String,
    enabled: Boolean,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        // Grow with the content: a fixed height silently clipped the third listener / peer line,
        // so a value that was actually there looked like it had been dropped.
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 110.dp, max = 200.dp),
        enabled = enabled,
        shape = RoundedCornerShape(16.dp),
        label = { Text(label) },
        supportingText = { Text(supporting, maxLines = 2, overflow = TextOverflow.Ellipsis) },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri)
    )
}

/** `tcp://1.2.3.4:11010` etc. — a bare host would be silently rejected by EasyTier. */
private fun hasInvalidPeerUrl(peers: String): Boolean = peers.lineSequence()
    .map { it.trim() }
    .filter { it.isNotEmpty() }
    .any { !PEER_SCHEME.containsMatchIn(it) }

private val IPV4 = Regex(
    "^((25[0-5]|2[0-4]\\d|1\\d\\d|[1-9]?\\d)\\.){3}(25[0-5]|2[0-4]\\d|1\\d\\d|[1-9]?\\d)$"
)
private val PEER_SCHEME = Regex("^[A-Za-z][A-Za-z0-9+.\\-]*://")

/** Label on the left, switch on the right — the same row shape the EasyTier panel uses. */
@Composable
private fun CompactSwitch(labelRes: Int, checked: Boolean, enabled: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = stringResource(labelRes),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f)
        )
        Switch(checked = checked, onCheckedChange = onChange, enabled = enabled)
    }
}
