package com.limelight.utils.easytier

/**
 * Hostname announced to the mesh. Empty means "not chosen yet": the UI substitutes the device's own
 * name ([defaultDeviceName]) and [EasyTierTomlCodec.build] refuses to write a blank one, because the
 * core would fall back to `gethostname()` -- `localhost` on Android.
 */
internal data class EasyTierConfigUiState(
        val hostname: String = "",
        val networkName: String = "",
        val networkSecret: String = "",
        val ipv4: String = "",
        /** Prefix of `ipv4`; the desktop's form edits it as its own field, and `build` used to hard-code 24. */
        val prefixLength: Int = 24,
        /** TUN MTU. EasyTier's default is 1380 unencrypted / 1360 encrypted; the panel exposes it too. */
        val mtu: Int = 1380,
        /** `[[proxy_network]]` entries, one CIDR per line. */
        val proxyCidrs: String = "",
        val listeners: String = "",
        val peers: String = "",
        /** Outbound connection preference. `udp` matches the desktop; TCP only makes sense as a fallback. */
        val defaultProtocol: String = "udp",
        val useSmoltcp: Boolean = false,
        val latencyFirst: Boolean = false,
        val disableP2p: Boolean = false,
        /** Desktop default is on: inbound connections must match this network's secret. */
        val privateMode: Boolean = true,
        /** Desktop default is on: stop forwarding other peers' data-plane traffic. */
        val disableRelayData: Boolean = true,
        /** Desktop default is on: keep forwarding control-plane RPC, which hole punching coordinates over. */
        val relayAllPeerRpc: Boolean = true,
        /** Desktop default is on: UPnP/NAT-PMP mapping never works on home routers and costs a second per socket. */
        val disableUpnp: Boolean = true,
        val disableIpv6: Boolean = false,
        val enableKcpProxy: Boolean = false,
        val disableKcpInput: Boolean = false,
        val enableQuicProxy: Boolean = false,
        val disableQuicInput: Boolean = false,
        val proxyForwardBySystem: Boolean = false,
        val disableEncryption: Boolean = false,
        val disableUdpHolePunching: Boolean = false,
        val disableSymHolePunching: Boolean = false,
        val autoStart: Boolean = false,
        val quickTile: Boolean = false
)

internal object EasyTierTomlCodec {
    private const val DEFAULT_IPV4 = "10.0.0.1"

    /** The listener the desktop configures: UDP only, on 12010 (next to the 12011 discovery service). */
    private const val DEFAULT_LISTENER = "udp://0.0.0.0:12010"

    /**
     * The three-listener block `Defaults.defaultConfig` used to ship with. It is treated as "unset"
     * so an existing install picks up the desktop's single-UDP listener instead of having to be
     * edited by hand; nobody chose those values deliberately, they were just the template.
     */
    private val LEGACY_LISTENERS = listOf(
            "tcp://0.0.0.0:11010",
            "udp://0.0.0.0:11010",
            "wg://0.0.0.0:11011"
    )

    private fun normalizeListeners(raw: String): String =
            if (nonBlankLines(raw) == LEGACY_LISTENERS) DEFAULT_LISTENER else raw

    fun parseConfig(toml: String): EasyTierConfigUiState {
        val ipv4Full = extractValue(toml, "ipv4", "")
        val ipv4 = if (ipv4Full.contains("/")) {
            ipv4Full.split("/")[0]
        } else {
            ipv4Full
        }
        val prefixLength = ipv4Full.substringAfter("/", "24").toIntOrNull() ?: 24
        val isIpv6Enabled = extractValue(toml, "enable_ipv6", "true").toBoolean()
        val isEncryptionEnabled = extractValue(toml, "enable_encryption", "true").toBoolean()

        return EasyTierConfigUiState(
                hostname = extractValue(toml, "hostname", ""),
                networkName = extractValue(toml, "network_name", ""),
                networkSecret = extractValue(toml, "network_secret", ""),
                ipv4 = ipv4,
                prefixLength = prefixLength,
                mtu = extractValue(toml, "mtu", "1380").toIntOrNull() ?: 1380,
                proxyCidrs = extractProxyCidrs(toml),
                listeners = normalizeListeners(extractListAsString(toml, "listeners")),
                peers = extractListAsString(toml, "uri"),
                defaultProtocol = extractValue(toml, "default_protocol", "udp"),
                useSmoltcp = extractValue(toml, "use_smoltcp", "false").toBoolean(),
                latencyFirst = extractValue(toml, "latency_first", "false").toBoolean(),
                disableP2p = extractValue(toml, "disable_p2p", "false").toBoolean(),
                privateMode = extractValue(toml, "private_mode", "true").toBoolean(),
                disableRelayData = extractValue(toml, "disable_relay_data", "true").toBoolean(),
                relayAllPeerRpc = extractValue(toml, "relay_all_peer_rpc", "true").toBoolean(),
                disableUpnp = extractValue(toml, "disable_upnp", "true").toBoolean(),
                disableIpv6 = !isIpv6Enabled,
                enableKcpProxy = extractValue(toml, "enable_kcp_proxy", "false").toBoolean(),
                disableKcpInput = extractValue(toml, "disable_kcp_input", "false").toBoolean(),
                enableQuicProxy = extractValue(toml, "enable_quic_proxy", "false").toBoolean(),
                disableQuicInput = extractValue(toml, "disable_quic_input", "false").toBoolean(),
                proxyForwardBySystem = extractValue(toml, "proxy_forward_by_system", "false").toBoolean(),
                disableEncryption = !isEncryptionEnabled,
                disableUdpHolePunching = extractValue(toml, "disable_udp_hole_punching", "false").toBoolean(),
                disableSymHolePunching = extractValue(toml, "disable_sym_hole_punching", "false").toBoolean()
        )
    }

    /**
     * Serialises the UI state to TOML.
     *
     * [fallbackHostname] is required, not defaulted: a blank hostname must never be written, and it
     * must never silently become a fixed literal either (the core would only replace a *missing*
     * value with `gethostname()`, i.e. `localhost` on Android). Callers pass [defaultDeviceName].
     */
    fun build(config: EasyTierConfigUiState, fallbackHostname: String): String {
        val sb = StringBuilder()
        appendTomlString(sb, "hostname", config.hostname.ifBlank { fallbackHostname })
        appendTomlString(sb, "instance_name", "Default")
        sb.append("dhcp = false\n")
        appendTomlString(
                sb,
                "ipv4",
                "${config.ipv4.ifBlank { DEFAULT_IPV4 }}/${config.prefixLength.coerceIn(8, 32)}",
                writeEmpty = true
        )
        appendTomlStringArray(sb, "listeners", nonBlankLines(config.listeners))

        sb.append("\n[network_identity]\n")

        appendTomlString(sb, "network_name", config.networkName)
        appendTomlString(sb, "network_secret", config.networkSecret, writeEmpty = true)

        for (peer in nonBlankLines(config.peers)) {
            appendTomlPeer(sb, peer)
        }

        // `proxy_network` is a repeated table, not a string array: `[[proxy_network]] cidr = "…"`.
        for (cidr in nonBlankLines(config.proxyCidrs)) {
            sb.append("\n[[proxy_network]]\n")
            appendTomlString(sb, "cidr", cidr)
        }

        sb.append("\n[flags]\n")
        // `mtu` belongs to `Flags` (common.proto), not to the top level: written above it was
        // silently ignored and the default 1380 always won, even after editing it in the panel.
        sb.append("mtu = ").append(config.mtu.coerceIn(400, 1380)).append("\n")
        // Outbound preference: EasyTier defaults to tcp, which turns the stream into TCP-in-TCP
        // and head-of-line-blocks on loss.
        appendTomlString(sb, "default_protocol", config.defaultProtocol.ifBlank { "udp" })
        appendFlagIfNotDefault(sb, "use_smoltcp", config.useSmoltcp, false)
        appendFlagIfNotDefault(sb, "latency_first", config.latencyFirst, false)
        appendFlagIfNotDefault(sb, "disable_p2p", config.disableP2p, false)
        // These four are always written out, even at EasyTier's own default: the panel can toggle
        // them, so the document must say what the user chose instead of leaving it to a default.
        sb.append("private_mode = ").append(config.privateMode).append("\n")
        // `no_tun` is not stored here: it is applied at read time according to the sign-in TUN
        // switch (EasyTierController.readConfig), so switching the mode never needs a rewrite.
        sb.append("disable_relay_data = ").append(config.disableRelayData).append("\n")
        sb.append("relay_all_peer_rpc = ").append(config.relayAllPeerRpc).append("\n")
        sb.append("disable_upnp = ").append(config.disableUpnp).append("\n")
        appendFlagIfNotDefault(sb, "enable_ipv6", !config.disableIpv6, true)
        appendFlagIfNotDefault(sb, "enable_kcp_proxy", config.enableKcpProxy, false)
        appendFlagIfNotDefault(sb, "disable_kcp_input", config.disableKcpInput, false)
        appendFlagIfNotDefault(sb, "enable_quic_proxy", config.enableQuicProxy, false)
        appendFlagIfNotDefault(sb, "disable_quic_input", config.disableQuicInput, false)
        appendFlagIfNotDefault(sb, "proxy_forward_by_system", config.proxyForwardBySystem, false)
        appendFlagIfNotDefault(sb, "enable_encryption", !config.disableEncryption, true)
        appendFlagIfNotDefault(sb, "disable_udp_hole_punching", config.disableUdpHolePunching, false)
        appendFlagIfNotDefault(sb, "disable_sym_hole_punching", config.disableSymHolePunching, false)

        return sb.toString()
    }

    private fun extractValue(toml: String, key: String, defaultValue: String): String {
        for (rawLine in toml.split("\n")) {
            val line = rawLine.trim()
            if (line.startsWith("$key =")) {
                try {
                    return tomlUnquoted(line.split("=", limit = 2)[1].trim())
                } catch (e: Exception) {
                    // Fall through to the default.
                }
            }
        }
        return defaultValue
    }

    private fun extractListAsString(toml: String, key: String): String {
        if ("uri" == key) {
            val peers = StringBuilder()
            for (rawLine in toml.split("\n")) {
                val line = rawLine.trim()
                if (line.startsWith("uri =")) {
                    if (peers.isNotEmpty()) peers.append("\n")
                    peers.append(tomlUnquoted(line.split("=", limit = 2)[1].trim()))
                }
            }
            return peers.toString()
        }
        for (rawLine in toml.split("\n")) {
            val line = rawLine.trim()
            if (line.startsWith("$key =")) {
                try {
                    val list = line.substring(line.indexOf('[') + 1, line.lastIndexOf(']'))
                    return splitTomlStringArray(list).joinToString("\n")
                } catch (e: Exception) {
                    // Fall through to an empty list.
                }
            }
        }
        return ""
    }

    private fun appendFlagIfNotDefault(sb: StringBuilder, key: String, value: Boolean, defaultValue: Boolean) {
        if (value != defaultValue) {
            sb.append(key).append(" = ").append(value).append("\n")
        }
    }

    private fun appendTomlString(
            sb: StringBuilder,
            key: String,
            value: String,
            writeEmpty: Boolean = false
    ) {
        if (writeEmpty || value.isNotEmpty()) {
            sb.append(key).append(" = ").append(tomlQuoted(value)).append("\n")
        }
    }

    private fun appendTomlStringArray(sb: StringBuilder, key: String, values: List<String>) {
        if (values.isNotEmpty()) {
            sb.append(key)
                    .append(" = [")
                    .append(values.joinToString(", ") { tomlQuoted(it) })
                    .append("]\n")
        }
    }

    private fun appendTomlPeer(sb: StringBuilder, uri: String) {
        sb.append("\n[[peer]]\n")
        appendTomlString(sb, "uri", uri)
    }

    /**
     * Every `cidr = "…"` line, joined by newlines.
     *
     * Only `[[proxy_network]]` uses that key in the documents we write; the file logger section
     * uses `file`/`dir`/`level`, so there is nothing else to confuse it with.
     */
    private fun extractProxyCidrs(toml: String): String = toml.split("\n")
            .map { it.trim() }
            .filter { it.startsWith("cidr =") }
            .mapNotNull { line ->
                runCatching { tomlUnquoted(line.split("=", limit = 2)[1].trim()) }.getOrNull()
            }
            .filter { it.isNotEmpty() }
            .joinToString("\n")

    private fun nonBlankLines(value: String): List<String> {
        return value.split("\n")
                .map { it.trim() }
                .filter { it.isNotEmpty() }
    }

    fun tomlQuoted(value: String): String {
        val escaped = StringBuilder()
        for (char in value) {
            when (char) {
                '\\' -> escaped.append("\\\\")
                '"' -> escaped.append("\\\"")
                '\b' -> escaped.append("\\b")
                '\t' -> escaped.append("\\t")
                '\n' -> escaped.append("\\n")
                '\u000C' -> escaped.append("\\f")
                '\r' -> escaped.append("\\r")
                else -> {
                    if (char.code < 0x20) {
                        escaped.append("\\u").append(char.code.toString(16).padStart(4, '0'))
                    } else {
                        escaped.append(char)
                    }
                }
            }
        }
        return "\"$escaped\""
    }

    private fun tomlUnquoted(value: String): String {
        val trimmed = value.trim()
        if (trimmed.length < 2 || trimmed.first() != '"' || trimmed.last() != '"') {
            return trimmed
        }
        return unescapeTomlString(trimmed.substring(1, trimmed.length - 1))
    }

    private fun splitTomlStringArray(value: String): List<String> {
        val items = ArrayList<String>()
        val current = StringBuilder()
        var inString = false
        var escaping = false

        for (char in value) {
            when {
                !inString && char == '"' -> {
                    current.setLength(0)
                    inString = true
                }
                inString && escaping -> {
                    current.append('\\').append(char)
                    escaping = false
                }
                inString && char == '\\' -> escaping = true
                inString && char == '"' -> {
                    items.add(unescapeTomlString(current.toString()))
                    inString = false
                }
                inString -> current.append(char)
            }
        }

        return items
    }

    private fun unescapeTomlString(value: String): String {
        val unescaped = StringBuilder()
        var index = 0
        while (index < value.length) {
            val char = value[index]
            if (char != '\\' || index == value.lastIndex) {
                unescaped.append(char)
                index++
                continue
            }

            val escaped = value[index + 1]
            when (escaped) {
                'b' -> unescaped.append('\b')
                't' -> unescaped.append('\t')
                'n' -> unescaped.append('\n')
                'f' -> unescaped.append('\u000C')
                'r' -> unescaped.append('\r')
                '"' -> unescaped.append('"')
                '\\' -> unescaped.append('\\')
                'u' -> {
                    if (index + 5 < value.length) {
                        val code = value.substring(index + 2, index + 6).toIntOrNull(16)
                        if (code != null) {
                            unescaped.append(code.toChar())
                            index += 6
                            continue
                        }
                    }
                    unescaped.append(escaped)
                }
                else -> unescaped.append(escaped)
            }
            index += 2
        }
        return unescaped.toString()
    }
}
