package com.limelight.utils.easytier

import android.content.Context
import com.limelight.LimeLog

/**
 * Hands every enrolled host its own `127.0.0.X` address, stable across app restarts.
 *
 * The no-TUN instance binds its forwards on loopback, so the address Moonlight connects to is this
 * lease: two hosts sharing one address would collide in Moonlight's host records (keyed by address)
 * and in the forwards themselves. Allocation is persisted because Moonlight stores the address it
 * last saw, and switching a host's lease would orphan that record.
 */
internal object LanDirectLoopbacks {
    private const val PREFS = "lan_direct_loopbacks"
    private const val FIRST_OCTET = 3
    private const val LAST_OCTET = 254
    private val lock = Any()

    /** The host's lease if it was ever allocated, without allocating a new one. */
    fun existing(context: Context, hostUuid: String): String? = synchronized(lock) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(hostUuid, null)
            ?.takeIf(LanDirectConfig::isDirectLoopback)
    }

    /** The host's lease, allocated on first use. */
    fun address(context: Context, hostUuid: String): String = synchronized(lock) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        prefs.getString(hostUuid, null)
            ?.takeIf(LanDirectConfig::isDirectLoopback)
            ?.let { return@synchronized it }

        val used = prefs.all.values
            .filterIsInstance<String>()
            .filter(LanDirectConfig::isDirectLoopback)
            .toSet()
        val address = (FIRST_OCTET..LAST_OCTET)
            .firstOrNull { "127.0.0.$it" !in used }
            ?.let { "127.0.0.$it" }
            ?: run {
                LimeLog.warning("Loopback lease pool is exhausted; reusing ${LanDirectConfig.LOOPBACK}")
                LanDirectConfig.LOOPBACK
            }
        // commit(): the lease has to survive a crash right after the instance starts.
        prefs.edit().putString(hostUuid, address).commit()
        LimeLog.info("Allocated loopback lease $address")
        address
    }
}
