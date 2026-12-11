package com.limelight.home

import android.content.Context
import androidx.annotation.StringRes
import com.limelight.R
import com.limelight.utils.easytier.EASYTIER_DEFAULT_HOSTNAME
import com.limelight.utils.easytier.EasyTierController
import com.limelight.utils.easytier.EasyTierTomlCodec

/**
 * The values the sign-in screen collects, mirroring the easy-remote desktop client.
 *
 * There is no registry and no account server: the "credentials" are just the EasyTier network
 * identity (name + secret) plus the address of a shared rendezvous node and this device's fixed
 * virtual IP. Every client that wants to see the others has to enter the same name/secret and a
 * unique IP, so the screen can only explain the rule — it cannot enforce it across devices.
 *
 * [deviceName] is not a credential: it is the `hostname` EasyTier announces, i.e. the name the
 * other devices see in their lists. It used to be hard-coded to `moonlight-V+`.
 */
internal data class LoginDraft(
    val deviceName: String = EASYTIER_DEFAULT_HOSTNAME,
    val node: String = "",
    val networkName: String = "",
    val networkSecret: String = "",
    val virtualIp: String = "",
)

internal enum class LoginError(@StringRes val messageRes: Int) {
    DeviceNameMissing(R.string.home_login_error_device_missing),
    DeviceNameTooLong(R.string.home_login_error_device_too_long),
    NodeMissing(R.string.home_login_error_node_missing),
    NodeScheme(R.string.home_login_error_node_scheme),
    NameMissing(R.string.home_login_error_name_missing),
    SecretMissing(R.string.home_login_error_secret_missing),
    IpInvalid(R.string.home_login_error_ip_invalid),
}

/** `tcp://host:port`, `udp://host:11010`, `wss://…` — the scheme is what EasyTier needs. */
private val NODE_SCHEME = Regex("^[A-Za-z][A-Za-z0-9+.\\-]*://")

private val IPV4 = Regex(
    "^((25[0-5]|2[0-4]\\d|1\\d\\d|[1-9]?\\d)\\.){3}(25[0-5]|2[0-4]\\d|1\\d\\d|[1-9]?\\d)$"
)

/** Trims the fields a user is likely to paste with stray spaces; the secret is kept verbatim. */
internal fun LoginDraft.normalized(): LoginDraft = copy(
    deviceName = deviceName.trim(),
    node = node.trim(),
    networkName = networkName.trim(),
    virtualIp = virtualIp.trim(),
)

internal fun LoginDraft.validate(): LoginError? {
    if (deviceName.isEmpty()) return LoginError.DeviceNameMissing
    // The hostname ends up in TOML and in every peer's device list; keep it short enough to render
    // on one line and avoid the empty/whitespace cases the native side rejects.
    if (deviceName.length > MAX_DEVICE_NAME) return LoginError.DeviceNameTooLong
    if (node.isEmpty()) return LoginError.NodeMissing
    if (!NODE_SCHEME.containsMatchIn(node)) return LoginError.NodeScheme
    if (networkName.isEmpty()) return LoginError.NameMissing
    if (networkSecret.isEmpty()) return LoginError.SecretMissing
    if (!IPV4.matches(virtualIp)) return LoginError.IpInvalid
    return null
}

private const val MAX_DEVICE_NAME = 32

/**
 * Reads and writes the one source of truth we already have: the EasyTier TOML in
 * `easytier_preferences`. Wiring the screen through [EasyTierTomlCodec] keeps the document
 * identical to what the existing control panel writes, so switching between the two never
 * produces two dialects of the same file.
 *
 * Note the codec only understands the keys the panel exposes. Anything else in the document
 * (mtu, disable_relay_data, …) is dropped on write — the same trade-off the panel already makes.
 */
internal object LoginSession {

    /** Written next to the TOML: the config alone cannot tell "signed in" from "never touched". */
    private const val KEY_SIGNED_IN = "direct_session_active"

    private fun prefs(context: Context) =
        context.getSharedPreferences(EasyTierController.EASYTIER_PREFS, Context.MODE_PRIVATE)

    /** Signed in = the flag is set *and* the stored values still pass validation. */
    fun isSignedIn(context: Context): Boolean {
        if (!prefs(context).getBoolean(KEY_SIGNED_IN, false)) {
            return false
        }
        return draft(context).validate() == null
    }

    fun draft(context: Context): LoginDraft {
        val config = EasyTierTomlCodec.parseConfig(EasyTierController.readConfig(context))
        return LoginDraft(
            deviceName = config.hostname.ifBlank { EASYTIER_DEFAULT_HOSTNAME },
            node = config.peers.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() }
                .orEmpty(),
            networkName = config.networkName,
            networkSecret = config.networkSecret,
            virtualIp = config.ipv4,
        )
    }

    /**
     * Persists the values and marks the session active in a single write, so there is no window
     * where the flag says "signed in" but the config is missing.
     *
     * The typed node replaces the first peer; any additional rendezvous nodes already configured
     * are kept behind it instead of being silently thrown away.
     */
    fun signIn(context: Context, draft: LoginDraft): Boolean {
        val current = EasyTierTomlCodec.parseConfig(EasyTierController.readConfig(context))
        val extraPeers = current.peers.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() && it != draft.node }
            .toList()

        val merged = current.copy(
            hostname = draft.deviceName,
            networkName = draft.networkName,
            networkSecret = draft.networkSecret,
            ipv4 = draft.virtualIp,
            peers = (listOf(draft.node) + extraPeers).joinToString("\n"),
        )

        return prefs(context).edit()
            .putString(EasyTierController.KEY_TOML_CONFIG, EasyTierTomlCodec.build(merged))
            .putBoolean(KEY_SIGNED_IN, true)
            .commit()
    }

    fun signOut(context: Context) {
        prefs(context).edit().putBoolean(KEY_SIGNED_IN, false).apply()
    }
}
