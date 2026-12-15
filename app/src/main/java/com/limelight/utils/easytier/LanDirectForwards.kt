package com.limelight.utils.easytier

import android.content.Context
import com.easytier.jni.StrictEasyTierJNI
import com.limelight.LimeLog
import com.limelight.home.LoginSession
import com.limelight.home.NetworkSnapshot
import com.limelight.home.SunshineDiscovery
import com.limelight.nvstream.http.ComputerDetails
import org.json.JSONArray
import org.json.JSONObject

/**
 * no-TUN port forwarding for every mesh peer.
 *
 * The EasyTier instance runs with `no_tun = true`, so nothing routes packets to the peers' virtual
 * IPs. Instead each peer gets its own stable `127.0.0.X` loopback lease ([LanDirectLoopbacks]) and
 * the instance is patched at runtime with forwards from that lease to the peer's virtual IP.
 *
 * Two phases per peer, because Sunshine's ports are only known by asking:
 *
 *  1. patch the discovery forward `127.0.0.X:12011 -> <virtualIp>:12011`;
 *  2. ask discovery through the lease for Sunshine's Web UI port, cache it, then patch the
 *     GameStream HTTP/HTTPS/UDP forwards derived from it ([LanDirectConfig.forwardsJson]).
 *
 * Forwards are appended with `patch_port_forwards`, which keeps the instance and its tunnels alive.
 * Ports stay stable per peer, so the Web UI port cache is persisted across restarts.
 */
internal object LanDirectForwards {
    /** Instance name used by EasyTierManager in EasyTierVpnService. */
    private const val INSTANCE = "Default"

    private const val PORT_PREFS = "lan_direct_ports"
    private const val LEASE_KEY_PREFIX = "vp:"
    private const val PORT_KEY_PREFIX = "port:"

    /** Stock Sunshine default Web UI port, only used when discovery never answers. */
    private const val FALLBACK_WEB_UI_PORT = 47990

    private const val DISCOVERY_ATTEMPTS = 4
    private const val DISCOVERY_RETRY_MS = 400L
    private const val DISCOVERY_PORT = LanDirectConfig.DISCOVERY_PORT

    private val lock = Any()
    /** `"<lease>:<port>"` entries already patched into the current native instance. */
    private val patched = HashSet<String>()

    /** Forget every forward after the native instance stops or is recreated. */
    fun reset() = synchronized(lock) { patched.clear() }

    /** Stable loopback lease for [virtualIp]. */
    fun lease(context: Context, virtualIp: String): String =
        LanDirectLoopbacks.address(context.applicationContext, LEASE_KEY_PREFIX + virtualIp)

    /** Existing loopback lease for [virtualIp], without allocating one. */
    fun existingLease(context: Context, virtualIp: String): String? =
        LanDirectLoopbacks.existing(context.applicationContext, LEASE_KEY_PREFIX + virtualIp)

    /**
     * Makes [virtualIp] reachable at a loopback address and returns `127.0.0.X:httpPort`.
     *
     * Blocking network work: call from a worker thread. Null means the forward could not be added
     * (the instance is not running or rejected the patch).
     */
    fun prepare(context: Context, virtualIp: String): ComputerDetails.AddressTuple? {
        val app = context.applicationContext
        val loopback = lease(app, virtualIp)
        if (!ensureDiscoveryForward(loopback, virtualIp)) return null
        val webUiPort = cachedWebUiPort(app, virtualIp)
            ?: discoverWebUiPort(app, loopback, virtualIp)
            ?: FALLBACK_WEB_UI_PORT
        if (!ensureGameStreamForwards(loopback, virtualIp, webUiPort)) return null
        return ComputerDetails.AddressTuple(loopback, LanDirectConfig.httpPortFor(webUiPort))
    }

    /**
     * Called whenever a fresh mesh snapshot arrives: pre-patches the discovery forward for every
     * online peer and re-applies cached GameStream forwards, so hosts stay reachable after an app
     * or instance restart without waiting for the user to open them.
     */
    fun sync(context: Context, snapshot: NetworkSnapshot) {
        val app = context.applicationContext
        for (peer in snapshot.peers) {
            val ip = peer.virtualIp ?: continue
            if (!peer.online) continue
            val loopback = lease(app, ip)
            if (!ensureDiscoveryForward(loopback, ip)) continue
            val webUiPort = cachedWebUiPort(app, ip) ?: continue
            ensureGameStreamForwards(loopback, ip, webUiPort)
        }
    }

    private fun ensureDiscoveryForward(loopback: String, virtualIp: String): Boolean {
        val key = "$loopback:$DISCOVERY_PORT"
        synchronized(lock) { if (key in patched) return true }
        val json = JSONArray().put(
            JSONObject()
                .put("proto", "tcp")
                .put("bind_addr", "$loopback:$DISCOVERY_PORT")
                .put("dst_addr", "$virtualIp:$DISCOVERY_PORT")
        ).toString()
        val ok = patch(json)
        if (ok) synchronized(lock) { patched.add(key) }
        return ok
    }

    private fun ensureGameStreamForwards(loopback: String, virtualIp: String, webUiPort: Int): Boolean {
        val key = "$loopback:$webUiPort"
        synchronized(lock) { if (key in patched) return true }
        val json = try {
            LanDirectConfig.forwardsJson(loopback, virtualIp, webUiPort)
        } catch (failure: Exception) {
            LimeLog.warning("Invalid GameStream forwards for $virtualIp: ${failure.message}")
            return false
        }
        val ok = patch(json)
        if (ok) synchronized(lock) { patched.add(key) }
        return ok
    }

    private fun patch(json: String): Boolean = try {
        val code = StrictEasyTierJNI.patchPortForwards(INSTANCE, json)
        if (code != 0) LimeLog.warning("EasyTier rejected the port-forward patch: $code")
        code == 0
    } catch (failure: Exception) {
        false
    } catch (failure: LinkageError) {
        false
    }

    private fun discoverWebUiPort(context: Context, loopback: String, virtualIp: String): Int? {
        val draft = LoginSession.draft(context)
        repeat(DISCOVERY_ATTEMPTS) { attempt ->
            val endpoint = try {
                SunshineDiscovery.findBlocking(loopback, draft.networkName, draft.networkSecret)
            } catch (failure: Exception) {
                null
            } catch (failure: LinkageError) {
                null
            }
            if (endpoint != null && endpoint.webPort in 7..65515) {
                saveWebUiPort(context, virtualIp, endpoint.webPort)
                LimeLog.info("Sunshine discovery at $virtualIp reports Web UI port ${endpoint.webPort} " +
                    "(reached at $loopback)")
                return endpoint.webPort
            }
            if (attempt + 1 < DISCOVERY_ATTEMPTS) {
                try {
                    Thread.sleep(DISCOVERY_RETRY_MS)
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                    return null
                }
            }
        }
        LimeLog.info("Sunshine discovery at $virtualIp did not answer; using Web UI port $FALLBACK_WEB_UI_PORT")
        return null
    }

    private fun cachedWebUiPort(context: Context, virtualIp: String): Int? =
        context.getSharedPreferences(PORT_PREFS, Context.MODE_PRIVATE)
            .getInt(PORT_KEY_PREFIX + virtualIp, 0)
            .takeIf { it in 7..65515 }

    private fun saveWebUiPort(context: Context, virtualIp: String, port: Int) {
        context.getSharedPreferences(PORT_PREFS, Context.MODE_PRIVATE)
            .edit()
            .putInt(PORT_KEY_PREFIX + virtualIp, port)
            .apply()
    }
}
