package com.limelight.gamemenu.axi

import android.os.Handler
import android.os.Looper
import com.limelight.Game
import com.limelight.binding.input.KeyboardTranslator
import com.limelight.nvstream.NvConnection
import com.limelight.nvstream.input.KeyboardPacket
import com.limelight.nvstream.input.MouseButtonPacket

/**
 * Sends Axi "组合键" (combo key) bindings through vplus' [NvConnection].
 *
 * Standalone port of the Axi virtual keyboard's sending path
 * (`KeyBoardController.sendAssembleKey`, `Game.mouseButtonEvent`,
 * `Game.mouseHighResScroll`, `KeyBoardControllerConfigurationLoader`):
 *  - keyboard combos store comma separated Android keycodes (e.g. `"29,52,37,52,8"`);
 *    they are translated to Windows VK codes and sent in order on press, reverse order on release;
 *  - mouse keys `1`=left, `2`=middle, `3`=right use
 *    [NvConnection.sendMouseButtonDown] / [NvConnection.sendMouseButtonUp];
 *  - scroll keys `4`=up, `5`=down repeat [NvConnection.sendMouseHighResScroll] every 100 ms
 *    while held (Axi `mouseHighResScroll`: `mouseSCAmount * 50`, positive = up);
 *  - `29,52,37,52,7..13` (`AXIX0`..`AXIX6`) dispatch Axi's built-in actions on release
 *    (软键盘 / 虚拟按键 / 虚拟全键盘 / 虚拟手柄 / 悬浮球 / 性能信息 / 游戏菜单).
 *
 * Lock mode (`isSwitchMode` / `锁定模式`) is handled by [pressMouseKey] / [releaseMouseKey]:
 * each press toggles the held state instead of following finger down/up, mirroring Axi's
 * `KeyBoardDigitalButton.setEnableSwitchDown`.
 *
 * Nothing calls this class yet: it is meant to be wired to the Axi virtual keyboard editor once
 * the "虚拟手柄与按键" page is implemented. All methods must be called on the main thread.
 */
internal class AxiComboKeySender(
    private val game: Game,
    private val connProvider: () -> NvConnection? = { game.conn },
    private val handler: Handler = Handler(Looper.getMainLooper()),
    /** Axi `PreferenceConfiguration.mouseSCAmount` (its default is 5); one tick is `value * 50`. */
    private val scrollAmount: Int = DEFAULT_SCROLL_AMOUNT
) {
    private val translator = KeyboardTranslator()

    private data class HeldKeyboardCombo(val vks: ShortArray, val modifier: Byte)

    /** Keyboard combos currently held, keyed by the joined Android keycode list. */
    private val heldKeyboardCombos = HashMap<String, HeldKeyboardCombo>()
    /** Mouse buttons (1..3) currently down. */
    private val pressedMouseButtons = HashSet<Int>()
    /** Mouse/scroll keys currently held by lock mode (`isSwitchMode`). */
    private val lockedMouseKeys = HashSet<Int>()
    /** Active scroll repeaters keyed by scroll key code (4/5). */
    private val scrollRepeaters = HashMap<Int, Runnable>()

    // ---- Keyboard combos ----

    /**
     * Axi `KeyBoardController.sendAssembleKey(codes, released)` equivalent.
     *
     * [codes] is the comma separated Android keycode string from `GameMenuQuickBean.codes`
     * (`btnType == 4`). [down] = true on finger down (Axi passes `0`), false on finger up
     * (Axi passes `1`). `AXIX0`..`AXIX6` actions fire on release, matching Axi.
     */
    fun sendKeyboardCombo(codes: String, down: Boolean): Boolean {
        val androidCodes = codes.split(',')
            .mapNotNull { it.trim().toIntOrNull() }
            .toIntArray()
        return sendKeyboardCombo(androidCodes, down)
    }

    /**
     * Press/release a keyboard combo. On press the keys go down in order while accumulating
     * Moonlight modifier flags; on release they go up in reverse order, matching Axi
     * `sendAssembleKey` and vplus `StreamActionExecutor.sendKeys`.
     */
    fun sendKeyboardCombo(codes: IntArray, down: Boolean): Boolean {
        if (codes.isEmpty()) return false
        if (isAxiAction(codes)) {
            if (!down) dispatchAxiAction(codes[AXIX_PREFIX.size])
            return true
        }
        if (down) {
            val conn = connProvider() ?: return false
            val vks = translateAll(codes)
            if (vks.isEmpty()) return false
            var modifier: Byte = 0
            for (vk in vks) {
                conn.sendKeyboardInput(vk, KeyboardPacket.KEY_DOWN, modifier, 0)
                modifier = (modifier.toInt() or modifierForVk(vk.toInt()).toInt()).toByte()
            }
            heldKeyboardCombos[codes.joinToString(",")] = HeldKeyboardCombo(vks, modifier)
            return true
        }

        val held = heldKeyboardCombos.remove(codes.joinToString(","))
        val vks = held?.vks ?: translateAll(codes)
        if (vks.isEmpty()) return false
        val conn = connProvider() ?: return false
        var modifier = held?.modifier ?: vks.fold(0.toByte()) { acc, vk ->
            (acc.toInt() or modifierForVk(vk.toInt()).toInt()).toByte()
        }
        for (vk in vks.reversed()) {
            modifier = (modifier.toInt() and modifierForVk(vk.toInt()).toInt().inv()).toByte()
            conn.sendKeyboardInput(vk, KeyboardPacket.KEY_UP, modifier, 0)
        }
        return true
    }

    private fun translateAll(codes: IntArray): ShortArray {
        val result = ArrayList<Short>(codes.size)
        for (code in codes) {
            val vk = translator.translate(code, -1)
            if (vk.toInt() != 0) result.add(vk)
        }
        return result.toShortArray()
    }

    private fun modifierForVk(vk: Int): Byte = when (vk) {
        VK_SHIFT, VK_LSHIFT, VK_RSHIFT -> KeyboardPacket.MODIFIER_SHIFT
        VK_CONTROL, VK_LCONTROL, VK_RCONTROL -> KeyboardPacket.MODIFIER_CTRL
        VK_MENU, VK_LMENU, VK_RMENU -> KeyboardPacket.MODIFIER_ALT
        VK_LWIN, VK_RWIN -> KeyboardPacket.MODIFIER_META
        else -> 0
    }

    // ---- AXIX0..AXIX6 built-in actions ----

    private fun isAxiAction(codes: IntArray): Boolean =
        codes.size == AXIX_PREFIX.size + 1 &&
            AXIX_PREFIX.indices.all { codes[it] == AXIX_PREFIX[it] }

    /**
     * Axi `sendAssembleKey` switch on the 5th code (7..13). Mapping follows Axi's own methods:
     * `btn_soft_keyboard`/`toggleKeyboard`, `btn_v_keyboard`/`showHideKeyboardController`,
     * `btn_keyboard`/`showHidekeyBoardLayoutController`, `showHideVirtualController`,
     * `switchFloatView`, `showHUD`, `showGameMenu`, translated to the vplus equivalents already
     * used by [AxiMenuActions].
     */
    private fun dispatchAxiAction(actionCode: Int) {
        when (actionCode) {
            AXI_SOFT_KEYBOARD -> toggleSoftKeyboard()
            AXI_VIRTUAL_KEYS -> game.toggleVirtualControllerVisibility()
            AXI_FULL_KEYBOARD -> game.toggleVirtualKeyboard()
            AXI_VIRTUAL_GAMEPAD -> game.toggleVirtualController()
            AXI_FLOAT_BALL -> game.floatBallHandler.toggleVisibility()
            AXI_PERF_INFO -> game.toggleAxiPerfOverlay()
            AXI_GAME_MENU -> game.showGameMenu(null)
        }
    }

    private fun toggleSoftKeyboard() {
        if (game.hasWindowFocus()) {
            game.toggleKeyboard()
        } else {
            // Axi delays 10 ms when the stream window has not regained focus yet.
            handler.postDelayed({ game.toggleKeyboard() }, SOFT_KEYBOARD_FOCUS_DELAY_MS)
        }
    }

    // ---- Mouse buttons and scroll wheel ----

    /**
     * Finger down on an Axi mouse/scroll virtual key
     * (`KeyBoardControllerConfigurationLoader$6.onClick`).
     *
     * With [switchMode] = true (Axi `isSwitchMode` / `setEnableSwitchDown`) each press toggles
     * the held state: first press presses the button / starts scrolling, second press releases /
     * stops it, and [releaseMouseKey] is ignored in between.
     */
    fun pressMouseKey(code: Int, switchMode: Boolean = false): Boolean {
        if (!isMouseKeyCode(code)) return false
        if (switchMode) {
            if (!lockedMouseKeys.add(code)) {
                lockedMouseKeys.remove(code)
                return stopMouseKey(code)
            }
        }
        return startMouseKey(code)
    }

    /** Finger up on an Axi mouse/scroll virtual key; ignored in lock mode, matching Axi. */
    fun releaseMouseKey(code: Int, switchMode: Boolean = false): Boolean {
        if (!isMouseKeyCode(code) || switchMode) return false
        return stopMouseKey(code)
    }

    private fun startMouseKey(code: Int): Boolean {
        if (isScrollCode(code)) {
            startScrollRepeater(code)
            return true
        }
        val conn = connProvider() ?: return false
        pressedMouseButtons.add(code)
        conn.sendMouseButtonDown(mouseButtonForCode(code))
        return true
    }

    private fun stopMouseKey(code: Int): Boolean {
        if (isScrollCode(code)) return stopScrollRepeater(code)
        if (!pressedMouseButtons.remove(code)) return false
        val conn = connProvider() ?: return false
        conn.sendMouseButtonUp(mouseButtonForCode(code))
        return true
    }

    private fun startScrollRepeater(code: Int) {
        // Never stack two repeaters for the same key.
        stopScrollRepeater(code)
        val amount = when (code) {
            MOUSE_SCROLL_UP -> scrollAmount * SCROLL_AMOUNT_STEP
            MOUSE_SCROLL_DOWN -> -scrollAmount * SCROLL_AMOUNT_STEP
            else -> return
        }
        val repeater = object : Runnable {
            override fun run() {
                val conn = connProvider()
                if (conn == null) {
                    scrollRepeaters.remove(code)
                    return
                }
                conn.sendMouseHighResScroll(amount.toShort())
                handler.postDelayed(this, SCROLL_REPEAT_INTERVAL_MS)
            }
        }
        scrollRepeaters[code] = repeater
        handler.post(repeater)
    }

    private fun stopScrollRepeater(code: Int): Boolean {
        val repeater = scrollRepeaters.remove(code) ?: return false
        handler.removeCallbacks(repeater)
        return true
    }

    private fun isScrollCode(code: Int): Boolean =
        code == MOUSE_SCROLL_UP || code == MOUSE_SCROLL_DOWN

    private fun mouseButtonForCode(code: Int): Byte = when (code) {
        MOUSE_LEFT -> MouseButtonPacket.BUTTON_LEFT
        MOUSE_MIDDLE -> MouseButtonPacket.BUTTON_MIDDLE
        MOUSE_RIGHT -> MouseButtonPacket.BUTTON_RIGHT
        else -> MouseButtonPacket.BUTTON_LEFT
    }

    // ---- Lifecycle ----

    /**
     * Stops every scroll repeater and releases anything still held. Call it when the virtual
     * keyboard closes or the stream disconnects so no key/button stays stuck on the host.
     */
    fun releaseAll() {
        val conn = connProvider()
        for (code in pressedMouseButtons.toList()) {
            conn?.sendMouseButtonUp(mouseButtonForCode(code))
        }
        pressedMouseButtons.clear()
        for (code in scrollRepeaters.keys.toList()) {
            stopScrollRepeater(code)
        }
        lockedMouseKeys.clear()
        for (held in heldKeyboardCombos.values) {
            var modifier = held.modifier
            for (vk in held.vks.reversed()) {
                modifier = (modifier.toInt() and modifierForVk(vk.toInt()).toInt().inv()).toByte()
                conn?.sendKeyboardInput(vk, KeyboardPacket.KEY_UP, modifier, 0)
            }
        }
        heldKeyboardCombos.clear()
    }

    companion object {
        // GameMenuQuickBean.btnType
        const val BTN_TYPE_MOUSE = 1
        const val BTN_TYPE_TOUCHPAD = 2
        const val BTN_TYPE_JOYSTICK = 3
        const val BTN_TYPE_KEYBOARD = 4
        const val BTN_TYPE_DPAD = 5

        // Mouse/scroll `code` values for BTN_TYPE_MOUSE
        const val MOUSE_LEFT = 1
        const val MOUSE_MIDDLE = 2
        const val MOUSE_RIGHT = 3
        const val MOUSE_SCROLL_UP = 4
        const val MOUSE_SCROLL_DOWN = 5

        const val DEFAULT_SCROLL_AMOUNT = 5

        private const val SCROLL_REPEAT_INTERVAL_MS = 100L
        private const val SCROLL_AMOUNT_STEP = 50
        private const val SOFT_KEYBOARD_FOCUS_DELAY_MS = 10L

        // "AXIX" in Android keycodes: A(29) X(52) I(37) X(52), followed by 7..13.
        private val AXIX_PREFIX = intArrayOf(29, 52, 37, 52)
        private const val AXI_SOFT_KEYBOARD = 7
        private const val AXI_VIRTUAL_KEYS = 8
        private const val AXI_FULL_KEYBOARD = 9
        private const val AXI_VIRTUAL_GAMEPAD = 10
        private const val AXI_FLOAT_BALL = 11
        private const val AXI_PERF_INFO = 12
        private const val AXI_GAME_MENU = 13

        // Windows VK codes used to accumulate Moonlight modifier flags.
        private const val VK_SHIFT = 0x10
        private const val VK_CONTROL = 0x11
        private const val VK_MENU = 0x12
        private const val VK_LWIN = 0x5B
        private const val VK_RWIN = 0x5C
        private const val VK_LSHIFT = 0xA0
        private const val VK_RSHIFT = 0xA1
        private const val VK_LCONTROL = 0xA2
        private const val VK_RCONTROL = 0xA3
        private const val VK_LMENU = 0xA4
        private const val VK_RMENU = 0xA5

        private fun isMouseKeyCode(code: Int): Boolean =
            code in MOUSE_LEFT..MOUSE_SCROLL_DOWN
    }
}
