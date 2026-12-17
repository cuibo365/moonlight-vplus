package com.limelight.gamemenu.axi

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.limelight.Game
import com.limelight.R
import com.limelight.binding.audio.AudioVibrationService
import com.limelight.gamemenu.AudioHapticsCardController

private val AxiAudioNoteColor = Color(0xFFFFC107)
private val AxiAudioSliderActiveColor = Color(0xFF8C99E6)
private val AxiAudioSliderInactiveColor = Color(0x35D5D5D5)

/**
 * 音频震动 sub-page, Axi `dialog_game_menu_audio_haptics` layout with the four
 * vplus settings (Settings > 声音转震动) as the only options:
 *  - 音频震动（Beta）开启/关闭  -> `prefConfig.enableAudioVibration`
 *  - 音频震动输出目标           -> `prefConfig.audioVibrationMode`
 *    (自动 / 仅设备振动 / 仅手柄振动 / 同时振动, texts from `audio_vibration_mode_names`)
 *  - 音频震动强度               -> `prefConfig.audioVibrationStrength` (0..200%)
 *  - 场景模式                   -> `prefConfig.audioVibrationScene`
 *    (游戏 / 影视 / 音乐 / 自动, texts from `audio_vibration_scene_names`)
 *
 * All reads/writes go through vplus' [AudioHapticsCardController], so runtime apply,
 * restart-pending handling and persistence are identical to the vplus Game Menu card.
 * Axi-only items with no vplus equivalent (保留游戏内手柄震动, 语音过滤) are not shown.
 */
@Composable
internal fun AxiAudioHapticsPage(
    game: Game?,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    if (game == null) {
        AxiSubPage(page = AxiMenuPage.AUDIO_HAPTICS, onBack = onBack, modifier = modifier)
        return
    }
    val controller = remember(game) { AudioHapticsCardController(game) }
    var state by remember(game) { mutableStateOf(controller.snapshot()) }
    var strengthDirty by remember(game) { mutableStateOf(false) }
    DisposableEffect(controller) {
        controller.start { state = it }
        onDispose {
            if (strengthDirty) {
                controller.persistStrength()
            }
            controller.dispose()
        }
    }

    val modeNames = stringArrayResource(R.array.audio_vibration_mode_names)
    val modeValues = stringArrayResource(R.array.audio_vibration_mode_values)
    val sceneNames = stringArrayResource(R.array.audio_vibration_scene_names)
    val sceneValues = stringArrayResource(R.array.audio_vibration_scene_values)
    val modeOptions = modeValues.mapIndexed { index, value ->
        value to modeNames.getOrElse(index) { value }
    }
    val sceneOptions = sceneValues.mapIndexed { index, value ->
        value to sceneNames.getOrElse(index) { value }
    }

    AxiSubPage(
        page = AxiMenuPage.AUDIO_HAPTICS,
        onBack = onBack,
        modifier = modifier
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(start = 10.dp, end = 10.dp, bottom = 10.dp)
        ) {
            // 分组标题 + 保存说明（Axi dialog_game_menu_audio_haptics）
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 10.dp, bottom = 5.dp)
                    .padding(horizontal = 5.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(R.string.axi_audio_rumble_group),
                    color = AxiRowTextColor,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold
                )
                Spacer(Modifier.width(5.dp))
                Text(
                    text = stringResource(R.string.axi_audio_rumble_saved_note),
                    color = AxiRowTextColor,
                    fontSize = 8.sp,
                    fontStyle = FontStyle.Italic
                )
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 5.dp, end = 5.dp, top = 5.dp, bottom = 15.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = stringResource(R.string.axi_audio_rumble_beta),
                        color = AxiRowTextColor,
                        fontSize = 10.sp,
                        fontStyle = FontStyle.Italic
                    )
                    Spacer(Modifier.width(5.dp))
                    Text(
                        text = stringResource(R.string.axi_audio_rumble_beta_desc),
                        color = AxiAudioNoteColor,
                        fontSize = 8.sp,
                        fontStyle = FontStyle.Italic,
                        lineHeight = 11.sp,
                        modifier = Modifier.weight(1f)
                    )
                }

                // 1. 音频模拟振动（开关）
                AxiAudioChoiceGroup(
                    options = listOf(
                        "on" to stringResource(R.string.axi_audio_rumble_on),
                        "off" to stringResource(R.string.axi_audio_rumble_off)
                    ),
                    selectedValue = if (state.enabled) "on" else "off",
                    onSelect = { controller.setEnabled(it == "on") },
                    modifier = Modifier.padding(top = 4.dp)
                )

                if (state.enabled) {
                    // 2. 音频模拟振动输出
                    AxiAudioSectionLabel(
                        text = stringResource(R.string.axi_audio_rumble_output),
                        modifier = Modifier.padding(top = 8.dp)
                    )
                    AxiAudioChoiceGroup(
                        options = modeOptions,
                        selectedValue = state.mode,
                        onSelect = controller::setMode,
                        modifier = Modifier.padding(top = 4.dp)
                    )

                    // 3. 振动强度
                    AxiAudioSectionLabel(
                        text = stringResource(
                            R.string.axi_audio_rumble_strength,
                            state.strength
                        ),
                        modifier = Modifier.padding(top = 8.dp)
                    )
                    Slider(
                        value = state.strength.toFloat(),
                        onValueChange = {
                            strengthDirty = true
                            controller.previewStrength(it)
                        },
                        onValueChangeFinished = {
                            strengthDirty = false
                            controller.persistStrength()
                        },
                        valueRange = 0f..AudioVibrationService.MAX_STRENGTH.toFloat(),
                        colors = SliderDefaults.colors(
                            thumbColor = Color.White,
                            activeTrackColor = AxiAudioSliderActiveColor,
                            inactiveTrackColor = AxiAudioSliderInactiveColor
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 4.dp)
                    )

                    // 4. 场景模式
                    AxiAudioSectionLabel(
                        text = stringResource(R.string.axi_audio_rumble_scene),
                        modifier = Modifier.padding(top = 8.dp)
                    )
                    AxiAudioChoiceGroup(
                        options = sceneOptions,
                        selectedValue = state.scene.toString(),
                        onSelect = { value ->
                            value.toIntOrNull()?.let(controller::setScene)
                        },
                        modifier = Modifier.padding(top = 4.dp)
                    )
                }

                if (state.pendingRestart) {
                    Text(
                        text = stringResource(R.string.game_menu_audio_haptics_pending_restart),
                        color = AxiAudioNoteColor,
                        fontSize = 9.sp,
                        fontStyle = FontStyle.Italic,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(top = 10.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun AxiAudioSectionLabel(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        color = AxiRowTextColor,
        fontSize = 10.sp,
        fontStyle = FontStyle.Italic,
        modifier = modifier
    )
}

/** Axi RadioGroup replica (27dp row, 5dp gap, ic_game_menu_btn_selector colours). */
@Composable
private fun AxiAudioChoiceGroup(
    options: List<Pair<String, String>>,
    selectedValue: String,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(27.dp),
        horizontalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        options.forEach { (value, label) ->
            val selected = value == selectedValue
            val interaction = remember { MutableInteractionSource() }
            val pressed by interaction.collectIsPressedAsState()
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(4.dp))
                    .background(
                        when {
                            pressed -> AxiRowPressedColor
                            selected -> AxiRowSelectedColor
                            else -> AxiRowNormalColor
                        }
                    )
                    .clickable(
                        interactionSource = interaction,
                        indication = null
                    ) { onSelect(value) }
                    .padding(horizontal = 2.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = label,
                    color = AxiRowTextColor,
                    fontSize = 9.sp,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center
                )
            }
        }
    }
}
