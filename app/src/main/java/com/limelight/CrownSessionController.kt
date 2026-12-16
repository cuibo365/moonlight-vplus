package com.limelight

import androidx.preference.PreferenceManager
import com.limelight.binding.input.advance_setting.ControllerManager
import com.limelight.binding.input.advance_setting.element.ElementController
import com.limelight.utils.SingleToast

class CrownSessionController(
    private val game: Game,
    private val controllerManagerProvider: () -> ControllerManager?
) {
    var backKeyMenuMode: Game.BackKeyMenuMode = Game.BackKeyMenuMode.GAME_MENU
        private set

    private fun isElementsVisiblePref(): Boolean =
        PreferenceManager.getDefaultSharedPreferences(game)
            .getBoolean(ElementController.PREF_CROWN_ELEMENTS_VISIBLE, false)

    private fun setElementsVisiblePref(visible: Boolean) {
        PreferenceManager.getDefaultSharedPreferences(game)
            .edit()
            .putBoolean(ElementController.PREF_CROWN_ELEMENTS_VISIBLE, visible)
            .apply()
    }

    fun setBackKeyMenuMode(mode: Game.BackKeyMenuMode) {
        backKeyMenuMode = mode
    }

    fun toggleElementsVisibility() {
        if (!game.isCrownFeatureEnabled) return
        val elementController = controllerManagerProvider()?.elementController ?: return
        val visible = !isElementsVisiblePref()
        setElementsVisiblePref(visible)
        if (visible) {
            elementController.showAllElementsForTest()
            SingleToast.show(game, R.string.toast_elements_visible)
        } else {
            elementController.hideAllElementsForTest()
            SingleToast.show(game, R.string.toast_elements_hidden)
        }
    }

    /** Applies the persisted whole-set visibility to the Crown element layer. */
    fun applyElementsVisibility() {
        val elementController = controllerManagerProvider()?.elementController ?: return
        if (isElementsVisiblePref()) {
            elementController.showAllElementsForTest()
        } else {
            elementController.hideAllElementsForTest()
        }
    }

    fun toggleBackKeyMenuType() {
        when (backKeyMenuMode) {
            Game.BackKeyMenuMode.GAME_MENU -> enterCrownMode()
            Game.BackKeyMenuMode.CROWN_MODE -> exitCrownMode()
            Game.BackKeyMenuMode.NO_MENU, Game.BackKeyMenuMode.NO_MENU_LOCKED -> backKeyMenuMode = Game.BackKeyMenuMode.GAME_MENU
        }
    }

    private fun enterCrownMode() {
        backKeyMenuMode = Game.BackKeyMenuMode.CROWN_MODE
        controllerManagerProvider()?.elementController?.showAllElementsForTest()
        SingleToast.show(game, R.string.toast_back_key_menu_switch_2)
    }

    private fun exitCrownMode() {
        backKeyMenuMode = Game.BackKeyMenuMode.GAME_MENU
        SingleToast.show(game, R.string.toast_back_key_menu_switch_1)
    }
}
