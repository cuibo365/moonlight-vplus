package com.limelight.gamemenu.axi

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.limelight.Game
import com.limelight.R
import com.limelight.binding.input.touch.NativeTouchContext
import kotlin.math.roundToInt

private val AxiSensNoteColor = Color(0xFFFFC107)
private val AxiSensSliderActiveColor = Color(0xFF8C99E6)
private val AxiSensSliderInactiveColor = Color(0x35D5D5D5)
private val AxiSensSliderThumbColor = Color(0xFFFFFFFF)

/**
 * 触控灵敏度 sub-page, replica of Axi `dialog_game_menu_touch` (`GameTouchFragment`).
 *
 * Layout/order/texts follow the decoded XML 1:1 (title + "恢复默认" in the header,
 * "多点触控灵敏度" with the three toggle buttons and X/Y sliders, "触控板模式灵敏度",
 * "触控板控件灵敏度", "手柄键鼠模式 鼠标指针灵敏度", "虚拟鼠标滚轮移动距离",
 * "触控板外设灵敏度" with X/Y sliders and wheel speed).
 *
 * Only the groups that have a real vplus setting are wired:
 *  - 多点触控灵敏度 X/Y  -> `prefConfig.pointerVelocityFactor` (0..500%, runtime
 *    `NativeTouchContext.POINTER_VELOCITY_FACTOR`, persisted by
 *    `writeTouchPointerPreferences`; vplus has a single axis, so both sliders mirror it);
 *  - 触控板模式灵敏度 X/Y -> `game.touchpadInputSettings.sensitivity` (`touchpad_input` /
 *    `touch_sense`, 1..1000%, single axis mirrored by both sliders);
 *  - 手柄键鼠模式 鼠标指针灵敏度 -> `prefConfig.controllerMouseSpeedPercent` (50..200%);
 *  - 触控板外设灵敏度 X轴 -> `prefConfig.hardwareTouchpadPointerSpeedPercent` (50..300%).
 *
 * Everything without a vplus backing field stays visible but disabled (grey): the three
 * toggle buttons, 触控板控件灵敏度 X/Y, 虚拟鼠标滚轮移动距离, and 触控板外设灵敏度 Y轴 +
 * 滚轮速度. All active values are the very same fields vplus' legacy menu/settings read,
 * so both UIs stay in sync.
 */
@Composable
internal fun AxiTouchSensitivityPage(
    game: Game?,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    if (game == null) {
        AxiSubPage(page = AxiMenuPage.TOUCH_SENSITIVITY, onBack = onBack, modifier = modifier)
        return
    }
    val state = remember(game) { AxiTouchSensitivityState(game) }
    DisposableEffect(state) {
        onDispose { state.dispose() }
    }

    AxiSubPage(
        page = AxiMenuPage.TOUCH_SENSITIVITY,
        onBack = onBack,
        modifier = modifier,
        trailing = {
            AxiHeaderButton(
                text = stringResource(R.string.axi_touch_sens_reset),
                onClick = { state.resetDefaults() }
            )
        }
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(start = 10.dp, end = 10.dp, bottom = 10.dp)
        ) {
            // ---- 多点触控灵敏度 ----
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 10.dp)
            ) {
                Row(
                    modifier = Modifier.padding(5.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = stringResource(R.string.axi_touch_sens_multi_title),
                        color = AxiRowTextColor,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(Modifier.width(5.dp))
                    Text(
                        text = stringResource(R.string.axi_touch_sens_persist_note),
                        color = AxiSensNoteColor,
                        fontSize = 8.sp,
                        fontWeight = FontWeight.Bold,
                        fontStyle = FontStyle.Italic
                    )
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(54.dp)
                        .padding(5.dp),
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    AxiSensDisabledButton(
                        text = stringResource(R.string.axi_touch_sens_switch_enable),
                        modifier = Modifier.weight(1f)
                    )
                    AxiSensDisabledButton(
                        text = stringResource(R.string.axi_touch_sens_switch_center),
                        modifier = Modifier.weight(1f)
                    )
                    AxiSensDisabledButton(
                        text = stringResource(R.string.axi_touch_sens_switch_global),
                        modifier = Modifier.weight(1f)
                    )
                }
                Column(modifier = Modifier.padding(top = 6.dp)) {
                    AxiSensSlider(
                        label = stringResource(R.string.axi_touch_sens_x_axis, state.pointerVelocity),
                        value = state.pointerVelocity,
                        range = PointerVelocityRange,
                        enabled = true,
                        onValueChange = state::updatePointerVelocity,
                        onValueChangeFinished = state::persistPointer
                    )
                    AxiSensSlider(
                        label = stringResource(R.string.axi_touch_sens_y_axis, state.pointerVelocity),
                        value = state.pointerVelocity,
                        range = PointerVelocityRange,
                        enabled = true,
                        onValueChange = state::updatePointerVelocity,
                        onValueChangeFinished = state::persistPointer,
                        modifier = Modifier.padding(top = 10.dp)
                    )
                }
            }

            // ---- 触控板模式灵敏度（默认启用没有开关） ----
            Column(modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = stringResource(R.string.axi_touch_sens_touchpad_mode_title),
                    color = AxiRowTextColor,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(5.dp)
                )
                Column(modifier = Modifier.padding(top = 6.dp)) {
                    AxiSensSlider(
                        label = stringResource(R.string.axi_touch_sens_x_axis, state.touchpadSensitivity),
                        value = state.touchpadSensitivity,
                        range = TouchpadSensitivityRange,
                        enabled = true,
                        onValueChange = state::updateTouchpadSensitivity,
                        onValueChangeFinished = state::persistTouchpad
                    )
                    AxiSensSlider(
                        label = stringResource(R.string.axi_touch_sens_y_axis, state.touchpadSensitivity),
                        value = state.touchpadSensitivity,
                        range = TouchpadSensitivityRange,
                        enabled = true,
                        onValueChange = state::updateTouchpadSensitivity,
                        onValueChangeFinished = state::persistTouchpad,
                        modifier = Modifier.padding(top = 10.dp)
                    )
                }
            }

            // ---- 触控板控件灵敏度（默认启用没有开关） ----
            Column(modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = stringResource(R.string.axi_touch_sens_touchpad_widget_title),
                    color = AxiRowTextColor,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(5.dp)
                )
                Column(modifier = Modifier.padding(top = 6.dp)) {
                    AxiSensSlider(
                        label = stringResource(R.string.axi_touch_sens_x_axis, DISABLED_PERCENT_DEFAULT),
                        value = DISABLED_PERCENT_DEFAULT,
                        range = DisabledPercentRange,
                        enabled = false,
                        onValueChange = {},
                        onValueChangeFinished = {}
                    )
                    AxiSensSlider(
                        label = stringResource(R.string.axi_touch_sens_y_axis, DISABLED_PERCENT_DEFAULT),
                        value = DISABLED_PERCENT_DEFAULT,
                        range = DisabledPercentRange,
                        enabled = false,
                        onValueChange = {},
                        onValueChangeFinished = {},
                        modifier = Modifier.padding(top = 10.dp)
                    )
                }
            }

            // ---- 手柄键鼠模式 鼠标指针灵敏度 ----
            Column(modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = stringResource(R.string.axi_touch_sens_gamepad_mouse_title),
                    color = AxiRowTextColor,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(5.dp)
                )
                Column(modifier = Modifier.padding(top = 6.dp)) {
                    AxiSensSlider(
                        label = stringResource(
                            R.string.axi_touch_sens_sensitivity,
                            state.gamepadMouseSpeed
                        ),
                        value = state.gamepadMouseSpeed,
                        range = GamepadMouseSpeedRange,
                        enabled = true,
                        onValueChange = state::updateGamepadMouseSpeed,
                        onValueChangeFinished = state::persistPreferences
                    )
                }
            }

            // ---- 虚拟鼠标滚轮移动距离 ----
            Column(modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = stringResource(R.string.axi_touch_sens_virtual_wheel_title),
                    color = AxiRowTextColor,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(5.dp)
                )
                Column(modifier = Modifier.padding(top = 6.dp)) {
                    AxiSensSlider(
                        label = stringResource(
                            R.string.axi_touch_sens_distance,
                            DISABLED_WHEEL_DEFAULT
                        ),
                        value = DISABLED_WHEEL_DEFAULT,
                        range = DisabledWheelRange,
                        enabled = false,
                        onValueChange = {},
                        onValueChangeFinished = {}
                    )
                }
            }

            // ---- 触控板外设灵敏度 ----
            Column(modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = stringResource(R.string.axi_touch_sens_external_touchpad_title),
                    color = AxiRowTextColor,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(5.dp)
                )
                Column(
                    modifier = Modifier.padding(top = 6.dp, bottom = 10.dp)
                ) {
                    AxiSensSlider(
                        label = stringResource(
                            R.string.axi_touch_sens_x_axis,
                            state.externalTouchpadSpeed
                        ),
                        value = state.externalTouchpadSpeed,
                        range = ExternalTouchpadSpeedRange,
                        enabled = true,
                        onValueChange = state::updateExternalTouchpadSpeed,
                        onValueChangeFinished = state::persistPreferences
                    )
                    AxiSensSlider(
                        label = stringResource(
                            R.string.axi_touch_sens_y_axis,
                            DISABLED_EXTERNAL_Y_DEFAULT
                        ),
                        value = DISABLED_EXTERNAL_Y_DEFAULT,
                        range = ExternalTouchpadSpeedRange,
                        enabled = false,
                        onValueChange = {},
                        onValueChangeFinished = {},
                        modifier = Modifier.padding(top = 10.dp)
                    )
                    AxiSensSlider(
                        label = stringResource(
                            R.string.axi_touch_sens_wheel_speed,
                            DISABLED_WHEEL_DEFAULT
                        ),
                        value = DISABLED_WHEEL_DEFAULT,
                        range = DisabledWheelRange,
                        enabled = false,
                        onValueChange = {},
                        onValueChangeFinished = {},
                        modifier = Modifier.padding(top = 4.dp)
                    )
                }
            }
        }
    }
}

/** Slider ranges clipped to the range vplus actually accepts for the shared field. */
private val PointerVelocityRange = 0..500
private val TouchpadSensitivityRange = 1..300
private val GamepadMouseSpeedRange = 50..200
private val ExternalTouchpadSpeedRange = 50..300
private val DisabledPercentRange = 0..300
private val DisabledWheelRange = 0..30

private const val PointerVelocityDefault = 100
private const val TouchpadSensitivityDefault = 100
private const val GamepadMouseSpeedDefault = 100
private const val ExternalTouchpadSpeedDefault = 100
private const val DISABLED_PERCENT_DEFAULT = 100
private const val DISABLED_EXTERNAL_Y_DEFAULT = 100
private const val DISABLED_WHEEL_DEFAULT = 5

@Stable
private class AxiTouchSensitivityState(private val game: Game) {
    private val prefConfig = game.prefConfig

    var pointerVelocity by mutableIntStateOf(
        prefConfig.pointerVelocityFactor.roundToInt()
            .coerceIn(PointerVelocityRange.first, PointerVelocityRange.last)
    )
        private set
    var touchpadSensitivity by mutableIntStateOf(
        game.touchpadInputSettings.values.sensitivity
            .coerceIn(TouchpadSensitivityRange.first, TouchpadSensitivityRange.last)
    )
        private set
    var gamepadMouseSpeed by mutableIntStateOf(
        prefConfig.controllerMouseSpeedPercent
            .coerceIn(GamepadMouseSpeedRange.first, GamepadMouseSpeedRange.last)
    )
        private set
    var externalTouchpadSpeed by mutableIntStateOf(
        prefConfig.hardwareTouchpadPointerSpeedPercent
            .coerceIn(ExternalTouchpadSpeedRange.first, ExternalTouchpadSpeedRange.last)
    )
        private set

    private var pointerPending = false
    private var touchpadPending = false
    private var prefsPending = false

    fun updatePointerVelocity(value: Int) {
        val bounded = value.coerceIn(PointerVelocityRange.first, PointerVelocityRange.last)
        if (bounded == pointerVelocity) return
        pointerVelocity = bounded
        prefConfig.pointerVelocityFactor = bounded.toFloat()
        NativeTouchContext.POINTER_VELOCITY_FACTOR = bounded * 0.01f
        pointerPending = true
    }

    fun persistPointer() {
        if (!pointerPending) return
        if (prefConfig.writeTouchPointerPreferences(game)) {
            pointerPending = false
        }
    }

    fun updateTouchpadSensitivity(value: Int) {
        val bounded = value.coerceIn(TouchpadSensitivityRange.first, TouchpadSensitivityRange.last)
        if (bounded == touchpadSensitivity) return
        touchpadSensitivity = bounded
        game.touchpadInputSettings.setSensitivity(bounded, persist = false)
        touchpadPending = true
    }

    fun persistTouchpad() {
        if (!touchpadPending) return
        game.touchpadInputSettings.save()
        touchpadPending = false
    }

    fun updateGamepadMouseSpeed(value: Int) {
        val bounded = value.coerceIn(GamepadMouseSpeedRange.first, GamepadMouseSpeedRange.last)
        if (bounded == gamepadMouseSpeed) return
        gamepadMouseSpeed = bounded
        prefConfig.controllerMouseSpeedPercent = bounded
        prefsPending = true
    }

    fun updateExternalTouchpadSpeed(value: Int) {
        val bounded = value.coerceIn(ExternalTouchpadSpeedRange.first, ExternalTouchpadSpeedRange.last)
        if (bounded == externalTouchpadSpeed) return
        externalTouchpadSpeed = bounded
        prefConfig.hardwareTouchpadPointerSpeedPercent = bounded
        prefsPending = true
    }

    fun persistPreferences() {
        if (!prefsPending) return
        if (prefConfig.writePreferences(game)) {
            prefsPending = false
        }
    }

    /** Axi `btn_right` (恢复默认): reset the shared fields to vplus' defaults (100%). */
    fun resetDefaults() {
        pointerVelocity = PointerVelocityDefault
        prefConfig.pointerVelocityFactor = PointerVelocityDefault.toFloat()
        NativeTouchContext.POINTER_VELOCITY_FACTOR = PointerVelocityDefault * 0.01f
        pointerPending = true

        touchpadSensitivity = TouchpadSensitivityDefault
        game.touchpadInputSettings.setSensitivity(TouchpadSensitivityDefault, persist = false)
        touchpadPending = true

        gamepadMouseSpeed = GamepadMouseSpeedDefault
        prefConfig.controllerMouseSpeedPercent = GamepadMouseSpeedDefault
        prefsPending = true

        externalTouchpadSpeed = ExternalTouchpadSpeedDefault
        prefConfig.hardwareTouchpadPointerSpeedPercent = ExternalTouchpadSpeedDefault
        prefsPending = true

        persistAll()
    }

    fun dispose() {
        persistAll()
    }

    private fun persistAll() {
        persistPointer()
        persistTouchpad()
        persistPreferences()
    }
}

@Composable
private fun AxiSensDisabledButton(text: String, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .fillMaxHeight()
            .clip(RoundedCornerShape(4.dp))
            .background(AxiRowDisabledColor)
            .padding(4.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = text,
            color = AxiRowDisabledTextColor,
            fontSize = 11.sp,
            maxLines = 1,
            softWrap = false,
            textAlign = TextAlign.Center
        )
    }
}

@Composable
private fun AxiSensSlider(
    label: String,
    value: Int,
    range: IntRange,
    enabled: Boolean,
    onValueChange: (Int) -> Unit,
    onValueChangeFinished: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(modifier = modifier.fillMaxWidth()) {
        Slider(
            value = value.toFloat(),
            onValueChange = { onValueChange(it.roundToInt()) },
            valueRange = range.first.toFloat()..range.last.toFloat(),
            enabled = enabled,
            onValueChangeFinished = if (enabled) onValueChangeFinished else null,
            colors = SliderDefaults.colors(
                thumbColor = AxiSensSliderThumbColor,
                activeTrackColor = AxiSensSliderActiveColor,
                inactiveTrackColor = AxiSensSliderInactiveColor,
                disabledActiveTrackColor = AxiRowDisabledColor,
                disabledInactiveTrackColor = AxiRowDisabledColor
            )
        )
        Text(
            text = label,
            color = if (enabled) AxiRowTextColor else AxiRowDisabledTextColor,
            fontSize = 10.sp,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.End,
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 20.dp, top = 4.dp)
        )
    }
}
