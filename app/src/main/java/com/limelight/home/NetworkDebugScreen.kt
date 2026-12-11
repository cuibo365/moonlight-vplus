package com.limelight.home

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.limelight.R

/** Four states the network can be in, derived from the service and the running info. */
internal enum class NetworkRuntime {
    /** No instance requested: VPN off, or the service never started. */
    STOPPED,

    /** The service was asked to start and the instance is on its way up (no running info yet). */
    STARTING,

    /** `running == true` and the node table has data. */
    RUNNING,

    /** The instance reported `error_msg`, or the native start failed outright. */
    FAILED,
}

/**
 * The network tab.
 *
 * Layout and wording follow the desktop client's network page (`Status.vue`): an instance header
 * with the two fields the owner asked for (network name, running state) and one
 * node table whose columns are `virtual_ipv4 / hostname / route_cost / tunnel_proto / latency /
 * upload / download / loss / nat / version`. The table scrolls horizontally instead of turning
 * into cards, because that column order is the whole point of "same as the desktop".
 */
@Composable
internal fun NetworkDebugTab(
    instance: NetworkInstance?,
    networkName: String,
    runtime: NetworkRuntime,
    errorDetail: String?,
    onEdit: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .windowInsetsPadding(WindowInsets.statusBars.only(WindowInsetsSides.Top))
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp)
    ) {
        Spacer(Modifier.height(24.dp))
        TabHeader(title = stringResource(R.string.home_shell_network_title))
        Spacer(Modifier.height(20.dp))

        InstanceCard(
            networkName = networkName,
            runtime = runtime,
            errorDetail = errorDetail,
            onEdit = onEdit
        )

        Spacer(Modifier.height(14.dp))
        PeerTableCard(instance)

        Spacer(Modifier.height(24.dp))
    }
}

/**
 * Instance header: the two fields the desktop shows for a selected instance, plus the entry to
 * the edit page.
 *
 * `error_msg` replaces the state line rather than sitting next to it — the desktop puts the error
 * in its own card and hides the whole status page, because nothing below it is trustworthy when
 * the instance failed to come up.
 */
@Composable
private fun InstanceCard(
    networkName: String,
    runtime: NetworkRuntime,
    errorDetail: String?,
    onEdit: () -> Unit,
) {
    val unknown = stringResource(R.string.home_shell_network_unknown)

    SectionCard(title = stringResource(R.string.home_shell_network_section_instance)) {
        InfoRow(
            label = stringResource(R.string.home_shell_network_label_network_name),
            // Read from the local TOML, not from the running info: the name is configured even
            // when the tunnel is down, and hiding it then would look like the profile is gone.
            value = networkName.takeIf { it.isNotEmpty() } ?: unknown
        )
        RowDivider()
        StatusRow(runtime = runtime)
        if (runtime == NetworkRuntime.FAILED && !errorDetail.isNullOrEmpty()) {
            RowDivider()
            Text(
                text = errorDetail,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 10.dp)
            )
        }
        Spacer(Modifier.height(8.dp))
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Spacer(Modifier.weight(1f))
            TextButton(onClick = onEdit) {
                Text(stringResource(R.string.home_shell_network_edit))
            }
        }
    }
}

@Composable
private fun StatusRow(runtime: NetworkRuntime) {
    val (color, textRes) = when (runtime) {
        NetworkRuntime.RUNNING -> OnlineIndicator to R.string.home_shell_network_status_running
        NetworkRuntime.STARTING -> MaterialTheme.colorScheme.primary to R.string.home_shell_network_status_starting
        NetworkRuntime.FAILED -> MaterialTheme.colorScheme.error to R.string.home_shell_network_status_failed
        NetworkRuntime.STOPPED -> MaterialTheme.colorScheme.outline to R.string.home_shell_network_status_stopped
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = stringResource(R.string.home_shell_network_label_running),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f)
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(color)
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = stringResource(textRes),
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface
            )
        }
    }
}

/**
 * The node table.
 *
 * Column widths are measured from the actual cell contents instead of being hard-coded: the table
 * scrolls horizontally anyway, so there is no reason to clip `Port Restricted` or a long hostname
 * with an ellipsis. Header text and the widest cell in the column both feed the measurement, and a
 * per-column minimum keeps a single `—` from collapsing the column.
 */
@Composable
private fun PeerTableCard(instance: NetworkInstance?) {
    val rows = instance?.peers.orEmpty()
    val title = stringResource(R.string.home_shell_network_section_peers)

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(vertical = 18.dp)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.primary
                )
                Spacer(Modifier.width(8.dp))
                CountBadge(rows.size)
            }
            Spacer(Modifier.height(12.dp))

            if (rows.isEmpty()) {
                Text(
                    text = stringResource(R.string.home_shell_network_no_peers),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp)
                )
                return@Column
            }

            val columns = peerColumns()
            val widths = columnWidths(columns, rows)
            Column(modifier = Modifier.horizontalScroll(rememberScrollState())) {
                TableHeader(columns, widths)
                rows.forEach { row ->
                    RowDivider()
                    PeerRowView(row, columns, widths)
                }
            }
        }
    }
}

@Composable
private fun CountBadge(count: Int) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(MaterialTheme.colorScheme.primaryContainer)
            .padding(horizontal = 8.dp, vertical = 2.dp)
    ) {
        Text(
            text = count.toString(),
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onPrimaryContainer
        )
    }
}

/** One column: header text, a floor for the width, alignment, and how to read the cell. */
private data class PeerColumn(
    val header: String,
    val minWidth: Dp,
    val align: TextAlign,
    val value: (PeerRow) -> String,
)

@Composable
private fun peerColumns(): List<PeerColumn> {
    val localRoute = stringResource(R.string.home_shell_network_route_local)
    // `getString` instead of `stringResource`: the lambda is not a composable context.
    val context = LocalContext.current
    return listOf(
        PeerColumn(stringResource(R.string.home_shell_network_col_ip), 96.dp, TextAlign.Start) {
            it.virtualIp ?: DASH
        },
        PeerColumn(stringResource(R.string.home_shell_network_col_hostname), 120.dp, TextAlign.Start) {
            it.hostname
        },
        PeerColumn(stringResource(R.string.home_shell_network_col_route), 52.dp, TextAlign.Start) {
            it.routeLabel ?: localRoute
        },
        PeerColumn(stringResource(R.string.home_shell_network_col_proto), 46.dp, TextAlign.Start) {
            it.tunnelProto ?: DASH
        },
        PeerColumn(stringResource(R.string.home_shell_network_col_latency), 52.dp, TextAlign.End) {
            it.latencyMs?.let { ms -> "${ms}ms" } ?: DASH
        },
        PeerColumn(stringResource(R.string.home_shell_network_col_upload), 60.dp, TextAlign.End) {
            it.txBytes?.let(::humanFileSize) ?: DASH
        },
        PeerColumn(stringResource(R.string.home_shell_network_col_download), 60.dp, TextAlign.End) {
            it.rxBytes?.let(::humanFileSize) ?: DASH
        },
        PeerColumn(stringResource(R.string.home_shell_network_col_loss), 46.dp, TextAlign.End) {
            it.lossPercent?.let { percent -> "$percent%" } ?: DASH
        },
        PeerColumn(stringResource(R.string.home_shell_network_col_nat), 84.dp, TextAlign.Start) {
            context.getString(it.natTypeRes)
        },
        PeerColumn(stringResource(R.string.home_shell_network_col_version), 72.dp, TextAlign.Start) {
            it.version ?: UNKNOWN
        },
    )
}

/**
 * Widest of (header, every cell in that column), converted to dp, plus a gutter.
 *
 * Measured rather than guessed so the horizontal scroll actually reveals the full value — the whole
 * point of letting the table scroll is that nothing has to be truncated.
 */
@Composable
private fun columnWidths(columns: List<PeerColumn>, rows: List<PeerRow>): List<Dp> {
    val measurer = rememberTextMeasurer()
    val bodyStyle = MaterialTheme.typography.bodySmall
    val headStyle = MaterialTheme.typography.labelSmall
    val density = LocalDensity.current
    return columns.map { column ->
        val contentPx = rows.maxOfOrNull {
            measurer.measure(column.value(it), bodyStyle, maxLines = 1).size.width
        } ?: 0
        val headPx = measurer.measure(column.header, headStyle, maxLines = 1).size.width
        maxOf(column.minWidth, with(density) { maxOf(contentPx, headPx).toDp() } + 12.dp)
    }
}

@Composable
private fun TableHeader(columns: List<PeerColumn>, widths: List<Dp>) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        columns.forEachIndexed { index, column ->
            HeaderCell(column.header, widths[index], column.align)
        }
    }
}

@Composable
private fun PeerRowView(row: PeerRow, columns: List<PeerColumn>, widths: List<Dp>) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        columns.forEachIndexed { index, column ->
            // The hostname column also carries the role tags underneath, so it is not a plain cell.
            if (index == HOSTNAME_COLUMN) {
                HostNameCell(row, widths[index])
            } else {
                Cell(column.value(row), widths[index], column.align)
            }
        }
    }
}

/** Hostname plus the role tags the desktop shows for relay nodes. */
@Composable
private fun HostNameCell(row: PeerRow, width: Dp) {
    Column(modifier = Modifier.width(width).padding(end = 12.dp)) {
        Text(
            text = row.hostname,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            softWrap = false
        )
        if (row.isSelf || row.isPublicServer || row.avoidRelayData) {
            Spacer(Modifier.height(2.dp))
            Row {
                if (row.isSelf) Tag(stringResource(R.string.home_shell_network_tag_local), false)
                if (row.isPublicServer) Tag(stringResource(R.string.home_shell_network_tag_server), false)
                if (row.avoidRelayData) Tag(stringResource(R.string.home_shell_network_tag_relay), true)
            }
        }
    }
}

@Composable
private fun Tag(text: String, warn: Boolean) {
    val container = if (warn) {
        MaterialTheme.colorScheme.tertiaryContainer
    } else {
        MaterialTheme.colorScheme.secondaryContainer
    }
    val content = if (warn) {
        MaterialTheme.colorScheme.onTertiaryContainer
    } else {
        MaterialTheme.colorScheme.onSecondaryContainer
    }
    Box(
        modifier = Modifier
            .padding(end = 4.dp)
            .clip(RoundedCornerShape(4.dp))
            .background(container)
            .padding(horizontal = 4.dp, vertical = 1.dp)
    ) {
        Text(text = text, fontSize = 9.sp, color = content, maxLines = 1)
    }
}

@Composable
private fun HeaderCell(text: String, width: Dp, align: TextAlign = TextAlign.Start) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = align,
        maxLines = 1,
        softWrap = false,
        modifier = Modifier
            .width(width)
            .padding(end = 12.dp)
    )
}

@Composable
private fun Cell(text: String, width: Dp, align: TextAlign = TextAlign.Start) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurface,
        textAlign = align,
        maxLines = 1,
        softWrap = false,
        modifier = Modifier
            .width(width)
            .padding(end = 12.dp)
    )
}

/**
 * `1024`-based sizes with one decimal, exactly like the desktop's `humanFileSize`; anything below
 * 1 KiB stays in bytes so a new tunnel does not read as `0.0 KiB`.
 */
private fun humanFileSize(bytes: Long): String {
    if (bytes < 1024) {
        return "$bytes B"
    }
    val units = arrayOf("KiB", "MiB", "GiB", "TiB", "PiB")
    var value = bytes.toDouble()
    var unit = -1
    do {
        value /= 1024
        unit++
    } while (value >= 1024 && unit < units.size - 1)
    return String.format(java.util.Locale.US, "%.1f %s", value, units[unit])
}

private const val DASH = "—"

/** Position of the hostname column, the only one that renders tags under the value. */
private const val HOSTNAME_COLUMN = 1
private const val UNKNOWN = "unknown"
