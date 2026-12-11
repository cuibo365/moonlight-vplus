package com.limelight.home

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** One device remembered between sessions. Link details are intentionally not stored. */
internal data class CachedDevice(
    val hostname: String,
    val virtualIp: String,
    val version: String?,
    /**
     * Wall clock of the last time the mesh listed this node (ms since epoch).
     *
     * Kept as context in the stored record only — the UI no longer prints it (a "3 minutes ago"
     * label goes stale on a screen that never refreshes) and it takes no part in the ordering.
     */
    val lastSeenAt: Long,
)

/**
 * Persistent roster of the devices this app has seen on the mesh.
 *
 * The list in `NetworkSnapshot` only exists while an EasyTier instance is running and answering; on
 * a cold start, or after Android kills the VPN, it is empty until the tunnel comes back. That makes
 * the home screen look as if every device had disappeared. This roster keeps the last known set so
 * the UI can show them as *offline* immediately and mark them online once the mesh reports them.
 *
 * Design points:
 *
 *  - the key is the **virtual IP**, which the user assigns in the sign-in form and therefore does
 *    not change; `peer_id` is derived at join time and is meaningless across restarts;
 *  - only nodes seen **online** are recorded — a route that is in the table but cannot carry data
 *    would otherwise be remembered as if it had been reachable;
 *  - records are never expired automatically. They are removed only when the user deletes the
 *    device, because a PC that is off for a month is still a device they own.
 */
internal object DeviceRegistry {

    private const val PREFS_NAME = "home_devices"
    private const val KEY_ROSTER = "roster"
    private const val FIELD_HOSTNAME = "h"
    private const val FIELD_IP = "ip"
    private const val FIELD_VERSION = "v"
    private const val FIELD_SEEN = "t"

    private val lock = Any()

    fun load(context: Context): List<CachedDevice> = synchronized(lock) {
        read(context)
    }

    /**
     * Marks every [peers] entry as seen now and returns the refreshed roster.
     *
     * Called on the IO thread by the shell whenever a new snapshot arrives (~3 s). Writing the whole
     * array is fine at this size, and `apply()` keeps the disk off the caller's back.
     */
    fun record(context: Context, peers: List<PeerDevice>): List<CachedDevice> = synchronized(lock) {
        val now = System.currentTimeMillis()
        val byIp = LinkedHashMap<String, CachedDevice>()
        read(context).forEach { byIp[it.virtualIp] = it }

        for (peer in peers) {
            val ip = peer.virtualIp ?: continue
            // A node that is listed but whose data plane is unreachable must not refresh `lastSeen`,
            // otherwise an unreachable relay would look freshly seen forever.
            if (!peer.online) {
                continue
            }
            byIp[ip] = CachedDevice(
                hostname = peer.hostname,
                virtualIp = ip,
                version = peer.version,
                lastSeenAt = now,
            )
        }

        val roster = byIp.values.sortedByDescending { it.lastSeenAt }
        write(context, roster)
        roster
    }

    /** Drops one device from the roster (the "delete device" action). */
    fun remove(context: Context, virtualIp: String): List<CachedDevice> = synchronized(lock) {
        val remaining = read(context).filterNot { it.virtualIp == virtualIp }
        write(context, remaining)
        remaining
    }

    /**
     * Folds the roster into the live snapshot: every online row is kept as it is, and cached
     * devices the mesh did not report are appended as offline rows.
     *
     * The result is ordered by name only ([peerOrder]): an offline row therefore keeps its place in
     * the list instead of jumping to the bottom, and a device that reconnects simply loses its
     * "offline" look where it already stands.
     *
     * [selfIp] is filtered out of the roster half: if this device's own IP was ever recorded (for
     * example before the sign-in form was changed), it must not come back as an offline device now
     * that the live snapshot no longer contains it.
     */
    fun merge(
        online: List<PeerDevice>,
        roster: List<CachedDevice>,
        selfIp: String?,
    ): List<PeerDevice> {
        val claimed = online.mapNotNullTo(HashSet()) { it.virtualIp }
        val offline = roster
            .asSequence()
            .filter { it.virtualIp !in claimed && it.virtualIp != selfIp }
            .map { it.asOfflinePeer() }
            .toList()
        return (online + offline).sortedWith(peerOrder)
    }

    private fun CachedDevice.asOfflinePeer(): PeerDevice = PeerDevice(
        peerId = -1L,
        hostname = hostname,
        virtualIp = virtualIp,
        direct = false,
        latencyMs = null,
        nextHopHostname = null,
        natTypeRes = com.limelight.R.string.easytier_nat_unknown,
        version = version,
        cost = 0,
        protocol = null,
        kind = NetworkSnapshotParser.kindOf(version),
        routeLabel = null,
        online = false,
    )

    private fun read(context: Context): List<CachedDevice> {
        val raw = prefs(context).getString(KEY_ROSTER, null) ?: return emptyList()
        return try {
            val array = JSONArray(raw)
            buildList {
                for (i in 0 until array.length()) {
                    val item = array.optJSONObject(i) ?: continue
                    val ip = item.optString(FIELD_IP)
                    if (ip.isEmpty()) {
                        continue
                    }
                    add(
                        CachedDevice(
                            hostname = item.optString(FIELD_HOSTNAME).ifEmpty { ip },
                            virtualIp = ip,
                            version = item.optString(FIELD_VERSION).takeIf { it.isNotEmpty() },
                            lastSeenAt = item.optLong(FIELD_SEEN, 0L),
                        )
                    )
                }
            }
        } catch (failure: Exception) {
            // A corrupt roster must not take the screen down; an empty list simply means "unknown".
            emptyList()
        }
    }

    private fun write(context: Context, roster: List<CachedDevice>) {
        val array = JSONArray()
        for (entry in roster) {
            array.put(
                JSONObject()
                    .put(FIELD_HOSTNAME, entry.hostname)
                    .put(FIELD_IP, entry.virtualIp)
                    .put(FIELD_VERSION, entry.version ?: "")
                    .put(FIELD_SEEN, entry.lastSeenAt)
            )
        }
        prefs(context).edit().putString(KEY_ROSTER, array.toString()).apply()
    }

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
}
