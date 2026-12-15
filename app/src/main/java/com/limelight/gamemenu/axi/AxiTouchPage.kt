package com.limelight.gamemenu.axi

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.limelight.Game
import com.limelight.R
import com.limelight.preferences.TouchModePreset

/** Selected dot from Axi `ic_game_menu_selected_dot` (#ff76c900, 6dp circle). */
private val AxiSelectedDotColor = Color(0xFF76C900)

/**
 * 鼠标与触控 sub-page, strict Axi replica of `GameListMouseFragment`:
 *  - a flat ListView-like list (no section captions, no subtitles, no extra vplus rows);
 *  - 8 mouse modes from `array/mouse_model_names_axi` in Axi order, followed by the 3
 *    extra rows Axi appends in `bindView()`; two vplus-only rows (native mouse and
 *    screen DS5 touchpad, both named with "vplus") sit after Axi's last mouse mode
 *    "触控板「多手势」" and before "切换本地鼠标";
 *  - row look follows `item_game_menu_list` + `GameMenuQuickKeyboardAdapter` (left
 *    `ic_axi_touch` icon, 11sp single-line title, active row gets the right selected dot
 *    and a "，已选中" content description);
 *  - modes vplus cannot provide stay visible but render in the disabled style;
 *  - 触控灵敏度 presets live on the separate (still disabled) 触控灵敏度 page.
 */
@Composable
internal fun AxiTouchPage(
    game: Game?,
    actions: AxiMenuActions,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    if (game == null) {
        AxiSubPage(page = AxiMenuPage.TOUCH, onBack = onBack, modifier = modifier)
        return
    }
    var revision by remember { mutableIntStateOf(0) }
    val ui = remember(game, revision) { readAxiTouchUiState(game) }

    AxiSubPage(
        page = AxiMenuPage.TOUCH,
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
            AxiMouseRow.entries.forEach { row ->
                val selected = when (row) {
                    AxiMouseRow.MULTI_TOUCH ->
                        ui.enhancedTouch && !ui.trackpad && !ui.nativeMousePointer && !ui.ds5Touchpad
                    AxiMouseRow.NORMAL_MOUSE ->
                        !ui.enhancedTouch && !ui.trackpad && !ui.nativeMousePointer && !ui.ds5Touchpad
                    AxiMouseRow.TRACKPAD ->
                        ui.trackpad && !ui.ds5Touchpad && !ui.moveOnly
                    AxiMouseRow.TRACKPAD_MOVE_ONLY ->
                        ui.trackpad && !ui.ds5Touchpad && ui.moveOnly
                    AxiMouseRow.NATIVE_MOUSE ->
                        ui.nativeMousePointer && !ui.trackpad && !ui.ds5Touchpad
                    AxiMouseRow.DS5_TOUCHPAD -> ui.ds5Touchpad
                    else -> false
                }
                val rowEnabled = row.enabled && (
                    row != AxiMouseRow.DS5_TOUCHPAD ||
                        game.screenDs5TouchpadHostSupport != Game.ScreenDs5HostSupport.UNSUPPORTED
                    )
                AxiTouchListRow(
                    title = stringResource(row.titleRes),
                    selected = selected,
                    enabled = rowEnabled,
                    onClick = if (!rowEnabled) null else {
                        {
                            when (row) {
                                AxiMouseRow.MULTI_TOUCH ->
                                    actions.applyTouchMode(TouchModePreset.ENHANCED)
                                AxiMouseRow.NORMAL_MOUSE ->
                                    actions.applyTouchMode(TouchModePreset.CLASSIC)
                                AxiMouseRow.TRACKPAD -> {
                                    actions.applyTouchMode(TouchModePreset.TRACKPAD)
                                    if (game.isMouseMoveOnlyEnabled) {
                                        game.toggleMouseMoveOnly()
                                    }
                                }
                                AxiMouseRow.TRACKPAD_MOVE_ONLY -> {
                                    actions.applyTouchMode(TouchModePreset.TRACKPAD)
                                    if (!game.isMouseMoveOnlyEnabled) {
                                        game.toggleMouseMoveOnly()
                                    }
                                }
                                AxiMouseRow.NATIVE_MOUSE ->
                                    actions.applyTouchMode(TouchModePreset.NATIVE)
                                AxiMouseRow.DS5_TOUCHPAD -> actions.applyDs5Touchpad()
                                AxiMouseRow.DESKTOP_MOUSE_MODE -> {
                                    val enable = !game.prefConfig.absoluteMouseMode
                                    game.setExternalMouseDesktopMode(enable)
                                    Toast.makeText(
                                        game,
                                        if (enable) R.string.toast_absolute_mouse_mode_enabled
                                        else R.string.toast_relative_mouse_mode_enabled,
                                        Toast.LENGTH_SHORT
                                    ).show()
                                }
                                AxiMouseRow.TOGGLE_HOST_CURSOR -> actions.toggleRemoteMouse()
                                else -> Unit
                            }
                            revision++
                        }
                    }
                )
            }
        }
    }
}

/** Axi's `mouse_model_names_axi` (indices 0..7) plus the 3 rows appended by bindView(). */
private enum class AxiMouseRow(val titleRes: Int, val enabled: Boolean = true) {
    MULTI_TOUCH(R.string.axi_touch_mode_multi),
    NORMAL_MOUSE(R.string.axi_touch_mode_mouse),
    TRACKPAD(R.string.axi_touch_mode_trackpad),
    DISABLED_MOUSE(R.string.axi_touch_mode_disabled, enabled = false),
    SWAP_BUTTONS(R.string.axi_touch_mode_swap, enabled = false),
    TRACKPAD_MOVE_ONLY(R.string.axi_touch_mode_trackpad_move),
    TRACKPAD_MOVE_CLICK(R.string.axi_touch_mode_trackpad_click, enabled = false),
    TRACKPAD_MULTI_GESTURE(R.string.axi_touch_mode_trackpad_gesture, enabled = false),
    NATIVE_MOUSE(R.string.axi_touch_mode_native),
    DS5_TOUCHPAD(R.string.axi_touch_mode_ds5),
    SWITCH_LOCAL_MOUSE(R.string.axi_touch_local_mouse, enabled = false),
    DESKTOP_MOUSE_MODE(R.string.axi_touch_desktop_mouse),
    TOGGLE_HOST_CURSOR(R.string.axi_touch_cursor_toggle)
}

/** Row replica of `item_game_menu_list` + `GameMenuQuickKeyboardAdapter` (mouse list type). */
@Composable
private fun AxiTouchListRow(
    title: String,
    selected: Boolean,
    enabled: Boolean,
    onClick: (() -> Unit)?
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(4.dp))
            .background(
                when {
                    !enabled -> AxiRowDisabledColor
                    pressed && onClick != null -> AxiRowPressedColor
                    else -> AxiRowNormalColor
                }
            )
            .then(
                if (enabled && onClick != null) {
                    Modifier.clickable(
                        interactionSource = interaction,
                        indication = null,
                        onClick = onClick
                    )
                } else {
                    Modifier
                }
            )
            .then(
                if (selected) {
                    Modifier.semantics { contentDescription = title + "，已选中" }
                } else {
                    Modifier
                }
            )
            .padding(5.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_axi_touch),
                contentDescription = null,
                tint = if (enabled) AxiRowTextColor else AxiRowDisabledTextColor,
                modifier = Modifier
                    .size(24.dp)
                    .alpha(if (enabled) 1f else 0.5f)
            )
            Spacer(Modifier.width(4.dp))
            Text(
                text = title,
                color = if (enabled) AxiRowTextColor else AxiRowDisabledTextColor,
                fontSize = 11.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            if (selected) {
                Spacer(Modifier.width(4.dp))
                Box(
                    modifier = Modifier
                        .size(6.dp)
                        .background(AxiSelectedDotColor, CircleShape)
                )
            }
        }
    }
}

private data class AxiTouchUiState(
    val enhancedTouch: Boolean,
    val trackpad: Boolean,
    val nativeMousePointer: Boolean,
    val ds5Touchpad: Boolean,
    val moveOnly: Boolean
)

private fun readAxiTouchUiState(game: Game): AxiTouchUiState {
    val pref = game.prefConfig
    return AxiTouchUiState(
        enhancedTouch = pref.enableEnhancedTouch,
        trackpad = pref.touchscreenTrackpad,
        nativeMousePointer = pref.enableNativeMousePointer,
        ds5Touchpad = pref.screenDs5Touchpad,
        moveOnly = game.isMouseMoveOnlyEnabled
    )
}
