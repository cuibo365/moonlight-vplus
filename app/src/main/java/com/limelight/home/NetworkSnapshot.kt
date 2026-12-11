package com.limelight.home

import androidx.annotation.StringRes
import com.limelight.R
import org.json.JSONArray
import org.json.JSONObject

/**
 * One row of the device list: a node of the virtual network, either seen right now or restored
 * from the local roster.
 *
 * This is *not* the same list as Moonlight's paired PCs: it is whoever is joined to the same
 * virtual network. A host shows up here as soon as it joins, even before it has been paired for
 * streaming.
 *
 * Link fields follow EasyTier's own vocabulary instead of translating it:
 *
 *  - [routeLabel] is the raw `p2p` / `relay(N)` value (same wording as `easytier-cli`);
 *  - [latencyMs] is the tunnel RTT for p2p, and `Route.path_latency` for relayed routes — the
 *    peer-side RTT is measured against the *next hop*, so using it would report a three-hop path as
 *    if it were a single hop;
 *  - [online] means the data plane is usable (p2p, or a relay hop that forwards data), not merely
 *    "the node appears in the route table".
 */
internal data class PeerDevice(
    val peerId: Long,
    val hostname: String,
    val virtualIp: String?,
    /** `cost == 1`, i.e. an EasyTier p2p route. */
    val direct: Boolean,
    val latencyMs: Double?,
    val nextHopHostname: String?,
    @StringRes val natTypeRes: Int,
    val version: String?,
    val cost: Int,
    /** Tunnel type of the direct link (`tcp` / `udp` / `wg`), null when relayed or unknown. */
    val protocol: String?,
    /** Which glyph to draw. Purely presentational — see [NetworkSnapshotParser.kindOf]. */
    val kind: PeerKind,
    /** Raw EasyTier route value: `p2p` or `relay(N)`. Null for rows restored from the roster. */
    val routeLabel: String?,
    /** Data plane reachable: p2p, or a relay whose hop does not declare `avoid_relay_data`. */
    val online: Boolean,
) {
    /**
     * Stable identity across restarts: the virtual IP is hand-assigned in the sign-in form and does
     * not change, while `peer_id` is derived at join time and is absent for offline rows.
     */
    val key: String get() = virtualIp ?: hostname
}

/** Device family of a peer, inferred from the EasyTier version it reports. */
internal enum class PeerKind {
    PC,
    PHONE,
}

/**
 * Display order for the device list, shared by the snapshot and the roster merge so a row never
 * moves for any reason other than its name.
 *
 * Online / offline, p2p / relay and latency all change while hole punching is still retrying, so
 * none of them may take part in the comparison: a row that is online one refresh and offline the
 * next used to jump between the top and bottom of the list every three seconds. The virtual IP
 * breaks ties between two devices that report the same hostname; it is assigned by hand and never
 * changes, so it cannot reintroduce the jitter.
 */
internal val peerOrder: Comparator<PeerDevice> =
    compareBy<PeerDevice, String>(String.CASE_INSENSITIVE_ORDER) { it.hostname }
        .thenBy { it.virtualIp ?: "" }

/** Everything the devices tab needs, parsed from one `collectNetworkInfos()` payload. */
internal data class NetworkSnapshot(
    val hostname: String?,
    val virtualIp: String?,
    val prefixLength: Int,
    @StringRes val natTypeRes: Int,
    val peers: List<PeerDevice>,
)

/**
 * Parser for the JSON the JNI layer hands back every few seconds.
 *
 * The layout is the same one [com.limelight.utils.easytier.EasyTierController] already reads for
 * its control panel:
 *
 * ```
 * { "map": { "<instance>": {
 *     "my_node_info": { "hostname", "virtual_ipv4": { "address": { "addr" }, "network_length" },
 *                       "stun_info": { "udp_nat_type" } },
 *     "routes": [ { "peer_id", "hostname", "ipv4_addr", "next_hop_peer_id", "cost", "path_latency",
 *                   "version", "stun_info", "feature_flag": { "avoid_relay_data" } } ],
 *     "peers":  [ { "conns": [ { "peer_id", "stats": { "latency_us" },
 *                                "tunnel": { "tunnel_type" } } ] } ] } } }
 * ```
 *
 * `routes` is the reachability table (every known node); `peers` only contains nodes with a live
 * tunnel to us. Public servers appear in `routes` too and are dropped here: they relay traffic but
 * cannot host a session.
 *
 * All fields are read with `opt*`: a single missing key must not blank out the whole list — the
 * native side omits optional members as the protocol version changes.
 */
internal object NetworkSnapshotParser {

    fun parse(json: String?): NetworkSnapshot? {
        if (json.isNullOrEmpty()) {
            return null
        }
        return try {
            val root = JSONObject(json)
            val instance = firstInstance(root) ?: return null

            val myNode = instance.optJSONObject("my_node_info")
            val virtualIpv4 = myNode?.optJSONObject("virtual_ipv4")
            val myIp = virtualIpv4?.let { addressOf(it) }
            val prefixLength = virtualIpv4?.optInt("network_length") ?: 0

            val routes = instance.optJSONArray("routes")
            val directConns = collectDirectConnections(instance)
            val avoidRelay = collectAvoidRelayFlags(routes)

            // Names are collected for *every* route, including the ones filtered out below: a
            // relayed device is routed through a public server, and naming that hop is still
            // useful on its card.
            val nameById = HashMap<Long, String>()
            val raw = ArrayList<RawRoute>()

            for (i in 0 until (routes?.length() ?: 0)) {
                val route = routes?.optJSONObject(i) ?: continue
                val peerId = route.optLong("peer_id", -1L)
                if (peerId < 0) {
                    continue
                }
                val ip = route.optJSONObject("ipv4_addr")?.let { addressOf(it) }
                val hostname = route.optString("hostname").ifEmpty { ip ?: "—" }
                // Relay hops are often public servers, whose raw name is `PublicServer_<host>`.
                // The prefix carries no information for a user, so only the display name loses it.
                nameById[peerId] = hostname.removePrefix(PUBLIC_SERVER_PREFIX).ifEmpty { hostname }

                // Two kinds of node must not reach the list:
                //  - public servers, which are members of the network but only relay. They report
                //    `feature_flag.is_public_server` and carry no virtual IP;
                //  - anything else without a virtual IP, which simply cannot be dialled.
                if (route.isPublicServer() || ip == null) {
                    continue
                }

                // The mesh can learn a relayed route back to our own address once a peer-centre
                // syncs it (observed as "this device · relayed via <server>"). Listing ourselves as
                // a controllable device is meaningless, so the local address is dropped here.
                if (myIp != null && ip == myIp) {
                    continue
                }

                val cost = route.optInt("cost", 1)
                val direct = cost == 1
                val conn = directConns[peerId]
                val pathLatency = route.optInt("path_latency", 0)
                val nextHopPeerId = route.optLong("next_hop_peer_id", -1L)

                // p2p: the live tunnel measures the real RTT. relay: the tunnel only reaches the
                // next hop, so the route's own path latency is the honest number (same rule as
                // `easy-remote-client`'s `client_peers`).
                val latencyMs = if (direct) {
                    conn?.latencyMs
                } else {
                    pathLatency.takeIf { it > 0 }?.toDouble()
                }

                // A relayed route only carries data when the hop is willing to forward it. Nodes
                // that set `disable_relay_data` advertise `avoid_relay_data` in their feature flag.
                val relayOk = direct || avoidRelay[nextHopPeerId] != true

                raw.add(
                    RawRoute(
                        peerId = peerId,
                        hostname = hostname,
                        virtualIp = ip,
                        cost = cost,
                        latencyMs = latencyMs,
                        nextHopPeerId = nextHopPeerId,
                        natTypeRes = natTypeRes(
                            route.optJSONObject("stun_info")?.optInt("udp_nat_type") ?: 0
                        ),
                        version = route.optString("version").takeIf { it.isNotEmpty() },
                        protocol = conn?.tunnel,
                        online = relayOk,
                    )
                )
            }

            // The relay hop is only known by name once every route has been read, so the
            // translation happens in a second pass over the collected table. The order is name
            // only (see [peerOrder]): link state flips while hole punching is still retrying, and
            // sorting on it used to make rows swap places on every refresh.
            val peers = raw.map { route ->
                PeerDevice(
                    peerId = route.peerId,
                    hostname = route.hostname,
                    virtualIp = route.virtualIp,
                    direct = route.cost == 1,
                    latencyMs = route.latencyMs,
                    nextHopHostname = if (route.cost == 1) null else nameById[route.nextHopPeerId],
                    natTypeRes = route.natTypeRes,
                    version = route.version,
                    cost = route.cost,
                    protocol = route.protocol,
                    kind = kindOf(route.version),
                    routeLabel = routeLabel(route.cost),
                    online = route.online,
                )
            }.sortedWith(peerOrder)

            NetworkSnapshot(
                hostname = myNode?.optString("hostname")?.takeIf { it.isNotEmpty() },
                virtualIp = myIp,
                prefixLength = prefixLength,
                natTypeRes = natTypeRes(myNode?.optJSONObject("stun_info")?.optInt("udp_nat_type") ?: 0),
                peers = peers,
            )
        } catch (failure: Exception) {
            null
        }
    }

    private data class RawRoute(
        val peerId: Long,
        val hostname: String,
        val virtualIp: String?,
        val cost: Int,
        val latencyMs: Double?,
        val nextHopPeerId: Long,
        val natTypeRes: Int,
        val version: String?,
        val protocol: String?,
        val online: Boolean,
    )

    /** One live tunnel: what it measures and what it runs over. */
    private data class DirectConn(val latencyMs: Double?, val tunnel: String?)

    /** `peer_id -> live tunnel` for every node that has at least one conn to us. */
    private fun collectDirectConnections(instance: JSONObject): Map<Long, DirectConn> {
        val result = HashMap<Long, DirectConn>()
        val peers = instance.optJSONArray("peers") ?: return result
        for (i in 0 until peers.length()) {
            val peer = peers.optJSONObject(i) ?: continue
            val conns = peer.optJSONArray("conns") ?: continue
            for (j in 0 until conns.length()) {
                val conn = conns.optJSONObject(j) ?: continue
                val peerId = conn.optLong("peer_id", -1L)
                if (peerId < 0) {
                    continue
                }
                val latencyUs = conn.optJSONObject("stats")?.optLong("latency_us") ?: 0L
                result[peerId] = DirectConn(
                    latencyMs = latencyUs.takeIf { it > 0 }?.let { it / 1000.0 },
                    // `tunnel_type` is a plain string in the proto ("tcp", "udp", "wg").
                    tunnel = conn.optJSONObject("tunnel")
                        ?.optString("tunnel_type")
                        ?.takeIf { it.isNotEmpty() },
                )
            }
        }
        return result
    }

    /**
     * `peer_id -> avoid_relay_data` for every node in the route table.
     *
     * The flag travels with the route entry of the node that owns it, so a relayed route can look
     * up its `next_hop_peer_id` here to tell whether that hop forwards data. Nodes missing from the
     * table are treated as forwarding (EasyTier's default); only an explicit `true` disables it.
     */
    private fun collectAvoidRelayFlags(routes: JSONArray?): Map<Long, Boolean> {
        val result = HashMap<Long, Boolean>()
        for (i in 0 until (routes?.length() ?: 0)) {
            val route = routes?.optJSONObject(i) ?: continue
            val peerId = route.optLong("peer_id", -1L)
            if (peerId < 0) {
                continue
            }
            result[peerId] =
                route.optJSONObject("feature_flag")?.optBoolean("avoid_relay_data") ?: false
        }
        return result
    }

    /**
     * Whether this route entry is an EasyTier public server.
     *
     * The authoritative signal is `feature_flag.is_public_server`. The name prefix is the fallback
     * for builds whose JSON omits the flag: EasyTier prefixes every such node with
     * `PublicServer_` until it resolves a display name.
     */
    private fun JSONObject.isPublicServer(): Boolean {
        if (optJSONObject("feature_flag")?.optBoolean("is_public_server") == true) {
            return true
        }
        return optString("hostname").startsWith(PUBLIC_SERVER_PREFIX)
    }

    /**
     * Raw route value, deliberately not translated: `p2p` for a direct route and `relay(cost)` for
     * anything that takes more than one hop. That is exactly what `easytier-cli` prints, so the
     * number a user sees here matches what they would see on a desktop.
     */
    private fun routeLabel(cost: Int): String? = when {
        cost == 1 -> ROUTE_P2P
        cost > 1 -> "relay($cost)"
        else -> null
    }

    /**
     * Best-effort device family, used only to pick the row glyph.
     *
     * EasyTier has no platform field, so the only signal is the version string a peer reports:
     * handheld builds append their OS as a trailing token (`2.6.4-android`, later `-ios`,
     * `-harmony`), while desktops keep a plain native version (`2.7.1-2834ca7d`). So split the
     * version on non-alphanumerics and look for a known handheld marker; anything else is PC.
     * Supporting a new platform is one entry in [MOBILE_VERSION_MARKS], no call site changes.
     *
     * This is a heuristic, not a fact: a desktop that happens to carry the same marker would be
     * drawn as a phone. When the list needs "can this be streamed from" instead of "is this a
     * phone", replace this with a probe of the GameStream port.
     */
    internal fun kindOf(version: String?): PeerKind =
        if (versionTokens(version).any { token -> MOBILE_VERSION_MARKS.any { token.startsWith(it) } }) {
            PeerKind.PHONE
        } else {
            PeerKind.PC
        }

    /** Lowercase alphanumeric runs of a version: `2.6.4-android` → `[2, 6, 4, android]`. */
    private fun versionTokens(version: String?): List<String> =
        version.orEmpty().lowercase().split(NON_ALPHANUMERIC).filter { it.isNotEmpty() }

    private val NON_ALPHANUMERIC = Regex("[^a-z0-9]+")

    /** OS markers carried by handheld builds; add one per platform as those builds appear. */
    private val MOBILE_VERSION_MARKS = listOf("android", "ios", "harmony")

    private const val PUBLIC_SERVER_PREFIX = "PublicServer_"
    private const val ROUTE_P2P = "p2p"

    private fun firstInstance(root: JSONObject): JSONObject? {
        val map = root.optJSONObject("map") ?: return null
        val keys = map.keys()
        while (keys.hasNext()) {
            map.optJSONObject(keys.next())?.let { return it }
        }
        return null
    }

    private fun addressOf(ipv4: JSONObject): String? = try {
        ipFromInt(ipv4.getJSONObject("address").getInt("addr"))
    } catch (failure: Exception) {
        null
    }

    private fun ipFromInt(addr: Int): String =
        "${(addr ushr 24) and 0xFF}.${(addr ushr 16) and 0xFF}.${(addr ushr 8) and 0xFF}.${addr and 0xFF}"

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
}
