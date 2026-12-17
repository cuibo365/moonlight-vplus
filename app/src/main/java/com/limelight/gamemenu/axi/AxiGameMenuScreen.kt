package com.limelight.gamemenu.axi

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.text.format.DateFormat
import androidx.activity.compose.BackHandler
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.limelight.Game
import com.limelight.R
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// 1:1 replica of the legacy (Axi) dialog_game_menu layout.
// Every dimension/colour below is taken from the decoded XML of that APK.

private val DrawerColor = Color(0xE6272727)
private val SidebarColor = Color(0x99000000)
private val ButtonNormalColor = Color(0x35D5D5D5)
private val ButtonPressedColor = Color(0xFF8C99E6)
private val ButtonActiveColor = Color(0xFF6EC304)
private val ButtonTextColor = Color(0xFFFFFFFF)
private val DisabledButtonColor = Color(0x1FD5D5D5)
private val DisabledButtonTextColor = Color(0x59FFFFFF)
private const val DisabledContentAlpha = 0.35f

// Buttons whose backing feature is not wired up yet: the toast placeholder plus every
// entry that opens the empty sub-page shell (sidebar "操作" and the remaining feature pages).
// "鼠标与触控", "快捷键", "触控灵敏度", "虚拟手柄", "虚拟按键", "旋转屏幕", "显示器",
// "虚拟鼠标", "手柄键鼠" and "音频震动" are wired up and removed from this set. Remove an action
// from this set to re-enable its button.
private val DisabledActions = setOf(
    AxiMenuAction.DISPLAY_GROUP,
    AxiMenuAction.PERIPHERALS,
    AxiMenuAction.MISC
)

private data class AxiMenuButtonSpec(
    @StringRes val label: Int,
    @DrawableRes val icon: Int,
    val action: AxiMenuAction,
    val textSizeSp: Int = 11
)

private val ActionRowOne = listOf(
    AxiMenuButtonSpec(R.string.axi_menu_disconnect, R.drawable.ic_axi_unlink, AxiMenuAction.DISCONNECT),
    AxiMenuButtonSpec(R.string.axi_menu_exit, R.drawable.ic_axi_exit, AxiMenuAction.EXIT),
    AxiMenuButtonSpec(R.string.axi_menu_rotate, R.drawable.ic_axi_screen, AxiMenuAction.ROTATE),
    AxiMenuButtonSpec(R.string.axi_menu_perf, R.drawable.ic_axi_performance, AxiMenuAction.PERF)
)

private val ActionRowTwo = listOf(
    AxiMenuButtonSpec(R.string.axi_menu_vgamepad, R.drawable.ic_axi_game_pad, AxiMenuAction.VGAMEPAD),
    AxiMenuButtonSpec(R.string.axi_menu_vkeys, R.drawable.ic_axi_vkeyboard, AxiMenuAction.VKEYS),
    AxiMenuButtonSpec(R.string.axi_menu_full_keyboard, R.drawable.ic_axi_quick, AxiMenuAction.FULL_KEYBOARD),
    AxiMenuButtonSpec(R.string.axi_menu_screen_zoom, R.drawable.ic_axi_zoom, AxiMenuAction.SCREEN_ZOOM)
)

private val ActionRowThree = listOf(
    AxiMenuButtonSpec(R.string.axi_menu_display, R.drawable.ic_axi_switch_screen, AxiMenuAction.DISPLAY),
    AxiMenuButtonSpec(R.string.axi_menu_mic, R.drawable.ic_axi_mic, AxiMenuAction.MIC),
    AxiMenuButtonSpec(
        R.string.axi_menu_virtual_mouse,
        R.drawable.ic_axi_mouse,
        AxiMenuAction.VIRTUAL_MOUSE,
        textSizeSp = 10
    ),
    AxiMenuButtonSpec(R.string.axi_menu_gamepad_mouse, R.drawable.ic_axi_joystick, AxiMenuAction.GAMEPAD_MOUSE)
)

private val SidebarButtons = listOf(
    AxiMenuButtonSpec(R.string.axi_menu_action, R.drawable.ic_axi_menu, AxiMenuAction.SIDEBAR_ACTION),
    AxiMenuButtonSpec(R.string.axi_menu_keyboard, R.drawable.ic_axi_keyboard, AxiMenuAction.SIDEBAR_KEYBOARD),
    AxiMenuButtonSpec(R.string.axi_menu_desktop, R.drawable.ic_axi_desktop, AxiMenuAction.SIDEBAR_DESKTOP),
    AxiMenuButtonSpec(R.string.axi_menu_windows, R.drawable.ic_axi_window, AxiMenuAction.SIDEBAR_WINDOWS)
)

private val FeatureButtons = listOf(
    AxiMenuButtonSpec(R.string.axi_menu_touch, R.drawable.ic_axi_touch, AxiMenuAction.TOUCH),
    AxiMenuButtonSpec(R.string.axi_menu_quick, R.drawable.ic_axi_quick, AxiMenuAction.QUICK),
    AxiMenuButtonSpec(R.string.axi_menu_vgamepad, R.drawable.ic_axi_game_pad, AxiMenuAction.VIRTUAL_GAMEPAD_SETTINGS),
    AxiMenuButtonSpec(R.string.axi_menu_vkeys, R.drawable.ic_axi_vkeyboard, AxiMenuAction.VIRTUAL_KEYS_SETTINGS),
    AxiMenuButtonSpec(R.string.axi_menu_display_group, R.drawable.ic_axi_game_pad_display, AxiMenuAction.DISPLAY_GROUP),
    AxiMenuButtonSpec(R.string.axi_menu_peripherals, R.drawable.ic_axi_game_pad_device, AxiMenuAction.PERIPHERALS),
    AxiMenuButtonSpec(R.string.axi_menu_file_transfer, R.drawable.ic_axi_file_transfer, AxiMenuAction.FILE_TRANSFER),
    AxiMenuButtonSpec(R.string.axi_menu_audio_rumble, R.drawable.ic_axi_audio_rumble, AxiMenuAction.AUDIO_RUMBLE),
    AxiMenuButtonSpec(
        R.string.axi_menu_touch_sensitivity,
        R.drawable.ic_axi_touch_sensitivity,
        AxiMenuAction.TOUCH_SENSITIVITY
    ),
    AxiMenuButtonSpec(R.string.axi_menu_misc, R.drawable.ic_axi_other_setting, AxiMenuAction.MISC)
)

@Composable
internal fun AxiGameMenuScreen(game: Game?, onDismissRequest: () -> Unit) {
    val navigator = remember { AxiMenuNavigator() }
    val actions = remember(game) { AxiMenuActions(game) }
    // Axi's shortcut editor is a full-screen dialog rather than a drawer sub-page.
    var quickEditorOpen by remember { mutableStateOf(false) }
    var quickListVersion by remember { mutableIntStateOf(0) }
    // State-type top-row buttons (PERF / VGAMEPAD / VKEYS / SCREEN_ZOOM / MIC)
    // paint blue while ON/visible. Poll the live Game state while the menu is open so changes
    // from permission dialogs or other callbacks are reflected without reopening the menu.
    var activeActions by remember(game) { mutableStateOf(activeAxiActions(game)) }
    LaunchedEffect(game) {
        while (true) {
            delay(300)
            val next = activeAxiActions(game)
            if (next != activeActions) activeActions = next
        }
    }
    BackHandler {
        if (!navigator.pop()) {
            onDismissRequest()
        }
    }
    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val drawerWidth = minOf(maxWidth, 364.dp)
        // Tapping the empty area left of the drawer closes the menu.
        Box(
            modifier = Modifier
                .fillMaxSize()
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onDismissRequest
                )
        )
        Row(
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .width(drawerWidth)
                .fillMaxHeight()
                .background(DrawerColor)
                // Swallow taps on the drawer background so they do not reach the backdrop above.
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {}
                )
        ) {
            val page = navigator.current
            if (page == AxiMenuPage.ROOT) {
                val onAction: (AxiMenuAction) -> Unit = { action ->
                    dispatchAxiMenuAction(action, actions, navigator, onDismissRequest)
                    activeActions = activeAxiActions(game)
                }
                AxiMenuContent(
                    modifier = Modifier.weight(1f),
                    onAction = onAction,
                    activeActions = activeActions,
                    onPerfLongPress = { actions.togglePerformanceMode() }
                )
                AxiMenuSidebar(modifier = Modifier.width(64.dp), onAction = onAction)
            } else {
                when (page) {
                    AxiMenuPage.TOUCH -> AxiTouchPage(
                        game = game,
                        actions = actions,
                        onBack = { navigator.pop() },
                        modifier = Modifier.weight(1f)
                    )
                    AxiMenuPage.QUICK_KEYS -> AxiQuickKeysPage(
                        game = game,
                        actions = actions,
                        onBack = { navigator.pop() },
                        modifier = Modifier.weight(1f),
                        listVersion = quickListVersion,
                        onAdd = { quickEditorOpen = true }
                    )
                    AxiMenuPage.TOUCH_SENSITIVITY -> AxiTouchSensitivityPage(
                        game = game,
                        onBack = { navigator.pop() },
                        modifier = Modifier.weight(1f)
                    )
                    AxiMenuPage.AUDIO_HAPTICS -> AxiAudioHapticsPage(
                        game = game,
                        onBack = { navigator.pop() },
                        modifier = Modifier.weight(1f)
                    )
                    AxiMenuPage.VIRTUAL_GAMEPAD -> AxiVirtualGamepadPage(
                        game = game,
                        onBack = { navigator.pop() },
                        modifier = Modifier.weight(1f)
                    )
                    AxiMenuPage.HOST_DISPLAYS -> AxiDisplayPage(
                        actions = actions,
                        onBack = { navigator.pop() },
                        modifier = Modifier.weight(1f)
                    )
                    AxiMenuPage.FUNCTION -> AxiFunctionPage(
                        actions = actions,
                        onBack = { navigator.pop() },
                        modifier = Modifier.weight(1f)
                    )
                    AxiMenuPage.VIRTUAL_KEYS -> AxiVirtualKeysPage(
                        game = game,
                        actions = actions,
                        onBack = { navigator.pop() },
                        onDismissMenu = onDismissRequest,
                        modifier = Modifier.weight(1f)
                    )
                    AxiMenuPage.FILE_TRANSFER -> AxiFileTransferPage(
                        game = game,
                        onBack = { navigator.pop() },
                        modifier = Modifier.weight(1f)
                    )
                    else -> AxiSubPage(
                        page = page,
                        onBack = { navigator.pop() },
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }
        if (navigator.current == AxiMenuPage.QUICK_KEYS && quickEditorOpen && game != null) {
            // Full-screen editor replica: covers the whole window, not just the drawer.
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color(0xFF272727))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = {}
                    )
            ) {
                AxiQuickKeyEditorScreen(
                    game = game,
                    modifier = Modifier.fillMaxSize(),
                    onBack = { quickEditorOpen = false },
                    onSaved = {
                        quickListVersion++
                        quickEditorOpen = false
                    }
                )
            }
        }
    }
}

private fun dispatchAxiMenuAction(
    action: AxiMenuAction,
    actions: AxiMenuActions,
    navigator: AxiMenuNavigator,
    dismiss: () -> Unit
) {
    when (action) {
        AxiMenuAction.DISCONNECT -> {
            dismiss()
            actions.disconnect()
        }
        AxiMenuAction.EXIT -> {
            dismiss()
            actions.exitStream()
        }
        AxiMenuAction.ROTATE -> {
            // Axi dismisses the menu first, then flips the Activity orientation locally.
            dismiss()
            actions.rotateScreen()
        }
        AxiMenuAction.PERF -> actions.togglePerformance()
        AxiMenuAction.VGAMEPAD -> actions.toggleVirtualGamepad()
        AxiMenuAction.VKEYS -> actions.toggleVirtualKeys()
        AxiMenuAction.FULL_KEYBOARD -> actions.toggleFullKeyboard()
        AxiMenuAction.SCREEN_ZOOM -> actions.toggleScreenZoom()
        AxiMenuAction.DISPLAY -> navigator.push(AxiMenuPage.HOST_DISPLAYS)
        AxiMenuAction.MIC -> actions.toggleMic()
        AxiMenuAction.VIRTUAL_MOUSE -> actions.toggleVirtualMouse()
        AxiMenuAction.GAMEPAD_MOUSE -> actions.toggleGamepadMouseMode()
        AxiMenuAction.SIDEBAR_ACTION -> navigator.push(AxiMenuPage.FUNCTION)
        AxiMenuAction.SIDEBAR_KEYBOARD -> {
            dismiss()
            actions.toggleKeyboard()
        }
        AxiMenuAction.SIDEBAR_DESKTOP -> {
            if (actions.sendDesktopShortcut()) {
                dismiss()
            } else {
                actions.notifyUnimplemented()
            }
        }
        AxiMenuAction.SIDEBAR_WINDOWS -> {
            if (actions.sendAllWindowsShortcut()) {
                dismiss()
            } else {
                actions.notifyUnimplemented()
            }
        }
        AxiMenuAction.TOUCH -> navigator.push(AxiMenuPage.TOUCH)
        AxiMenuAction.QUICK -> navigator.push(AxiMenuPage.QUICK_KEYS)
        AxiMenuAction.VIRTUAL_GAMEPAD_SETTINGS -> navigator.push(AxiMenuPage.VIRTUAL_GAMEPAD)
        AxiMenuAction.VIRTUAL_KEYS_SETTINGS -> navigator.push(AxiMenuPage.VIRTUAL_KEYS)
        AxiMenuAction.DISPLAY_GROUP -> navigator.push(AxiMenuPage.DISPLAY)
        AxiMenuAction.PERIPHERALS -> navigator.push(AxiMenuPage.PERIPHERALS)
        AxiMenuAction.FILE_TRANSFER -> navigator.push(AxiMenuPage.FILE_TRANSFER)
        AxiMenuAction.AUDIO_RUMBLE -> navigator.push(AxiMenuPage.AUDIO_HAPTICS)
        AxiMenuAction.TOUCH_SENSITIVITY -> navigator.push(AxiMenuPage.TOUCH_SENSITIVITY)
        AxiMenuAction.MISC -> navigator.push(AxiMenuPage.MISC)
    }
}

private fun activeAxiActions(game: Game?): Set<AxiMenuAction> {
    if (game == null) return emptySet()
    return buildSet {
        if (game.isAxiPerfOverlayVisible()) add(AxiMenuAction.PERF)
        if (game.isVirtualControllerVisible()) add(AxiMenuAction.VGAMEPAD)
        if (game.isVirtualKeysVisible()) add(AxiMenuAction.VKEYS)
        if (game.getisTouchOverrideEnabled()) add(AxiMenuAction.SCREEN_ZOOM)
        if (game.isMicrophoneActive()) add(AxiMenuAction.MIC)
        if (AxiVirtualMouseHost.visible) add(AxiMenuAction.VIRTUAL_MOUSE)
        if (game.isGamepadMouseModeEnabled()) add(AxiMenuAction.GAMEPAD_MOUSE)
    }
}

@Composable
private fun AxiMenuContent(
    modifier: Modifier,
    onAction: (AxiMenuAction) -> Unit,
    activeActions: Set<AxiMenuAction>,
    onPerfLongPress: () -> Unit
) {
    Column(
        modifier = modifier
            .fillMaxHeight()
            .verticalScroll(rememberScrollState())
            .padding(start = 10.dp, top = 10.dp, end = 10.dp)
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp)) {
            AxiMenuHeader()
            AxiActionRow(ActionRowOne, onAction, activeActions, onPerfLongPress)
            AxiActionRow(ActionRowTwo, onAction, activeActions)
            AxiActionRow(ActionRowThree, onAction, activeActions)
            Text(
                text = stringResource(R.string.axi_menu_features),
                color = ButtonTextColor,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(5.dp)
            )
            Column(modifier = Modifier.fillMaxWidth().padding(5.dp)) {
                FeatureButtons.forEach { spec ->
                    AxiFeatureButton(spec, onAction)
                }
            }
        }
    }
}

@Composable
private fun AxiMenuHeader() {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 5.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = stringResource(R.string.axi_menu_title),
            color = ButtonTextColor,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold
        )
        Spacer(Modifier.width(4.dp))
        Text(
            text = stringResource(R.string.axi_menu_subtitle),
            color = ButtonTextColor,
            fontSize = 8.sp,
            fontStyle = FontStyle.Italic
        )
        Spacer(Modifier.weight(1f))
        AxiClockText()
        Spacer(Modifier.width(4.dp))
        AxiBatteryText()
    }
}

@Composable
private fun AxiClockText() {
    val context = LocalContext.current
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            now = System.currentTimeMillis()
            delay(1000)
        }
    }
    val pattern = if (DateFormat.is24HourFormat(context)) "EEEE HH:mm" else "EEEE hh:mm"
    val text = remember(now, pattern) {
        SimpleDateFormat(pattern, Locale.getDefault()).format(Date(now))
    }
    Text(
        text = text,
        color = ButtonTextColor,
        fontSize = 11.sp,
        fontWeight = FontWeight.Bold
    )
}

@Composable
private fun AxiBatteryText() {
    val context = LocalContext.current
    val level = rememberBatteryLevel(context)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Image(
            painter = painterResource(R.drawable.ic_axi_game_pad_battery),
            contentDescription = null,
            modifier = Modifier.size(10.dp)
        )
        Text(
            text = "$level%",
            color = ButtonTextColor,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold
        )
    }
}

@Composable
private fun rememberBatteryLevel(context: Context): Int {
    var level by remember { mutableIntStateOf(initialBatteryLevel(context)) }
    DisposableEffect(context) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                val next = batteryPercent(intent)
                if (next >= 0) level = next
            }
        }
        context.registerReceiver(receiver, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        onDispose {
            runCatching { context.unregisterReceiver(receiver) }
        }
    }
    return level
}

private fun initialBatteryLevel(context: Context): Int {
    val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
    return batteryPercent(intent).coerceAtLeast(0)
}

private fun batteryPercent(intent: Intent?): Int {
    val level = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
    val scale = intent?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
    return if (level >= 0 && scale > 0) level * 100 / scale else -1
}

@Composable
private fun AxiActionRow(
    items: List<AxiMenuButtonSpec>,
    onAction: (AxiMenuAction) -> Unit,
    activeActions: Set<AxiMenuAction>,
    onPerfLongPress: () -> Unit = {}
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(5.dp).height(54.dp),
        horizontalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        items.forEach { spec ->
            val longPress = if (spec.action == AxiMenuAction.PERF) onPerfLongPress else null
            AxiGridButton(
                spec = spec,
                modifier = Modifier.weight(1f),
                onAction = onAction,
                onLongPress = longPress,
                active = spec.action in activeActions
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun AxiGridButton(
    spec: AxiMenuButtonSpec,
    modifier: Modifier = Modifier,
    onAction: (AxiMenuAction) -> Unit,
    onLongPress: (() -> Unit)? = null,
    active: Boolean = false
) {
    val enabled = spec.action !in DisabledActions
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    Column(
        modifier = modifier
            .fillMaxHeight()
            .clip(RoundedCornerShape(4.dp))
            .background(
                when {
                    !enabled -> DisabledButtonColor
                    pressed -> ButtonPressedColor
                    active -> ButtonActiveColor
                    else -> ButtonNormalColor
                }
            )
            .combinedClickable(
                enabled = enabled,
                interactionSource = interaction,
                indication = null,
                onClick = { onAction(spec.action) },
                onLongClick = onLongPress
            )
            .padding(4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Image(
            painter = painterResource(spec.icon),
            contentDescription = null,
            modifier = Modifier.size(24.dp).alpha(if (enabled) 1f else DisabledContentAlpha)
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = stringResource(spec.label),
            color = if (enabled) ButtonTextColor else DisabledButtonTextColor,
            fontSize = spec.textSizeSp.sp,
            textAlign = TextAlign.Center,
            maxLines = 1,
            softWrap = false
        )
    }
}

@Composable
private fun AxiMenuSidebar(modifier: Modifier, onAction: (AxiMenuAction) -> Unit) {
    Column(
        modifier = modifier.fillMaxHeight().background(SidebarColor),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        SidebarButtons.forEach { spec ->
            Box(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                contentAlignment = Alignment.Center
            ) {
                AxiSideButton(spec, onAction)
            }
        }
    }
}

@Composable
private fun AxiSideButton(spec: AxiMenuButtonSpec, onAction: (AxiMenuAction) -> Unit) {
    val enabled = spec.action !in DisabledActions
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    Column(
        modifier = Modifier
            .clip(RoundedCornerShape(4.dp))
            .background(
                when {
                    !enabled -> DisabledButtonColor
                    pressed -> ButtonPressedColor
                    else -> Color.Transparent
                }
            )
            .clickable(
                enabled = enabled,
                interactionSource = interaction,
                indication = null
            ) { onAction(spec.action) }
            .padding(4.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Image(
            painter = painterResource(spec.icon),
            contentDescription = null,
            modifier = Modifier.size(24.dp).alpha(if (enabled) 1f else DisabledContentAlpha)
        )
        Text(
            text = stringResource(spec.label),
            color = if (enabled) ButtonTextColor else DisabledButtonTextColor,
            fontSize = 11.sp,
            lineHeight = 13.sp,
            textAlign = TextAlign.Center,
            maxLines = 1,
            softWrap = false
        )
    }
}

@Composable
private fun AxiFeatureButton(spec: AxiMenuButtonSpec, onAction: (AxiMenuAction) -> Unit) {
    val enabled = spec.action !in DisabledActions
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 5.dp)
            .clip(RoundedCornerShape(4.dp))
            .background(
                when {
                    !enabled -> DisabledButtonColor
                    pressed -> ButtonPressedColor
                    else -> ButtonNormalColor
                }
            )
            .clickable(
                enabled = enabled,
                interactionSource = interaction,
                indication = null
            ) { onAction(spec.action) }
            .padding(10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Image(
            painter = painterResource(spec.icon),
            contentDescription = null,
            modifier = Modifier.size(24.dp).alpha(if (enabled) 1f else DisabledContentAlpha)
        )
        Spacer(Modifier.width(4.dp))
        Text(
            text = stringResource(spec.label),
            color = if (enabled) ButtonTextColor else DisabledButtonTextColor,
            fontSize = 11.sp
        )
        Spacer(Modifier.width(4.dp))
        Image(
            painter = painterResource(R.drawable.ic_axi_arrow),
            contentDescription = null,
            modifier = Modifier.size(24.dp).alpha(if (enabled) 1f else DisabledContentAlpha)
        )
    }
}
