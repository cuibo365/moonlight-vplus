package com.limelight.utils.easytier

import android.content.Context

/**
 * Which transport mode the signed-in network runs in.
 *
 * TUN mode (the default): [com.easytier.jni.EasyTierVpnService] establishes a VPN interface and
 * the core routes peer virtual IPs itself. no-TUN mode: the config carries `no_tun = true`, no
 * VPN consent is needed and [LanDirectForwards] patches `127.0.0.X` port forwards into the
 * running instance. The choice is made on the sign-in screen and persisted next to the TOML.
 */
internal object EasyTierTunnelMode {
    internal const val KEY_TUN_MODE = "tun_mode"

    private fun prefs(context: Context) =
        context.getSharedPreferences(EasyTierController.EASYTIER_PREFS, Context.MODE_PRIVATE)

    fun isTunEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_TUN_MODE, true)

    fun setTunEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_TUN_MODE, enabled).apply()
    }
}
