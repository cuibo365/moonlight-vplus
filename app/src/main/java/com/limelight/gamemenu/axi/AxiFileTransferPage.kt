package com.limelight.gamemenu.axi

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.limelight.Game
import com.limelight.R
import com.limelight.gamemenu.axi.JobState
import com.limelight.utils.SingleToast

/**
 * 文件传输 sub-page, replica of Axi `dialog_game_menu_file_transfer` + `file_browser`
 * (list sections instead of the RecyclerViews):
 *  - 接收: incoming kind-4 offers from the host, download / dismiss
 *  - 发送: pick files (SAF) → kind-4 offer → host clipboard, plus the paste command
 *  - 传输记录: progress / retry / clear
 *
 * Transport is the clipboard control channel (kinds 4/5) + mTLS HTTPS, see
 * [AxiFileTransferController] and foundation-sunshine src/file_transfer.
 */
@Composable
internal fun AxiFileTransferPage(
    game: Game?,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    if (game == null) {
        AxiSubPage(page = AxiMenuPage.FILE_TRANSFER, onBack = onBack, modifier = modifier)
        return
    }
    val controller = game.axiFileTransferController
    if (controller == null) {
        AxiSubPage(page = AxiMenuPage.FILE_TRANSFER, onBack = onBack, modifier = modifier)
        return
    }

    var version by remember { mutableIntStateOf(0) }
    DisposableEffect(controller) {
        val listener: () -> Unit = { version++ }
        controller.onUpdate = listener
        controller.onError = { name ->
            errorResId(name)?.let { SingleToast.show(game, it) }
        }
        onDispose {
            controller.onUpdate = null
            controller.onError = null
        }
    }

    val pickFiles = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isNotEmpty()) {
            if (controller.sendFiles(uris) == null) {
                SingleToast.show(game, R.string.axi_file_send_failed)
            }
        }
    }

    val incoming = controller.incomingOffers()
    val jobs = controller.transferJobs()

    AxiSubPage(
        page = AxiMenuPage.FILE_TRANSFER,
        onBack = onBack,
        modifier = modifier
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 12.dp, vertical = 10.dp)
        ) {
            // key on the snapshot version: the controller mutates plain fields on
            // its IO threads, so reading `version` here is what drives recomposition.
            key(version) {
            // ---- 接收（主机 → 手机） ----
            AxiSectionTitle(text = stringResource(R.string.axi_file_receive_group))
            if (incoming.isEmpty()) {
                HintLine(stringResource(R.string.axi_file_receive_empty))
            } else {
                for (offer in incoming) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        AxiListRow(
                            title = offer.firstFile,
                            subtitle = if (offer.dirCount > 0) {
                                stringResource(R.string.axi_file_offer_mixed, offer.fileCount, offer.dirCount)
                            } else {
                                stringResource(R.string.axi_file_offer_files, offer.fileCount)
                            },
                            trailingText = formatSize(offer.totalSize),
                            onClick = { controller.downloadOffer(offer.id) }
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                            horizontalArrangement = Arrangement.End,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            AxiHeaderButton(
                                text = stringResource(R.string.axi_file_download),
                                onClick = { controller.downloadOffer(offer.id) }
                            )
                            Spacer(Modifier.width(6.dp))
                            AxiHeaderButton(
                                text = stringResource(R.string.axi_file_dismiss),
                                onClick = { controller.dismissOffer(offer.id) }
                            )
                        }
                    }
                }
            }

            // ---- 发送（手机 → 主机） ----
            AxiSectionTitle(text = stringResource(R.string.axi_file_send_group))
            HintLine(stringResource(R.string.axi_file_send_hint))
            Row(
                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                horizontalArrangement = Arrangement.Start,
                verticalAlignment = Alignment.CenterVertically
            ) {
                AxiHeaderButton(
                    text = stringResource(R.string.axi_file_pick),
                    onClick = { pickFiles.launch(arrayOf("*/*")) }
                )
                Spacer(Modifier.width(6.dp))
                AxiHeaderButton(
                    text = stringResource(R.string.axi_file_paste_command),
                    onClick = {
                        if (!controller.sendPasteCommand()) {
                            SingleToast.show(game, R.string.axi_file_send_failed)
                        }
                    }
                )
            }

            // ---- 传输记录 ----
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                AxiSectionTitle(text = stringResource(R.string.axi_file_history_group))
                Spacer(Modifier.weight(1f))
                if (jobs.isNotEmpty()) {
                    AxiHeaderButton(
                        text = stringResource(R.string.axi_file_clear),
                        onClick = { controller.clearHistory() }
                    )
                }
            }
            if (jobs.isEmpty()) {
                HintLine(stringResource(R.string.axi_file_history_empty))
            } else {
                for (job in jobs) {
                    AxiListRow(
                        title = job.title,
                        subtitle = jobSubtitle(job, game),
                        trailingText = jobTrailing(job),
                        onClick = null,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                        horizontalArrangement = Arrangement.End,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        when {
                            job.state == JobState.FAILED -> AxiHeaderButton(
                                text = stringResource(R.string.axi_file_retry),
                                onClick = { controller.retryJob(job.jobId) }
                            )
                            job.state == JobState.ACTIVE || job.state == JobState.PENDING ->
                                AxiHeaderButton(
                                    text = stringResource(R.string.axi_file_cancel),
                                    onClick = { controller.cancelJob(job.jobId) }
                                )
                            job.state == JobState.COMPLETED && job.direction == AxiFileTransferController.DIRECTION_INCOMING ->
                                AxiHeaderButton(
                                    text = stringResource(R.string.axi_file_open),
                                    onClick = {
                                        if (!controller.openDownloadedFile(job.jobId)) {
                                            SingleToast.show(game, R.string.axi_file_open_failed)
                                        }
                                    }
                                )
                        }
                    }
                }
            }

            HintLine(stringResource(R.string.axi_file_saved_to, controller.downloadDir().absolutePath))
            }
        }
    }
}

/** Maps controller error names (see AxiFileTransferController.notifyError) to strings. */
private fun errorResId(name: String): Int? = when (name) {
    "axi_file_too_many" -> R.string.axi_file_too_many
    "axi_file_offer_too_large" -> R.string.axi_file_offer_too_large
    "axi_file_send_failed" -> R.string.axi_file_send_failed
    else -> null
}

@Composable
private fun HintLine(text: String) {
    Text(
        text = text,
        color = AxiRowSecondaryColor,
        fontSize = 9.sp,
        lineHeight = 12.sp,
        modifier = Modifier.padding(vertical = 3.dp)
    )
}

private fun jobSubtitle(job: TransferJobView, game: Game?): String {
    val context = game ?: return ""
    val res = context.resources
    return when (job.state) {
        JobState.PENDING -> res.getString(R.string.axi_file_state_pending)
        JobState.ACTIVE -> res.getString(R.string.axi_file_state_active)
        JobState.COMPLETED -> res.getString(R.string.axi_file_state_completed)
        JobState.FAILED -> res.getString(R.string.axi_file_state_failed) +
            (job.error?.let { " · $it" } ?: "")
        JobState.CANCELLED -> res.getString(R.string.axi_file_state_cancelled)
        JobState.OFFERED -> res.getString(R.string.axi_file_state_offered)
        else -> ""
    }
}

private fun jobTrailing(job: TransferJobView): String =
    if (job.total > 0) "${formatSize(job.transferred)} / ${formatSize(job.total)}" else formatSize(job.transferred)

private fun formatSize(bytes: Long): String {
    if (bytes < 1024) return "$bytes B"
    val kb = bytes / 1024.0
    if (kb < 1024) return String.format("%.1f KB", kb)
    val mb = kb / 1024.0
    if (mb < 1024) return String.format("%.1f MB", mb)
    return String.format("%.2f GB", mb / 1024.0)
}
