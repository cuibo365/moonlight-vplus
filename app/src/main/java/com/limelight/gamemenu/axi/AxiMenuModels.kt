package com.limelight.gamemenu.axi

import androidx.annotation.StringRes
import com.limelight.R

/**
 * Pages of the legacy (Axi) menu replica.
 *
 * The replica keeps its own tiny navigation stack so it does not touch vplus' GameMenu system:
 * [ROOT] is the drawer replicated in dialog_game_menu.xml, every other entry is a sub page
 * (most are still container placeholders; see docs/axi-game-menu-todo.md).
 */
internal enum class AxiMenuPage(@StringRes val titleRes: Int) {
    ROOT(R.string.axi_menu_title),
    FUNCTION(R.string.axi_menu_action),
    TOUCH(R.string.axi_menu_touch),
    QUICK_KEYS(R.string.axi_menu_quick),
    VIRTUAL_GAMEPAD(R.string.axi_menu_vgamepad),
    VIRTUAL_KEYS(R.string.axi_menu_vkeys),
    HOST_DISPLAYS(R.string.axi_menu_display),
    DISPLAY(R.string.axi_menu_display_group),
    PERIPHERALS(R.string.axi_menu_peripherals),
    FILE_TRANSFER(R.string.axi_menu_file_transfer),
    AUDIO_HAPTICS(R.string.axi_menu_audio_rumble),
    TOUCH_SENSITIVITY(R.string.axi_menu_touch_sensitivity),
    MISC(R.string.axi_menu_misc)
}

/** Every clickable item of the replica, mapped to a vplus action or a sub page. */
internal enum class AxiMenuAction {
    DISCONNECT,
    EXIT,
    ROTATE,
    PERF,
    VGAMEPAD,
    VKEYS,
    FULL_KEYBOARD,
    SCREEN_ZOOM,
    DISPLAY,
    MIC,
    VIRTUAL_MOUSE,
    GAMEPAD_MOUSE,
    SIDEBAR_ACTION,
    SIDEBAR_KEYBOARD,
    SIDEBAR_DESKTOP,
    SIDEBAR_WINDOWS,
    TOUCH,
    QUICK,
    VIRTUAL_GAMEPAD_SETTINGS,
    VIRTUAL_KEYS_SETTINGS,
    DISPLAY_GROUP,
    PERIPHERALS,
    FILE_TRANSFER,
    AUDIO_RUMBLE,
    TOUCH_SENSITIVITY,
    MISC
}
