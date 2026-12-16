package com.limelight.gamemenu.axi

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.limelight.Game
import com.limelight.R
import com.limelight.gamemenu.CrownAiLayoutSheet
import com.limelight.utils.SingleToast

/**
 * 虚拟按键 sub-page. Hosts the options that vplus exposes in the back-menu's
 * 「王冠功能」secondary menu (GameMenu.showCrownFunctionMenu / buildEnabledCrownFunctionOptions):
 *  - master Crown switch (now also persisted to `checkbox_show_onscreen_keyboard`);
 *  - 显示/隐藏按键 (`toggleVirtualControllerVisibility`);
 *  - 触控输入 (`toggleTouchEnabled`);
 *  - 切换配置 (`PageConfigController.open`);
 *  - 编辑按键布局 (`ElementController.enterEditMode`, reopens the Axi menu on exit);
 *  - 按当前画面生成 / 切回上一套 / 忘记这个游戏的布局 / 撤销此主机的截图授权 (Crown AI);
 *  - 返回键打开王冠 (`toggleBackKeyMenuType`).
 *
 * Everything except the master switch requires Crown to be enabled, so those rows render in
 * the disabled style while it is off.
 */
@Composable
internal fun AxiVirtualKeysPage(
    game: Game?,
    actions: AxiMenuActions,
    onBack: () -> Unit,
    onDismissMenu: () -> Unit,
    modifier: Modifier = Modifier
) {
    if (game == null) {
        AxiSubPage(page = AxiMenuPage.VIRTUAL_KEYS, onBack = onBack, modifier = modifier)
        return
    }
    var revision by remember { mutableIntStateOf(0) }
    var menuOpen by remember { mutableStateOf(true) }
    DisposableEffect(Unit) {
        onDispose { menuOpen = false }
    }
    val ui = remember(game, revision) {
        AxiVirtualKeysUiState(
            crownEnabled = game.isCrownFeatureEnabled,
            canUndoAi = game.canUndoCrownAiProfile(),
            hasRememberedAi = game.hasRememberedCrownAiProfile(),
            hasFramePermission = CrownAiLayoutSheet.hasFramePermission(game),
            hasConfigController = game.controllerManager?.pageConfigController != null,
            hasElementController = game.controllerManager?.elementController != null
        )
    }
    val crownEnabled = ui.crownEnabled

    AxiSubPage(
        page = AxiMenuPage.VIRTUAL_KEYS,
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
                title = stringResource(R.string.axi_vkeys_crown_enable),
                subtitle = stringResource(R.string.axi_vkeys_crown_enable_summary),
                checked = crownEnabled,
                onCheckedChange = { enabled ->
                    actions.setCrownFeatureEnabled(enabled)
                    revision++
                }
            )

            AxiSectionTitle(text = stringResource(R.string.game_menu_crown_function_title))

            AxiListRow(
                title = stringResource(R.string.game_menu_toggle_elements_visibility),
                subtitle = stringResource(R.string.crown_control_visibility_subtitle),
                enabled = crownEnabled,
                onClick = {
                    actions.toggleVirtualKeys()
                    revision++
                }
            )
            AxiListRow(
                title = stringResource(R.string.game_menu_toggle_touch),
                subtitle = stringResource(R.string.crown_control_touch_subtitle),
                enabled = crownEnabled && ui.hasConfigController,
                onClick = {
                    if (actions.toggleCrownTouch()) revision++
                }
            )
            AxiListRow(
                title = stringResource(R.string.game_menu_configure_settings),
                subtitle = stringResource(R.string.crown_control_profiles_subtitle),
                enabled = crownEnabled && ui.hasConfigController,
                onClick = {
                    onDismissMenu()
                    actions.openCrownConfig()
                }
            )
            AxiListRow(
                title = stringResource(R.string.game_menu_edit_mode),
                subtitle = stringResource(R.string.crown_control_layout_subtitle),
                enabled = crownEnabled && ui.hasElementController,
                onClick = {
                    onDismissMenu()
                    actions.enterCrownEditMode { AxiMenuHost.show?.invoke() }
                }
            )
            AxiListRow(
                title = stringResource(R.string.crown_ai_title),
                subtitle = stringResource(R.string.crown_ai_subtitle),
                enabled = crownEnabled,
                onClick = {
                    actions.showCrownAiLayout(
                        isMenuOpen = { menuOpen },
                        onUseExisting = {
                            onDismissMenu()
                            game.setcurrentBackKeyMenu(Game.BackKeyMenuMode.NO_MENU_LOCKED)
                            game.controllerManager?.pageConfigController?.open()
                        },
                        onApplied = { name ->
                            onDismissMenu()
                            SingleToast.show(
                                game,
                                game.getString(R.string.crown_ai_applied, name)
                            )
                        }
                    )
                    revision++
                }
            )
            if (crownEnabled && ui.canUndoAi) {
                AxiListRow(
                    title = stringResource(R.string.crown_ai_undo),
                    subtitle = stringResource(R.string.crown_ai_undo_summary),
                    onClick = {
                        actions.undoCrownAiProfile()
                        revision++
                    }
                )
            }
            if (crownEnabled && ui.hasRememberedAi) {
                AxiListRow(
                    title = stringResource(R.string.crown_ai_forget),
                    subtitle = stringResource(R.string.crown_ai_forget_summary),
                    onClick = {
                        actions.forgetCrownAiProfile()
                        revision++
                    }
                )
            }
            if (crownEnabled && ui.hasFramePermission) {
                AxiListRow(
                    title = stringResource(R.string.crown_ai_revoke_capture),
                    subtitle = stringResource(R.string.crown_ai_revoke_summary),
                    onClick = {
                        actions.clearCrownAiFramePermission()
                        SingleToast.show(game, R.string.crown_ai_revoked)
                        revision++
                    }
                )
            }
            AxiListRow(
                title = stringResource(R.string.game_menu_configure_crown_function),
                subtitle = stringResource(R.string.crown_control_back_key_subtitle),
                enabled = crownEnabled,
                onClick = {
                    actions.toggleCrownBackKeyMenu()
                    revision++
                }
            )
        }
    }
}

private data class AxiVirtualKeysUiState(
    val crownEnabled: Boolean,
    val canUndoAi: Boolean,
    val hasRememberedAi: Boolean,
    val hasFramePermission: Boolean,
    val hasConfigController: Boolean,
    val hasElementController: Boolean
)
