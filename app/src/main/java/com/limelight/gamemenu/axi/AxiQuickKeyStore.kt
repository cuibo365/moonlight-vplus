package com.limelight.gamemenu.axi

import android.content.Context
import androidx.core.content.edit
import org.json.JSONArray
import org.json.JSONObject

/**
 * One entry of the Axi shortcut list (`GameMenuQuickBean` in the legacy APK).
 *
 * `id == null` marks a built-in preset from `GameListQuickFragment.buildDefaultShortcuts`:
 * presets are never persisted and cannot be deleted (Axi's long-press handler bails out when
 * `getId()` is empty). Custom entries use `"quick_assemble_key_" + timestamp` as id and store
 * their name, combo labels and Windows VK codes in the Axi-owned preference file below.
 */
internal data class AxiQuickKey(
    val id: String?,
    val name: String,
    val keys: ShortArray,
    val desc: String?
) {
    val isCustom: Boolean get() = !id.isNullOrEmpty()
}

/**
 * Shortcut storage for the Axi menu, fully independent from vplus' `CustomKeyRepository`
 * (`custom_special_keys`, shared with the special-key panel).
 *
 * Mirrors Axi:
 *  - built-in presets come from `buildDefaultShortcuts(hostPlatform)`;
 *  - custom entries are written one SharedPreferences key per entry id into
 *    `quick_axi_keyAssemble` (the macOS variant `quick_axi_keyAssemble_macos` uses the same
 *    layout when a macOS host is known; vplus has no host-platform info so the default
 *    non-mac list is used, matching Axi's fallback for an unknown platform).
 */
internal object AxiQuickKeyStore {
    private const val PREF_NAME = "quick_axi_keyAssemble"
    private const val KEY_NAME = "name"
    private const val KEY_DESC = "desc"
    private const val KEY_CODES = "codes"
    private const val CUSTOM_ID_PREFIX = "quick_assemble_key_"

    fun load(context: Context): List<AxiQuickKey> {
        val defaults = defaultShortcuts()
        val custom = loadCustom(context)
        return if (custom.isEmpty()) defaults else defaults + custom
    }

    /** Built-in presets, order and names copied from Axi `buildDefaultShortcuts`. */
    fun defaultShortcuts(macOsHost: Boolean = false): List<AxiQuickKey> =
        if (macOsHost) MACOS_DEFAULT_SHORTCUTS else WINDOWS_DEFAULT_SHORTCUTS

    private fun loadCustom(context: Context): List<AxiQuickKey> {
        val preferences = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        val entries = preferences.all.entries
            .mapNotNull { (id, value) ->
                val json = value as? String ?: return@mapNotNull null
                runCatching { parseCustom(id, json) }.getOrNull()
            }
            .sortedBy { it.id.orEmpty() }
        return entries
    }

    /** Persists a new custom shortcut and returns it, or null when the write failed. */
    fun add(context: Context, name: String, keys: ShortArray, desc: String): AxiQuickKey? {
        if (keys.isEmpty()) return null
        val id = CUSTOM_ID_PREFIX + System.currentTimeMillis()
        val entry = AxiQuickKey(id = id, name = name, keys = keys, desc = desc)
        return try {
            val payload = JSONObject().apply {
                put(KEY_NAME, entry.name)
                put(KEY_DESC, entry.desc)
                put(KEY_CODES, JSONArray().apply {
                    entry.keys.forEach { put(it.toInt() and 0xFF) }
                })
            }.toString()
            context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
                .edit { putString(id, payload) }
            entry
        } catch (e: Exception) {
            null
        }
    }

    /** Removes a custom shortcut; built-in presets are ignored. */
    fun remove(context: Context, entry: AxiQuickKey): Boolean {
        val id = entry.id
        if (id.isNullOrEmpty()) return false
        return try {
            context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
                .edit { remove(id) }
            true
        } catch (e: Exception) {
            false
        }
    }

    private fun parseCustom(id: String, json: String): AxiQuickKey? {
        val root = JSONObject(json)
        val name = root.optString(KEY_NAME)
        if (name.isEmpty()) return null
        val codes = root.optJSONArray(KEY_CODES) ?: return null
        val keys = ShortArray(codes.length()) { index ->
            codes.optInt(index).toShort()
        }
        if (keys.isEmpty()) return null
        return AxiQuickKey(
            id = id,
            name = name,
            keys = keys,
            desc = root.optString(KEY_DESC).takeIf { it.isNotBlank() }
        )
    }

    private fun preset(name: String, vararg keys: Int) =
        AxiQuickKey(id = null, name = name, keys = ShortArray(keys.size) { keys[it].toShort() }, desc = null)

    /** `buildDefaultShortcuts` non-macOS branch (HostPlatform.isMacOs() == false / unknown). */
    private val WINDOWS_DEFAULT_SHORTCUTS: List<AxiQuickKey> = listOf(
        preset("ESC (退出/菜单)", 0x1B),
        preset("F11 (网页全屏)", 0x7A),
        preset("Alt + F4 (关闭应用)", 0xA4, 0x73),
        preset("Alt + Enter (窗口大小)", 0xA4, 0x0D),
        preset("Win (打开Windows开始菜单)", 0x5B),
        preset("Ctrl+Shift+ESC (任务管理器)", 0xA2, 0xA0, 0x1B),
        preset("Win + D (返回桌面)", 0x5B, 0x44),
        preset("Win + P (显示器模式)", 0x5B, 0x50),
        preset("Win + G (打开Xbox Game Bar)", 0x5B, 0x47),
        preset("Shift + Tab (打开Steam Overlay)", 0xA0, 0x09),
        preset("Win + Shift + left (切换桌面)", 0x5B, 0xA0, 0x25)
    )

    /** `buildDefaultShortcuts` macOS branch. */
    private val MACOS_DEFAULT_SHORTCUTS: List<AxiQuickKey> = listOf(
        preset("Esc (退出/菜单)", 0x1B),
        preset("⌘ + Space (聚焦搜索)", 0x5B, 0x20),
        preset("⌘ + Tab (切换应用)", 0x5B, 0x09),
        preset("⌃ + ↑ (调度中心 / 全部窗口)", 0xA2, 0x26),
        preset("F11 (显示桌面)", 0x7A),
        preset("⌃ + ← (上一个桌面)", 0xA2, 0x25),
        preset("⌃ + → (下一个桌面)", 0xA2, 0x27),
        preset("⌃ + ⌘ + F (切换全屏)", 0xA2, 0x5B, 0x46),
        preset("⌘ + W (关闭窗口)", 0x5B, 0x57),
        preset("⌘ + Q (退出应用)", 0x5B, 0x51),
        preset("⌘ + H (隐藏应用)", 0x5B, 0x48),
        preset("⌘ + ⌥ + Esc (强制退出)", 0x5B, 0xA4, 0x1B),
        preset("⌘ + C (复制)", 0x5B, 0x43),
        preset("⌘ + V (粘贴)", 0x5B, 0x56)
    )
}
