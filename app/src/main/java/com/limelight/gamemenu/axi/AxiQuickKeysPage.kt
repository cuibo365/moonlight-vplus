package com.limelight.gamemenu.axi

import android.content.Context
import android.view.KeyEvent
import android.widget.Toast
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

private const val AXI_QUICK_MAX_KEYS = 5
private const val AXI_QUICK_NAME_MAX_LENGTH = 24
private const val AXI_QUICK_KEY_COLUMNS = 4
private val AxiKeyGridBackground = Color(0xFF212121)

private data class AxiKeyOption(val code: Short, val label: String)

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
                Toast.makeText(game, shortcut.name, Toast.LENGTH_SHORT).show()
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
            val options = remember(group) { axiKeyOptions(group) }
            AxiKeyGrid(
                options = options,
                selectedCodes = keys,
                onToggle = { option ->
                    val code = option.code
                    keys = when {
                        code in keys -> keys.filterNot { it == code }
                        keys.size >= AXI_QUICK_MAX_KEYS -> {
                            toast(context, R.string.axi_quick_max_keys)
                            keys
                        }
                        else -> keys + code
                    }
                }
            )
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
private fun AxiKeyGrid(
    options: List<AxiKeyOption>,
    selectedCodes: List<Short>,
    onToggle: (AxiKeyOption) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(4.dp))
            .background(AxiKeyGridBackground)
            .padding(3.dp)
    ) {
        options.chunked(AXI_QUICK_KEY_COLUMNS).forEachIndexed { rowIndex, rowOptions ->
            if (rowIndex > 0) {
                Spacer(Modifier.height(3.dp))
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                rowOptions.forEach { option ->
                    AxiKeyCell(
                        option = option,
                        selected = option.code in selectedCodes,
                        modifier = Modifier.weight(1f),
                        onClick = { onToggle(option) }
                    )
                }
                repeat(AXI_QUICK_KEY_COLUMNS - rowOptions.size) {
                    Spacer(Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun AxiKeyCell(
    option: AxiKeyOption,
    selected: Boolean,
    modifier: Modifier,
    onClick: () -> Unit
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    Box(
        modifier = modifier
            .height(34.dp)
            .clip(RoundedCornerShape(3.dp))
            .background(
                when {
                    selected -> AxiRowPressedColor
                    pressed -> Color(0xFF6B7BD6)
                    else -> AxiRowNormalColor
                }
            )
            .clickable(
                interactionSource = interaction,
                indication = null,
                onClick = onClick
            )
            .padding(horizontal = 2.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = option.label,
            color = AxiRowTextColor,
            fontSize = 12.sp,
            maxLines = 1,
            softWrap = false,
            textAlign = TextAlign.Center
        )
    }
}

private fun toast(context: Context, @StringRes resId: Int) {
    Toast.makeText(context, resId, Toast.LENGTH_SHORT).show()
}

private fun axiKeyOptions(group: AxiKeyGroup): List<AxiKeyOption> = when (group) {
    AxiKeyGroup.KEYBOARD -> mapAndroidKeys(FULL_KEYBOARD_KEYS)
    AxiKeyGroup.NUMPAD -> mapAndroidKeys(NUMPAD_KEYS)
}

/** Maps Android key codes to the Windows VK codes sent by StreamActionExecutor. */
private fun mapAndroidKeys(androidCodes: List<Int>): List<AxiKeyOption> =
    androidCodes.mapNotNull { androidCode ->
        val windowsHex = KeyCodeMapper.getWindowsKeyCode(androidCode)
            ?: return@mapNotNull null
        val windowsCode = windowsHex
            .removePrefix("0x")
            .removePrefix("0X")
            .toIntOrNull(16)
            ?.toShort()
            ?: return@mapNotNull null
        val displayName = KeyCodeMapper.getDisplayName(androidCode) ?: windowsHex
        AxiKeyOption(windowsCode, friendlyKeyName(displayName))
    }

private fun friendlyKeyName(name: String): String = when (name) {
    "L-Shift", "R-Shift" -> "Shift"
    "L-Ctrl", "R-Ctrl" -> "Ctrl"
    "L-Alt", "R-Alt" -> "Alt"
    "L-Win", "R-Win" -> "Win"
    else -> name
}

/** Labels for VK codes, built from the same tables used by the editor grid. */
private val AXI_KEY_LABELS: Map<Short, String> by lazy {
    (axiKeyOptions(AxiKeyGroup.KEYBOARD) + axiKeyOptions(AxiKeyGroup.NUMPAD))
        .associate { it.code to it.label }
}

private fun axiComboSummary(keys: List<Short>): String =
    keys.joinToString("+") { code ->
        AXI_KEY_LABELS[code] ?: String.format("0x%02X", code.toInt() and 0xFF)
    }

private val FULL_KEYBOARD_KEYS: List<Int> = buildList {
    addAll(listOf(
        KeyEvent.KEYCODE_ESCAPE,
        KeyEvent.KEYCODE_TAB,
        KeyEvent.KEYCODE_DEL,
        KeyEvent.KEYCODE_ENTER
    ))
    addAll(listOf(
        KeyEvent.KEYCODE_CTRL_LEFT,
        KeyEvent.KEYCODE_SHIFT_LEFT,
        KeyEvent.KEYCODE_ALT_LEFT,
        KeyEvent.KEYCODE_META_LEFT
    ))
    addAll(listOf(
        KeyEvent.KEYCODE_SPACE,
        KeyEvent.KEYCODE_CAPS_LOCK,
        KeyEvent.KEYCODE_MENU,
        KeyEvent.KEYCODE_SYSRQ
    ))
    addAll(listOf(
        KeyEvent.KEYCODE_INSERT,
        KeyEvent.KEYCODE_FORWARD_DEL,
        KeyEvent.KEYCODE_MOVE_HOME,
        KeyEvent.KEYCODE_MOVE_END
    ))
    addAll(listOf(
        KeyEvent.KEYCODE_PAGE_UP,
        KeyEvent.KEYCODE_PAGE_DOWN,
        KeyEvent.KEYCODE_DPAD_UP,
        KeyEvent.KEYCODE_DPAD_DOWN
    ))
    addAll(listOf(
        KeyEvent.KEYCODE_DPAD_LEFT,
        KeyEvent.KEYCODE_DPAD_RIGHT,
        KeyEvent.KEYCODE_SCROLL_LOCK,
        KeyEvent.KEYCODE_BREAK
    ))
    for (i in 0 until 26) add(KeyEvent.KEYCODE_A + i)
    for (i in 0 until 10) add(KeyEvent.KEYCODE_0 + i)
    addAll(listOf(
        KeyEvent.KEYCODE_GRAVE,
        KeyEvent.KEYCODE_MINUS,
        KeyEvent.KEYCODE_EQUALS,
        KeyEvent.KEYCODE_LEFT_BRACKET,
        KeyEvent.KEYCODE_RIGHT_BRACKET,
        KeyEvent.KEYCODE_BACKSLASH,
        KeyEvent.KEYCODE_SEMICOLON,
        KeyEvent.KEYCODE_APOSTROPHE,
        KeyEvent.KEYCODE_COMMA,
        KeyEvent.KEYCODE_PERIOD,
        KeyEvent.KEYCODE_SLASH
    ))
}

private val NUMPAD_KEYS: List<Int> = listOf(
    KeyEvent.KEYCODE_NUM_LOCK,
    KeyEvent.KEYCODE_NUMPAD_DIVIDE,
    KeyEvent.KEYCODE_NUMPAD_MULTIPLY,
    KeyEvent.KEYCODE_NUMPAD_SUBTRACT,
    KeyEvent.KEYCODE_NUMPAD_7,
    KeyEvent.KEYCODE_NUMPAD_8,
    KeyEvent.KEYCODE_NUMPAD_9,
    KeyEvent.KEYCODE_NUMPAD_ADD,
    KeyEvent.KEYCODE_NUMPAD_4,
    KeyEvent.KEYCODE_NUMPAD_5,
    KeyEvent.KEYCODE_NUMPAD_6,
    KeyEvent.KEYCODE_ENTER,
    KeyEvent.KEYCODE_NUMPAD_1,
    KeyEvent.KEYCODE_NUMPAD_2,
    KeyEvent.KEYCODE_NUMPAD_3,
    KeyEvent.KEYCODE_NUMPAD_0,
    KeyEvent.KEYCODE_NUMPAD_DOT
)
