package com.limelight.gamemenu.axi

import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.InputMethodManager
import androidx.core.content.edit
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.preference.PreferenceManager
import com.limelight.Game
import com.limelight.R
import com.limelight.StreamActionExecutor
import com.limelight.binding.input.KeyboardTranslator
import com.limelight.binding.input.advance_setting.config.PageConfigController
import com.limelight.gamemenu.CrownAiLayoutSheet
import com.limelight.preferences.PreferenceConfiguration
import com.limelight.preferences.TouchModePreset
import com.limelight.ui.UiDismissKeyHandler
import com.limelight.utils.SingleToast

/**
 * Bridges the legacy (Axi) menu buttons to vplus' existing game actions.
 *
 * Everything here only *reads* public/internal vplus APIs (Game / StreamActionExecutor) so the
 * replica stays isolated in its own package and can be merged without touching vplus' GameMenu.
 */
internal class AxiMenuActions(private val game: Game?) {
    private val handler = Handler(Looper.getMainLooper())
    private val executor: StreamActionExecutor? by lazy {
        game?.let { StreamActionExecutor(it, { it.conn }, handler) }
    }

    /** "断开连接": leave the stream but keep the host app running (resume-able). */
    fun disconnect() {
        game?.disconnect()
    }

    /** "退出串流": stop the stream and ask Sunshine to quit the host app (/cancel). */
    fun exitStream() {
        val g = game ?: return
        val exec = executor
        if (exec != null) {
            // Also honours prefConfig.lockScreenAfterDisconnect like vplus' own menu.
            exec.disconnectAndQuit()
        } else {
            g.disconnectAndQuitHost()
        }
    }

    fun togglePerformance() {
        game?.toggleAxiPerfOverlay()
    }

    fun togglePerformanceMode() {
        game?.toggleAxiPerfOverlayMode()
    }

    /** "旋转屏幕": local Activity orientation flip (Axi `switchLandscapePortraitScreen`). */
    fun rotateScreen() {
        game?.switchLandscapePortraitScreen()
    }

    fun toggleVirtualGamepad() {
        game?.toggleVirtualController()
    }

    /** "手柄键鼠": Axi-style single switch for all connected controllers (Game.toggleGamepadMouseMode). */
    fun toggleGamepadMouseMode() {
        game?.toggleGamepadMouseMode()
    }

    /** "虚拟鼠标": toggle the floating virtual mouse panel (blocked while pan/zoom is on, like Axi). */
    fun toggleVirtualMouse() {
        val g = game ?: return
        if (!AxiVirtualMouseHost.visible && g.getisTouchOverrideEnabled()) {
            SingleToast.show(g, R.string.axi_vmouse_blocked_zoom)
            return
        }
        AxiVirtualMouseHost.toggle()
    }

    fun toggleVirtualKeys() {
        val g = game ?: return
        if (!g.isCrownFeatureEnabled || g.controllerManager?.elementController == null) {
            SingleToast.show(g, R.string.toast_crown_not_enabled)
            return
        }
        g.toggleVirtualControllerVisibility()
    }

    // ---- 虚拟按键（来自旧版返回菜单「王冠功能」二级菜单） ----

    /** Master Crown switch; unlike the legacy GameMenu toggle this also persists the preference. */
    fun setCrownFeatureEnabled(enabled: Boolean) {
        val g = game ?: return
        g.isCrownFeatureEnabled = enabled
        PreferenceManager.getDefaultSharedPreferences(g).edit {
            putBoolean(CROWN_FEATURE_PREF, enabled)
        }
    }

    fun toggleCrownTouch(): Boolean {
        val g = game ?: return false
        g.controllerManager?.pageConfigController?.toggleTouchEnabled() ?: return false
        return true
    }

    fun openCrownConfig() {
        val g = game ?: return
        g.setcurrentBackKeyMenu(Game.BackKeyMenuMode.NO_MENU_LOCKED)
        g.controllerManager?.pageConfigController?.open()
    }

    fun enterCrownEditMode(onReturnToMenu: () -> Unit) {
        val g = game ?: return
        val cm = g.controllerManager ?: return
        g.toggleBackKeyMenuType()
        g.setcurrentBackKeyMenu(Game.BackKeyMenuMode.NO_MENU)
        cm.elementController?.enterEditMode { onReturnToMenu() }
        cm.superPagesController?.let { spc ->
            if (spc.pageNow === spc.pageNull) spc.returnOperation()
        }
    }

    fun toggleCrownBackKeyMenu() {
        game?.toggleBackKeyMenuType()
    }

    fun undoCrownAiProfile() {
        game?.undoCrownAiProfile()
    }

    fun forgetCrownAiProfile() {
        game?.forgetCrownAiProfile()
    }

    fun clearCrownAiFramePermission() {
        game?.let { CrownAiLayoutSheet.clearFramePermission(it) }
    }

    /** Opens vplus' Crown AI layout sheet above the Axi menu, mirroring GameMenu.showCrownAiLayout. */
    fun showCrownAiLayout(
        isMenuOpen: () -> Boolean,
        onUseExisting: () -> Unit,
        onApplied: (String) -> Unit
    ) {
        val g = game ?: return
        val flow = CrownAiLayoutSheet(g, isMenuOpen, onUseExisting, onApplied)
        val dialog = flow.show()
        val dismissKey = { event: KeyEvent ->
            UiDismissKeyHandler.handle(event.action, event.keyCode) {
                if (!flow.handleBack()) dialog.cancel()
            }
        }
        dialog.setOnKeyListener { _, _, event -> dismissKey(event) }
        dialog.setOnDismissListener { flow.close() }
        flow.start()
    }

    fun toggleFullKeyboard() {
        game?.toggleVirtualKeyboard()
    }

    private var keyboardGeneration = 0

    /**
     * Sidebar "键盘": toggle the local IME on the stream window.
     *
     * Mirrors Axi's `ImeKeyboardExtensionController.scheduleKeyboardShow()`: the menu dialog is
     * dismissed asynchronously, so the stream window only regains focus a frame or two later.
     * `showSoftInput()` needs both window and view focus and is silently rejected before that
     * (vplus' `Game.toggleKeyboard()` fires once and never retries, which is why the click
     * appeared to do nothing). Wait for window focus, then show, then verify the IME actually
     * became visible and retry a few times if not.
     */
    fun toggleKeyboard() {
        val g = game ?: return
        val streamView = g.streamView
        val imm = g.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager ?: return
        keyboardGeneration++
        val generation = keyboardGeneration
        if (isImeVisible(streamView)) {
            imm.hideSoftInputFromWindow(streamView.windowToken, 0)
            return
        }
        streamView.setTextInputEnabled(true)
        streamView.isFocusableInTouchMode = true
        streamView.requestFocus()
        showSoftKeyboard(generation, g, streamView, imm, focusWaits = 0, showRetries = 0)
    }

    private fun isImeVisible(streamView: View): Boolean =
        ViewCompat.getRootWindowInsets(streamView)
            ?.isVisible(WindowInsetsCompat.Type.ime()) == true

    private fun showSoftKeyboard(
        generation: Int,
        game: Game,
        streamView: View,
        imm: InputMethodManager,
        focusWaits: Int,
        showRetries: Int
    ) {
        if (generation != keyboardGeneration || game.isFinishing || game.isDestroyed) return
        if (!streamView.hasWindowFocus()) {
            if (focusWaits < MAX_KEYBOARD_FOCUS_WAITS) {
                streamView.postDelayed({
                    showSoftKeyboard(generation, game, streamView, imm, focusWaits + 1, showRetries)
                }, KEYBOARD_FOCUS_WAIT_MS)
            }
            return
        }
        streamView.requestFocus()
        streamView.post {
            if (generation != keyboardGeneration || game.isFinishing || game.isDestroyed) {
                return@post
            }
            val shown = imm.showSoftInput(streamView, InputMethodManager.SHOW_IMPLICIT)
            if (shown) {
                // Some IMEs accept the request yet stay hidden; confirm after the show window.
                streamView.postDelayed({
                    if (generation == keyboardGeneration &&
                        !isImeVisible(streamView) &&
                        showRetries < MAX_KEYBOARD_SHOW_RETRIES
                    ) {
                        showSoftKeyboard(generation, game, streamView, imm, focusWaits, showRetries + 1)
                    }
                }, KEYBOARD_VERIFY_DELAY_MS)
            } else if (showRetries < MAX_KEYBOARD_SHOW_RETRIES) {
                streamView.postDelayed({
                    showSoftKeyboard(generation, game, streamView, imm, focusWaits, showRetries + 1)
                }, KEYBOARD_RETRY_DELAY_MS)
            }
        }
    }

    /** Legacy Axi "麦克风": directly toggles the microphone uplink, never show/hide a button. */
    fun toggleMic() {
        val g = game ?: return
        if (!g.prefConfig.enableMic || g.microphoneManager == null) {
            SingleToast.show(g, R.string.toast_enable_mic_redirect)
            return
        }
        g.microphoneManager?.toggleMicrophone(showFeedback = false)
    }

    /** "画面缩放" maps to vplus' pan/zoom toggle (touch override). */
    fun toggleScreenZoom() {
        val g = game ?: return
        val enable = !g.getisTouchOverrideEnabled()
        g.setisTouchOverrideEnabled(enable)
    }

    // ---- 鼠标与触控（复用 vplus 触控模式与灵敏度预设） ----

    /**
     * Switches the touch mode exactly like vplus' GameMenu.buildTouchModeSegments():
     * same pref flags, same live handlers, same PageConfig DB column sync and the same
     * persisted preset marker, so the vplus menu and this replica stay in agreement.
     */
    fun applyTouchMode(preset: TouchModePreset): Boolean {
        val g = game ?: return false
        val pc = g.prefConfig
        when (preset) {
            TouchModePreset.ENHANCED -> {
                g.screenDs5Touchpad.setEnabled(false)
                pc.enableEnhancedTouch = true
                pc.enableNativeMousePointer = false
                g.enableNativeMousePointer(false)
                g.setTouchMode(false)
                updatePageConfigBoolean(PageConfigController.COLUMN_BOOLEAN_ENHANCED_TOUCH, true)
                updatePageConfigBoolean(PageConfigController.COLUMN_BOOLEAN_TOUCH_MODE, false)
            }
            TouchModePreset.CLASSIC -> {
                g.screenDs5Touchpad.setEnabled(false)
                pc.enableEnhancedTouch = false
                pc.enableNativeMousePointer = false
                g.enableNativeMousePointer(false)
                g.setTouchMode(false)
                updatePageConfigBoolean(PageConfigController.COLUMN_BOOLEAN_ENHANCED_TOUCH, false)
                updatePageConfigBoolean(PageConfigController.COLUMN_BOOLEAN_TOUCH_MODE, false)
            }
            TouchModePreset.TRACKPAD -> {
                g.screenDs5Touchpad.setEnabled(false)
                pc.enableEnhancedTouch = false
                pc.enableNativeMousePointer = false
                g.enableNativeMousePointer(false)
                g.setTouchMode(true)
                updatePageConfigBoolean(PageConfigController.COLUMN_BOOLEAN_ENHANCED_TOUCH, false)
                updatePageConfigBoolean(PageConfigController.COLUMN_BOOLEAN_TOUCH_MODE, true)
            }
            TouchModePreset.NATIVE -> {
                g.screenDs5Touchpad.setEnabled(false)
                pc.enableNativeMousePointer = true
                pc.enableEnhancedTouch = false
                g.setTouchMode(false)
                g.enableNativeMousePointer(true)
                updatePageConfigBoolean(PageConfigController.COLUMN_BOOLEAN_ENHANCED_TOUCH, false)
                updatePageConfigBoolean(PageConfigController.COLUMN_BOOLEAN_TOUCH_MODE, false)
            }
        }
        pc.writePreferences(g)
        PreferenceManager.getDefaultSharedPreferences(g).edit {
            putString(
                PreferenceConfiguration.NATIVE_MOUSE_MODE_PRESET_PREF_STRING,
                preset.preferenceValue
            )
        }
        return true
    }

    /** DS5 touchpad is not a TouchModePreset enum value in vplus; enable it via its controller. */
    fun applyDs5Touchpad(): Boolean {
        val g = game ?: return false
        g.screenDs5Touchpad.setEnabled(true)
        return true
    }

    /** "隐藏/显示电脑端鼠标光标" — same Control+Alt+Shift+N shortcut as vplus' toggle_remote_mouse. */
    fun toggleRemoteMouse(): Boolean = executor?.execute("toggle_remote_mouse") == true

    private fun updatePageConfigBoolean(column: String, value: Boolean) {
        val manager = game?.controllerManager ?: return
        val currentConfigId = manager.pageConfigController?.currentConfigId ?: return
        val contentValues = ContentValues()
        contentValues.put(column, value.toString())
        manager.superConfigDatabaseHelper?.updateConfig(currentConfigId, contentValues)
    }

    // ---- 快捷键（Axi 独立存储，发送仍走 vplus 的键盘发送通道） ----

    fun sendShortcut(keys: ShortArray): Boolean =
        executor?.sendKeys(keys) == true

    /** "桌面": Win+D. */
    fun sendDesktopShortcut(): Boolean = sendKeys(
        KeyboardTranslator.VK_LWIN.toShort(),
        KeyboardTranslator.VK_D.toShort()
    )

    /** "全部窗口": Win+Tab. */
    fun sendAllWindowsShortcut(): Boolean = sendKeys(
        KeyboardTranslator.VK_LWIN.toShort(),
        KeyboardTranslator.VK_TAB.toShort()
    )

    // ---- 显示器（foundation-sunshine 的 Ctrl+Alt+Shift+F1..F13 实时切换捕获显示器） ----

    /**
     * Switches the host capture display by sending Ctrl + Alt + Shift + F{index+1}.
     *
     * foundation-sunshine `apply_shortcut()` maps F1..F13 (0x70..0x7C) to
     * `switch_display(keyCode - 0x70)`; the index is zero-based. The host display count is not
     * queried (streaming makes `/displays` omit the captured output), so callers may offer a
     * fixed list and an out-of-range index is simply ignored by the host.
     */
    fun switchHostDisplay(index: Int): Boolean {
        if (index !in 0 until AXI_MAX_DISPLAY_SHORTCUTS) return false
        return sendKeys(
            KeyboardTranslator.VK_LCONTROL.toShort(),
            KeyboardTranslator.VK_MENU.toShort(),
            KeyboardTranslator.VK_LSHIFT.toShort(),
            (VK_F1 + index).toShort()
        )
    }

    // ---- 操作（Axi `GameFunctionFragment`：电源 / 系统 / Windows 快捷键） ----

    /**
     * Win+X power menu, then 200 ms later the shutdown-menu accelerators
     * (注销 U+I, 关机 U+U, 睡眠 U+S, 重启 U+R), matching Axi's POWER_DELAY.
     */
    fun sendPowerShortcut(vararg accelerators: Short): Boolean {
        if (!sendKeys(KeyboardTranslator.VK_LWIN.toShort(), 88.toShort())) return false // X
        handler.postDelayed({ sendKeys(*accelerators) }, POWER_MENU_DELAY_MS)
        return true
    }

    /** 任务管理器: Ctrl+Shift+Esc. */
    fun sendTaskManagerShortcut(): Boolean = sendKeys(
        KeyboardTranslator.VK_LCONTROL.toShort(),
        KeyboardTranslator.VK_LSHIFT.toShort(),
        KeyboardTranslator.VK_ESCAPE.toShort()
    )

    /** PC剪贴板历史: Win+V. */
    fun sendClipboardHistoryShortcut(): Boolean = sendKeys(
        KeyboardTranslator.VK_LWIN.toShort(),
        KeyboardTranslator.VK_V.toShort()
    )

    /** Win系统设置: Win+I. */
    fun sendWindowsSettingsShortcut(): Boolean = sendKeys(
        KeyboardTranslator.VK_LWIN.toShort(),
        73.toShort() // I
    )

    /** 我的电脑: Win+E. */
    fun sendExplorerShortcut(): Boolean = sendKeys(
        KeyboardTranslator.VK_LWIN.toShort(),
        69.toShort() // E
    )

    /** 移动中心: Win+X. */
    fun sendMobilityCenterShortcut(): Boolean = sendKeys(
        KeyboardTranslator.VK_LWIN.toShort(),
        88.toShort() // X
    )

    /** 显示器模式: Win+P. */
    fun sendDisplayModeShortcut(): Boolean = sendKeys(
        KeyboardTranslator.VK_LWIN.toShort(),
        80.toShort() // P
    )

    /** HDR开关: Win+Alt+B (same sequence as vplus' toggle_hdr). */
    fun sendHdrShortcut(): Boolean = sendKeys(
        KeyboardTranslator.VK_LWIN.toShort(),
        KeyboardTranslator.VK_MENU.toShort(),
        66.toShort() // B
    )

    /**
     * 发送为键盘输入: reads the phone clipboard's plain text and types it into the host
     * through the UTF-8 text channel (Axi clipboard_type_text, "as keyboard input" variant).
     */
    fun sendClipboardTextAsKeys(): Boolean {
        val g = game ?: return false
        val cm = g.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        val text = cm?.primaryClip?.getItemAt(0)?.coerceToText(g)?.toString()?.trim()
        if (text.isNullOrEmpty()) {
            SingleToast.show(g, R.string.axi_function_clipboard_empty)
            return false
        }
        val conn = g.conn
        if (conn == null) {
            SingleToast.show(g, R.string.axi_function_send_failed)
            return false
        }
        conn.sendUtf8Text(text)
        SingleToast.show(g, R.string.axi_function_clipboard_sent)
        return true
    }

    fun notifyUnimplemented() {
        val g = game ?: return
        SingleToast.show(g, R.string.axi_menu_todo_toast)
    }

    private fun sendKeys(vararg keys: Short): Boolean =
        executor?.sendKeys(shortArrayOf(*keys)) == true

    private companion object {
        /** Axi's `showKeyboardAfterFocus` delay: 80 ms. */
        const val KEYBOARD_FOCUS_WAIT_MS = 80L

        /** ~1.2 s allowance for the menu dialog window to finish dismissing and return focus. */
        const val MAX_KEYBOARD_FOCUS_WAITS = 15

        /** Axi's `retryKeyboardShow` delay: 300 ms. */
        const val KEYBOARD_RETRY_DELAY_MS = 300L

        /** Grace period before checking whether the IME actually became visible. */
        const val KEYBOARD_VERIFY_DELAY_MS = 300L

        const val MAX_KEYBOARD_SHOW_RETRIES = 4

    /** SharedPreferences key read by PreferenceConfiguration for the Crown feature switch. */
    const val CROWN_FEATURE_PREF = "checkbox_show_onscreen_keyboard"

    /** Axi's delay between the Win+X menu and its shutdown-menu accelerators: 200 ms. */
    const val POWER_MENU_DELAY_MS = 200L
    }
}

/** Sunshine maps Ctrl+Alt+Shift+F1..F13 to host displays 0..12. */
internal const val AXI_MAX_DISPLAY_SHORTCUTS = 13

private const val VK_F1 = 0x70
