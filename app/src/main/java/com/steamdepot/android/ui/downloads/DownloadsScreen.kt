package com.steamdepot.android.ui.downloads

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.steamdepot.android.download.AppDownloadRequest
import com.steamdepot.android.download.DownloadQueueState
import com.steamdepot.android.download.TransferRecord
import com.steamdepot.android.download.TransferStatus
import com.steamdepot.android.ui.components.BorderedContainer
import com.steamdepot.android.ui.components.SectionLabel
import com.steamdepot.android.ui.components.StatusPill
import com.steamdepot.android.ui.theme.LocalMaritimePalette
import com.steamdepot.android.ui.theme.SteamDepotTheme
import com.steamdepot.android.util.Formatters

@Composable
fun DownloadsScreen(
    queueState: DownloadQueueState,
    storageRootPath: String,
    hasAllFilesAccess: Boolean,
    onRequestAllFilesAccess: () -> Unit,
    onCancelActive: () -> Unit,
    onRemoveQueued: (String) -> Unit,
    onClearHistory: () -> Unit,
) {
    val palette = LocalMaritimePalette.current

    Column(
        modifier =
            Modifier
                .fillMaxSize()
                .background(palette.bg),
    ) {
        // Header matching Paper Artboard 05
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = "Downloads",
                    style = MaterialTheme.typography.headlineLarge,
                    color = MaterialTheme.colorScheme.onBackground,
                )
                StatusPill(
                    text = "${queueState.activeCount} ACTIVE",
                    textColor = if (queueState.activeCount > 0) palette.secondary else palette.muted,
                    backgroundColor = if (queueState.activeCount > 0) palette.secondarySoft else palette.surface,
                )
            }

            Row(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(palette.surface)
                        .clickable(enabled = !hasAllFilesAccess, onClick = onRequestAllFilesAccess)
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = if (hasAllFilesAccess) "Storage Root · All Files Access" else "App-Private Fallback Storage",
                        style = MaterialTheme.typography.labelLarge.copy(fontSize = 12.sp),
                        color = MaterialTheme.colorScheme.onBackground,
                    )
                    Text(
                        text = storageRootPath,
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.muted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                StatusPill(
                    text = if (hasAllFilesAccess) "GRANTED" else "GRANT",
                    textColor = if (hasAllFilesAccess) palette.success else palette.warning,
                    backgroundColor = if (hasAllFilesAccess) palette.successSoft else palette.warningSoft,
                )
            }
        }

        HorizontalDivider(color = palette.border)

        Column(
            modifier =
                Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            val active = queueState.active
            if (active != null) {
                ActiveTransferHeroCard(
                    record = active,
                    onCancel = onCancelActive,
                )
            } else {
                BorderedContainer(backgroundColor = palette.surface) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            text = "No active depot downloads",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onBackground,
                        )
                        Text(
                            text = "Select any owned game in Library to pull its Windows, Linux, or macOS depot files to shared storage.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = palette.muted,
                        )
                    }
                }
            }

            if (queueState.queued.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SectionLabel("Queued (${queueState.queued.size})")
                    queueState.queued.forEach { item ->
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    text = item.request.gameName,
                                    style = MaterialTheme.typography.titleMedium,
                                    color = MaterialTheme.colorScheme.onBackground,
                                )
                                Text(
                                    text = "${item.request.os} · ${item.request.branch} · App ${item.request.appId}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = palette.muted,
                                )
                            }
                            TextButton(onClick = { onRemoveQueued(item.id) }) {
                                Text("Remove")
                            }
                        }
                        HorizontalDivider(color = palette.border)
                    }
                }
            }

            if (queueState.history.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        SectionLabel("Completed & Recent")
                        Text(
                            text = "CLEAR",
                            style = MaterialTheme.typography.labelMedium,
                            color = palette.secondary,
                            modifier = Modifier.clickable(onClick = onClearHistory),
                        )
                    }
                    queueState.history.forEach { record ->
                        HistoryRow(record = record)
                        HorizontalDivider(color = palette.border)
                    }
                }
            }
        }
    }
}

@Composable
private fun ActiveTransferHeroCard(
    record: TransferRecord,
    onCancel: () -> Unit,
) {
    val palette = LocalMaritimePalette.current
    val percent = (record.progressFraction * 100).toInt().coerceIn(0, 100)

    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(palette.heroCardBg)
                .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = record.request.gameName,
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val depotStr = record.activeDepotId?.let { "Depot $it · " } ?: ""
                Text(
                    text = "$depotStr${record.request.os.replaceFirstChar(Char::uppercase)} · ${record.request.branch}",
                    style = MaterialTheme.typography.labelSmall,
                    color = palette.heroCardSubtle,
                )
            }
            Text(
                text = if (record.status == TransferStatus.PREPARING) "..." else "$percent%",
                style = MaterialTheme.typography.headlineMedium,
                color = Color.White,
            )
        }

        if (record.status == TransferStatus.PREPARING) {
            LinearProgressIndicator(
                modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(999.dp)),
                color = palette.heroCardAccent,
                trackColor = palette.heroCardTrack,
            )
        } else {
            LinearProgressIndicator(
                progress = { record.progressFraction.coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(999.dp)),
                color = palette.heroCardAccent,
                trackColor = palette.heroCardTrack,
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            val totalStr = if (record.totalBytes > 0L) Formatters.formatBytes(record.totalBytes) else "—"
            val speedStr = if (record.bytesPerSecond > 0L) " · ${Formatters.formatSpeed(record.bytesPerSecond)}" else ""
            Text(
                text = "${Formatters.formatBytes(record.downloadedBytes)} / $totalStr$speedStr",
                style = MaterialTheme.typography.labelSmall,
                color = Color(0xFFC9DCEF),
            )
            Box(
                modifier =
                    Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(palette.heroCardTrack)
                        .clickable(onClick = onCancel)
                        .padding(horizontal = 10.dp, vertical = 5.dp),
            ) {
                Text(
                    text = "Cancel",
                    style = MaterialTheme.typography.labelLarge.copy(fontSize = 12.sp),
                    color = Color.White,
                )
            }
        }

        if (record.currentFile.isNotBlank()) {
            Text(
                text = "Writing: ${record.currentFile}",
                style = MaterialTheme.typography.labelSmall,
                color = palette.heroCardSubtle,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun HistoryRow(record: TransferRecord) {
    val palette = LocalMaritimePalette.current
    val (label, fg, bg) =
        when (record.status) {
            TransferStatus.COMPLETED -> Triple("READY", palette.success, palette.successSoft)
            TransferStatus.FAILED -> Triple("FAILED", palette.danger, palette.dangerSoft)
            TransferStatus.CANCELLED -> Triple("CANCELLED", palette.warning, palette.warningSoft)
            else -> Triple(record.status.name, palette.muted, palette.surface)
        }

    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(
                text = record.request.gameName,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onBackground,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val detail =
                record.errorMessage ?: buildString {
                    if (record.downloadedBytes > 0L) {
                        append(Formatters.formatBytes(record.downloadedBytes))
                        append(" · ")
                    }
                    append(record.request.os.replaceFirstChar(Char::uppercase))
                    if (record.request.verify) append(" · SHA Verified")
                }
            Text(
                text = detail,
                style = MaterialTheme.typography.labelSmall,
                color = if (record.errorMessage != null) palette.danger else palette.muted,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(modifier = Modifier.padding(start = 10.dp))
        StatusPill(text = label, textColor = fg, backgroundColor = bg)
    }
}

@Preview(showBackground = true)
@Composable
fun DownloadsScreenPreview() {
    SteamDepotTheme(darkTheme = false) {
        DownloadsScreen(
            queueState =
                DownloadQueueState(
                    active =
                        TransferRecord(
                            id = "1",
                            request = AppDownloadRequest(2868840, "Slay the Spire 2", "/sdcard/Download/SteamDepot/games/STS2"),
                            status = TransferStatus.DOWNLOADING,
                            progressFraction = 0.64f,
                            downloadedBytes = 1_650_000_000L,
                            totalBytes = 2_580_000_000L,
                            bytesPerSecond = 18_400_000L,
                            currentFile = "data/SlayTheSpire2.pck",
                            activeDepotId = 2868841,
                        ),
                    history =
                        listOf(
                            TransferRecord(
                                id = "2",
                                request = AppDownloadRequest(686060, "Mewgenics", "/sdcard/Download/SteamDepot/games/Mewgenics"),
                                status = TransferStatus.COMPLETED,
                                progressFraction = 1f,
                                downloadedBytes = 1_950_000_000L,
                            ),
                        ),
                ),
            storageRootPath = "/sdcard/Download/SteamDepot",
            hasAllFilesAccess = true,
            onRequestAllFilesAccess = {},
            onCancelActive = {},
            onRemoveQueued = {},
            onClearHistory = {},
        )
    }
}
