package com.limelight.gamemenu.axi

import android.app.Activity
import android.content.Context
import android.graphics.Color as AndroidColor
import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import androidx.activity.ComponentDialog
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import com.limelight.Game
import com.limelight.R
import kotlin.math.roundToInt

/**
 * Floating entry for the legacy (Axi) menu replica. The back-key GAME_MENU entry in Game
 * opens the same dialog via [AxiMenuDialogHost], so this FAB and the back key share one dialog.
 */
internal const val AXI_MENU_FAB_ENABLED = true

/** Lets other Axi pages (e.g. exit-edit-mode callback) reopen the replica menu from its host. */
internal object AxiMenuHost {
    var show: (() -> Unit)? = null
}

/**
 * Shared state for the Axi menu dialog: the FAB, the back-key GAME_MENU entry and external
 * reopeners (AxiMenuHost) all go through [show], which never stacks a second dialog.
 */
internal object AxiMenuDialogHost {
    var open = false
        private set

    fun show(activity: Activity) {
        if (open) return
        open = true
        showAxiGameMenuDialog(activity) { open = false }
    }
}

private const val FAB_PREFS = "axi_menu_fab"
private const val PREF_X = "x_fraction"
private const val PREF_Y = "y_fraction"

private val FabSize = 48.dp
private val FabEdgeMargin = 12.dp

/**
 * Adds a draggable floating button over the stream view. Tapping it opens [AxiGameMenuScreen];
 * everything outside the button keeps passing touches through to the stream.
 */
internal fun installAxiMenuFab(activity: Activity, parent: FrameLayout): ComposeView {
    val view = ComposeView(activity).apply {
        setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
        isFocusable = false
        isFocusableInTouchMode = false
        isClickable = false
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        setOnTouchListener { _, _ -> false }
        setContent {
            AxiMenuFabHost(activity)
        }
    }
    parent.addView(
        view,
        FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT
        )
    )
    return view
}

@Composable
private fun AxiMenuFabHost(activity: Activity) {
    val context = LocalContext.current
    val prefs = remember {
        context.getSharedPreferences(FAB_PREFS, Context.MODE_PRIVATE)
    }
    val density = LocalDensity.current

    DisposableEffect(activity) {
        AxiMenuHost.show = { AxiMenuDialogHost.show(activity) }
        onDispose {
            if (AxiMenuHost.show != null) AxiMenuHost.show = null
        }
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val widthPx = constraints.maxWidth.toFloat()
        val heightPx = constraints.maxHeight.toFloat()
        val fabPx = with(density) { FabSize.toPx() }
        val marginPx = with(density) { FabEdgeMargin.toPx() }
        val maxX = (widthPx - fabPx).coerceAtLeast(0f)
        val maxY = (heightPx - fabPx).coerceAtLeast(0f)

        // -1 marks "never moved": start at the right edge, vertically centred.
        var offset by remember(widthPx, heightPx) {
            val savedX = prefs.getFloat(PREF_X, -1f)
            val savedY = prefs.getFloat(PREF_Y, 0.5f)
            val initialX = if (savedX < 0f) maxX - marginPx else savedX * maxX
            val initialY = savedY * maxY
            mutableStateOf(
                Offset(
                    initialX.coerceIn(marginPx, (maxX - marginPx).coerceAtLeast(marginPx)),
                    initialY.coerceIn(marginPx, (maxY - marginPx).coerceAtLeast(marginPx))
                )
            )
        }

        Box(
            modifier = Modifier
                .offset { IntOffset(offset.x.roundToInt(), offset.y.roundToInt()) }
                .size(FabSize)
                .clip(CircleShape)
                .background(Color(0x99000000))
                .pointerInput(widthPx, heightPx, fabPx, marginPx) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        var dragging = false
                        var travelled = Offset.Zero
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            if (!change.pressed) break
                            val delta = change.positionChange()
                            travelled += delta
                            if (!dragging && travelled.getDistance() > viewConfiguration.touchSlop) {
                                dragging = true
                            }
                            if (dragging) {
                                offset = Offset(
                                    (offset.x + delta.x).coerceIn(0f, maxX),
                                    (offset.y + delta.y).coerceIn(0f, maxY)
                                )
                                change.consume()
                            }
                        }
                        if (dragging) {
                            // Snap to the nearest side edge and remember the resting spot.
                            val snapX = if (offset.x + fabPx / 2f < widthPx / 2f) {
                                marginPx
                            } else {
                                (maxX - marginPx).coerceAtLeast(marginPx)
                            }
                            val snapY = offset.y.coerceIn(
                                marginPx,
                                (maxY - marginPx).coerceAtLeast(marginPx)
                            )
                            offset = Offset(snapX, snapY)
                            prefs.edit()
                                .putFloat(PREF_X, if (maxX > 0f) (snapX / maxX).coerceIn(0f, 1f) else 0f)
                                .putFloat(PREF_Y, if (maxY > 0f) (snapY / maxY).coerceIn(0f, 1f) else 0.5f)
                                .apply()
                        } else {
                            AxiMenuDialogHost.show(activity)
                        }
                    }
                },
            contentAlignment = Alignment.Center
        ) {
            Image(
                painter = painterResource(R.drawable.ic_axi_menu),
                contentDescription = stringResource(R.string.axi_menu_fab),
                modifier = Modifier.size(24.dp)
            )
        }
    }
}

private fun showAxiGameMenuDialog(activity: Activity, onDismiss: () -> Unit) {
    val dialog = ComponentDialog(activity, R.style.GameMenuDialogStyle)
    val composeView = ComposeView(activity).apply {
        setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnDetachedFromWindow)
        setContent {
            AxiGameMenuScreen(game = activity as? Game, onDismissRequest = { dialog.dismiss() })
        }
    }
    dialog.setContentView(composeView)
    dialog.setCanceledOnTouchOutside(false)
    dialog.window?.let { window ->
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.decorView.systemUiVisibility = activity.window.decorView.systemUiVisibility
        if (activity.window.attributes.flags and
            WindowManager.LayoutParams.FLAG_FULLSCREEN != 0
        ) {
            window.addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN)
        }
        val params = window.attributes
        params.width = WindowManager.LayoutParams.MATCH_PARENT
        params.height = WindowManager.LayoutParams.MATCH_PARENT
        params.gravity = Gravity.FILL
        // Legacy (Axi) BaseGameMenuFragmentDialog uses getDimAmount() = 0.3f.
        params.dimAmount = 0.3f
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            params.layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        window.attributes = params
        window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
        window.setBackgroundDrawable(ColorDrawable(AndroidColor.TRANSPARENT))
        // BottomDialog.AnimationStyle -> boxart_fadein / boxart_fadeout (100ms alpha fade).
        window.setWindowAnimations(R.style.AxiMenuDialogAnimation)
    }
    dialog.setOnShowListener {
        dialog.window?.apply {
            setLayout(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT
            )
            decorView.systemUiVisibility = activity.window.decorView.systemUiVisibility
        }
    }
    dialog.setOnDismissListener { onDismiss() }
    dialog.show()
}
