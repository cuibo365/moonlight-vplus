package com.limelight.gamemenu.axi

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.limelight.R

/**
 * 操作 sub-page, replica of Axi `dialog_game_menu_function` with the same three visible
 * button rows (54dp rows of 4 weight-1 buttons, 5dp margins, 9sp centred labels):
 *  - 电源: 注销 / 关机 / 睡眠 / 重启   -> Win+X menu + accelerator after 200 ms
 *  - 系统: 任务管理器 / 发送为键盘输入 / PC剪贴板历史 / Win系统设置
 *  - Windows: 我的电脑 / 移动中心 / 显示器模式 / HDR开关
 *
 * Not migrated:
 *  - 快捷操作 row (发送到PC剪贴板 / 从PC复制): needs the host /clipboard HTTP extension
 *    that vplus' Sunshine build does not expose, so the whole group is omitted.
 *  - macOS row: Axi only shows it when the host runs macOS; vplus cannot detect the host
 *    platform, and the default for an unknown platform is the Windows rows only.
 *  - 显示器 1..4 row: deliberately dropped (vplus has its own HOST_DISPLAYS page).
 */
@Composable
internal fun AxiFunctionPage(
    actions: AxiMenuActions,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    AxiSubPage(
        page = AxiMenuPage.FUNCTION,
        onBack = onBack,
        modifier = modifier
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(10.dp)
        ) {
            // 电源（Axi row 0x7f080229, Win+X menu then shutdown-menu accelerators）
            FunctionButtonRow {
                FunctionButton(stringResource(R.string.axi_function_sign_out)) {
                    actions.sendPowerShortcut(0x55, 0x49) // U, I -> 注销
                }
                FunctionButton(stringResource(R.string.axi_function_shutdown)) {
                    actions.sendPowerShortcut(0x55, 0x55) // U, U -> 关机
                }
                FunctionButton(stringResource(R.string.axi_function_sleep)) {
                    actions.sendPowerShortcut(0x55, 0x53) // U, S -> 睡眠
                }
                FunctionButton(stringResource(R.string.axi_function_reboot)) {
                    actions.sendPowerShortcut(0x55, 0x52) // U, R -> 重启
                }
            }
            // 系统（Axi row 0x7f08022a）
            FunctionButtonRow {
                FunctionButton(stringResource(R.string.axi_function_task_manager)) {
                    actions.sendTaskManagerShortcut()
                }
                FunctionButton(stringResource(R.string.axi_function_clipboard_type_text)) {
                    actions.sendClipboardTextAsKeys()
                }
                FunctionButton(stringResource(R.string.axi_function_clipboard_history)) {
                    actions.sendClipboardHistoryShortcut()
                }
                FunctionButton(stringResource(R.string.axi_function_win_settings)) {
                    actions.sendWindowsSettingsShortcut()
                }
            }
            // Windows（Axi row 0x7f08022b）
            FunctionButtonRow {
                FunctionButton(stringResource(R.string.axi_function_my_computer)) {
                    actions.sendExplorerShortcut()
                }
                FunctionButton(stringResource(R.string.axi_function_mobility_center)) {
                    actions.sendMobilityCenterShortcut()
                }
                FunctionButton(stringResource(R.string.axi_function_display_mode)) {
                    actions.sendDisplayModeShortcut()
                }
                FunctionButton(stringResource(R.string.axi_function_hdr_toggle)) {
                    actions.sendHdrShortcut()
                }
            }
        }
    }
}

@Composable
private fun FunctionButtonRow(content: @Composable RowScope.() -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(54.dp)
            .padding(vertical = 5.dp)
    ) {
        content()
    }
}

@Composable
private fun RowScope.FunctionButton(text: String, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    Box(
        modifier = Modifier
            .weight(1f)
            .fillMaxHeight()
            .padding(end = 5.dp)
            .clip(RoundedCornerShape(4.dp))
            .background(if (pressed) AxiRowPressedColor else AxiRowNormalColor)
            .clickable(
                interactionSource = interaction,
                indication = null,
                onClick = onClick
            )
            .padding(4.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = text,
            color = AxiRowTextColor,
            fontSize = 9.sp,
            lineHeight = 11.sp,
            textAlign = TextAlign.Center
        )
    }
}
