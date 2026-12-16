package com.limelight.gamemenu.axi

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.preference.PreferenceManager
import com.limelight.Game
import com.limelight.R
import com.limelight.binding.input.virtual_controller.VirtualControllerConfigurationLoader
import com.limelight.binding.input.virtual_controller.VirtualControllerLayout
import kotlin.math.roundToInt
import com.limelight.utils.SingleToast

private val AxiVpadSelectedDotColor = Color(0xFF76C900)
private val AxiVpadSliderActiveColor = Color(0xFF8C99E6)
private val AxiVpadSliderInactiveColor = Color(0x35D5D5D5)
private val AxiVpadSliderThumbColor = Color(0xFFFFFFFF)

/**
 * 虚拟手柄 sub-page. Hosts the legacy on-screen-controller settings that used to live in the
 * pre-stream settings page ("屏幕虚拟手柄" category of vplus preferences.xml):
 *  - 显示屏幕控制按钮 (`checkbox_show_onscreen_controls`), live-creates or removes the
 *    `VirtualController` during the stream;
 *  - 布局方案 (`list_osc_layout`, VirtualControllerLayout entries);
 *  - 只显示 L3/R3 (`checkbox_only_show_L3R3`);
 *  - 显示 Guide/Home 键 (`checkbox_show_guide_button`);
 *  - 竖屏模式半高 (`checkbox_half_height_osc_portrait`);
 *  - 不透明度 (`seekbar_osc_opacity`, 0..100);
 *  - 重置已保存的虚拟手柄布局 (clears the `OSC` saved profile).
 *
 * All keys are the very same SharedPreferences entries vplus reads, so the old settings page
 * and the in-stream quick menu stay in sync.
 */
@Composable
internal fun AxiVirtualGamepadPage(
    game: Game?,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    if (game == null) {
        AxiSubPage(page = AxiMenuPage.VIRTUAL_GAMEPAD, onBack = onBack, modifier = modifier)
        return
    }
    val state = remember(game) { AxiVirtualGamepadState(game) }
    DisposableEffect(state) {
        onDispose { state.dispose() }
    }
    val layoutNames = LocalContext.current.resources.getStringArray(R.array.osc_layout_names)

    AxiSubPage(
        page = AxiMenuPage.VIRTUAL_GAMEPAD,
        onBack = onBack,
        modifier = modifier
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(start = 10.dp, end = 10.dp, top = 8.dp, bottom = 10.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            AxiSwitchRow(
                title = stringResource(R.string.axi_vgamepad_enable),
                subtitle = stringResource(R.string.axi_vgamepad_enable_summary),
                checked = state.enabled,
                onCheckedChange = state::updateEnabled
            )
            AxiSwitchRow(
                title = stringResource(R.string.axi_vgamepad_visibility),
                subtitle = stringResource(R.string.axi_vgamepad_visibility_summary),
                checked = state.visible,
                onCheckedChange = state::updateVisible,
                enabled = state.enabled
            )

            AxiSectionTitle(text = stringResource(R.string.osc_layout_title))
            VirtualControllerLayout.entries.forEachIndexed { index, preset ->
                val selected = state.layout == preset
                val selectedDot: (@Composable () -> Unit)? = if (selected) {
                    {
                        Box(
                            modifier = Modifier
                                .size(6.dp)
                                .background(AxiVpadSelectedDotColor, CircleShape)
                        )
                    }
                } else null
                AxiListRow(
                    title = layoutNames.getOrElse(index) { preset.preferenceValue },
                    selected = selected,
                    enabled = state.enabled,
                    onClick = { state.updateLayout(preset) },
                    trailingContent = selectedDot
                )
            }

            AxiSwitchRow(
                title = stringResource(R.string.title_only_l3r3),
                subtitle = stringResource(R.string.summary_only_l3r3),
                checked = state.onlyL3R3,
                onCheckedChange = state::updateOnlyL3R3,
                enabled = state.enabled
            )
            AxiSwitchRow(
                title = stringResource(R.string.title_show_guide_button),
                subtitle = stringResource(R.string.summary_show_guide_button),
                checked = state.showGuide,
                onCheckedChange = state::updateShowGuide,
                enabled = state.enabled
            )
            AxiSwitchRow(
                title = stringResource(R.string.title_half_height_osc_portrait),
                subtitle = stringResource(R.string.summary_half_height_osc_portrait),
                checked = state.halfHeight,
                onCheckedChange = state::updateHalfHeight,
                enabled = state.enabled
            )

            AxiSectionTitle(text = stringResource(R.string.dialog_title_osc_opacity))
            Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 5.dp)) {
                Slider(
                    value = state.opacity.toFloat(),
                    onValueChange = { state.updateOpacity(it.roundToInt()) },
                    valueRange = 0f..100f,
                    enabled = state.enabled,
                    onValueChangeFinished = state::persistOpacity,
                    colors = SliderDefaults.colors(
                        thumbColor = AxiVpadSliderThumbColor,
                        activeTrackColor = AxiVpadSliderActiveColor,
                        inactiveTrackColor = AxiVpadSliderInactiveColor
                    )
                )
                Text(
                    text = "${state.opacity}${stringResource(R.string.suffix_osc_opacity)}",
                    color = if (state.enabled) AxiRowTextColor else AxiRowDisabledTextColor,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.End,
                    modifier = Modifier.fillMaxWidth().padding(start = 20.dp)
                )
                Text(
                    text = stringResource(R.string.summary_osc_opacity),
                    color = if (state.enabled) AxiRowSecondaryColor else AxiRowDisabledTextColor,
                    fontSize = 10.sp,
                    lineHeight = 14.sp,
                    modifier = Modifier.padding(top = 4.dp, bottom = 4.dp)
                )
            }

            AxiListRow(
                title = stringResource(R.string.title_reset_osc),
                subtitle = stringResource(R.string.summary_reset_osc),
                enabled = state.enabled,
                onClick = state::resetLayout
            )
        }
    }
}

private const val PREF_ONSCREEN_CONTROLLER = "checkbox_show_onscreen_controls"
private const val PREF_OSC_LAYOUT = "list_osc_layout"
private const val PREF_ONLY_L3R3 = "checkbox_only_show_L3R3"
private const val PREF_SHOW_GUIDE = "checkbox_show_guide_button"
private const val PREF_HALF_HEIGHT = "checkbox_half_height_osc_portrait"
private const val PREF_OSC_OPACITY = "seekbar_osc_opacity"
private const val PREF_VIRTUAL_CONTROLLER_VISIBLE = "virtual_controller_visible"

@Stable
private class AxiVirtualGamepadState(private val game: Game) {
    private val prefs = PreferenceManager.getDefaultSharedPreferences(game)

    var enabled by mutableStateOf(prefs.getBoolean(PREF_ONSCREEN_CONTROLLER, false))
        private set
    var layout by mutableStateOf(
        VirtualControllerLayout.fromPreference(prefs.getString(PREF_OSC_LAYOUT, null))
    )
        private set
    var onlyL3R3 by mutableStateOf(prefs.getBoolean(PREF_ONLY_L3R3, false))
        private set
    var showGuide by mutableStateOf(prefs.getBoolean(PREF_SHOW_GUIDE, true))
        private set
    var halfHeight by mutableStateOf(prefs.getBoolean(PREF_HALF_HEIGHT, true))
        private set
    var opacity by mutableIntStateOf(prefs.getInt(PREF_OSC_OPACITY, 90).coerceIn(0, 100))
        private set
    var visible by mutableStateOf(prefs.getBoolean(PREF_VIRTUAL_CONTROLLER_VISIBLE, false))
        private set

    private var opacityPending = false

    fun updateEnabled(value: Boolean) {
        if (value == enabled) return
        game.setOnscreenControllerEnabled(value)
        enabled = value
        visible = prefs.getBoolean(PREF_VIRTUAL_CONTROLLER_VISIBLE, false)
    }

    fun updateVisible(value: Boolean) {
        if (!enabled || value == visible) return
        if (game.isVirtualControllerVisible() != value) {
            game.toggleVirtualController()
        }
        visible = prefs.getBoolean(PREF_VIRTUAL_CONTROLLER_VISIBLE, false)
    }

    fun updateLayout(value: VirtualControllerLayout) {
        if (value == layout) return
        layout = value
        prefs.edit().putString(PREF_OSC_LAYOUT, value.preferenceValue).apply()
        game.prefConfig.oscLayout = value.preferenceValue
        game.virtualController?.refreshLayout()
    }

    fun updateOnlyL3R3(value: Boolean) {
        if (value == onlyL3R3) return
        onlyL3R3 = value
        prefs.edit().putBoolean(PREF_ONLY_L3R3, value).apply()
        game.prefConfig.onlyL3R3 = value
        game.virtualController?.refreshLayout()
    }

    fun updateShowGuide(value: Boolean) {
        if (value == showGuide) return
        showGuide = value
        prefs.edit().putBoolean(PREF_SHOW_GUIDE, value).apply()
        game.prefConfig.showGuideButton = value
        game.virtualController?.refreshLayout()
    }

    fun updateHalfHeight(value: Boolean) {
        if (value == halfHeight) return
        halfHeight = value
        prefs.edit().putBoolean(PREF_HALF_HEIGHT, value).apply()
        game.prefConfig.halfHeightOscPortrait = value
        game.virtualController?.refreshLayout()
    }

    fun updateOpacity(value: Int) {
        val bounded = value.coerceIn(0, 100)
        if (bounded == opacity) return
        opacity = bounded
        game.prefConfig.oscOpacity = bounded
        game.virtualController?.setOpacity(bounded)
        opacityPending = true
    }

    fun persistOpacity() {
        if (!opacityPending) return
        prefs.edit().putInt(PREF_OSC_OPACITY, opacity).apply()
        opacityPending = false
    }

    fun resetLayout() {
        VirtualControllerConfigurationLoader.clearSavedProfile(game)
        game.virtualController?.refreshLayout()
        SingleToast.show(game, R.string.toast_reset_osc_success)
    }

    fun dispose() {
        persistOpacity()
    }
}
