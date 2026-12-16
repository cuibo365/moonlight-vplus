package com.limelight.gamemenu.axi

import android.content.Context
import android.view.KeyEvent
import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.limelight.Game
import com.limelight.R
import com.limelight.utils.KeyCodeMapper
import com.limelight.utils.SingleToast

private const val AXI_QUICK_MAX_KEYS = 5
private const val AXI_QUICK_NAME_MAX_LENGTH = 24
// Key panel colours decoded from Axi bg_ax_keyboard_button (#FF383838) and
// bg_ax_keyboard_button_confirm (#FF565656); the panel background is #FF212121.
private val AxiKeyPanelBackground = Color(0xFF212121)
private val AxiKeyNormalColor = Color(0xFF383838)
private val AxiKeyConfirmColor = Color(0xFF565656)

/**
 * One keycap of Axi's keyboard-shaped selection panel. [androidCode] is the
 * `android:tag` of the original TextView (`res/9f.xml`, `res/xN1.xml`) and is
 * mapped to the Windows VK code stored by [AxiQuickKeyStore]. [weight] mirrors
 * the original `layout_weight` so wider keys keep their physical proportions.
 */
private data class AxiKeySpec(
    val androidCode: Int,
    val label: String,
    val weight: Float = 100f,
    val fontSizeSp: Int = 12,
    val marginStartDp: Int = 0,
    val marginEndDp: Int = 0
) {
    val windowsCode: Short? by lazy { windowsCodeFor(androidCode) }
}

private fun windowsCodeFor(androidCode: Int): Short? {
    val windowsHex = KeyCodeMapper.getWindowsKeyCode(androidCode) ?: return null
    return windowsHex
        .removePrefix("0x")
        .removePrefix("0X")
        .toIntOrNull(16)
        ?.toShort()
}

/**
 * Axi only shows the first two groups when editing a shortcut from the shortcut list
 * (`GameListQuickFragment` opens the editor with `keyFrom = 1`, which hides
 * `rbt_keyboard_3` "鼠标与轮盘按键" and `rbt_keyboard_4` "功能按键"); those two groups
 * belong to the virtual keyboard's combo-key dialog (`keyFrom = 0`), which is not wired
 * up in vplus yet.
 */
private enum class AxiKeyGroup(@StringRes val labelRes: Int) {
    KEYBOARD(R.string.axi_quick_group_keyboard),
    NUMPAD(R.string.axi_quick_group_numpad)
}

/**
 * 快捷键 sub-page, strict Axi replica of `GameListQuickFragment` + `GameKeyboardUpdateFragment`:
 *  - built-in presets come from Axi `buildDefaultShortcuts` (read-only, normal typeface);
 *  - custom shortcuts live in Axi's own shortcut preference file via [AxiQuickKeyStore]
 *    (independent from vplus' `CustomKeyRepository` / special-key panel);
 *  - custom rows show `名称\t【组合键】` in bold italic and can be long-pressed to delete
 *    (with Axi's confirm dialog); tapping any row toasts its name and sends the combo;
 *  - Axi's list has no per-row edit action: "+" opens a fresh 设置快捷键 editor, saving adds
 *    a new entry.
 */
@Composable
internal fun AxiQuickKeysPage(
    game: Game?,
    actions: AxiMenuActions,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    listVersion: Int = 0,
    onAdd: () -> Unit
) {
    if (game == null) {
        AxiSubPage(page = AxiMenuPage.QUICK_KEYS, onBack = onBack, modifier = modifier)
        return
    }
    var shortcuts by remember(game, listVersion) { mutableStateOf(AxiQuickKeyStore.load(game)) }
    var pendingDelete by remember { mutableStateOf<AxiQuickKey?>(null) }

    AxiQuickKeyList(
        shortcuts = shortcuts,
        modifier = modifier,
        onBack = onBack,
        onAdd = onAdd,
        onSend = { shortcut ->
            if (shortcut.name.isNotEmpty()) {
                SingleToast.show(game, shortcut.name)
            }
            actions.sendShortcut(shortcut.keys)
        },
        onRequestDelete = { shortcut ->
            if (shortcut.isCustom) pendingDelete = shortcut
        }
    )

    val target = pendingDelete
    if (target != null) {
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text(target.name) },
            text = { Text(stringResource(R.string.axi_quick_delete_confirm)) },
            confirmButton = {
                TextButton(onClick = {
                    if (AxiQuickKeyStore.remove(game, target)) {
                        shortcuts = AxiQuickKeyStore.load(game)
                        pendingDelete = null
                    } else {
                        toast(game, R.string.axi_quick_save_failed)
                    }
                }) {
                    Text(stringResource(R.string.axi_quick_delete))
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDelete = null }) {
                    Text(stringResource(R.string.axi_quick_cancel))
                }
            }
        )
    }
}

/**
 * Full-screen host for the shortcut editor: Axi opens `GameKeyboardUpdateFragment` in a
 * full-screen dialog (`BaseGameMenuFragmentDialog.getViewSize()` = MATCH_PARENT, layout
 * root match_parent x match_parent), unlike the narrow drawer used by the list.
 */
@Composable
internal fun AxiQuickKeyEditorScreen(
    game: Game,
    modifier: Modifier = Modifier,
    onBack: () -> Unit,
    onSaved: () -> Unit
) {
    BackHandler(onBack = onBack)
    AxiQuickKeyEditor(
        modifier = modifier,
        onBack = onBack,
        onSave = { name, keys ->
            val saved = AxiQuickKeyStore.add(game, name, keys, axiComboSummary(keys.toList()))
            if (saved != null) {
                onSaved()
                true
            } else {
                toast(game, R.string.axi_quick_save_failed)
                false
            }
        }
    )
}

@Composable
private fun AxiQuickKeyList(
    shortcuts: List<AxiQuickKey>,
    modifier: Modifier,
    onBack: () -> Unit,
    onAdd: () -> Unit,
    onSend: (AxiQuickKey) -> Unit,
    onRequestDelete: (AxiQuickKey) -> Unit
) {
    AxiSubPage(
        page = AxiMenuPage.QUICK_KEYS,
        onBack = onBack,
        modifier = modifier,
        titleOverride = stringResource(R.string.axi_quick_title),
        trailing = {
            AxiHeaderButton(
                text = stringResource(R.string.axi_quick_add),
                onClick = onAdd
            )
        }
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(start = 10.dp, end = 10.dp, top = 8.dp, bottom = 10.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            shortcuts.forEach { shortcut ->
                AxiQuickListRow(
                    shortcut = shortcut,
                    onClick = { onSend(shortcut) },
                    onLongClick = if (shortcut.isCustom) {
                        { onRequestDelete(shortcut) }
                    } else {
                        null
                    }
                )
            }
        }
    }
}

/** Row replica of `item_game_menu_list` + `GameMenuQuickKeyboardAdapter` (type 2). */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun AxiQuickListRow(
    shortcut: AxiQuickKey,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)?
) {
    val hasDesc = !shortcut.desc.isNullOrBlank()
    val title = if (hasDesc) {
        "${shortcut.name}\t【${shortcut.desc}】"
    } else {
        shortcut.name
    }
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(4.dp))
            .background(if (pressed) AxiRowPressedColor else AxiRowNormalColor)
            .combinedClickable(
                interactionSource = interaction,
                indication = null,
                onClick = onClick,
                onLongClick = onLongClick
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
                painter = painterResource(R.drawable.ic_axi_keyboard_list),
                contentDescription = null,
                tint = AxiRowTextColor,
                modifier = Modifier.size(20.dp)
            )
            Spacer(Modifier.width(4.dp))
            Text(
                text = title,
                color = AxiRowTextColor,
                fontSize = 11.sp,
                fontWeight = if (hasDesc) FontWeight.Bold else FontWeight.Normal,
                fontStyle = if (hasDesc) FontStyle.Italic else FontStyle.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
        }
    }
}

@Composable
private fun AxiQuickKeyEditor(
    modifier: Modifier,
    onBack: () -> Unit,
    onSave: (String, ShortArray) -> Boolean
) {
    val context = LocalContext.current
    var name by remember { mutableStateOf("") }
    var keys by remember { mutableStateOf(emptyList<Short>()) }
    var group by remember { mutableStateOf(AxiKeyGroup.KEYBOARD) }

    Column(modifier = modifier.fillMaxSize()) {
        AxiSubPageHeader(
            title = stringResource(R.string.axi_quick_edit_title),
            onBack = onBack,
            trailing = {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    AxiHeaderButton(
                        text = stringResource(R.string.axi_quick_clear),
                        onClick = { keys = emptyList() }
                    )
                    AxiHeaderButton(
                        text = stringResource(R.string.axi_quick_save),
                        onClick = {
                            val trimmed = name.trim()
                            when {
                                trimmed.isEmpty() ->
                                    toast(context, R.string.axi_quick_name_required)
                                keys.isEmpty() ->
                                    toast(context, R.string.axi_quick_keys_required)
                                else -> onSave(trimmed, keys.toShortArray())
                            }
                        }
                    )
                }
            }
        )
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp)
        ) {
            Text(
                text = stringResource(R.string.axi_quick_name_label),
                color = AxiRowTextColor,
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold
            )
            Spacer(Modifier.height(4.dp))
            AxiNameInput(
                value = name,
                onValueChange = { next ->
                    if (next.length <= AXI_QUICK_NAME_MAX_LENGTH) name = next
                },
                hint = stringResource(R.string.axi_quick_name_hint)
            )
            Spacer(Modifier.height(8.dp))
            Text(
                text = stringResource(R.string.axi_quick_value_label),
                color = AxiRowTextColor,
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold
            )
            Spacer(Modifier.height(4.dp))
            val summary = if (keys.isEmpty()) null else axiComboSummary(keys)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 6.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = summary ?: stringResource(R.string.axi_quick_value_hint),
                    color = if (summary == null) AxiRowSecondaryColor else AxiRowTextColor,
                    fontSize = if (summary == null) 12.sp else 16.sp,
                    fontWeight = if (summary == null) FontWeight.Normal else FontWeight.Bold,
                    textAlign = TextAlign.Center
                )
            }
            Spacer(Modifier.height(6.dp))
            AxiKeyGroupTabs(selected = group, onSelect = { group = it })
            Spacer(Modifier.height(6.dp))
            val onKeyClick: (Short) -> Unit = { code ->
                keys = when {
                    code in keys -> keys.filterNot { it == code }
                    keys.size >= AXI_QUICK_MAX_KEYS -> {
                        toast(context, R.string.axi_quick_max_keys)
                        keys
                    }
                    else -> keys + code
                }
            }
            when (group) {
                AxiKeyGroup.KEYBOARD -> AxiFullKeyboardPanel(
                    selectedCodes = keys,
                    onKeyClick = onKeyClick
                )
                AxiKeyGroup.NUMPAD -> AxiNumpadPanel(
                    selectedCodes = keys,
                    onKeyClick = onKeyClick
                )
            }
        }
    }
}

@Composable
private fun AxiNameInput(
    value: String,
    onValueChange: (String) -> Unit,
    hint: String
) {
    BasicTextField(
        value = value,
        onValueChange = onValueChange,
        singleLine = true,
        textStyle = TextStyle(color = AxiRowTextColor, fontSize = 12.sp),
        cursorBrush = SolidColor(AxiRowTextColor),
        modifier = Modifier.fillMaxWidth(),
        decorationBox = { innerTextField ->
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(30.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .background(AxiRowNormalColor)
                    .padding(horizontal = 10.dp),
                contentAlignment = Alignment.CenterStart
            ) {
                if (value.isEmpty()) {
                    Text(
                        text = hint,
                        color = AxiRowSecondaryColor,
                        fontSize = 12.sp,
                        maxLines = 1
                    )
                }
                innerTextField()
            }
        }
    )
}

@Composable
private fun AxiKeyGroupTabs(
    selected: AxiKeyGroup,
    onSelect: (AxiKeyGroup) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        AxiKeyGroup.entries.forEach { entry ->
            val isSelected = entry == selected
            val interaction = remember { MutableInteractionSource() }
            val pressed by interaction.collectIsPressedAsState()
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(27.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .background(
                        when {
                            isSelected -> AxiRowPressedColor
                            pressed -> Color(0xFF6B7BD6)
                            else -> AxiRowNormalColor
                        }
                    )
                    .clickable(
                        interactionSource = interaction,
                        indication = null
                    ) { onSelect(entry) }
                    .padding(horizontal = 2.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = stringResource(entry.labelRes),
                    color = AxiRowTextColor,
                    fontSize = 10.sp,
                    maxLines = 1,
                    softWrap = false,
                    textAlign = TextAlign.Center
                )
            }
        }
    }
}

@Composable
private fun AxiFullKeyboardPanel(
    selectedCodes: List<Short>,
    onKeyClick: (Short) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .height(200.dp)
            .background(AxiKeyPanelBackground)
            .padding(3.dp)
    ) {
        AXI_FULL_KEYBOARD_ROWS.forEach { row ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
            ) {
                row.forEach { spec ->
                    val code = spec.windowsCode
                    AxiPanelKey(
                        spec = spec,
                        selected = code != null && code in selectedCodes,
                        onClick = { code?.let(onKeyClick) },
                        modifier = Modifier
                            .weight(spec.weight)
                            .fillMaxHeight()
                    )
                }
            }
        }
    }
}

@Composable
private fun AxiNumpadPanel(
    selectedCodes: List<Short>,
    onKeyClick: (Short) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(240.dp)
            .background(AxiKeyPanelBackground)
            .padding(3.dp)
    ) {
        Column(
            modifier = Modifier
                .weight(4f)
                .fillMaxHeight()
        ) {
            AXI_NUMPAD_ROWS.forEach { row ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                ) {
                    row.forEach { spec ->
                        val code = spec.windowsCode
                        AxiPanelKey(
                            spec = spec,
                            selected = code != null && code in selectedCodes,
                            onClick = { code?.let(onKeyClick) },
                            modifier = Modifier
                                .weight(spec.weight)
                                .fillMaxHeight()
                        )
                    }
                }
            }
        }
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight()
        ) {
            AXI_NUMPAD_SIDE_ROWS.forEach { row ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                ) {
                    row.forEach { spec ->
                        val code = spec.windowsCode
                        AxiPanelKey(
                            spec = spec,
                            selected = code != null && code in selectedCodes,
                            onClick = { code?.let(onKeyClick) },
                            modifier = Modifier
                                .weight(spec.weight)
                                .fillMaxHeight()
                        )
                    }
                }
            }
        }
    }
}

/**
 * Keycap replica: Axi uses a layer-list background inset by 2dp on every side
 * with a 5dp corner radius, 12sp (10sp for Home/End) centered white text and no
 * persistent spacing between keys.
 */
@Composable
private fun AxiPanelKey(
    spec: AxiKeySpec,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    Box(
        modifier = modifier
            .padding(start = spec.marginStartDp.dp, end = spec.marginEndDp.dp)
            .padding(2.dp)
            .clip(RoundedCornerShape(5.dp))
            .background(if (selected || pressed) AxiKeyConfirmColor else AxiKeyNormalColor)
            .clickable(
                interactionSource = interaction,
                indication = null,
                onClick = onClick
            ),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = spec.label,
            color = AxiRowTextColor,
            fontSize = spec.fontSizeSp.sp,
            maxLines = 1,
            softWrap = false,
            textAlign = TextAlign.Center
        )
    }
}

private fun toast(context: Context, @StringRes resId: Int) {
    SingleToast.show(context, resId)
}

/** `res/9f.xml` (`item_layout_axixi_keyboard`), top to bottom. */
private val AXI_FULL_KEYBOARD_ROWS: List<List<AxiKeySpec>> = listOf(
    // ESC F1..F12 | Ins Del
    listOf(
        AxiKeySpec(KeyEvent.KEYCODE_ESCAPE, "ESC", weight = 150f, marginEndDp = 5),
        AxiKeySpec(KeyEvent.KEYCODE_F1, "F1"),
        AxiKeySpec(KeyEvent.KEYCODE_F2, "F2"),
        AxiKeySpec(KeyEvent.KEYCODE_F3, "F3"),
        AxiKeySpec(KeyEvent.KEYCODE_F4, "F4"),
        AxiKeySpec(KeyEvent.KEYCODE_F5, "F5"),
        AxiKeySpec(KeyEvent.KEYCODE_F6, "F6"),
        AxiKeySpec(KeyEvent.KEYCODE_F7, "F7"),
        AxiKeySpec(KeyEvent.KEYCODE_F8, "F8"),
        AxiKeySpec(KeyEvent.KEYCODE_F9, "F9"),
        AxiKeySpec(KeyEvent.KEYCODE_F10, "F10"),
        AxiKeySpec(KeyEvent.KEYCODE_F11, "F11"),
        AxiKeySpec(KeyEvent.KEYCODE_F12, "F12"),
        AxiKeySpec(KeyEvent.KEYCODE_INSERT, "Ins", marginStartDp = 5),
        AxiKeySpec(KeyEvent.KEYCODE_FORWARD_DEL, "Del")
    ),
    // ~` 1..0 _- += ⌫
    listOf(
        AxiKeySpec(KeyEvent.KEYCODE_GRAVE, "~`", weight = 90f),
        AxiKeySpec(KeyEvent.KEYCODE_1, "1"),
        AxiKeySpec(KeyEvent.KEYCODE_2, "2"),
        AxiKeySpec(KeyEvent.KEYCODE_3, "3"),
        AxiKeySpec(KeyEvent.KEYCODE_4, "4"),
        AxiKeySpec(KeyEvent.KEYCODE_5, "5"),
        AxiKeySpec(KeyEvent.KEYCODE_6, "6"),
        AxiKeySpec(KeyEvent.KEYCODE_7, "7"),
        AxiKeySpec(KeyEvent.KEYCODE_8, "8"),
        AxiKeySpec(KeyEvent.KEYCODE_9, "9"),
        AxiKeySpec(KeyEvent.KEYCODE_0, "0"),
        AxiKeySpec(KeyEvent.KEYCODE_MINUS, "_-"),
        AxiKeySpec(KeyEvent.KEYCODE_EQUALS, "+="),
        AxiKeySpec(KeyEvent.KEYCODE_DEL, "⌫", weight = 150f)
    ),
    // Tab QWERTYUIOP {[ }] |\
    listOf(
        AxiKeySpec(KeyEvent.KEYCODE_TAB, "Tab", weight = 140f),
        AxiKeySpec(KeyEvent.KEYCODE_Q, "Q"),
        AxiKeySpec(KeyEvent.KEYCODE_W, "W"),
        AxiKeySpec(KeyEvent.KEYCODE_E, "E"),
        AxiKeySpec(KeyEvent.KEYCODE_R, "R"),
        AxiKeySpec(KeyEvent.KEYCODE_T, "T"),
        AxiKeySpec(KeyEvent.KEYCODE_Y, "Y"),
        AxiKeySpec(KeyEvent.KEYCODE_U, "U"),
        AxiKeySpec(KeyEvent.KEYCODE_I, "I"),
        AxiKeySpec(KeyEvent.KEYCODE_O, "O"),
        AxiKeySpec(KeyEvent.KEYCODE_P, "P"),
        AxiKeySpec(KeyEvent.KEYCODE_LEFT_BRACKET, "{["),
        AxiKeySpec(KeyEvent.KEYCODE_RIGHT_BRACKET, "}]"),
        AxiKeySpec(KeyEvent.KEYCODE_BACKSLASH, "|\\")
    ),
    // Caps ASDFGHJKL :; "' Enter
    listOf(
        AxiKeySpec(KeyEvent.KEYCODE_CAPS_LOCK, "Caps", weight = 160f),
        AxiKeySpec(KeyEvent.KEYCODE_A, "A"),
        AxiKeySpec(KeyEvent.KEYCODE_S, "S"),
        AxiKeySpec(KeyEvent.KEYCODE_D, "D"),
        AxiKeySpec(KeyEvent.KEYCODE_F, "F"),
        AxiKeySpec(KeyEvent.KEYCODE_G, "G"),
        AxiKeySpec(KeyEvent.KEYCODE_H, "H"),
        AxiKeySpec(KeyEvent.KEYCODE_J, "J"),
        AxiKeySpec(KeyEvent.KEYCODE_K, "K"),
        AxiKeySpec(KeyEvent.KEYCODE_L, "L"),
        AxiKeySpec(KeyEvent.KEYCODE_SEMICOLON, ":;"),
        AxiKeySpec(KeyEvent.KEYCODE_APOSTROPHE, "\"'"),
        AxiKeySpec(KeyEvent.KEYCODE_ENTER, "Enter", weight = 160f)
    ),
    // Shift ZXCVBNM <, >. ?/ ↑ Shift
    listOf(
        AxiKeySpec(KeyEvent.KEYCODE_SHIFT_LEFT, "Shift", weight = 160f),
        AxiKeySpec(KeyEvent.KEYCODE_Z, "Z"),
        AxiKeySpec(KeyEvent.KEYCODE_X, "X"),
        AxiKeySpec(KeyEvent.KEYCODE_C, "C"),
        AxiKeySpec(KeyEvent.KEYCODE_V, "V"),
        AxiKeySpec(KeyEvent.KEYCODE_B, "B"),
        AxiKeySpec(KeyEvent.KEYCODE_N, "N"),
        AxiKeySpec(KeyEvent.KEYCODE_M, "M"),
        AxiKeySpec(KeyEvent.KEYCODE_COMMA, "<,"),
        AxiKeySpec(KeyEvent.KEYCODE_PERIOD, ">."),
        AxiKeySpec(KeyEvent.KEYCODE_SLASH, "?/"),
        AxiKeySpec(KeyEvent.KEYCODE_DPAD_UP, "↑", weight = 103f),
        AxiKeySpec(KeyEvent.KEYCODE_SHIFT_RIGHT, "Shift", weight = 103f)
    ),
    // Ctrl Win Alt 空格 Alt Ctrl Home End ← ↓ →
    listOf(
        AxiKeySpec(KeyEvent.KEYCODE_CTRL_LEFT, "Ctrl", weight = 105f),
        AxiKeySpec(KeyEvent.KEYCODE_META_LEFT, "Win", weight = 105f),
        AxiKeySpec(KeyEvent.KEYCODE_ALT_LEFT, "Alt", weight = 105f),
        AxiKeySpec(KeyEvent.KEYCODE_SPACE, "空格", weight = 310f),
        AxiKeySpec(KeyEvent.KEYCODE_ALT_RIGHT, "Alt", weight = 105f),
        AxiKeySpec(KeyEvent.KEYCODE_CTRL_RIGHT, "Ctrl"),
        AxiKeySpec(KeyEvent.KEYCODE_MOVE_HOME, "Home", fontSizeSp = 10),
        AxiKeySpec(KeyEvent.KEYCODE_MOVE_END, "End", fontSizeSp = 10),
        AxiKeySpec(KeyEvent.KEYCODE_DPAD_LEFT, "←"),
        AxiKeySpec(KeyEvent.KEYCODE_DPAD_DOWN, "↓"),
        AxiKeySpec(KeyEvent.KEYCODE_DPAD_RIGHT, "→")
    )
)

/** `res/xN1.xml` (`item_layout_axixi_keyboard_digitpad_add`), 4x4 numpad block. */
private val AXI_NUMPAD_ROWS: List<List<AxiKeySpec>> = listOf(
    listOf(
        AxiKeySpec(KeyEvent.KEYCODE_NUMPAD_7, "7", weight = 1f),
        AxiKeySpec(KeyEvent.KEYCODE_NUMPAD_8, "8", weight = 1f),
        AxiKeySpec(KeyEvent.KEYCODE_NUMPAD_9, "9", weight = 1f),
        AxiKeySpec(KeyEvent.KEYCODE_NUMPAD_DIVIDE, "÷", weight = 1f)
    ),
    listOf(
        AxiKeySpec(KeyEvent.KEYCODE_NUMPAD_4, "4", weight = 1f),
        AxiKeySpec(KeyEvent.KEYCODE_NUMPAD_5, "5", weight = 1f),
        AxiKeySpec(KeyEvent.KEYCODE_NUMPAD_6, "6", weight = 1f),
        AxiKeySpec(KeyEvent.KEYCODE_NUMPAD_MULTIPLY, "×", weight = 1f)
    ),
    listOf(
        AxiKeySpec(KeyEvent.KEYCODE_NUMPAD_1, "1", weight = 1f),
        AxiKeySpec(KeyEvent.KEYCODE_NUMPAD_2, "2", weight = 1f),
        AxiKeySpec(KeyEvent.KEYCODE_NUMPAD_3, "3", weight = 1f),
        AxiKeySpec(KeyEvent.KEYCODE_NUMPAD_SUBTRACT, "-", weight = 1f)
    ),
    listOf(
        AxiKeySpec(KeyEvent.KEYCODE_NUMPAD_0, "0", weight = 1f),
        AxiKeySpec(KeyEvent.KEYCODE_NUMPAD_DOT, ".", weight = 1f),
        AxiKeySpec(KeyEvent.KEYCODE_ENTER, "回车", weight = 1f),
        AxiKeySpec(KeyEvent.KEYCODE_NUMPAD_ADD, "+", weight = 1f)
    )
)

/** `res/xN1.xml` right column: Num/ScrLk on top, PgUp/PgDn below. */
private val AXI_NUMPAD_SIDE_ROWS: List<List<AxiKeySpec>> = listOf(
    listOf(
        AxiKeySpec(KeyEvent.KEYCODE_NUM_LOCK, "Num", weight = 1f),
        AxiKeySpec(KeyEvent.KEYCODE_SCROLL_LOCK, "ScrLk", weight = 1f)
    ),
    listOf(
        AxiKeySpec(KeyEvent.KEYCODE_PAGE_UP, "PgUp", weight = 1f),
        AxiKeySpec(KeyEvent.KEYCODE_PAGE_DOWN, "PgDn", weight = 1f)
    )
)

/** Labels for VK codes, built from the same panels used by the editor. */
private val AXI_KEY_LABELS: Map<Short, String> by lazy {
    val map = LinkedHashMap<Short, String>()
    (AXI_FULL_KEYBOARD_ROWS.flatten() + AXI_NUMPAD_ROWS.flatten() + AXI_NUMPAD_SIDE_ROWS.flatten())
        .forEach { spec ->
            val code = spec.windowsCode ?: return@forEach
            if (code !in map) map[code] = spec.label
        }
    map
}

private fun axiComboSummary(keys: List<Short>): String =
    keys.joinToString("+") { code ->
        AXI_KEY_LABELS[code] ?: String.format("0x%02X", code.toInt() and 0xFF)
    }
