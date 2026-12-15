package com.limelight.gamemenu.axi

import android.graphics.Color
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.limelight.Game
import com.limelight.R
import com.limelight.binding.video.PerformanceInfo
import com.limelight.nvstream.jni.MoonBridge
import com.limelight.preferences.PreferenceConfiguration
import java.util.Locale

/**
 * Legacy (Axi) performance overlay replica.
 *
 * Layout, colours, sizes and the lite string come from the decoded activity_game.xml / Game of
 * that APK. It is intentionally independent from vplus' PerformanceOverlayManager: Game only
 * installs it and feeds every PerformanceInfo update.
 */
internal class AxiPerfOverlayController private constructor(
    private val activity: Game,
    private val prefConfig: PreferenceConfiguration,
    private val root: View
) {
    private val lite = root.findViewById<TextView>(R.id.axi_perf_lite)
    private val big = root.findViewById<View>(R.id.axi_perf_big)
    private val bigContent = root.findViewById<LinearLayout>(R.id.axi_perf_big_content)

    private var visible = false
    private var liteMode = true
    private var latest: PerformanceInfo? = null
    private var sessionStartMs = 0L

    val isVisible: Boolean get() = visible

    fun toggle() {
        if (visible) hide() else show()
    }

    fun show() {
        visible = true
        root.visibility = View.VISIBLE
        applyMode()
        latest?.let { render(it) }
    }

    fun hide() {
        visible = false
        root.visibility = View.GONE
    }

    /** Same as the legacy long-press on the performance button (switchHUD): flip lite / full. */
    fun toggleMode() {
        liteMode = !liteMode
        visible = true
        root.visibility = View.VISIBLE
        applyMode()
        latest?.let { render(it) }
    }

    fun update(info: PerformanceInfo) {
        if (sessionStartMs == 0L) {
            sessionStartMs = System.currentTimeMillis()
        }
        latest = info
        if (!visible) return
        activity.runOnUiThread {
            if (visible) {
                render(info)
            }
        }
    }

    private fun applyMode() {
        lite.visibility = if (liteMode) View.VISIBLE else View.GONE
        big.visibility = if (liteMode) View.GONE else View.VISIBLE
    }

    private fun render(info: PerformanceInfo) {
        if (liteMode) {
            lite.text = buildLiteText(info)
        } else {
            renderFullRows(info)
        }
    }

    private fun buildLiteText(info: PerformanceInfo): String {
        val context = activity
        val sb = StringBuilder()

        val bandwidth = info.bandWidth
        if (!bandwidth.isNullOrBlank() && bandwidth != "N/A") {
            sb.append(context.getString(R.string.axi_perf_lite_bandwidth, bandwidth)).append("  ")
        }

        val width = if (info.initialWidth > 0) info.initialWidth else prefConfig.width
        val height = if (info.initialHeight > 0) info.initialHeight else prefConfig.height
        sb.append(width).append('x').append(height).append(' ')
        sb.append(shortDecoder(info.decoder)).append("  ")

        val latencyMs = (info.rttInfo ushr 32).toInt().coerceAtLeast(0)
        val decode = if (info.decodeTimeMs >= 0f) {
            String.format(Locale.US, "%.2f ms", info.decodeTimeMs)
        } else {
            "--"
        }
        sb.append(context.getString(R.string.axi_perf_lite_latency, latencyMs, decode))
        sb.append("  ").append(
            context.getString(
                R.string.axi_perf_lite_loss,
                String.format(Locale.US, "%.2f%%", info.lostFrameRate)
            )
        )
        sb.append("  ").append(
            context.getString(
                R.string.axi_perf_lite_fps,
                String.format(Locale.US, "%.2f", info.totalFps)
            )
        )
        return sb.toString()
    }

    private fun renderFullRows(info: PerformanceInfo) {
        bigContent.removeAllViews()

        val width = if (info.initialWidth > 0) info.initialWidth else prefConfig.width
        val height = if (info.initialHeight > 0) info.initialHeight else prefConfig.height
        val hdrSuffix = if (info.isHdrActive) " HDR" else ""
        addPerfRow(R.string.axi_perf_resolution, "${width}x$height$hdrSuffix")

        addPerfRow(R.string.axi_perf_codec, shortDecoder(info.decoder))
        addPerfRow(R.string.axi_perf_target_bitrate, formatBitrate(prefConfig.bitrate))
        addPerfRow(R.string.axi_perf_target_fps, "${prefConfig.fps} FPS")
        addPerfRow(R.string.axi_perf_live_fps, String.format(Locale.US, "%.2f FPS", info.totalFps))
        addPerfRow(
            R.string.axi_perf_video_bitrate,
            info.bandWidth?.takeIf { it.isNotBlank() && it != "N/A" } ?: "--"
        )
        addPerfRow(R.string.axi_perf_video_bytes, formatBytes(MoonBridge.getRtpVideoBytesReceived()))
        addPerfRow(R.string.axi_perf_session_time, formatSessionTime())

        val latencyMs = (info.rttInfo ushr 32).toInt().coerceAtLeast(0)
        val jitterMs = info.rttInfo.toInt().coerceAtLeast(0)
        addPerfRow(
            R.string.axi_perf_network_latency,
            if (latencyMs > 0) activity.getString(R.string.axi_perf_latency_value, latencyMs, jitterMs) else "--"
        )
        addPerfRow(
            R.string.axi_perf_packet_loss,
            String.format(Locale.US, "%.2f%%", info.lostFrameRate)
        )
        addPerfRow(
            R.string.axi_perf_decode_latency,
            if (info.decodeTimeMs >= 0f) String.format(Locale.US, "%.2f ms", info.decodeTimeMs) else "--"
        )
        addPerfRow(
            R.string.axi_perf_host_latency,
            if (info.framesWithHostProcessingLatency > 0) {
                String.format(Locale.US, "%.1f ms", info.aveHostProcessingLatency)
            } else {
                "--"
            }
        )
    }

    private fun addPerfRow(labelRes: Int, value: String) {
        val context = activity
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = if (bigContent.childCount == 0) 0 else dp(12f)
            }
        }
        val label = TextView(context).apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            text = context.getString(labelRes)
            setTextColor(Color.argb(0xCC, 0xDA, 0xE6, 0xFF))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            isSingleLine = true
        }
        val valueView = TextView(context).apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.5f)
            text = value
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
            isSingleLine = true
            ellipsize = TextUtils.TruncateAt.END
        }
        row.addView(label)
        row.addView(valueView)
        bigContent.addView(row)
    }

    private fun dp(value: Float): Int = (activity.resources.displayMetrics.density * value).toInt()

    private fun shortDecoder(name: String?): String {
        val full = name?.trim().orEmpty()
        if (full.isEmpty()) return "--"
        val lower = full.lowercase(Locale.US)
        return when {
            lower.contains("pyrowave") -> "PyroWave"
            lower.contains("hevc") || lower.contains("h265") || lower.contains("265") -> "HEVC"
            lower.contains("avc") || lower.contains("h264") || lower.contains("264") -> "H.264"
            lower.contains("av1") -> "AV1"
            lower.contains("vp9") -> "VP9"
            else -> full.split('.').lastOrNull()?.takeIf { it.isNotBlank() }
                ?.uppercase(Locale.US) ?: full
        }
    }

    private fun formatBitrate(kbps: Int): String {
        if (kbps <= 0) return "--"
        return if (kbps >= 1000) {
            String.format(Locale.US, "%.2f Mbps", kbps / 1000f)
        } else {
            "$kbps Kbps"
        }
    }

    private fun formatBytes(bytes: Long): String {
        if (bytes < 0) return "--"
        val kb = 1024.0
        val mb = kb * 1024.0
        val gb = mb * 1024.0
        return when {
            bytes < kb -> "$bytes B"
            bytes < mb -> String.format(Locale.US, "%.1f KB", bytes / kb)
            bytes < gb -> String.format(Locale.US, "%.2f MB", bytes / mb)
            else -> String.format(Locale.US, "%.2f GB", bytes / gb)
        }
    }

    private fun formatSessionTime(): String {
        val elapsed = ((System.currentTimeMillis() - sessionStartMs) / 1000L).coerceAtLeast(0L)
        val hours = elapsed / 3600L
        val minutes = (elapsed % 3600L) / 60L
        val seconds = elapsed % 60L
        return if (hours > 0) {
            String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
        } else {
            String.format(Locale.US, "%02d:%02d", minutes, seconds)
        }
    }

    companion object {
        fun install(
            activity: Game,
            parent: FrameLayout,
            prefConfig: PreferenceConfiguration
        ): AxiPerfOverlayController {
            val root = LayoutInflater.from(activity)
                .inflate(R.layout.view_axi_perf_overlay, parent, false)
            parent.addView(root)
            return AxiPerfOverlayController(activity, prefConfig, root)
        }
    }
}
