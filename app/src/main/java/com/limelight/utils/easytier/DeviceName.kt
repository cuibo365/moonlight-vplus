package com.limelight.utils.easytier

import android.content.Context
import android.os.Build
import android.provider.Settings

/**
 * EasyTier cuts hostnames to 32 chars (`FileConfig::get_hostname` in `common/config.rs`), so refuse
 * anything longer instead of letting the core silently truncate.
 */
internal const val MAX_DEVICE_NAME = 32

/**
 * The name announced when the device-name field is left empty, mirroring the desktop client's
 * "blank means the machine's hostname" rule.
 *
 * EasyTier has the same fallback itself (`gethostname()` when the config value is empty), but on
 * Android that reads the kernel hostname, which is the constant `localhost` -- not the name the
 * user gave the phone in Settings, and not something an app can change. So the substitution has to
 * happen here, before the value reaches the TOML.
 *
 * Order: the user-set Android device name, then the model, then a literal. Cut to
 * [MAX_DEVICE_NAME] because the core would do it anyway, only less visibly.
 */
internal fun defaultDeviceName(context: Context): String {
    val custom = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N_MR1) {
        Settings.Global.getString(context.contentResolver, Settings.Global.DEVICE_NAME)
    } else {
        null
    }
    val name = custom?.trim().takeUnless { it.isNullOrEmpty() } ?: Build.MODEL.trim()
    return name.take(MAX_DEVICE_NAME).ifBlank { "Android" }
}
