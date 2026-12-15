package com.limelight.home

import android.content.Context
import androidx.annotation.StringRes
import com.limelight.R
import com.limelight.utils.easytier.MAX_DEVICE_NAME
import com.limelight.utils.easytier.EasyTierController
import com.limelight.utils.easytier.EasyTierTomlCodec
import com.limelight.utils.easytier.EasyTierTunnelMode
import com.limelight.utils.easytier.defaultDeviceName

/**
 * The values the sign-in screen collects, mirroring the easy-remote desktop client.
 *
 * There is no registry and no account server: the "credentials" are just the EasyTier network
 * identity (name + secret) plus the address of a shared rendezvous node and this device's fixed
 * virtual IP. Every client that wants to see the others has to enter the same name/secret and a
 * unique IP, so the screen can only explain the rule — it cannot enforce it across devices.
 *
 * [deviceName] is not a credential: it is the `hostname` EasyTier announces, i.e. the name the
 * other devices see in their lists. Leaving it empty is allowed and means "use this device's own
 * name", the same rule the desktop client applies to its hostname field. [LoginScreen] fills the
 * real name in on submit, so the stored TOML never contains a blank hostname.
 */
internal data class LoginDraft(
    val deviceName: String = "",
    val node: String = "",
    val networkName: String = "",
    val networkSecret: String = "",
    val virtualIp: String = "",
    /** True (default) = TUN/VpnService; false = no-TUN with loopback port forwards. */
    val tunMode: Boolean = true,
)

internal enum class LoginError(@StringRes val messageRes: Int) {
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
    // An empty device name passes: LoginScreen substitutes this device's own name on submit and
    // LoginSession does the same before writing TOML, which is what the desktop client does with a
    // blank hostname. Only an over-long one is rejected -- the core would silently cut it to 32.
    if (deviceName.length > MAX_DEVICE_NAME) return LoginError.DeviceNameTooLong
    if (node.isEmpty()) return LoginError.NodeMissing
    if (!NODE_SCHEME.containsMatchIn(node)) return LoginError.NodeScheme
    if (networkName.isEmpty()) return LoginError.NameMissing
    if (networkSecret.isEmpty()) return LoginError.SecretMissing
    if (!IPV4.matches(virtualIp)) return LoginError.IpInvalid
    return null
}

/**
 * Reads and writes the one source of truth we already have: the EasyTier TOML in
 * `easytier_preferences`. Wiring the screen through [EasyTierTomlCodec] keeps the document
 * identical to what the existing control panel writes, so switching between the two never
 * produces two dialects of the same file.
 *
 * Note the codec only understands the keys the panel exposes. Anything else in the document
 * (`[secure_mode]`, `[[port_forward]]`, `credential_file`, …) is dropped on write — the same
 * trade-off the panel already makes.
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

    /**
     * What the form shows when the user signs out: the network that is still stored, so switching
     * back is one tap. Returns null when nothing was ever saved -- then the caller shows an empty
     * form instead of the shipped template (`10.0.0.1/24`, `easytier`, `tcp://public.easytier.top`).
     */
    fun savedDraft(context: Context): LoginDraft? =
        if (prefs(context).contains(EasyTierController.KEY_TOML_CONFIG)) draft(context) else null

    fun draft(context: Context): LoginDraft {
        val config = EasyTierTomlCodec.parseConfig(EasyTierController.readConfig(context))
        return LoginDraft(
            // A blank hostname can only come from an old or hand-edited config; showing this
            // device's own name is more useful than an empty field, and it is what a new sign-in
            // would store anyway.
            deviceName = config.hostname.ifBlank { defaultDeviceName(context) },
            node = config.peers.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() }
                .orEmpty(),
            networkName = config.networkName,
            networkSecret = config.networkSecret,
            virtualIp = config.ipv4,
            tunMode = EasyTierTunnelMode.isTunEnabled(context),
        )
    }

    /**
     * Persists the values and marks the session active in a single write, so there is no window
     * where the flag says "signed in" but the config is missing.
     *
     * The typed node becomes the only rendezvous peer. Older builds appended whatever was already
     * in the config behind it, so a mistyped address stayed in the list forever and kept showing
     * up in the edit page.
     */
    fun signIn(context: Context, draft: LoginDraft): Boolean {
        val current = EasyTierTomlCodec.parseConfig(EasyTierController.readConfig(context))

        val merged = current.copy(
            hostname = draft.deviceName,
            networkName = draft.networkName,
            networkSecret = draft.networkSecret,
            ipv4 = draft.virtualIp,
            peers = draft.node,
        )

        return prefs(context).edit()
            .putString(
                EasyTierController.KEY_TOML_CONFIG,
                EasyTierTomlCodec.build(merged, defaultDeviceName(context))
            )
            .putBoolean(KEY_SIGNED_IN, true)
            .putBoolean(EasyTierTunnelMode.KEY_TUN_MODE, draft.tunMode)
            .commit()
    }

    fun signOut(context: Context) {
        prefs(context).edit().putBoolean(KEY_SIGNED_IN, false).apply()
    }
}
