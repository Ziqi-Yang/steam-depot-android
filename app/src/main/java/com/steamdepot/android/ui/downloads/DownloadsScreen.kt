package com.steamdepot.android.ui.downloads

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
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
import com.steamdepot.android.ui.components.AllFilesAccessDialog
import com.steamdepot.android.ui.components.BorderedContainer
import com.steamdepot.android.ui.components.SectionLabel
import com.steamdepot.android.ui.components.StatusPill
import com.steamdepot.android.ui.theme.LocalMaritimePalette
import com.steamdepot.android.ui.theme.SteamDepotTheme
import com.steamdepot.android.util.Formatters

private sealed class CancelTarget {
    data class Active(
        val record: TransferRecord,
    ) : CancelTarget()

    data class Paused(
        val record: TransferRecord,
    ) : CancelTarget()
}

@Composable
fun DownloadsScreen(
    queueState: DownloadQueueState,
    storageRootPath: String,
    hasAllFilesAccess: Boolean,
    onRequestAllFilesAccess: () -> Unit,
    onPauseActive: () -> Unit,
    onResumePaused: (String) -> Unit,
    onCancelActive: (deleteFiles: Boolean) -> Unit,
    onCancelPaused: (id: String, deleteFiles: Boolean) -> Unit,
    onRetryFailed: (String) -> Unit,
    onRemoveQueued: (String) -> Unit,
    onClearHistory: () -> Unit,
) {
    val palette = LocalMaritimePalette.current
    var cancelTarget by remember { mutableStateOf<CancelTarget?>(null) }
    var deleteFilesOnCancel by rememberSaveable { mutableStateOf(true) }
    var showPermissionGate by rememberSaveable { mutableStateOf(false) }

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
                val badgeText =
                    when {
                        queueState.activeCount > 0 -> "${queueState.activeCount} ACTIVE"
                        queueState.pausedCount > 0 -> "${queueState.pausedCount} PAUSED"
                        else -> "0 ACTIVE"
                    }
                StatusPill(
                    text = badgeText,
                    textColor =
                        when {
                            queueState.activeCount > 0 -> palette.secondary
                            queueState.pausedCount > 0 -> palette.warning
                            else -> palette.muted
                        },
                    backgroundColor =
                        when {
                            queueState.activeCount > 0 -> palette.secondarySoft
                            queueState.pausedCount > 0 -> palette.warningSoft
                            else -> palette.surface
                        },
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
                Column(modifier = Modifier.weight(1f).padding(end = 10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = if (hasAllFilesAccess) "Download Directory · All Files Access" else "All Files Access Required",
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
                    onPause = onPauseActive,
                    onCancel = {
                        deleteFilesOnCancel = true
                        cancelTarget = CancelTarget.Active(active)
                    },
                )
            } else if (queueState.paused.isEmpty()) {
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
                            text = "Select any owned game in Library to pull its game depot files to shared storage.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = palette.muted,
                        )
                    }
                }
            }

            if (queueState.paused.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    SectionLabel("Paused (${queueState.paused.size})")
                    queueState.paused.forEach { pausedItem ->
                        PausedTransferCard(
                            record = pausedItem,
                            onResume = {
                                if (hasAllFilesAccess) {
                                    onResumePaused(pausedItem.id)
                                } else {
                                    showPermissionGate = true
                                }
                            },
                            onCancel = {
                                deleteFilesOnCancel = true
                                cancelTarget = CancelTarget.Paused(pausedItem)
                            },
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
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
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
                        HistoryRow(
                            record = record,
                            onRetry = {
                                if (hasAllFilesAccess) {
                                    onRetryFailed(record.id)
                                } else {
                                    showPermissionGate = true
                                }
                            },
                        )
                        HorizontalDivider(color = palette.border)
                    }
                }
            }
        }
    }

    val pendingCancel = cancelTarget
    if (pendingCancel != null) {
        val targetRecord =
            when (pendingCancel) {
                is CancelTarget.Active -> pendingCancel.record
                is CancelTarget.Paused -> pendingCancel.record
            }
        AlertDialog(
            onDismissRequest = { cancelTarget = null },
            title = { Text("Cancel download?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(
                        text =
                            "Stop downloading ${targetRecord.request.gameName}. " +
                                "Use Pause instead if you want to resume later.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = palette.muted,
                    )
                    Row(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .background(palette.surface)
                                .clickable { deleteFilesOnCancel = !deleteFilesOnCancel }
                                .padding(horizontal = 8.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(
                            checked = deleteFilesOnCancel,
                            onCheckedChange = { deleteFilesOnCancel = it },
                        )
                        Column(modifier = Modifier.padding(start = 4.dp)) {
                            Text(
                                text = "Delete downloaded & partial files",
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onBackground,
                            )
                            Text(
                                text = targetRecord.request.installDirectory,
                                style = MaterialTheme.typography.labelSmall,
                                color = palette.muted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val shouldDelete = deleteFilesOnCancel
                        cancelTarget = null
                        when (pendingCancel) {
                            is CancelTarget.Active -> onCancelActive(shouldDelete)
                            is CancelTarget.Paused -> onCancelPaused(pendingCancel.record.id, shouldDelete)
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = palette.danger, contentColor = Color.White),
                ) {
                    Text("Cancel Download")
                }
            },
            dismissButton = {
                TextButton(onClick = { cancelTarget = null }) {
                    Text("Keep Downloading")
                }
            },
        )
    }

    if (showPermissionGate) {
        AllFilesAccessDialog(
            defaultPath = storageRootPath,
            onGrant = {
                showPermissionGate = false
                onRequestAllFilesAccess()
            },
            onDismiss = { showPermissionGate = false },
        )
    }
}

@Composable
private fun ActiveTransferHeroCard(
    record: TransferRecord,
    onPause: () -> Unit,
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
            Column(modifier = Modifier.weight(1f).padding(end = 10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = record.request.gameName,
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val depotStr = record.activeDepotId?.let { "Depot $it · " } ?: ""
                val hostStr = record.activeHost.takeIf { it.isNotBlank() }?.let { " · $it" } ?: ""
                Text(
                    text = "$depotStr${record.request.os.replaceFirstChar(Char::uppercase)} · ${record.request.branch}$hostStr",
                    style = MaterialTheme.typography.labelSmall,
                    color = palette.heroCardSubtle,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Text(
                text =
                    when {
                        record.status == TransferStatus.VALIDATING -> "CHK"
                        record.status == TransferStatus.PREPARING && percent == 0 -> "..."
                        else -> "$percent%"
                    },
                style = MaterialTheme.typography.headlineMedium,
                color = Color.White,
            )
        }

        if (
            (record.status == TransferStatus.PREPARING || record.status == TransferStatus.VALIDATING) &&
            record.progressFraction <= 0f
        ) {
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

        val totalStr = if (record.totalBytes > 0L) Formatters.formatBytes(record.totalBytes) else "—"
        val speedStr = if (record.bytesPerSecond > 0L) " · ${Formatters.formatSpeed(record.bytesPerSecond)}" else ""
        Text(
            text = "${Formatters.formatBytes(record.downloadedBytes)} / $totalStr$speedStr",
            style = MaterialTheme.typography.labelSmall,
            color = Color(0xFFC9DCEF),
        )

        if (record.currentFile.isNotBlank()) {
            val prefix =
                when (record.status) {
                    TransferStatus.PREPARING -> ""
                    TransferStatus.VALIDATING -> "Verifying: "
                    else -> "Writing: "
                }
            Text(
                text = "$prefix${record.currentFile}",
                style = MaterialTheme.typography.labelSmall,
                color = palette.heroCardSubtle,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier =
                    Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(8.dp))
                        .background(palette.heroCardAccent.copy(alpha = 0.22f))
                        .border(1.dp, palette.heroCardAccent.copy(alpha = 0.5f), RoundedCornerShape(8.dp))
                        .clickable(onClick = onPause)
                        .padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
            ) {
                Icon(
                    imageVector = Icons.Rounded.Pause,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = "Pause",
                    style = MaterialTheme.typography.labelLarge.copy(fontSize = 13.sp),
                    color = Color.White,
                )
            }
            Row(
                modifier =
                    Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(8.dp))
                        .background(palette.heroCardTrack)
                        .clickable(onClick = onCancel)
                        .padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
            ) {
                Icon(
                    imageVector = Icons.Rounded.Close,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = "Cancel",
                    style = MaterialTheme.typography.labelLarge.copy(fontSize = 13.sp),
                    color = Color.White,
                )
            }
        }
    }
}

@Composable
private fun PausedTransferCard(
    record: TransferRecord,
    onResume: () -> Unit,
    onCancel: () -> Unit,
) {
    val palette = LocalMaritimePalette.current
    val percent = (record.progressFraction * 100).toInt().coerceIn(0, 100)

    BorderedContainer(backgroundColor = palette.surface) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = record.request.gameName,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onBackground,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val totalStr = if (record.totalBytes > 0L) Formatters.formatBytes(record.totalBytes) else "—"
                    Text(
                        text =
                            "${Formatters.formatBytes(record.downloadedBytes)} / $totalStr · " +
                                "${record.request.os.replaceFirstChar(Char::uppercase)} · ${record.request.branch}",
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.muted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                StatusPill(
                    text = "$percent% PAUSED",
                    textColor = palette.warning,
                    backgroundColor = palette.warningSoft,
                )
            }

            LinearProgressIndicator(
                progress = { record.progressFraction.coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(999.dp)),
                color = palette.warning,
                trackColor = palette.border,
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Button(
                    onClick = onResume,
                    modifier = Modifier.weight(1f).height(40.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    shape = RoundedCornerShape(8.dp),
                    colors =
                        ButtonDefaults.buttonColors(
                            containerColor = palette.primary,
                            contentColor = palette.onPrimary,
                        ),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.PlayArrow,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Resume", maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                OutlinedButton(
                    onClick = onCancel,
                    modifier = Modifier.weight(1f).height(40.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    shape = RoundedCornerShape(8.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Cancel", maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

@Composable
private fun HistoryRow(
    record: TransferRecord,
    onRetry: () -> Unit,
) {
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
        Spacer(modifier = Modifier.width(10.dp))
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (record.status == TransferStatus.FAILED || record.status == TransferStatus.CANCELLED) {
                Box(
                    modifier =
                        Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(palette.surface)
                            .border(1.dp, palette.border, RoundedCornerShape(6.dp))
                            .clickable(onClick = onRetry)
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = "Retry",
                            tint = palette.primary,
                            modifier = Modifier.size(13.dp),
                        )
                        Text(
                            text = "Retry",
                            style = MaterialTheme.typography.labelMedium,
                            color = palette.primary,
                        )
                    }
                }
            }
            StatusPill(text = label, textColor = fg, backgroundColor = bg)
        }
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
                    paused =
                        listOf(
                            TransferRecord(
                                id = "3",
                                request = AppDownloadRequest(686060, "Mewgenics", "/sdcard/Download/SteamDepot/games/Mewgenics"),
                                status = TransferStatus.PAUSED,
                                progressFraction = 0.42f,
                                downloadedBytes = 820_000_000L,
                                totalBytes = 1_950_000_000L,
                            ),
                        ),
                    history =
                        listOf(
                            TransferRecord(
                                id = "2",
                                request = AppDownloadRequest(413150, "Stardew Valley", "/sdcard/Download/SteamDepot/games/Stardew"),
                                status = TransferStatus.COMPLETED,
                                progressFraction = 1f,
                                downloadedBytes = 640_000_000L,
                            ),
                        ),
                ),
            storageRootPath = "/storage/emulated/0/Download/SteamDepot",
            hasAllFilesAccess = true,
            onRequestAllFilesAccess = {},
            onPauseActive = {},
            onResumePaused = {},
            onCancelActive = {},
            onCancelPaused = { _, _ -> },
            onRetryFailed = {},
            onRemoveQueued = {},
            onClearHistory = {},
        )
    }
}
