package com.limelight.utils.easytier

import com.limelight.nvstream.http.ComputerDetails
import com.limelight.nvstream.http.RouteEndpoint
import com.limelight.nvstream.http.RouteSource
import org.bouncycastle.util.encoders.Base64
import org.json.JSONArray
import org.json.JSONObject

/** A numeric match alone must preserve an explicitly configured manual route. */
internal fun ComputerDetails.isTemporaryDirectEndpoint(endpoint: RouteEndpoint): Boolean =
    LanDirectConfig.isDirectLoopback(endpoint.host) &&
        RouteEndpoint.fromLegacy(manualAddress) != endpoint &&
        savedRoutes.none { it.endpoint == endpoint && RouteSource.MANUAL in it.sources }

/**
 * Builds the no-TUN EasyTier configuration a locally enrolled Sunshine host needs.
 *
 * The instance starts with a single forward — the discovery service on [DISCOVERY_PORT] — because
 * Sunshine's GameStream ports are only known once the tunnel can answer that service. The remaining
 * forwards are appended at runtime through `patchPortForwards`, which keeps the tunnels (and the
 * hole punching that built them) alive; see [forwardsJson].
 */
internal object LanDirectConfig {
    /** First loopback address handed out; kept as the default for tests and legacy records. */
    const val LOOPBACK = "127.0.0.3"
    private const val LOOPBACK_PREFIX = "127.0.0."
    private const val FIRST_OCTET = 3
    private const val LAST_OCTET = 254

    /** GameStream HTTPS port, relative to the GameStream HTTP port. */
    const val HTTPS_OFFSET = -5

    /**
     * GameStream HTTP port, relative to the Web UI port.
     *
     * The Web UI port — reported verbatim by the discovery service — is the base this class
     * works from: it is the only port we ever receive as a fact, so nothing derives +1 from a
     * computed HTTP port.
     */
    const val HTTP_OFFSET = -1

    /** Fixed port of `easy-remote-svc`'s discovery listener (must match the desktop side). */
    const val DISCOVERY_PORT = 12011

    private val instancePattern = Regex("vplus-lan-[a-f0-9-]{36}")

    /**
     * Sunshine ports, relative to the Web UI port that discovery reports. Zero is the Web UI
     * itself; every other entry is a fixed offset from it.
     *
     * The Web UI port is not optional: `GET/POST /api/pin` (PIN pairing) and `/api/qr-pair`
     * (foundation preset PIN) both run there, so a host without it can only be paired by hand.
     */
    private val forwardOffsets = listOf(
        "tcp" to listOf(-6, -1, 0, 20),         // HTTPS, HTTP, Web UI, RTSP
        "udp" to listOf(8, 9, 10, 11),          // video, control, audio, mic
    )

    /** True for the `127.0.0.3`–`127.0.0.254` addresses this app hands out to enrolled hosts. */
    fun isDirectLoopback(host: String?): Boolean {
        if (host == null || !host.startsWith(LOOPBACK_PREFIX)) return false
        val octet = host.removePrefix(LOOPBACK_PREFIX).toIntOrNull() ?: return false
        return octet in FIRST_OCTET..LAST_OCTET
    }

    fun trustedHostsFile(hostPublicKey: String, nowUnixSeconds: Long): String {
        val hostKey = Base64.decode(hostPublicKey)
        require(hostKey.size == 32 && LanEnrollmentProof.isUsablePublicKey(hostKey))
        val entry = JSONObject().put("pubkey", hostPublicKey).put("groups", JSONArray())
            .put("allow_relay", false).put("allowed_proxy_cidrs", JSONArray())
            .put("reusable", true).put("expiry_unix", 4102444800L).put("created_at_unix", nowUnixSeconds)
        return JSONObject().put(LanEnrollmentProof.encodeHex(hostKey), entry).toString(2)
    }

    /**
     * Everything except the GameStream forwards: identity, peer list, flags and the discovery
     * forward. [bindAddress] is the host's own loopback lease (`127.0.0.X`).
     */
    fun renderBootstrap(
        instance: String,
        enrollment: LanEnrollmentRecord,
        privateKey: ByteArray,
        trustedHostsFile: String,
        bindAddress: String,
    ): String {
        require(instancePattern.matches(instance))
        require(privateKey.size == 32 && privateKey.any { it != 0.toByte() })
        require(trustedHostsFile.isNotBlank())
        require(isDirectLoopback(bindAddress)) { "Invalid loopback lease: $bindAddress" }
        val host = LanEnrollmentProof.decodeHex(enrollment.hostPublicKeyHex)
        val client = LanEnrollmentProof.decodeHex(enrollment.clientPublicKeyHex)
        require(host.any { it != 0.toByte() } && client.any { it != 0.toByte() })
        return buildString {
            fun field(key: String, value: String) {
                require(value.none { it.code < 0x20 || it.code == 0x7f })
                appendLine("$key = ${EasyTierTomlCodec.tomlQuoted(value)}")
            }
            field("instance_name", instance)
            field("hostname", "VPlus")
            field("ipv4", "${enrollment.clientVirtualIpv4}/24")
            field("credential_file", trustedHostsFile)
            appendLine("dhcp = false")
            appendLine("listeners = [\"udp://0.0.0.0:0\", \"tcp://0.0.0.0:0\"]")
            appendLine("[network_identity]")
            field("network_name", enrollment.networkName)
            appendLine("[secure_mode]")
            appendLine("enabled = true")
            field("local_private_key", Base64.toBase64String(privateKey))
            field("local_public_key", Base64.toBase64String(client))
            // This is a discovery peer. The host key is checked by the
            // secured data connection, not by the peer's discovery address.
            for (peer in listOf(enrollment.discoveryPeer) + enrollment.discoveryBackupPeers) {
                appendLine("[[peer]]")
                field("uri", peer)
            }
            // Bootstrap forward: whatever Sunshine's real ports are, discovery answers here, and the
            // answer decides which GameStream forwards get patched in next.
            appendLine("[[port_forward]]")
            field("proto", "tcp")
            field("bind_addr", "$bindAddress:$DISCOVERY_PORT")
            field("dst_addr", "${enrollment.hostVirtualIpv4}:$DISCOVERY_PORT")
            appendLine("[flags]")
            appendLine("no_tun = true")
            appendLine("p2p_only = true")
            appendLine("enable_encryption = true")
            appendLine("disable_relay_data = true")
            appendLine("bind_device = false")
            appendLine("disable_upnp = true")
            appendLine("latency_first = false")
            // Allow IPv6 peer transports alongside IPv4. The enrolled overlay stays IPv4.
            appendLine("enable_ipv6 = true")
            appendLine("enable_exit_node = false")
            appendLine("proxy_forward_by_system = false")
            appendLine("enable_kcp_proxy = false")
            appendLine("disable_kcp_input = true")
            appendLine("enable_quic_proxy = false")
            appendLine("disable_quic_input = true")
            // No `[experimental_strict_data]`: that section is a fork-only idea upstream EasyTier
            // does not implement, so both peers silently ignore it. `secure_mode` plus
            // `credential_file` are what actually authenticate the host.
        }
    }

    /** The GameStream HTTP port behind a discovered Web UI port. */
    fun httpPortFor(webUiPort: Int): Int = webUiPort + HTTP_OFFSET

    /**
     * The Web UI port to assume when discovery never answered and only the enrollment's HTTP port
     * snapshot is left. This is the one place the offset is applied in reverse.
     */
    fun webUiPortFor(httpPort: Int): Int = httpPort - HTTP_OFFSET

    /** The forwards derived from Sunshine's Web UI port, in TOML order. */
    fun forwardPorts(webUiPort: Int): List<Pair<String, Int>> {
        require(webUiPort in 7..65515) { "Invalid Sunshine Web UI port: $webUiPort" }
        return forwardOffsets.flatMap { (proto, offsets) ->
            offsets.map { offset -> proto to (webUiPort + offset) }
        }
    }

    /**
     * JSON accepted by `StrictEasyTierJNI.patchPortForwards`: one object per forward, with plain
     * `host:port` addresses so the caller never has to build protobuf-shaped nested messages.
     */
    fun forwardsJson(bindAddress: String, hostVirtualIpv4: String, webUiPort: Int): String {
        require(isDirectLoopback(bindAddress)) { "Invalid loopback lease: $bindAddress" }
        val array = JSONArray()
        for ((proto, port) in forwardPorts(webUiPort)) {
            require(port in 1..65535) { "Port out of range: $port" }
            array.put(
                JSONObject()
                    .put("proto", proto)
                    .put("bind_addr", "$bindAddress:$port")
                    .put("dst_addr", "$hostVirtualIpv4:$port")
            )
        }
        return array.toString()
    }
}
