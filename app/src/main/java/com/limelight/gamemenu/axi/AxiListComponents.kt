package com.limelight.gamemenu.axi

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

// Shared list widgets for the Axi sub-pages. Colours/dimensions follow the same decoded
// selectors as AxiGameMenuScreen (ic_game_menu_btn_selector = #35D5D5D5 / #FF8C99E6).

internal val AxiRowNormalColor = Color(0x35D5D5D5)
internal val AxiRowPressedColor = Color(0xFF8C99E6)
internal val AxiRowSelectedColor = Color(0x668C99E6)
internal val AxiRowTextColor = Color(0xFFFFFFFF)
internal val AxiRowSecondaryColor = Color(0xB3FFFFFF)
internal val AxiRowDisabledColor = Color(0x1FD5D5D5)
internal val AxiRowDisabledTextColor = Color(0x59FFFFFF)

/** Small bold section caption, replica of the legacy "特色功能" label. */
@Composable
internal fun AxiSectionTitle(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        color = AxiRowTextColor,
        fontSize = 11.sp,
        fontWeight = FontWeight.Bold,
        modifier = modifier.padding(top = 6.dp, bottom = 4.dp)
    )
}

/**
 * Single list row of the legacy list dialogs (ListView + 5dp divider). Supports a
 * secondary line, a trailing status text (e.g. 已开启 / 当前), a trailing action slot
 * and long-press (used by the shortcut list to delete an entry).
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun AxiListRow(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    trailingText: String? = null,
    trailingContent: (@Composable () -> Unit)? = null,
    selected: Boolean = false,
    italicTitle: Boolean = false,
    onClick: (() -> Unit)? = null,
    onLongClick: (() -> Unit)? = null,
    enabled: Boolean = true
) {
    val clickable = enabled && (onClick != null || onLongClick != null)
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 40.dp)
            .clip(RoundedCornerShape(4.dp))
            .background(
                when {
                    !enabled -> AxiRowDisabledColor
                    selected && enabled -> AxiRowSelectedColor
                    pressed && clickable -> AxiRowPressedColor
                    else -> AxiRowNormalColor
                }
            )
            .combinedClickable(
                enabled = clickable,
                interactionSource = interaction,
                indication = null,
                onClick = { onClick?.invoke() },
                onLongClick = onLongClick
            )
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                color = if (enabled) AxiRowTextColor else AxiRowDisabledTextColor,
                fontSize = 13.sp,
                fontStyle = if (italicTitle) FontStyle.Italic else FontStyle.Normal,
                maxLines = 2
            )
            if (!subtitle.isNullOrBlank()) {
                Spacer(Modifier.height(2.dp))
                Text(
                    text = subtitle,
                    color = if (enabled) AxiRowSecondaryColor else AxiRowDisabledTextColor,
                    fontSize = 10.sp,
                    lineHeight = 14.sp
                )
            }
        }
        if (trailingContent != null) {
            Spacer(Modifier.width(8.dp))
            trailingContent()
        } else if (!trailingText.isNullOrBlank()) {
            Spacer(Modifier.width(8.dp))
            Text(
                text = trailingText,
                color = if (enabled) AxiRowSecondaryColor else AxiRowDisabledTextColor,
                fontSize = 11.sp,
                maxLines = 1,
                softWrap = false
            )
        }
    }
}

/** List row with a trailing Material3 switch; tapping anywhere on the row flips the value. */
@Composable
internal fun AxiSwitchRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    enabled: Boolean = true
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 40.dp)
            .clip(RoundedCornerShape(4.dp))
            .background(
                when {
                    !enabled -> AxiRowDisabledColor
                    pressed -> AxiRowPressedColor
                    else -> AxiRowNormalColor
                }
            )
            .clickable(
                enabled = enabled,
                interactionSource = interaction,
                indication = null
            ) { onCheckedChange(!checked) }
            .padding(start = 12.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                color = if (enabled) AxiRowTextColor else AxiRowDisabledTextColor,
                fontSize = 13.sp,
                maxLines = 2
            )
            if (!subtitle.isNullOrBlank()) {
                Spacer(Modifier.height(2.dp))
                Text(
                    text = subtitle,
                    color = if (enabled) AxiRowSecondaryColor else AxiRowDisabledTextColor,
                    fontSize = 10.sp,
                    lineHeight = 14.sp
                )
            }
        }
        Spacer(Modifier.width(8.dp))
        Switch(
            checked = checked,
            onCheckedChange = null,
            enabled = enabled,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color.White,
                checkedTrackColor = Color(0xFF8C99E6),
                checkedBorderColor = Color(0xFF8C99E6),
                uncheckedThumbColor = Color(0xFFD5D5D5),
                uncheckedTrackColor = Color(0x35D5D5D5),
                uncheckedBorderColor = Color(0x66FFFFFF),
                disabledCheckedThumbColor = AxiRowDisabledTextColor,
                disabledCheckedTrackColor = AxiRowDisabledColor,
                disabledCheckedBorderColor = AxiRowDisabledColor,
                disabledUncheckedThumbColor = AxiRowDisabledTextColor,
                disabledUncheckedTrackColor = AxiRowDisabledColor,
                disabledUncheckedBorderColor = AxiRowDisabledColor
            )
        )
    }
}

/** Compact button used in sub-page headers (新增 / 清空 / 保存), 50x24dp in the legacy XML. */
@Composable
internal fun AxiHeaderButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    Box(
        modifier = modifier
            .height(24.dp)
            .clip(RoundedCornerShape(4.dp))
            .background(
                when {
                    !enabled -> AxiRowDisabledColor
                    pressed -> AxiRowPressedColor
                    else -> AxiRowNormalColor
                }
            )
            .clickable(
                enabled = enabled,
                interactionSource = interaction,
                indication = null,
                onClick = onClick
            )
            .padding(horizontal = 10.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = text,
            color = if (enabled) AxiRowTextColor else AxiRowDisabledTextColor,
            fontSize = 11.sp,
            maxLines = 1,
            softWrap = false,
            textAlign = TextAlign.Center
        )
    }
}
