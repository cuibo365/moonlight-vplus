package com.limelight.gamemenu.axi

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.limelight.R

/**
 * 「显示器」 sub-page: lists fixed entries Display 1..4 and lets the user pick one.
 *
 * foundation-sunshine exposes no HTTP endpoint to switch the capture target, but its input layer
 * handles `Ctrl+Alt+Shift+F1..F13` (`apply_shortcut()` -> `switch_display(keyCode - 0x70)`).
 * `GET /displays` was used to enumerate them, but while streaming the captured output fails
 * `DuplicateOutput()` and gets filtered, so the list is unreliable; instead we ignore the host
 * count and always offer [AXI_DISPLAY_PAGE_COUNT] fixed rows. The current display cannot be
 * queried from the host, so rows carry no selected marker; only the chosen one is switched.
 */
@Composable
internal fun AxiDisplayPage(
    actions: AxiMenuActions,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    AxiSubPage(page = AxiMenuPage.HOST_DISPLAYS, onBack = onBack, modifier = modifier) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(start = 10.dp, end = 10.dp, top = 8.dp, bottom = 10.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            repeat(AXI_DISPLAY_PAGE_COUNT) { index ->
                AxiListRow(
                    title = stringResource(R.string.axi_display_item, index + 1),
                    onClick = { actions.switchHostDisplay(index) }
                )
            }
        }
    }
}

/** Fixed number of display rows offered without querying the host. */
internal const val AXI_DISPLAY_PAGE_COUNT = 4
