package com.limelight.home

import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.IBinder
import android.provider.Settings
import com.limelight.LimeLog
import com.limelight.binding.PlatformBinding
import com.limelight.computers.ComputerDatabaseManager
import com.limelight.computers.ComputerManagerService
import com.limelight.nvstream.http.ComputerDetails
import com.limelight.nvstream.http.NvApp
import com.limelight.nvstream.http.NvHTTP
import com.limelight.nvstream.http.PairingManager
import com.limelight.utils.ServerHelper
import com.limelight.utils.easytier.EasyTierTunnelMode
import com.limelight.utils.easytier.LanDirectForwards
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import java.net.InetSocketAddress
import java.net.Socket

/**
 * Result of one pairing attempt, mapped to strings by the UI so nothing here needs a Context.
 *
 * The failures mirror the `stage` values `easy-remote-client` reports, which is what makes a failed
 * pairing actionable instead of a generic "pairing failed":
 *
 * | here | desktop stage | meaning |
 * |---|---|---|
 * | [CredsRejected] | `auth` | the Web UI account was refused (401/403) |
 * | [NoPendingRequest] | `pending` | the peer never registered our request |
 * | [PinRejected] | `submit` | the PIN was refused / the handshake did not finish |
 * | [Timeout] | — | nothing conclusive inside our own budget |
 */
internal sealed interface PairOutcome {
    data object Success : PairOutcome
    data object AlreadyPaired : PairOutcome

    /** The peer is already running a handshake and will not take a second one. */
    data object InProgress : PairOutcome

    /** `stage=auth`: Sunshine refused the account from the discovery payload. */
    data object CredsRejected : PairOutcome

    /** `stage=pending`: no pairing request appeared on the peer — it never saw us. */
    data object NoPendingRequest : PairOutcome

    /** `stage=submit`: the PIN did not get through. */
    data object PinRejected : PairOutcome

    /** The handshake did not finish in time; the peer may still be stuck on an old session. */
    data object Timeout : PairOutcome

    data class Failed(val reason: String?) : PairOutcome
}

/**
 * Bridge between the mesh device list and Moonlight's own host/streaming stack.
 *
 * Everything below the UI already exists in the app: [ComputerManagerService] keeps the host
 * database and the certificates, [NvHTTP] speaks the GameStream protocol and [ServerHelper] knows
 * how to launch a session. This class only does the things the new home screen was missing:
 *
 *  - turn a virtual-network peer into a host record ([resolve]), by handing its tunnel IP to
 *    `addComputerBlocking` exactly like "add PC manually" does — which doubles as the reachability
 *    test, so a phone or a relay node simply fails here;
 *  - pair it without asking the user to walk over to the PC ([pair]), and open the desktop session
 *    ([openDesktop]) through the same code paths PcView uses.
 *
 * Ports and the Web UI account come from the peer's own discovery service
 * ([SunshineDiscovery]), which is why neither has to be typed in here.
 *
 * The binding is owned by the caller (see `rememberHostClient`) so the service is only alive while
 * the shell is on screen.
 */
internal class HostClient(private val activity: Activity) {

    private val appContext = activity.applicationContext
    private val binderReady = CompletableDeferred<ComputerManagerService.ComputerManagerBinder>()
    private var bound = false

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, service: IBinder) {
            val binder = service as ComputerManagerService.ComputerManagerBinder
            if (!binderReady.isCompleted) {
                binderReady.complete(binder)
            }
        }

        override fun onServiceDisconnected(name: ComponentName) {
            // The service lives in this process and only goes away with it; nothing to recover.
        }
    }

    fun bind() {
        if (bound) return
        bound = runCatching {
            appContext.bindService(
                Intent(appContext, ComputerManagerService::class.java),
                connection,
                Context.BIND_AUTO_CREATE
            )
        }.getOrDefault(false)
    }

    fun unbind() {
        if (!bound) return
        bound = false
        runCatching { appContext.unbindService(connection) }
    }

    private suspend fun binder(): ComputerManagerService.ComputerManagerBinder =
        withTimeout(BIND_TIMEOUT_MS) { binderReady.await() }

    /**
     * Adds (or refreshes) the peer as a host reached at its tunnel address and returns the filled-in
     * record — uuid, name, certificate, https port and active address all come back from the poll.
     *
     * The port is the one the peer advertises through discovery; only a peer without that service
     * is probed. Null means "this peer cannot be controlled": no virtual IP, nothing listening on a
     * GameStream HTTP port, or the service never bound. That is the expected answer for phones and
     * for anything that is only relaying.
     */
    suspend fun resolve(peer: PeerDevice): ComputerDetails? = try {
        withContext(Dispatchers.IO) {
            val tunnel = peer.virtualIp?.let { addressFor(it) }
            if (tunnel == null) {
                null
            } else {
                val details = ComputerDetails().apply {
                    manualAddress = tunnel
                }
                if (binder().addComputerBlocking(details)) details else null
            }
        }
    } catch (failure: Exception) {
        null
    }

    /**
     * The address Moonlight should use for a peer.
     *
     * TUN mode routes the virtual IP itself: discovery gives the GameStream HTTP port, with a
     * direct TCP probe for stock Sunshine. no-TUN mode has no route to the virtual IP, so the
     * peer must be reached through its loopback lease: [LanDirectForwards.prepare] patches the
     * discovery forward, asks 12011 for the Web UI port, appends the GameStream forwards and
     * returns `127.0.0.X:httpPort`.
     */
    private suspend fun addressFor(ip: String): ComputerDetails.AddressTuple? =
        if (EasyTierTunnelMode.isTunEnabled(appContext)) {
            val port = discover(ip)?.httpPort ?: pickHttpPort(ip)
            if (port == null) null else ComputerDetails.AddressTuple(ip, port)
        } else {
            LanDirectForwards.prepare(appContext, ip)
        }

    /**
     * Asks the peer's discovery service where its Sunshine lives.
     *
     * This is the same source the desktop client uses: the controlled machine reports its Web UI
     * address (from which every GameStream port is derived) plus the Web UI account, authenticated
     * with the EasyTier network name/secret that this device is already signed in with. Null means
     * "no service there" — a stock Sunshine, a phone, or a node that is not the easy-remote bundle.
     */
    private suspend fun discover(ip: String): SunshineEndpoint? {
        val draft = LoginSession.draft(appContext)
        return runCatching {
            SunshineDiscovery.find(ip, draft.networkName, draft.networkSecret)
        }.getOrNull()
    }

    /** The record's own address, which for a peer added from this screen is its tunnel IP. */
    private fun addressOf(host: ComputerDetails): String? =
        (host.activeAddress ?: host.manualAddress)?.address

    /**
     * Finds the GameStream HTTP port on [ip] when the peer does not run the discovery service.
     *
     * Sunshine's port is configurable and our own desktop bundle does change it: `easy-remote-client`
     * ships `port = 48989`, while a stock Sunshine install answers on 47989. With discovery this
     * probe is never needed — the peer states its own port — so it only covers stock installs.
     */
    private fun pickHttpPort(ip: String): Int? = HTTP_PORT_CANDIDATES.firstOrNull { port ->
        try {
            Socket().use { socket ->
                socket.connect(InetSocketAddress(ip, port), PORT_PROBE_TIMEOUT_MS)
            }
            true
        } catch (failure: Exception) {
            false
        }
    }

    /**
     * Pairs with the host, letting the peer approve the PIN whenever it can.
     *
     * Moonlight's own flow asks the user to retype a PIN into Sunshine's web UI; that does not work
     * on a phone talking to a headless machine somewhere else in the mesh. When the peer runs our
     * discovery service we take the whole detour ourselves (see [autoPair]); [onPin] then never
     * fires. Only a peer without that service falls back to the manual flow, in which case [onPin]
     * is called with the PIN to type into Sunshine.
     */
    suspend fun pair(host: ComputerDetails, onPin: (String) -> Unit): PairOutcome = try {
        withContext(Dispatchers.IO) {
            val manager = binder()
            val http = httpFor(host, manager)
            if (http.getPairState() == PairingManager.PairState.PAIRED) {
                PairOutcome.AlreadyPaired
            } else {
                val endpoint = addressOf(host)?.let { discover(it) }
                if (endpoint == null) {
                    manualPair(manager, host, http, onPin)
                } else {
                    autoPair(manager, host, http, endpoint)
                }
            }
        }
    } catch (failure: Exception) {
        PairOutcome.Failed(failure.message)
    }

    /**
     * Moonlight's stock handshake: the PIN is generated here, shown to the user, and typed into
     * Sunshine. Kept as the fallback for peers that do not run the discovery service.
     */
    private suspend fun manualPair(
        manager: ComputerManagerService.ComputerManagerBinder,
        host: ComputerDetails,
        http: NvHTTP,
        onPin: (String) -> Unit,
    ): PairOutcome {
        val pin = PairingManager.generatePinString()
        withContext(Dispatchers.Main) { onPin(pin) }
        return finishPair(manager, host, manager.pairComputer(host, http, pin))
    }

    /**
     * Automatic pairing, the same two-sided handshake `easy-remote-client` performs.
     *
     * Sunshine blocks `getservercert` until the PIN is approved, so the approval has to run beside
     * the handshake rather than after it: [PairingManager] cannot submit the PIN itself (it does not
     * know the Web UI account), and submitting before the session exists is rejected. Hence the
     * paired coroutines — one waits for the handshake, the other polls `GET /api/pin` for the
     * session the handshake just created and posts the PIN to it.
     *
     * The approval side is also what classifies a failure: it is the only one that can tell "the
     * peer refused our account" from "the peer never registered the request" from "the PIN was
     * refused". So it runs first with a short budget, and only an inconclusive answer lets the
     * handshake have the final word.
     *
     * Foundation Sunshine needs neither step: `POST /api/qr-pair` hands out a preset PIN and the
     * server consumes it when `getservercert` arrives.
     */
    private suspend fun autoPair(
        manager: ComputerManagerService.ComputerManagerBinder,
        host: ComputerDetails,
        http: NvHTTP,
        endpoint: SunshineEndpoint,
    ): PairOutcome = coroutineScope {
        val pin = if (endpoint.isFoundation) {
            when (val preset = SunshineWebUi.presetPin(endpoint)) {
                is PresetPin.Ok -> preset.pin
                PresetPin.Unauthorized -> return@coroutineScope PairOutcome.CredsRejected
                // The peer claims to be the foundation flavour but would not hand out a PIN;
                // guessing "official" instead would create a session nothing can approve.
                PresetPin.Unavailable -> return@coroutineScope PairOutcome.NoPendingRequest
            }
        } else {
            PairingManager.generatePinString()
        }

        val pairing = async(Dispatchers.IO) { manager.pairComputer(host, http, pin) }
        val approval = if (endpoint.isFoundation) {
            null
        } else {
            async(Dispatchers.IO) { approvePin(endpoint, pin) }
        }

        // Wait for the approval first: on a wrong account it answers within one request, and
        // cancelling the handshake then saves the user the full timeout.
        if (approval != null) {
            val verdict = withTimeoutOrNull(APPROVAL_TIMEOUT_MS) { approval.await() }
            val failure = when (verdict) {
                Approval.Unauthorized -> PairOutcome.CredsRejected
                Approval.Rejected -> PairOutcome.PinRejected
                Approval.Absent -> PairOutcome.NoPendingRequest
                // Accepted, Unknown, or no verdict at all: the handshake decides.
                else -> null
            }
            if (failure != null) {
                // Both halves are abandoned together: `coroutineScope` waits for its children, so a
                // still-polling approval would otherwise hold the reply back for its own timeout.
                pairing.cancel()
                approval.cancel()
                return@coroutineScope failure
            }
        }

        val result = withTimeoutOrNull(PAIR_TIMEOUT_MS) { pairing.await() }
        // The handshake result is authoritative from here: an approval that is still polling can no
        // longer change the verdict, so it must not delay it either.
        approval?.cancel()
        if (result == null) {
            // The blocking socket read cannot be interrupted, so it is abandoned and will end when
            // Sunshine expires the session. The UI must not stay on a spinner until then.
            pairing.cancel()
            LimeLog.warning("Pairing with ${endpoint.host} timed out")
            PairOutcome.Timeout
        } else {
            finishPair(manager, host, result)
        }
    }

    /**
     * Runs the client side of the approval: find the session the handshake registered, post the
     * PIN, and report what the peer said about it.
     *
     * A request that ends without an answer is [Approval.Unknown] rather than a failure — the POST
     * blocks server-side until the handshake finishes, so a client-side timeout is expected even
     * when the pairing succeeds.
     */
    private suspend fun approvePin(endpoint: SunshineEndpoint, pin: String): Approval =
        when (val lookup = SunshineWebUi.pendingPairingId(endpoint)) {
            is PendingLookup.Found -> when (
                SunshineWebUi.approve(endpoint, lookup.id, pin, clientName())
            ) {
                PinSubmission.Accepted -> Approval.Accepted
                PinSubmission.Rejected -> Approval.Rejected
                PinSubmission.Unauthorized -> Approval.Unauthorized
                PinSubmission.Unknown -> Approval.Unknown
            }

            PendingLookup.Unauthorized -> Approval.Unauthorized
            PendingLookup.Absent -> Approval.Absent
        }

    /** What the approval side concluded, before it is folded into a [PairOutcome]. */
    private enum class Approval {
        Accepted,
        Rejected,
        Unauthorized,
        Absent,
        Unknown,
    }

    /** Maps a handshake result to the UI outcome and records the pair name on success. */
    private fun finishPair(
        manager: ComputerManagerService.ComputerManagerBinder,
        host: ComputerDetails,
        result: PairingManager.PairResult,
    ): PairOutcome = when (result.state) {
        PairingManager.PairState.PAIRED -> {
            host.uuid?.let { uuid ->
                appContext.getSharedPreferences(PAIR_NAME_PREFS, Context.MODE_PRIVATE)
                    .edit()
                    .putString(uuid, result.pairName)
                    .apply()
                manager.invalidateStateForComputer(uuid)
            }
            PairOutcome.Success
        }

        PairingManager.PairState.PIN_WRONG -> PairOutcome.PinRejected
        PairingManager.PairState.ALREADY_IN_PROGRESS -> PairOutcome.InProgress
        else -> PairOutcome.Failed(null)
    }

    /** True when the host already trusts this client, so the UI can skip the PIN dialog. */
    suspend fun isPaired(host: ComputerDetails): Boolean = try {
        withContext(Dispatchers.IO) {
            httpFor(host, binder()).getPairState() == PairingManager.PairState.PAIRED
        }
    } catch (failure: Exception) {
        false
    }

    /**
     * Starts a session on the host's desktop app, using the same launcher as the classic UI.
     *
     * False means "nothing was started" — either the host is not paired yet (the caller should ask
     * for pairing first) or it advertises no apps at all.
     */
    suspend fun openDesktop(host: ComputerDetails): Boolean = try {
        withContext(Dispatchers.IO) {
            val manager = binder()
            val http = httpFor(host, manager)
            if (http.getPairState() != PairingManager.PairState.PAIRED) {
                false
            } else {
                val apps = http.getAppList()
                val app = apps.firstOrNull { it.appName.equals(NvApp.DESKTOP_APP_NAME, true) }
                    ?: apps.firstOrNull()
                if (app == null) {
                    false
                } else {
                    withContext(Dispatchers.Main) {
                        ServerHelper.doStart(activity, app, host, manager)
                    }
                    true
                }
            }
        }
    } catch (failure: Exception) {
        false
    }

    /**
     * Forgets a device: drops Moonlight's host record (certificate, pairing state, routes) and the
     * `pair_name_map` entry that [com.limelight.Game] reads back.
     *
     * The lookup goes through the host database rather than the network, so this also works for a
     * device that is currently offline — which is exactly when a stale record is most annoying.
     * True means the call completed (whether or not there was anything to remove); the caller then
     * drops the roster entry.
     */
    suspend fun forget(peer: PeerDevice): Boolean = try {
        withContext(Dispatchers.IO) {
            val manager = binder()
            val ip = peer.virtualIp
            val lease = ip?.let { LanDirectForwards.existingLease(appContext, it) }
            val database = ComputerDatabaseManager(appContext)
            val target = try {
                database.getAllComputers().firstOrNull { it.matchesAddress(ip) || it.matchesAddress(lease) }
            } finally {
                database.close()
            }
            if (target != null) {
                target.uuid?.let { uuid ->
                    appContext.getSharedPreferences(PAIR_NAME_PREFS, Context.MODE_PRIVATE)
                        .edit()
                        .remove(uuid)
                        .apply()
                }
                manager.removeComputer(target)
            }
            true
        }
    } catch (failure: Exception) {
        false
    }

    /** Whether this host record is the one reachable at [ip] on any of its known addresses. */
    private fun ComputerDetails.matchesAddress(ip: String?): Boolean {
        if (ip.isNullOrEmpty()) {
            return false
        }
        return listOfNotNull(manualAddress, localAddress, remoteAddress, activeAddress)
            .any { it.address == ip }
    }

    private fun httpFor(
        host: ComputerDetails,
        manager: ComputerManagerService.ComputerManagerBinder,
    ): NvHTTP = NvHTTP(        ServerHelper.getCurrentAddressFromComputer(host),
        host.httpsPort,
        manager.getUniqueId(),
        clientName(),
        host.serverCert,
        PlatformBinding.getCryptoProvider(appContext)
    )

    /** The name Sunshine shows in its pairing prompt; same source the classic UI uses. */
    private fun clientName(): String =
        Settings.Global.getString(appContext.contentResolver, "device_name")
            ?.takeIf { it.isNotBlank() }
            ?: DEFAULT_CLIENT_NAME

    private companion object {
        const val BIND_TIMEOUT_MS = 5_000L
        const val PORT_PROBE_TIMEOUT_MS = 1_200

        /**
         * Upper bound for a whole automatic handshake. Sunshine's own pairing session expires well
         * before this, so the wait is only a guard against a peer that stopped answering.
         */
        const val PAIR_TIMEOUT_MS = 25_000L

        /**
         * How long the approval side gets before the handshake is allowed to decide.
         *
         * One poll window plus one request (see `SunshineWebUi`), with a little slack: enough for a
         * wrong account to come back as 401 and short enough that the user is not left waiting.
         */
        const val APPROVAL_TIMEOUT_MS = 7_000L

        const val PAIR_NAME_PREFS = "pair_name_map"
        const val DEFAULT_CLIENT_NAME = "moonlight-vplus"

        /** easy-remote's bundled Sunshine first, then a stock install's default. */
        val HTTP_PORT_CANDIDATES = intArrayOf(48989, NvHTTP.DEFAULT_HTTP_PORT)
    }
}
