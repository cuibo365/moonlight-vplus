package com.limelight.home

import androidx.annotation.StringRes
import com.limelight.R
import org.json.JSONArray
import org.json.JSONObject

/**
 * The running state of our one EasyTier instance, parsed from `collectNetworkInfos()`.
 *
 * The payload is EasyTier's own `NetworkInstanceRunningInfoMap` (`{"map": {"<inst id>": …}}`),
 * the same structure the desktop client renders in its network page — `running`, `error_msg` and
 * `peer_route_pairs` are all part of it, so nothing here has to be inferred.
 *
 * Only the fields the page shows are kept. Routes and peers are *not* flattened separately:
 * `peer_route_pairs` already joins a node with the tunnel measured to it, which is exactly what
 * the table needs and what the desktop version iterates.
 */
internal data class NetworkInstance(
    /** From the local TOML — the running info itself carries no network name. */
    val networkName: String,
    val running: Boolean,
    val errorMsg: String?,
    val peers: List<PeerRow>,
)

/**
 * One row of the node table, mirroring the desktop columns one-to-one.
 *
 * Column order and wording are deliberately the same as `Status.vue`
 * (`virtual_ipv4 / hostname / route_cost / tunnel_proto / latency / upload_bytes /
 * download_bytes / loss_rate / nat_type / version`), so a screenshot from the phone can be read
 * next to the desktop client without translating anything.
 */
internal data class PeerRow(
    val peerId: Long,
    val hostname: String,
    /** `10.144.0.5/24` — the desktop prints the prefix too. */
    val virtualIp: String?,
    /** The node this device is; the desktop puts it first and labels the route "local". */
    val isSelf: Boolean,
    /** Relays traffic but cannot host a session. */
    val isPublicServer: Boolean,
    /** Advertises `avoid_relay_data`: a route through it carries no data. */
    val avoidRelayData: Boolean,
    /** `0` for the local row, `1` for p2p, `>1` for relayed hops. */
    val cost: Int,
    /** `p2p` / `relay(2)`; null for the local row (rendered as "local"). */
    val routeLabel: String?,
    /** `tcp` / `udp` / `wg`, `wg6` when the tunnel runs over IPv6; several conns are joined by `,`. */
    val tunnelProto: String?,
    val latencyMs: Int?,
    val txBytes: Long?,
    val rxBytes: Long?,
    /** Percent, already rounded the way the desktop does it. */
    val lossPercent: Int?,
    @StringRes val natTypeRes: Int,
    val version: String?,
)

/**
 * Parser for `collectNetworkInfos()`.
 *
 * Everything is read with `opt*`: the native side drops optional members as the protocol evolves,
 * and a single missing key must not blank out the whole page.
 */
internal object NetworkInstanceParser {

    fun parse(json: String?, networkName: String): NetworkInstance? {
        if (json.isNullOrEmpty()) {
            return null
        }
        return try {
            val map = JSONObject(json).optJSONObject("map") ?: return null
            val keys = map.keys()
            if (!keys.hasNext()) {
                return null
            }
            // The key is the instance *name* (the C API rewrites the uuid key, see
            // easytier-ffi/src/instance_api.rs), so it is only used to find the entry.
            val key = keys.next()
            val instance = map.optJSONObject(key) ?: return null

            val myNode = instance.optJSONObject("my_node_info")
            val myPeerId = myNode?.optLong("peer_id", -1L) ?: -1L
            val myIp = myNode?.optJSONObject("virtual_ipv4")?.let { ipv4Inet(it) }

            val rows = ArrayList<PeerRow>()
            if (myNode != null) {
                rows.add(
                    PeerRow(
                        peerId = myPeerId,
                        hostname = myNode.optText("hostname") ?: myIp ?: "—",
                        virtualIp = myIp,
                        isSelf = true,
                        isPublicServer = false,
                        avoidRelayData = false,
                        cost = 0,
                        routeLabel = null,
                        tunnelProto = null,
                        latencyMs = null,
                        txBytes = null,
                        rxBytes = null,
                        lossPercent = null,
                        natTypeRes = natTypeRes(
                            myNode.optJSONObject("stun_info")?.optInt("udp_nat_type") ?: 0
                        ),
                        version = myNode.optText("version"),
                    )
                )
            }

            val pairs = instance.optJSONArray("peer_route_pairs")
            for (i in 0 until (pairs?.length() ?: 0)) {
                val pair = pairs?.optJSONObject(i) ?: continue
                val route = pair.optJSONObject("route") ?: continue
                val peerId = route.optLong("peer_id", -1L)
                if (peerId < 0) {
                    continue
                }
                val ip = route.optJSONObject("ipv4_addr")?.let { ipv4Inet(it) }
                val hostname = route.optText("hostname") ?: ip ?: "—"
                // The mesh can learn a route back to ourselves — sometimes p2p, sometimes a relayed
                // one (cost > 1). Any route landing on our own virtual IP is the local row, so it
                // is skipped regardless of cost; otherwise the local node shows up twice.
                if (peerId == myPeerId || (myIp != null && ip == myIp)) {
                    continue
                }

                val cost = route.optInt("cost", 1)
                val featureFlag = route.optJSONObject("feature_flag")
                val conns = pair.optJSONObject("peer")?.optJSONArray("conns")

                rows.add(
                    PeerRow(
                        peerId = peerId,
                        hostname = hostname,
                        virtualIp = ip,
                        isSelf = false,
                        isPublicServer = featureFlag?.optBoolean("is_public_server") == true ||
                            hostname.startsWith(PUBLIC_SERVER_PREFIX),
                        avoidRelayData = featureFlag?.optBoolean("avoid_relay_data") == true,
                        cost = cost,
                        routeLabel = when {
                            cost == 1 -> ROUTE_P2P
                            cost > 1 -> "relay($cost)"
                            else -> null
                        },
                        tunnelProto = tunnelProto(conns),
                        latencyMs = latencyMs(conns),
                        txBytes = sumStat(conns, "tx_bytes"),
                        rxBytes = sumStat(conns, "rx_bytes"),
                        lossPercent = lossPercent(conns),
                        natTypeRes = natTypeRes(route.optJSONObject("stun_info")?.optInt("udp_nat_type") ?: 0),
                        version = route.optText("version"),
                    )
                )
            }

            NetworkInstance(
                networkName = networkName,
                running = instance.optBoolean("running", true),
                errorMsg = instance.optText("error_msg"),
                peers = rows,
            )
        } catch (failure: Exception) {
            null
        }
    }

    /**
     * `tcp` / `udp` / `wg`, with `6` appended when that conn runs over IPv6 — same rule as the
     * desktop's `oneTunnelProto`, including the dedup: a node with two udp conns shows `udp` once.
     */
    private fun tunnelProto(conns: JSONArray?): String? {
        if (conns == null || conns.length() == 0) {
            return null
        }
        val protos = LinkedHashSet<String>()
        for (i in 0 until conns.length()) {
            val tunnel = conns.optJSONObject(i)?.optJSONObject("tunnel") ?: continue
            val type = tunnel.optString("tunnel_type").takeIf { it.isNotEmpty() } ?: continue
            val localUrl = tunnel.optJSONObject("local_addr")?.optString("url").orEmpty()
            protos.add(if (looksLikeIpv6Url(localUrl)) "${type}6" else type)
        }
        return protos.takeIf { it.isNotEmpty() }?.joinToString(",")
    }

    /** `[fe80::1]:11010` — the bracketed host is the only reliable IPv6 signal in that url. */
    private fun looksLikeIpv6Url(url: String): Boolean {
        val start = url.indexOf('[')
        return start >= 0 && url.indexOf(']', start) > start
    }

    /**
     * Milliseconds, rounded up: the desktop does `Math.ceil(latency_us / 1000)`.
     *
     * When the peer reports several conns it prefers `default_conn_id`; resolving that UUID from
     * JSON is fragile across protobuf encodings, so the smallest latency wins instead — the same
     * fallback the desktop uses when no default conn is set.
     */
    private fun latencyMs(conns: JSONArray?): Int? {
        var minUs: Long? = null
        for (i in 0 until (conns?.length() ?: 0)) {
            val us = conns?.optJSONObject(i)?.optJSONObject("stats")?.optLong("latency_us", 0L) ?: 0L
            if (us <= 0) continue
            minUs = minOf(minUs ?: us, us)
        }
        return minUs?.let { ((it + 999) / 1000).toInt() }
    }

    private fun sumStat(conns: JSONArray?, field: String): Long? {
        var sum = 0L
        var any = false
        for (i in 0 until (conns?.length() ?: 0)) {
            val value = conns?.optJSONObject(i)?.optJSONObject("stats")?.optLong(field, 0L) ?: continue
            sum += value
            any = true
        }
        return if (any) sum else null
    }

    /** `loss_rate` is a 0..1 float; the desktop prints `round(x * 100)%`. */
    private fun lossPercent(conns: JSONArray?): Int? {
        for (i in 0 until (conns?.length() ?: 0)) {
            val conn = conns?.optJSONObject(i) ?: continue
            val loss = conn.optDouble("loss_rate", 0.0)
            return (loss * 100).toInt().coerceIn(0, 100)
        }
        return null
    }

    /**
     * `org.json` maps an explicit JSON `null` to the *string* `"null"` instead of null, which is
     * how `error_msg` is serialized whenever the instance is healthy. Reading it with plain
     * `optString` therefore reported every running instance as failed and printed "null" on screen.
     */
    private fun JSONObject.optText(key: String): String? =
        if (isNull(key)) null else optString(key).takeIf { it.isNotEmpty() && it != "null" }

    private fun ipv4Inet(ipv4: JSONObject): String? = try {
        val addr = ipv4.getJSONObject("address").getInt("addr")
        val prefix = ipv4.optInt("network_length", 0)
        val ip = "${(addr ushr 24) and 0xFF}.${(addr ushr 16) and 0xFF}.${(addr ushr 8) and 0xFF}.${addr and 0xFF}"
        if (prefix > 0) "$ip/$prefix" else ip
    } catch (failure: Exception) {
        null
    }

    private fun natTypeRes(code: Int): Int = when (code) {
        1 -> R.string.easytier_nat_open_internet
        2 -> R.string.easytier_nat_no_pat
        3 -> R.string.easytier_nat_full_cone
        4 -> R.string.easytier_nat_restricted_cone
        5 -> R.string.easytier_nat_port_restricted
        6 -> R.string.easytier_nat_symmetric
        7 -> R.string.easytier_nat_symmetric_udp_firewall
        8 -> R.string.easytier_nat_symmetric_easy_inc
        9 -> R.string.easytier_nat_symmetric_easy_dec
        else -> R.string.easytier_nat_unknown
    }

    private const val PUBLIC_SERVER_PREFIX = "PublicServer_"
    private const val ROUTE_P2P = "p2p"
}
