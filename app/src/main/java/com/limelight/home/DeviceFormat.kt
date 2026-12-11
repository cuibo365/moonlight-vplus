package com.limelight.home

import java.util.Locale
import kotlin.math.roundToInt

/**
 * Formats a latency the way the desktop client does: one decimal below 10 ms (where the difference
 * between 2.4 and 7.9 is meaningful), whole milliseconds above it.
 *
 * Returns just the number — the "ms" unit lives in the string resource so it stays translatable.
 */
internal fun formatLatencyValue(ms: Double?): String? {
    if (ms == null || !ms.isFinite() || ms <= 0.0) {
        return null
    }
    return if (ms < 10.0) {
        String.format(Locale.US, "%.1f", ms)
    } else {
        String.format(Locale.US, "%d", ms.roundToInt())
    }
}
