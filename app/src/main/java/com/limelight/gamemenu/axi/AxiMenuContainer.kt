package com.limelight.gamemenu.axi

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.limelight.R

/** Tiny back stack owned by the replica (completely separate from vplus' GameMenu). */
@Stable
internal class AxiMenuNavigator {
    private val stack = mutableStateListOf(AxiMenuPage.ROOT)

    val current: AxiMenuPage
        get() = stack.last()

    val canPop: Boolean
        get() = stack.size > 1

    fun push(page: AxiMenuPage) {
        if (stack.last() != page) {
            stack.add(page)
        }
    }

    fun pop(): Boolean {
        if (!canPop) return false
        stack.removeAt(stack.lastIndex)
        return true
    }
}

private val SubPageTextColor = Color(0xFFFFFFFF)
private val SubPageMutedColor = Color(0xB3FFFFFF)
private val SubPagePressedColor = Color(0xFF8C99E6)

/**
 * Shared sub-page shell: header (back arrow + title) copied from the legacy dialogs'
 * ibtn_back / tx_title pair, plus a scrollable body. Pages not wired up yet render a
 * placeholder body explaining where the TODO list lives.
 */
@Composable
internal fun AxiSubPage(
    page: AxiMenuPage,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    titleOverride: String? = null,
    trailing: (@Composable () -> Unit)? = null,
    content: (@Composable () -> Unit)? = null
) {
    Column(modifier = modifier.fillMaxSize()) {
        AxiSubPageHeader(
            title = titleOverride ?: stringResource(page.titleRes),
            onBack = onBack,
            trailing = trailing
        )
        if (content != null) {
            content()
        } else {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 12.dp)
            ) {
                Text(
                    text = stringResource(R.string.axi_menu_todo_title),
                    color = SubPageTextColor,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = stringResource(R.string.axi_menu_todo_body),
                    color = SubPageMutedColor,
                    fontSize = 12.sp,
                    lineHeight = 18.sp
                )
            }
        }
    }
}

/**
 * Legacy dialog header replica: ibtn_back on the left, tx_title centered, optional
 * right-side action button(s) (e.g. 新增 / 清空 / 保存) on the trailing edge.
 */
@Composable
internal fun AxiSubPageHeader(
    title: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    trailing: (@Composable () -> Unit)? = null
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(48.dp)
            .padding(horizontal = 8.dp)
    ) {
        val interaction = remember { MutableInteractionSource() }
        val pressed by interaction.collectIsPressedAsState()
        Box(
            modifier = Modifier
                .align(Alignment.CenterStart)
                .size(40.dp)
                .clip(RoundedCornerShape(4.dp))
                .background(if (pressed) SubPagePressedColor else Color.Transparent)
                .clickable(interactionSource = interaction, indication = null, onClick = onBack),
            contentAlignment = Alignment.Center
        ) {
            Image(
                painter = painterResource(R.drawable.ic_axi_arrow),
                contentDescription = stringResource(R.string.axi_menu_back),
                modifier = Modifier.size(24.dp).rotate(180f)
            )
        }
        Text(
            text = title,
            color = SubPageTextColor,
            fontSize = 15.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            softWrap = false,
            modifier = Modifier.align(Alignment.Center)
        )
        if (trailing != null) {
            Box(modifier = Modifier.align(Alignment.CenterEnd)) {
                trailing()
            }
        }
    }
}
