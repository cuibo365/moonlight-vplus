package com.limelight.home

import android.util.Base64
import com.limelight.LimeLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.Proxy
import java.net.URL
import java.security.SecureRandom
import java.security.cert.X509Certificate
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager

/**
 * Where a peer's Sunshine listens, as reported by its discovery service.
 *
 * The mesh (EasyTier) only tells us virtual IPs — Sunshine's ports are configurable and our own
 * desktop bundle does not use the stock ones. `easy-remote-svc` on the controlled machine answers
 * `GET /sunshine` on a fixed port with the Web UI address and the Web UI credentials, which is
 * exactly what automatic pairing needs; nothing here guesses a port. Mirrors
 * `easy-remote-client/src-tauri/src/discovery.rs`.
 *
 * [webPort] is Sunshine's Web UI port; the GameStream HTTP port is one below it and the HTTPS port
 * five below that (`LanDirectConfig.HTTPS_OFFSET`), so every other port is derived from this one
 * value on our side.
 */
internal data class SunshineEndpoint(
    val host: String,
    /** `http` or `https`, taken verbatim from the peer's Web UI address. */
    val scheme: String,
    val webPort: Int,
    /** `official` / `foundation`; decides which automatic pairing flow is used. */
    val flavor: String,
    val username: String,
    val password: String,
) {
    val httpPort: Int get() = webPort - 1

    val webBase: String get() = "$scheme://$host:$webPort"

    val isFoundation: Boolean get() = flavor.equals(FLAVOR_FOUNDATION, true)

    companion object {
        const val FLAVOR_FOUNDATION = "foundation"
        const val DEFAULT_WEBUI_PORT = 48990
    }
}

/**
 * Client half of the peer discovery service.
 *
 * The service answers only inside the virtual network and only to HTTP Basic credentials that match
 * a network it knows: username = network name, password = network secret. Those are the same values
 * the sign-in form stores, so the phone can authenticate without a second password.
 *
 * Everything is best-effort: an unreachable or absent service returns null and the caller falls
 * back to Moonlight's manual pairing, because a peer may well be a stock Sunshine install that the
 * user manages by hand.
 */
internal object SunshineDiscovery {

    /** Fixed port of `easy-remote-svc`'s discovery listener (must match the desktop side). */
    private const val PORT = 12011
    private const val TIMEOUT_MS = 3_000

    suspend fun find(
        host: String,
        networkName: String,
        networkSecret: String,
    ): SunshineEndpoint? = withContext(Dispatchers.IO) {
        parse(host, fetch(host, networkName, networkSecret))
    }

    /**
     * Blocking variant for `LanDirectRuntime.connect()`, which runs on its own worker thread and
     * cannot suspend. Same request and same parsing as [find].
     */
    fun findBlocking(
        host: String,
        networkName: String,
        networkSecret: String,
    ): SunshineEndpoint? = parse(host, fetch(host, networkName, networkSecret))

    private fun fetch(host: String, networkName: String, networkSecret: String): String? {
        if (host.isEmpty() || networkName.isEmpty()) {
            return null
        }
        return try {
            val connection = URL("http://$host:$PORT/sunshine").openConnection(Proxy.NO_PROXY) as HttpURLConnection
            connection.connectTimeout = TIMEOUT_MS
            connection.readTimeout = TIMEOUT_MS
            connection.setRequestProperty("Authorization", basic(networkName, networkSecret))
            connection.setRequestProperty("Connection", "close")
            try {
                if (connection.responseCode != HttpURLConnection.HTTP_OK) {
                    // 401 = 对端不认识这套网络凭据（两台设备不在同一个网络）。
                    LimeLog.info("Discovery at $host:$PORT answered ${connection.responseCode}")
                    null
                } else {
                    connection.inputStream.bufferedReader().use { it.readText() }
                }
            } finally {
                connection.disconnect()
            }
        } catch (failure: Exception) {
            // Nothing listening (stock Sunshine without our service) or the tunnel is still coming
            // up; both are normal, the caller degrades to manual pairing.
            null
        }
    }

    private fun parse(host: String, body: String?): SunshineEndpoint? {
        val json = body?.let { runCatching { JSONObject(it) }.getOrNull() } ?: return null
        val (scheme, webPort) = parseWebUi(json.optString("webui_url")) ?: return null
        return SunshineEndpoint(
            host = host,
            scheme = scheme,
            webPort = webPort,
            flavor = json.optString("flavor"),
            username = json.optString("username").ifEmpty { DEFAULT_WEB_USER },
            password = json.optString("password").ifEmpty { DEFAULT_WEB_PASSWORD },
        )
    }

    /**
     * `https://127.0.0.1:48990/` → `("https", 48990)`. The host is always replaced by the peer's
     * virtual IP: the discovered address is the peer's own localhost.
     */
    private fun parseWebUi(raw: String): Pair<String, Int>? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) {
            return null
        }
        val scheme = when {
            trimmed.startsWith("http://") -> "http"
            else -> "https"
        }
        val rest = trimmed.removePrefix("http://").removePrefix("https://")
        val hostPort = rest.substringBefore('/')
        val port = hostPort.substringAfterLast(':', "")
            .takeIf { it.isNotEmpty() && it.all(Char::isDigit) }
            ?.toIntOrNull()
            ?: SunshineEndpoint.DEFAULT_WEBUI_PORT
        return scheme to port
    }

    private const val DEFAULT_WEB_USER = "sunshine"
    private const val DEFAULT_WEB_PASSWORD = "sunshine"
}

/** What one Web UI call produced, in the only terms the pairing flow reacts to. */
internal sealed interface WebUiReply {
    /** 2xx; [body] is whatever the endpoint answered. */
    data class Ok(val body: String) : WebUiReply

    /** 401/403 — the account from the discovery payload does not belong to this Sunshine. */
    data object Unauthorized : WebUiReply

    /** Any other non-2xx code, or no answer at all ([NO_RESPONSE]). */
    data class Failed(val code: Int) : WebUiReply

    companion object {
        const val NO_RESPONSE = -1
    }
}

/** Result of looking for the pairing request that our `getservercert` just created. */
internal sealed interface PendingLookup {
    data class Found(val id: String) : PendingLookup

    /** The Web UI refused the account, so there is nothing to look for. */
    data object Unauthorized : PendingLookup

    /** Reachable but no request showed up in the window — the peer never saw us. */
    data object Absent : PendingLookup
}

/** Result of submitting a PIN. */
internal enum class PinSubmission {
    /** The server took the PIN and finished the handshake. */
    Accepted,

    /** The server answered `status: false` — wrong PIN, or the session expired. */
    Rejected,

    /** The Web UI refused the account. */
    Unauthorized,

    /** No usable answer (timeout included): the handshake result has to decide. */
    Unknown,
}

/** Result of asking a foundation build for a preset PIN. */
internal sealed interface PresetPin {
    data class Ok(val pin: String) : PresetPin

    data object Unauthorized : PresetPin

    /** The peer did not hand one out — wrong flavour, or its Sunshine is not responding. */
    data object Unavailable : PresetPin
}

/**
 * The few Sunshine Web UI endpoints automatic pairing needs.
 *
 * Both supported flavours expose the same Basic-auth API but disagree on who chooses the PIN:
 *
 *  - **official**: the client picks a 4-digit PIN and pushes it to `POST /api/pin` once the
 *    handshake has registered a pending session (`GET /api/pin` lists them);
 *  - **foundation**: the client asks `POST /api/qr-pair` for a preset PIN and the server consumes
 *    it by itself when `getservercert` arrives, so there is nothing to approve.
 *
 * Every call is bounded by [TIMEOUT_MS]: these are control-plane requests inside an established
 * tunnel, where a healthy peer answers in milliseconds. Waiting longer only means staring at a
 * spinner while the peer is off, so a slow answer is treated as no answer.
 *
 * The Web UI is HTTPS with a self-signed certificate on a tunnel address, and its port/password are
 * per-install values the discovery service just handed us, so certificate pinning would only ever
 * fail; the trust manager below is deliberately permissive. This channel never carries the stream.
 */
internal object SunshineWebUi {

    /** Connect and read budget of a single request. */
    private const val TIMEOUT_MS = 3_000
    private const val POLL_INTERVAL_MS = 200L
    /** How long the pending pairing may take to appear after the handshake started. */
    private const val POLL_TIMEOUT_MS = 3_000L

    /**
     * Waits for the pending pairing our `getservercert` just created and returns its id.
     *
     * The session outlives neither a wrong PIN nor a timeout, so this is only a rendezvous: the
     * caller submits the PIN immediately and lets Sunshine drive the rest of the handshake.
     */
    suspend fun pendingPairingId(endpoint: SunshineEndpoint): PendingLookup {
        val deadline = System.currentTimeMillis() + POLL_TIMEOUT_MS
        while (true) {
            when (val reply = request(endpoint, "/api/pin", "GET")) {
                is WebUiReply.Ok -> {
                    val id = pairingIdOf(reply.body)
                    if (!id.isNullOrEmpty()) {
                        return PendingLookup.Found(id)
                    }
                }

                WebUiReply.Unauthorized -> return PendingLookup.Unauthorized
                is WebUiReply.Failed -> Unit
            }
            if (System.currentTimeMillis() >= deadline) {
                return PendingLookup.Absent
            }
            delay(POLL_INTERVAL_MS)
        }
    }

    /**
     * Submits the PIN for [pairingId].
     *
     * This endpoint blocks server-side until the handshake completes (Sunshine waits on a condition
     * variable), so the answer is very often a read timeout even when the pairing worked — hence
     * [PinSubmission.Unknown], which the caller must not treat as a failure. Only an explicit
     * rejection or an auth error is conclusive.
     */
    suspend fun approve(
        endpoint: SunshineEndpoint,
        pairingId: String,
        pin: String,
        name: String,
    ): PinSubmission {
        val body = JSONObject()
            .put("pairing_id", pairingId)
            .put("pin", pin)
            .put("name", name)
        return when (val reply = request(endpoint, "/api/pin", "POST", body)) {
            is WebUiReply.Ok -> {
                val accepted = runCatching { jsonBool(JSONObject(reply.body).opt("status")) }
                    .getOrDefault(false)
                if (accepted) PinSubmission.Accepted else PinSubmission.Rejected
            }

            WebUiReply.Unauthorized -> PinSubmission.Unauthorized
            is WebUiReply.Failed -> {
                LimeLog.info("Sunshine PIN submission ended without a verdict: ${reply.code}")
                PinSubmission.Unknown
            }
        }
    }

    /** Foundation only: a preset PIN the peer already holds, valid for a couple of minutes. */
    suspend fun presetPin(endpoint: SunshineEndpoint): PresetPin =
        when (val reply = request(endpoint, "/api/qr-pair", "POST")) {
            is WebUiReply.Ok -> {
                val json = runCatching { JSONObject(reply.body) }.getOrNull()
                val pin = json?.optString("pin").orEmpty()
                if (json != null && jsonBool(json.opt("status")) && pin.isNotEmpty()) {
                    PresetPin.Ok(pin)
                } else {
                    PresetPin.Unavailable
                }
            }

            WebUiReply.Unauthorized -> PresetPin.Unauthorized
            is WebUiReply.Failed -> {
                LimeLog.info("Sunshine /api/qr-pair failed: ${reply.code}")
                PresetPin.Unavailable
            }
        }

    /** `{"pairings":[{"id":...}]}` → the id of the most recently registered session. */
    private fun pairingIdOf(body: String): String? = runCatching {
        val pairings = JSONObject(body).optJSONArray("pairings")
        if (pairings == null || pairings.length() == 0) {
            null
        } else {
            pairings.optJSONObject(pairings.length() - 1)?.optString("id")
        }
    }.getOrNull()

    private fun request(
        endpoint: SunshineEndpoint,
        path: String,
        method: String,
        json: JSONObject? = null,
    ): WebUiReply {
        val connection = URL(endpoint.webBase + path).openConnection() as HttpURLConnection
        if (connection is HttpsURLConnection) {
            connection.sslSocketFactory = trustAllContext.socketFactory
            connection.hostnameVerifier = javax.net.ssl.HostnameVerifier { _, _ -> true }
        }
        return try {
            connection.connectTimeout = TIMEOUT_MS
            connection.readTimeout = TIMEOUT_MS
            connection.requestMethod = method
            connection.setRequestProperty("Authorization", basic(endpoint.username, endpoint.password))
            // Sunshine closes the socket after every response without advertising it; asking for
            // `close` stops the client from reusing a connection the server already dropped.
            connection.setRequestProperty("Connection", "close")
            if (json != null) {
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", "application/json")
                connection.outputStream.use { it.write(json.toString().toByteArray()) }
            }
            when (val code = connection.responseCode) {
                HttpURLConnection.HTTP_UNAUTHORIZED, HttpURLConnection.HTTP_FORBIDDEN ->
                    WebUiReply.Unauthorized

                in 200..299 -> {
                    val body = connection.inputStream.bufferedReader().use { it.readText() }
                    WebUiReply.Ok(body)
                }

                else -> {
                    // Drain the error stream so the connection can be closed cleanly.
                    connection.errorStream?.bufferedReader()?.use { it.readText() }
                    WebUiReply.Failed(code)
                }
            }
        } catch (failure: IOException) {
            // Timeout, reset, or nothing listening: all the same to the caller.
            WebUiReply.Failed(WebUiReply.NO_RESPONSE)
        } finally {
            connection.disconnect()
        }
    }

    /** Sunshine answers booleans as `true` and, in the ptree flavour, as `"true"`. */
    private fun jsonBool(value: Any?): Boolean = when (value) {
        is Boolean -> value
        is Number -> value.toInt() != 0
        is String -> value.equals("true", true) || value == "1"
        else -> false
    }

    private val trustAllContext: SSLContext by lazy {
        SSLContext.getInstance("TLS").apply {
            init(
                null,
                arrayOf<TrustManager>(object : X509TrustManager {
                    override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
                    override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
                    override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
                }),
                SecureRandom()
            )
        }
    }
}

/** `Authorization: Basic …` for a username/password pair. */
private fun basic(username: String, password: String): String =
    "Basic " + Base64.encodeToString("$username:$password".toByteArray(), Base64.NO_WRAP)
