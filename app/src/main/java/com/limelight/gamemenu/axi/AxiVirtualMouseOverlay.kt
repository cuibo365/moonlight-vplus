package com.limelight.gamemenu.axi

import android.view.View
import android.widget.FrameLayout
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.limelight.Game
import com.limelight.R
import com.limelight.nvstream.input.MouseButtonPacket
import com.limelight.ui.StreamView
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

// Floating virtual mouse for the Axi (legacy) menu replica.
//
// Functionality follows Axi's VirtualMouseOverlay/VirtualMouseController: a compact floating
// ball expands into a panel with pointer pad, left/right buttons, scroll wheel and a
// middle-button click/drag. The visual layout matches the reference widget (portrait rounded
// square 132x146dp, flat lavender fill with grey cross dividers, tall two-triangle scroll
// capsule, square two-line middle-button capsule, floating close button on the right).
// Custom behaviour (per user request, Axi-inspired): the expanded panel is dragged as a whole
// from the lower pointer pad or from a held left button. The pointer is anchored at the
// panel's top-left corner (panelTopLeft - 18dp, 4dp, same offset as Axi) and stays locked to
// it: whenever the panel moves, the tracked pointer (and the host's real pointer, of any
// shape) moves by the same delta via absolute position packets. Right/middle/wheel hold
// blocks pointer/panel movement.
//
// Coordinates: the pointer state is normalized (0..1) in the streamed video content and is
// shared by the compact floating ball and the expanded panel, so collapsing/expanding keeps
// one position and keeps the real host pointer synced. Absolute host packets are sent
// relative to the video rect (same convention as TouchInputHandler). Near the screen edges
// the video picture (streamView + cursor overlay) is panned by an external offset so the
// panel stays fully on screen while the pointer still reaches the host right/bottom edges;
// reverse panning at the left/top edge stops once the offset returns to neutral (0). The
// offset exists only while expanded and resets to 0 on collapse/hide.

private const val PREFS_NAME = "axi_virtual_mouse"
private const val PREF_X = "x_fraction"
private const val PREF_Y = "y_fraction"
private const val DEFAULT_X_FRACTION = 0.72f
private const val DEFAULT_Y_FRACTION = 0.48f

private const val MAX_MOUSE_STEP = 32767
private const val SCROLL_NOTCH = 120

// Panel geometry matching the reference widget: slightly portrait rounded square
// (outer ratio ~0.904), cross divider, tall scroll capsule above the horizontal
// divider and a square middle-button capsule centred on the divider.
private val PanelWidth = 132.dp
private val PanelHeight = 146.dp
private val PanelCorner = 32.dp
private val PanelStroke = 2.dp
private val DividerY = PanelHeight * 0.581f
private val TopCapsuleWidth = 33.dp
private val TopCapsuleHeight = 44.dp
private val TopCapsuleTop = 13.dp
private val BottomCapsuleSize = 35.dp
private val CapsuleCorner = 10.dp
private val CloseSize = 28.dp
private val CloseGap = 3.dp
private val WrapperWidth = PanelWidth + CloseGap + CloseSize
private val WrapperHeight = PanelHeight

// Pointer anchor relative to the panel's top-left corner (panelTopLeft = pointer + gap).
private val PointerPanelGap = 18.dp
private val PanelVerticalGap = 4.dp

// While the pointer is pinned on a safe edge, finger travel is amplified so the remaining
// video pan can be covered in the same drag without running out of screen room. The gain
// also grows above this floor when little finger travel is left so the pan always finishes
// before the finger reaches the physical screen edge.
private const val EDGE_PAN_GAIN = 6f
private const val AXIS_NORM_EPS = 1e-4f
private const val AXIS_POS_EPS = 0.01f

private data class AxisDragResult(val norm: Float, val offset: Float)

/** Initial latched video offset that brings a restored pointer back inside the safe rect. */
private fun initialAxisOffset(pointerPos: Float, safeMin: Float, safeMax: Float, maxOff: Float): Float {
    val required = when {
        pointerPos > safeMax -> safeMax - pointerPos
        pointerPos < safeMin -> safeMin - pointerPos
        else -> 0f
    }
    return required.coerceIn(-maxOff, maxOff)
}

/**
 * Advance one axis of the virtual mouse for a drag delta of [delta] screen pixels.
 *
 * [norm] is the host pointer position (0..1) inside the video content and [offset] is the
 * latched video pan. The pointer is drawn at baseStart + offset + norm * baseSize and must
 * stay inside [safeMin, safeMax] so the anchored panel fits on screen.
 *
 * - Inside the safe rect the pointer follows the finger 1:1 and [offset] is left untouched,
 *   so a pan latched at one edge does not spring back while moving inward.
 * - Once pinned at the right/bottom safe edge, further dragging pans the video while the
 *   pointer stays at the edge, moving the host pointer the rest of the way to the host edge.
 *   This edge phase uses [EDGE_PAN_GAIN] so the pan completes in the same drag.
 * - On the left/top edge the recentre back toward offset 0 is NOT driven by drag deltas
 *   (finger travel can run out at the screen edge); the overlay runs a short animation as
 *   soon as the pointer is pinned there, so this function only moves the pointer 1:1.
 */
private fun dragAxis(
    delta: Float,
    norm: Float,
    offset: Float,
    baseStart: Float,
    baseSize: Float,
    safeMin: Float,
    safeMax: Float,
    maxOff: Float,
    fingerPos: Float,
    viewportSize: Float
): AxisDragResult {
    if (delta == 0f || baseSize <= 1f) return AxisDragResult(norm, offset)
    var n = norm.coerceIn(0f, 1f)
    var o = offset.coerceIn(-maxOff, maxOff)
    var remain = delta

    fun screenPos() = baseStart + o + n * baseSize

    if (remain > 0f) {
        var s = screenPos()
        // 1) Move the pointer inside the safe rect / host range 1:1, offset untouched.
        if (n < 1f && s < safeMax) {
            val dn = minOf(1f - n, (safeMax - s) / baseSize, remain / baseSize).coerceAtLeast(0f)
            n = (n + dn).coerceIn(0f, 1f)
            remain -= dn * baseSize
            s = screenPos()
        }
        if (remain > 0f) {
            if (n < 1f - AXIS_NORM_EPS && s >= safeMax - AXIS_POS_EPS) {
                // Pinned on the right/bottom safe edge: pan the video left/up so the pointer
                // reaches the host edge while the panel stays on screen. The gain is raised
                // above EDGE_PAN_GAIN when few finger pixels remain before the screen edge,
                // so the pan can always finish in the same drag.
                val maxDn = minOf(1f - n, ((o + maxOff) / baseSize).coerceAtLeast(0f))
                val travelLeft = (viewportSize - fingerPos).coerceAtLeast(1f)
                val needPan = (o + maxOff).coerceAtLeast(0f)
                val gain = maxOf(EDGE_PAN_GAIN, needPan / travelLeft)
                val dn = minOf(maxDn, remain * gain / baseSize).coerceAtLeast(0f)
                n = (n + dn).coerceIn(0f, 1f)
                o = (o - dn * baseSize).coerceIn(-maxOff, maxOff)
            } else if (n >= 1f - AXIS_NORM_EPS && s < safeMax - AXIS_POS_EPS) {
                // Already at the host right/bottom edge (letterboxed/zoomed video): let the
                // panel keep moving right/down by panning the video with it.
                val move = minOf(remain, safeMax - s, (maxOff - o).coerceAtLeast(0f)).coerceAtLeast(0f)
                o = (o + move).coerceIn(-maxOff, maxOff)
            }
        }
    } else if (remain < 0f) {
        // Move the pointer left/up 1:1 inside the safe rect. Once it is pinned on the
        // left/top safe edge the video pan is recentred automatically by the overlay's
        // recenter animation (see AxiVirtualMouseOverlayView), so reaching the edge is
        // enough - no extra finger travel past the edge is required.
        var s = screenPos()
        if (n > 0f && s > safeMin) {
            val dn = minOf(n, (s - safeMin) / baseSize, (-remain) / baseSize).coerceAtLeast(0f)
            n = (n - dn).coerceIn(0f, 1f)
            remain += dn * baseSize
        }
    }
    return AxisDragResult(n, o)
}

// Flat lavender panel with matching grey outline/icons (matching the reference look).
private val PanelFillColor = Color(0xFFDEEAFF)
private val CapsuleFillColor = Color(0xFFE4EEFF)
private val StrokeColor = Color(0xFF868F9B)
private val IconColor = StrokeColor
private val ActiveColor = Color(0xFF3F80F5)
private val CapsulePressedColor = Color(0xFFD2E0FB)
private val PressedTint = Color(0x144C86FF)
private val CloseFillColor = Color(0x80FFFFFF)
private val ClosePressedColor = Color(0xE6FFFFFF)
private val CloseBorderColor = Color(0xCCFFFFFF)
private val CloseMarkShadow = Color(0x40000000)

/** Cursor arrow drawn on the overlay to indicate the host's real pointer position. */
private val PointerArrowSize = 22.dp
private const val POINTER_ARROW_HOTSPOT_X = 6f / 24f
private const val POINTER_ARROW_HOTSPOT_Y = 3f / 24f

// Compact (default) floating ball, styled after UU's default virtual-mouse ball: a dark
// translucent circle (~65% black) with a solid white mouse silhouette whose dark rectangular
// scroll-wheel slot sits near the top centre. Tapping expands to the full panel.
private val CompactSize = 40.dp
private val CompactFillColor = Color(0xA6000000)
private val CompactIconColor = Color.White
private val CompactWheelColor = Color(0xFF0E2F3A)

/**
 * Session state + host input bridge for the floating virtual mouse. The Compose overlay reads
 * [visible]; the Axi menu button and active-state polling use the same flag.
 */
internal object AxiVirtualMouseHost {
    private var game: Game? = null
    private val pressedButtons = mutableSetOf<Byte>()
    private var videoLeft = 0f
    private var videoTop = 0f
    private var videoWidth = 0f
    private var videoHeight = 0f
    private var pointerScreenX = 0f
    private var pointerScreenY = 0f

    var visible by mutableStateOf(false)
        private set

    /** False = compact floating ball (default), true = expanded panel with pointer pad. */
    var expanded by mutableStateOf(false)
        private set

    /**
     * Called by the overlay composition with the pointer's screen position and the effective
     * video rect (base StreamView rect + current video offset). Sends the normalized host
     * absolute position so the host cursor lands right under the overlay arrow.
     */
    fun updatePointer(
        screenX: Float,
        screenY: Float,
        effectiveLeft: Float,
        effectiveTop: Float,
        width: Float,
        height: Float
    ) {
        pointerScreenX = screenX
        pointerScreenY = screenY
        videoLeft = effectiveLeft
        videoTop = effectiveTop
        videoWidth = width
        videoHeight = height
        if (visible) sendAbsolutePointer()
    }

    private fun sendAbsolutePointer() {
        if (!visible || videoWidth < 2f || videoHeight < 2f) return
        val conn = game?.conn ?: return
        val refW = videoWidth.roundToInt().coerceIn(2, Short.MAX_VALUE.toInt())
        val refH = videoHeight.roundToInt().coerceIn(2, Short.MAX_VALUE.toInt())
        val px = (pointerScreenX - videoLeft).roundToInt().coerceIn(0, refW - 1).toShort()
        val py = (pointerScreenY - videoTop).roundToInt().coerceIn(0, refH - 1).toShort()
        conn.sendMousePosition(px, py, refW.toShort(), refH.toShort())
    }

    fun bind(game: Game) {
        this.game = game
    }

    fun unbind(game: Game) {
        if (this.game !== game) return
        releaseAll()
        visible = false
        expanded = false
        this.game = null
    }

    fun toggle() {
        setPanelVisible(!visible)
    }

    fun setPanelVisible(value: Boolean) {
        if (visible == value) return
        if (!value) releaseAll()
        expanded = false
        visible = value
    }

    /** Tap on the compact ball: show the expanded panel. */
    fun expand() {
        if (!visible || expanded) return
        expanded = true
    }

    /** Close (X) on the expanded panel: collapse back to the compact ball. */
    fun collapse() {
        if (!expanded) return
        releaseAll()
        expanded = false
    }

    fun press(button: Byte) {
        if (!visible || !expanded || !pressedButtons.add(button)) return
        game?.conn?.sendMouseButtonDown(button)
    }

    fun release(button: Byte) {
        if (!pressedButtons.remove(button)) return
        game?.conn?.sendMouseButtonUp(button)
    }

    fun releaseAll() {
        if (pressedButtons.isEmpty()) return
        val conn = game?.conn
        pressedButtons.toList().forEach { button -> conn?.sendMouseButtonUp(button) }
        pressedButtons.clear()
    }

    /** Wheel ticks: positive = up, negative = down (Axi/Moonlight convention). */
    fun scroll(notches: Int) {
        if (!visible || !expanded || notches == 0) return
        val amount = (notches * SCROLL_NOTCH).coerceIn(-MAX_MOUSE_STEP, MAX_MOUSE_STEP).toShort()
        game?.conn?.sendMouseHighResScroll(amount)
    }
}

/**
 * Adds the transparent virtual-mouse overlay over the stream root. Nothing is drawn and all
 * touches pass through while [AxiVirtualMouseHost.visible] is false.
 */
internal fun installAxiVirtualMouse(
    game: Game,
    parent: FrameLayout,
    streamView: StreamView,
    onVideoOffset: (Float, Float) -> Unit
): ComposeView {
    AxiVirtualMouseHost.bind(game)
    val view = ComposeView(game).apply {
        setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
        isFocusable = false
        isFocusableInTouchMode = false
        isClickable = false
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        setOnTouchListener { _, _ -> false }
        setContent {
            DisposableEffect(game) {
                AxiVirtualMouseHost.bind(game)
                onDispose { AxiVirtualMouseHost.unbind(game) }
            }
            AxiVirtualMouseOverlayView(streamView, onVideoOffset)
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
private fun AxiVirtualMouseOverlayView(
    streamView: StreamView,
    onVideoOffset: (Float, Float) -> Unit
) {
    if (!AxiVirtualMouseHost.visible) return
    val context = LocalContext.current
    val density = LocalDensity.current
    val prefs = remember { context.getSharedPreferences(PREFS_NAME, 0) }

    // Bump on layout changes (rotation / letterbox change) so the video rect is re-read.
    var layoutTick by remember { mutableStateOf(0) }
    DisposableEffect(streamView) {
        val listener = View.OnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> layoutTick++ }
        streamView.addOnLayoutChangeListener(listener)
        onDispose { streamView.removeOnLayoutChangeListener(listener) }
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val tick = layoutTick
        val widthPx = constraints.maxWidth.toFloat()
        val heightPx = constraints.maxHeight.toFloat()
        val compactPx = with(density) { CompactSize.toPx() }
        val ballRadius = compactPx / 2f

        val gapXpx = with(density) { PointerPanelGap.toPx() }
        val gapYpx = with(density) { PanelVerticalGap.toPx() }
        val panelWpx = with(density) { PanelWidth.toPx() }
        val panelHpx = with(density) { PanelHeight.toPx() }
        val closeGapPx = with(density) { CloseGap.toPx() }
        val closeSizePx = with(density) { CloseSize.toPx() }
        val edgeMarginPx = with(density) { 4.dp.toPx() }
        val minScreenPx = with(density) { 32.dp.toPx() }

        // Safe rect (Axi): pointer stays here while expanded so the anchored panel +
        // close button always fit on screen.
        val rightReserve = gapXpx + panelWpx + closeGapPx + closeSizePx + edgeMarginPx
        val bottomReserve = gapYpx + panelHpx + edgeMarginPx
        val safeLeft = edgeMarginPx
        val safeTop = edgeMarginPx
        val safeRight = (widthPx - rightReserve).coerceAtLeast(safeLeft)
        val safeBottom = (heightPx - bottomReserve).coerceAtLeast(safeTop)
        val maxOffX = minOf(
            (widthPx - minScreenPx).coerceAtLeast(0f),
            maxOf(widthPx * 0.35f, rightReserve)
        )
        val maxOffY = minOf(
            (heightPx - minScreenPx).coerceAtLeast(0f),
            maxOf(heightPx * 0.35f, bottomReserve)
        )

        // Shared pointer position (normalized to video content) used by BOTH the compact
        // floating ball and the expanded panel, so expand/collapse keeps one spot and the
        // real host pointer follows it. Video offset only exists while expanded.
        val baseW = streamView.width.toFloat()
        val baseH = streamView.height.toFloat()
        val appliedOffset = remember { FloatArray(2) }
        val baseLeft = streamView.x - appliedOffset[0]
        val baseTop = streamView.y - appliedOffset[1]
        val savedNormX = remember(baseW, baseH) {
            prefs.getFloat(PREF_X, DEFAULT_X_FRACTION).coerceIn(0f, 1f)
        }
        val savedNormY = remember(baseW, baseH) {
            prefs.getFloat(PREF_Y, DEFAULT_Y_FRACTION).coerceIn(0f, 1f)
        }
        var ptrNormX by remember(baseW, baseH) { mutableStateOf(savedNormX) }
        var ptrNormY by remember(baseW, baseH) { mutableStateOf(savedNormY) }
        val savePointer: () -> Unit = {
            prefs.edit()
                .putFloat(PREF_X, ptrNormX.coerceIn(0f, 1f))
                .putFloat(PREF_Y, ptrNormY.coerceIn(0f, 1f))
                .apply()
        }

        // Compact ball center bounds: the whole screen (ball stays fully visible, touching
        // the screen edges), intersected with the video rect so the shared normalized
        // pointer still maps 1:1. Expanding from near an edge starts with the matching
        // video pan so the panel fits while keeping the captured position.
        val compactMinX = maxOf(ballRadius, baseLeft)
        val compactMinY = maxOf(ballRadius, baseTop)
        val compactMaxCenterX = maxOf(compactMinX, minOf(widthPx - ballRadius, baseLeft + baseW))
        val compactMaxCenterY = maxOf(compactMinY, minOf(heightPx - ballRadius, baseTop + baseH))

        if (!AxiVirtualMouseHost.expanded) {
            if (baseW > 1f && baseH > 1f) {
                val rawCenterX = baseLeft + ptrNormX.coerceIn(0f, 1f) * baseW
                val rawCenterY = baseTop + ptrNormY.coerceIn(0f, 1f) * baseH
                val clampedX = rawCenterX.coerceIn(compactMinX, compactMaxCenterX)
                val clampedY = rawCenterY.coerceIn(compactMinY, compactMaxCenterY)
                val normX = ((clampedX - baseLeft) / baseW).coerceIn(0f, 1f)
                val normY = ((clampedY - baseTop) / baseH).coerceIn(0f, 1f)
                val ballCenterX = baseLeft + normX * baseW
                val ballCenterY = baseTop + normY * baseH

                SideEffect {
                    if (kotlin.math.abs(normX - ptrNormX) > 1e-6f) ptrNormX = normX
                    if (kotlin.math.abs(normY - ptrNormY) > 1e-6f) ptrNormY = normY
                    AxiVirtualMouseHost.updatePointer(
                        ballCenterX,
                        ballCenterY,
                        baseLeft,
                        baseTop,
                        baseW,
                        baseH
                    )
                }

                // Default state: compact floating mouse ball. Tap to expand, drag to move
                // the shared pointer (host cursor follows via sendMousePosition).
                AxiVirtualMouseCompact(
                    modifier = Modifier.offset {
                        IntOffset(
                            (ballCenterX - ballRadius).roundToInt(),
                            (ballCenterY - ballRadius).roundToInt()
                        )
                    },
                    onTap = { AxiVirtualMouseHost.expand() },
                    onDragBy = { delta, _ ->
                        // Read the delegated state inside the callback: several move events can
                        // arrive before recomposition, so a captured composition value would be
                        // stale and drop part of the drag.
                        val curX = (baseLeft + ptrNormX * baseW)
                            .coerceIn(compactMinX, compactMaxCenterX)
                        val curY = (baseTop + ptrNormY * baseH)
                            .coerceIn(compactMinY, compactMaxCenterY)
                        val nextX = (curX + delta.x)
                            .coerceIn(compactMinX, compactMaxCenterX)
                        val nextY = (curY + delta.y)
                            .coerceIn(compactMinY, compactMaxCenterY)
                        ptrNormX = ((nextX - baseLeft) / baseW).coerceIn(0f, 1f)
                        ptrNormY = ((nextY - baseTop) / baseH).coerceIn(0f, 1f)
                    },
                    onDragEnd = { savePointer() }
                )
            }
        } else {
            if (baseW > 1f && baseH > 1f) {
                // Latched video pan. It only changes while the pointer is pinned on a safe edge
                // (or already at a host edge), so moving back inward keeps the current pan
                // instead of recentring immediately. Expanding near a screen edge starts with
                // the minimal pan needed so the anchored panel fits on screen.
                var offX by remember(baseW, baseH) {
                    mutableStateOf(
                        initialAxisOffset(
                            baseLeft + ptrNormX * baseW,
                            safeLeft,
                            safeRight,
                            maxOffX
                        )
                    )
                }
                var offY by remember(baseW, baseH) {
                    mutableStateOf(
                        initialAxisOffset(
                            baseTop + ptrNormY * baseH,
                            safeTop,
                            safeBottom,
                            maxOffY
                        )
                    )
                }

                val pointerScreen = Offset(
                    baseLeft + offX + ptrNormX * baseW,
                    baseTop + offY + ptrNormY * baseH
                )
                val panelPosition = Offset(pointerScreen.x + gapXpx, pointerScreen.y + gapYpx)

                val dragPanel: (Offset, Offset) -> Unit = { delta, finger ->
                    // 1:1 pointer drag while inside the safe rect; once the pointer is pinned
                    // on an edge the same drag pans the video (boosted) all the way to the
                    // host edge in one gesture, and inward motion keeps the latched offset.
                    if (baseW > 1f && baseH > 1f) {
                        val resultX = dragAxis(
                            delta.x,
                            ptrNormX,
                            offX,
                            baseLeft,
                            baseW,
                            safeLeft,
                            safeRight,
                            maxOffX,
                            finger.x,
                            widthPx
                        )
                        ptrNormX = resultX.norm
                        offX = resultX.offset
                        val resultY = dragAxis(
                            delta.y,
                            ptrNormY,
                            offY,
                            baseTop,
                            baseH,
                            safeTop,
                            safeBottom,
                            maxOffY,
                            finger.y,
                            heightPx
                        )
                        ptrNormY = resultY.norm
                        offY = resultY.offset
                    }
                }
                // Auto-recenter: as soon as the pointer is pinned on the left/top safe edge
                // while a video pan is still latched, glide the picture back to centre
                // (offset -> 0) while keeping the pointer fixed at the same screen spot
                // (norm and offset move together). Running it as an animation means merely
                // reaching the edge triggers the recentre - it does not depend on extra
                // finger travel (which can run out at the screen edge). Dragging the pointer
                // away from the edge cancels the animation and keeps the current offset.
                // A pointer is "stopped" on the left/top when it cannot move further that way:
                // either it reached the safe edge (norm may still be > 0), or it reached the
                // host edge (norm == 0). With letterboxed video the host left/top edge sits
                // at baseLeft/baseTop (+offset) inside the black bar, which can be far from
                // the screen's safe edge, so relying on the screen position alone never
                // triggers recentre when the video has black bars.
                fun leftStopped(): Boolean =
                    baseLeft + offX + ptrNormX * baseW <= safeLeft + 0.5f ||
                        ptrNormX <= AXIS_NORM_EPS
                fun topStopped(): Boolean =
                    baseTop + offY + ptrNormY * baseH <= safeTop + 0.5f ||
                        ptrNormY <= AXIS_NORM_EPS
                val leftPinnedWithPan = offX < -0.5f && leftStopped()
                val topPinnedWithPan = offY < -0.5f && topStopped()
                LaunchedEffect(leftPinnedWithPan, topPinnedWithPan, baseW, baseH) {
                    if (!leftPinnedWithPan && !topPinnedWithPan) return@LaunchedEffect
                    val startOffX = offX
                    val startOffY = offY
                    val durationNanos = 160_000_000f
                    val startNanos = withFrameNanos { it }
                    while (true) {
                        val now = withFrameNanos { it }
                        val t = ((now - startNanos) / durationNanos).coerceIn(0f, 1f)
                        val eased = t * t * (3f - 2f * t)
                        var running = false
                        if (leftPinnedWithPan) {
                            val curScreenX = baseLeft + offX + ptrNormX * baseW
                            val stillStopped = curScreenX <= safeLeft + 1.5f ||
                                ptrNormX <= AXIS_NORM_EPS + 1e-3f
                            if (offX < -0.2f && stillStopped) {
                                val targetOff = startOffX * (1f - eased)
                                val dOff = targetOff - offX
                                // At the host edge (norm == 0) the clamp keeps it there, so the
                                // pointer rides back with the video edge instead of fighting it.
                                ptrNormX = (ptrNormX - dOff / baseW).coerceIn(0f, 1f)
                                offX = targetOff
                                if (t < 1f) running = true
                            }
                        }
                        if (topPinnedWithPan) {
                            val curScreenY = baseTop + offY + ptrNormY * baseH
                            val stillStopped = curScreenY <= safeTop + 1.5f ||
                                ptrNormY <= AXIS_NORM_EPS + 1e-3f
                            if (offY < -0.2f && stillStopped) {
                                val targetOff = startOffY * (1f - eased)
                                val dOff = targetOff - offY
                                ptrNormY = (ptrNormY - dOff / baseH).coerceIn(0f, 1f)
                                offY = targetOff
                                if (t < 1f) running = true
                            }
                        }
                        if (!running) break
                    }
                }
                val collapseToBall: () -> Unit = {
                    // Keep the compact ball at the pointer/panel anchor on screen even though
                    // the video offset is reset to 0; recompute the shared normalized pointer
                    // under the unshifted video rect and sync the real host pointer with it.
                    val targetX = pointerScreen.x.coerceIn(compactMinX, compactMaxCenterX)
                    val targetY = pointerScreen.y.coerceIn(compactMinY, compactMaxCenterY)
                    val newNormX = ((targetX - baseLeft) / baseW).coerceIn(0f, 1f)
                    val newNormY = ((targetY - baseTop) / baseH).coerceIn(0f, 1f)
                    ptrNormX = newNormX
                    ptrNormY = newNormY
                    prefs.edit()
                        .putFloat(PREF_X, newNormX)
                        .putFloat(PREF_Y, newNormY)
                        .apply()
                    onVideoOffset(0f, 0f)
                    appliedOffset[0] = 0f
                    appliedOffset[1] = 0f
                    AxiVirtualMouseHost.collapse()
                }

                SideEffect {
                    appliedOffset[0] = offX
                    appliedOffset[1] = offY
                    onVideoOffset(offX, offY)
                    AxiVirtualMouseHost.updatePointer(
                        pointerScreen.x,
                        pointerScreen.y,
                        baseLeft + offX,
                        baseTop + offY,
                        baseW,
                        baseH
                    )
                }
                DisposableEffect(Unit) {
                    onDispose {
                        onVideoOffset(0f, 0f)
                        appliedOffset[0] = 0f
                        appliedOffset[1] = 0f
                    }
                }

                // Arrow showing the host's real pointer position, drawn underneath the panel.
                val arrowPx = with(density) { PointerArrowSize.toPx() }
                Image(
                    painter = painterResource(R.drawable.arrow),
                    contentDescription = null,
                    modifier = Modifier
                        .offset {
                            IntOffset(
                                (pointerScreen.x - arrowPx * POINTER_ARROW_HOTSPOT_X).roundToInt(),
                                (pointerScreen.y - arrowPx * POINTER_ARROW_HOTSPOT_Y).roundToInt()
                            )
                        }
                        .size(PointerArrowSize)
                )

                // Referencing tick keeps this branch recomposed after layout changes.
                if (tick >= Int.MIN_VALUE) {
                    AxiVirtualMousePanel(
                        modifier = Modifier.offset {
                            IntOffset(
                                panelPosition.x.roundToInt(),
                                panelPosition.y.roundToInt()
                            )
                        },
                        onDragBy = dragPanel,
                        onDragEnd = savePointer,
                        onCollapse = collapseToBall
                    )
                }
            }
        }
    }
}

@Composable
private fun AxiVirtualMouseCompact(
    modifier: Modifier,
    onTap: () -> Unit,
    onDragBy: (Offset, Offset) -> Unit,
    onDragEnd: () -> Unit
) {
    val description = stringResource(R.string.axi_vmouse_compact)
    val currentOnTap by rememberUpdatedState(onTap)
    val currentOnDragBy by rememberUpdatedState(onDragBy)
    val currentOnDragEnd by rememberUpdatedState(onDragEnd)
    val origin = remember { FloatArray(2) }

    Box(
        modifier = modifier
            .size(CompactSize)
            .onGloballyPositioned { coords ->
                val p = coords.positionInRoot()
                origin[0] = p.x
                origin[1] = p.y
            }
            .shadow(2.dp, CircleShape, clip = false)
            .clip(CircleShape)
            .background(CompactFillColor)
            .semantics { contentDescription = description }
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    down.consume()
                    var dragging = false
                    var travelled = Offset.Zero
                    var lastRoot = Offset(
                        down.position.x + origin[0],
                        down.position.y + origin[1]
                    )
                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        if (!change.pressed) break
                        val root = Offset(
                            change.position.x + origin[0],
                            change.position.y + origin[1]
                        )
                        val delta = root - lastRoot
                        lastRoot = root
                        change.consume()
                        if (!dragging) {
                            travelled += delta
                            if (travelled.getDistance() > viewConfiguration.touchSlop) dragging = true
                        }
                        if (dragging && (delta.x != 0f || delta.y != 0f)) {
                            currentOnDragBy(delta, root)
                        }
                    }
                    if (dragging) currentOnDragEnd() else currentOnTap()
                }
            },
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val cx = size.width / 2f
            val cy = size.height / 2f
            val iconW = size.width * 0.50f
            val iconH = size.height * 0.636f
            val left = cx - iconW / 2f
            val top = cy - iconH / 2f
            val roundTop = iconW * 0.34f
            val roundBottom = iconW * 0.20f
            val body = Path().apply {
                addRoundRect(
                    RoundRect(
                        rect = Rect(left, top, left + iconW, top + iconH),
                        topLeft = CornerRadius(roundTop, roundTop),
                        topRight = CornerRadius(roundTop, roundTop),
                        bottomRight = CornerRadius(roundBottom, roundBottom),
                        bottomLeft = CornerRadius(roundBottom, roundBottom)
                    )
                )
            }
            drawPath(body, CompactIconColor)
            // Scroll wheel: dark rectangular slot near the top centre (UU reference).
            val wheelW = iconW * 0.13f
            val wheelH = iconH * 0.20f
            val wheelLeft = cx - wheelW / 2f
            val wheelTop = top + iconH * 0.14f
            drawRoundRect(
                color = CompactWheelColor,
                topLeft = Offset(wheelLeft, wheelTop),
                size = Size(wheelW, wheelH),
                cornerRadius = CornerRadius(wheelW * 0.15f, wheelW * 0.15f)
            )
        }
    }
}

@Composable
private fun AxiVirtualMousePanel(
    modifier: Modifier,
    onDragBy: (Offset, Offset) -> Unit,
    onDragEnd: () -> Unit,
    onCollapse: () -> Unit
) {
    val leftDesc = stringResource(R.string.axi_vmouse_left)
    val rightDesc = stringResource(R.string.axi_vmouse_right)
    val middleDesc = stringResource(R.string.axi_vmouse_middle)
    val wheelDesc = stringResource(R.string.axi_vmouse_wheel)
    val padDesc = stringResource(R.string.axi_vmouse_pad)
    val closeDesc = stringResource(R.string.axi_vmouse_close)
    val panelShape = RoundedCornerShape(PanelCorner)
    val capsuleShape = RoundedCornerShape(CapsuleCorner)
    var closePressed by remember { mutableStateOf(false) }
    val currentOnDragBy by rememberUpdatedState(onDragBy)
    val currentOnDragEnd by rememberUpdatedState(onDragEnd)
    val currentOnCollapse by rememberUpdatedState(onCollapse)

    Box(modifier = modifier.size(WrapperWidth, WrapperHeight)) {
        // Flat lavender panel body (portrait rounded square, outer ratio ~0.904).
        Box(
            modifier = Modifier
                .size(PanelWidth, PanelHeight)
                .clip(panelShape)
                .background(PanelFillColor)
        ) {
            // Upper-left / upper-right mouse buttons (only above the horizontal divider).
            // Left button also drives the pointer while held, so a single finger can press
            // and drag (move windows, select text) without a second finger on the lower pad.
            AxiHoldButton(
                button = MouseButtonPacket.BUTTON_LEFT,
                onDragBy = { delta, finger -> currentOnDragBy(delta, finger) },
                onDragEnd = { currentOnDragEnd() },
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .fillMaxWidth(0.5f)
                    .height(DividerY),
                description = leftDesc
            ) { pressed ->
                if (pressed) {
                    Box(Modifier.matchParentSize().background(PressedTint))
                }
            }
            AxiHoldButton(
                button = MouseButtonPacket.BUTTON_RIGHT,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .fillMaxWidth(0.5f)
                    .height(DividerY),
                description = rightDesc
            ) { pressed ->
                if (pressed) {
                    Box(Modifier.matchParentSize().background(PressedTint))
                }
            }

            // Lower half is one unified pad: press and drag to move the panel + pointer.
            // Drag deltas are computed in root coordinates: because this node moves with the
            // panel, its local pointer coordinates shift too, and using local deltas feeds the
            // panel's own motion back into the gesture (jitter). Adding the node's latest
            // position-in-root cancels that feedback.
            val padOrigin = remember { FloatArray(2) }
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .height(PanelHeight - DividerY)
                    .semantics { contentDescription = padDesc }
                    .onGloballyPositioned { coords ->
                        val p = coords.positionInRoot()
                        padOrigin[0] = p.x
                        padOrigin[1] = p.y
                    }
                    .pointerInput(Unit) {
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            down.consume()
                            var lastRoot = Offset(
                                down.position.x + padOrigin[0],
                                down.position.y + padOrigin[1]
                            )
                            try {
                                while (true) {
                                    val event = awaitPointerEvent()
                                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                    change.consume()
                                    if (!change.pressed) break
                                    val root = Offset(
                                        change.position.x + padOrigin[0],
                                        change.position.y + padOrigin[1]
                                    )
                                    val delta = root - lastRoot
                                    lastRoot = root
                                    if (delta.x != 0f || delta.y != 0f) {
                                        currentOnDragBy(delta, root)
                                    }
                                }
                            } finally {
                                currentOnDragEnd()
                            }
                        }
                    }
            )

            // Cross dividers behind the capsules: horizontal full width, vertical only in
            // the upper half (the lower half is a single left/right-unified pad).
            Canvas(modifier = Modifier.fillMaxSize()) {
                val stroke = PanelStroke.toPx()
                drawLine(
                    color = StrokeColor,
                    start = Offset(0f, DividerY.toPx()),
                    end = Offset(size.width, DividerY.toPx()),
                    strokeWidth = stroke
                )
                drawLine(
                    color = StrokeColor,
                    start = Offset(size.width / 2f, 0f),
                    end = Offset(size.width / 2f, DividerY.toPx()),
                    strokeWidth = stroke
                )
            }

            // Tall scroll capsule (upper area).
            AxiScrollWheel(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .offset(y = TopCapsuleTop)
                    .size(TopCapsuleWidth, TopCapsuleHeight),
                description = wheelDesc
            )

            // Square middle-button capsule centered on the horizontal divider.
            AxiHoldButton(
                button = MouseButtonPacket.BUTTON_MIDDLE,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .offset(y = DividerY - BottomCapsuleSize / 2)
                    .size(BottomCapsuleSize)
                    .clip(capsuleShape)
                    .background(CapsuleFillColor)
                    .border(PanelStroke, StrokeColor, capsuleShape),
                description = middleDesc
            ) { pressed ->
                if (pressed) {
                    Box(Modifier.matchParentSize().background(CapsulePressedColor))
                }
                Canvas(Modifier.fillMaxSize()) {
                    val lineColor = if (pressed) ActiveColor else IconColor
                    val half = 7.dp.toPx()
                    val stroke = 2.dp.toPx()
                    val cx = size.width / 2f
                    for (fraction in floatArrayOf(0.36f, 0.64f)) {
                        val y = size.height * fraction
                        drawLine(
                            color = lineColor,
                            start = Offset(cx - half, y),
                            end = Offset(cx + half, y),
                            strokeWidth = stroke,
                            cap = StrokeCap.Round
                        )
                    }
                }
            }

            // Crisp outline on top of all children.
            Box(modifier = Modifier.matchParentSize().border(PanelStroke, StrokeColor, panelShape))
        }

        // Floating close button just right of the panel, aligned with its top edge.
        val closeShape = RoundedCornerShape(CloseSize / 2)
        Box(
            modifier = Modifier
                .offset(x = PanelWidth + CloseGap, y = 0.dp)
                .size(CloseSize)
                .shadow(2.dp, closeShape, clip = false)
                .clip(closeShape)
                .background(if (closePressed) ClosePressedColor else CloseFillColor)
                .border(1.dp, CloseBorderColor, closeShape)
                .semantics { contentDescription = closeDesc }
                .pointerInput(Unit) {
                    // Axi-style close: press inside, release inside -> collapse to COMPACT.
                    // Move out or cancel only resets the pressed state.
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        down.consume()
                        closePressed = true
                        var shouldCollapse = false
                        try {
                            while (true) {
                                val event = awaitPointerEvent()
                                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                change.consume()
                                val inside = change.position.x in 0f..size.width.toFloat() &&
                                    change.position.y in 0f..size.height.toFloat()
                                if (!change.pressed) {
                                    shouldCollapse = inside && event.type == PointerEventType.Release
                                    break
                                }
                                closePressed = inside
                            }
                        } finally {
                            closePressed = false
                            if (shouldCollapse) currentOnCollapse()
                        }
                    }
                },
            contentAlignment = Alignment.Center
        ) {
            Canvas(modifier = Modifier.size(15.dp)) {
                val stroke = 2.dp.toPx()
                val pad = 1.2.dp.toPx()
                val shift = 0.8.dp.toPx()
                drawLine(
                    color = CloseMarkShadow,
                    start = Offset(pad, pad + shift),
                    end = Offset(size.width - pad, size.height - pad + shift),
                    strokeWidth = stroke,
                    cap = StrokeCap.Round
                )
                drawLine(
                    color = CloseMarkShadow,
                    start = Offset(size.width - pad, pad + shift),
                    end = Offset(pad, size.height - pad + shift),
                    strokeWidth = stroke,
                    cap = StrokeCap.Round
                )
                drawLine(
                    color = Color.White,
                    start = Offset(pad, pad),
                    end = Offset(size.width - pad, size.height - pad),
                    strokeWidth = stroke,
                    cap = StrokeCap.Round
                )
                drawLine(
                    color = Color.White,
                    start = Offset(size.width - pad, pad),
                    end = Offset(pad, size.height - pad),
                    strokeWidth = stroke,
                    cap = StrokeCap.Round
                )
            }
        }
    }
}

@Composable
private fun AxiHoldButton(
    button: Byte,
    modifier: Modifier,
    description: String,
    onDragBy: ((Offset, Offset) -> Unit)? = null,
    onDragEnd: (() -> Unit)? = null,
    content: @Composable BoxScope.(pressed: Boolean) -> Unit
) {
    var pressed by remember { mutableStateOf(false) }
    val currentOnDragBy by rememberUpdatedState(onDragBy)
    val currentOnDragEnd by rememberUpdatedState(onDragEnd)
    val origin = remember { FloatArray(2) }
    Box(
        modifier = modifier
            .semantics { contentDescription = description }
            .onGloballyPositioned { coords ->
                val p = coords.positionInRoot()
                origin[0] = p.x
                origin[1] = p.y
            }
            .pointerInput(button, onDragBy != null) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    down.consume()
                    pressed = true
                    AxiVirtualMouseHost.press(button)
                    var lastRoot = Offset(
                        down.position.x + origin[0],
                        down.position.y + origin[1]
                    )
                    try {
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            change.consume()
                            if (!change.pressed) break
                            // Held left button: same-finger drag drags the panel (and with it
                            // the pointer); right/middle/wheel never pass onDragBy. Root
                            // coordinates cancel the moving panel's local-coordinate feedback.
                            val drag = currentOnDragBy
                            if (drag != null) {
                                val root = Offset(
                                    change.position.x + origin[0],
                                    change.position.y + origin[1]
                                )
                                val delta = root - lastRoot
                                lastRoot = root
                                if (delta.x != 0f || delta.y != 0f) drag(delta, root)
                            } else {
                                lastRoot = Offset(
                                    change.position.x + origin[0],
                                    change.position.y + origin[1]
                                )
                            }
                        }
                    } finally {
                        if (pressed) {
                            pressed = false
                            AxiVirtualMouseHost.release(button)
                        }
                        currentOnDragEnd?.invoke()
                    }
                }
            },
        contentAlignment = Alignment.Center
    ) {
        content(pressed)
    }
}

@Composable
private fun AxiScrollWheel(
    modifier: Modifier,
    description: String
) {
    var scrollDir by remember { mutableIntStateOf(0) }

    // One notch immediately on press, then repeat while held. Switch direction if the finger
    // slides across the middle of the capsule.
    LaunchedEffect(scrollDir) {
        val dir = scrollDir
        if (dir == 0) return@LaunchedEffect
        AxiVirtualMouseHost.scroll(dir)
        delay(260)
        while (true) {
            AxiVirtualMouseHost.scroll(dir)
            delay(85)
        }
    }

    val shape = RoundedCornerShape(CapsuleCorner)
    Box(
        modifier = modifier
            .clip(shape)
            .background(if (scrollDir != 0) CapsulePressedColor else CapsuleFillColor)
            .border(PanelStroke, StrokeColor, shape)
            .semantics { contentDescription = description }
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    down.consume()
                    // +1 = wheel up (upper half), -1 = wheel down (lower half).
                    scrollDir = if (down.position.y < size.height / 2f) 1 else -1
                    try {
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            change.consume()
                            if (!change.pressed) break
                            val nextDir = if (change.position.y < size.height / 2f) 1 else -1
                            if (nextDir != scrollDir) scrollDir = nextDir
                        }
                    } finally {
                        scrollDir = 0
                    }
                }
            }
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val color = if (scrollDir != 0) ActiveColor else IconColor
            val cx = size.width / 2f
            val halfW = 4.2.dp.toPx()
            val halfH = 3.4.dp.toPx()
            // Two solid rounded triangles (up / down), matching the reference widget.
            for ((fraction, pointingUp) in listOf(0.32f to true, 0.67f to false)) {
                val cy = size.height * fraction
                val path = Path().apply {
                    if (pointingUp) {
                        moveTo(cx - halfW, cy + halfH)
                        lineTo(cx, cy - halfH)
                        lineTo(cx + halfW, cy + halfH)
                    } else {
                        moveTo(cx - halfW, cy - halfH)
                        lineTo(cx, cy + halfH)
                        lineTo(cx + halfW, cy - halfH)
                    }
                    close()
                }
                drawPath(path = path, color = color)
                drawPath(
                    path = path,
                    color = color,
                    style = Stroke(width = 1.2.dp.toPx(), join = StrokeJoin.Round)
                )
            }
        }
    }
}
