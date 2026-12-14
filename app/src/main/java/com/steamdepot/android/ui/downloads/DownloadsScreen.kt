package com.steamdepot.android.ui.downloads

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.VerifiedUser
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
import androidx.compose.ui.text.font.FontFamily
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

private sealed class RemovalTarget {
    abstract val record: TransferRecord

    data class CancelActive(
        override val record: TransferRecord,
    ) : RemovalTarget()

    data class CancelPaused(
        override val record: TransferRecord,
    ) : RemovalTarget()

    data class DismissFailed(
        override val record: TransferRecord,
    ) : RemovalTarget()

    data class RemoveCompleted(
        override val record: TransferRecord,
    ) : RemovalTarget()
}

@Composable
fun DownloadsScreen(
    queueState: DownloadQueueState,
    storageRootPath: String,
    hasAllFilesAccess: Boolean,
    onRequestAllFilesAccess: () -> Unit,
    onPauseActive: () -> Unit,
    onResumePaused: (String) -> Unit,
    onStartQueuedNow: (String) -> Unit,
    onCancelActive: (deleteFiles: Boolean) -> Unit,
    onCancelPaused: (id: String, deleteFiles: Boolean) -> Unit,
    onRetryFailed: (String) -> Unit,
    onDismissFailed: (id: String, deleteFiles: Boolean) -> Unit,
    onRemoveQueued: (String) -> Unit,
    onVerifyCompleted: (String) -> Unit,
    onRemoveCompleted: (id: String, deleteFiles: Boolean) -> Unit,
) {
    val palette = LocalMaritimePalette.current
    var removalTarget by remember { mutableStateOf<RemovalTarget?>(null) }
    var deleteFilesChecked by rememberSaveable { mutableStateOf(true) }
    var showPermissionGate by rememberSaveable { mutableStateOf(false) }

    Column(
        modifier =
            Modifier
                .fillMaxSize()
                .background(palette.bg),
    ) {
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
                val (badgeText, badgeFg, badgeBg) =
                    when {
                        queueState.activeCount > 0 -> {
                            Triple("${queueState.activeCount} ACTIVE", palette.secondary, palette.secondarySoft)
                        }

                        queueState.pausedCount > 0 -> {
                            Triple("${queueState.pausedCount} PAUSED", palette.warning, palette.warningSoft)
                        }

                        queueState.failed.isNotEmpty() -> {
                            Triple("${queueState.failed.size} FAILED", palette.danger, palette.dangerSoft)
                        }

                        queueState.completed.isNotEmpty() -> {
                            Triple("${queueState.completed.size} READY", palette.success, palette.successSoft)
                        }

                        else -> {
                            Triple("IDLE", palette.muted, palette.surface)
                        }
                    }
                StatusPill(
                    text = badgeText,
                    textColor = badgeFg,
                    backgroundColor = badgeBg,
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
            val hasAnyTransfers =
                queueState.active != null ||
                    queueState.paused.isNotEmpty() ||
                    queueState.failed.isNotEmpty() ||
                    queueState.queued.isNotEmpty() ||
                    queueState.completed.isNotEmpty()

            val active = queueState.active
            if (active != null) {
                ActiveTransferHeroCard(
                    record = active,
                    onPause = onPauseActive,
                    onCancel = {
                        deleteFilesChecked = true
                        removalTarget = RemovalTarget.CancelActive(active)
                    },
                )
            } else if (!hasAnyTransfers) {
                BorderedContainer(backgroundColor = palette.surface) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            text = "No depot downloads yet",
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
                                deleteFilesChecked = true
                                removalTarget = RemovalTarget.CancelPaused(pausedItem)
                            },
                        )
                    }
                }
            }

            if (queueState.failed.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    SectionLabel("Needs Attention (${queueState.failed.size})")
                    queueState.failed.forEach { failedItem ->
                        FailedTransferCard(
                            record = failedItem,
                            onRetry = {
                                if (hasAllFilesAccess) {
                                    onRetryFailed(failedItem.id)
                                } else {
                                    showPermissionGate = true
                                }
                            },
                            onDismiss = {
                                deleteFilesChecked = false
                                removalTarget = RemovalTarget.DismissFailed(failedItem)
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
                            modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column(modifier = Modifier.weight(1f).padding(end = 8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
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
                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                TextButton(
                                    onClick = {
                                        if (hasAllFilesAccess) {
                                            onStartQueuedNow(item.id)
                                        } else {
                                            showPermissionGate = true
                                        }
                                    },
                                ) {
                                    Text("Start")
                                }
                                TextButton(onClick = { onRemoveQueued(item.id) }) {
                                    Text("Remove")
                                }
                            }
                        }
                        HorizontalDivider(color = palette.border)
                    }
                }
            }

            if (queueState.completed.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    SectionLabel("Downloaded (${queueState.completed.size})")
                    queueState.completed.forEach { doneItem ->
                        CompletedTransferCard(
                            record = doneItem,
                            onVerify = {
                                if (hasAllFilesAccess) {
                                    onVerifyCompleted(doneItem.id)
                                } else {
                                    showPermissionGate = true
                                }
                            },
                            onRemove = {
                                deleteFilesChecked = false
                                removalTarget = RemovalTarget.RemoveCompleted(doneItem)
                            },
                        )
                    }
                }
            }
        }
    }

    val pendingRemoval = removalTarget
    if (pendingRemoval != null) {
        val targetRecord = pendingRemoval.record
        val isCompleted = pendingRemoval is RemovalTarget.RemoveCompleted
        val dialogTitle =
            when (pendingRemoval) {
                is RemovalTarget.CancelActive, is RemovalTarget.CancelPaused -> "Cancel download?"
                is RemovalTarget.DismissFailed -> "Remove failed download?"
                is RemovalTarget.RemoveCompleted -> "Remove downloaded game?"
            }
        val dialogMessage =
            when (pendingRemoval) {
                is RemovalTarget.CancelActive, is RemovalTarget.CancelPaused -> {
                    "Stop downloading ${targetRecord.request.gameName}. Use Pause instead if you want to resume later."
                }

                is RemovalTarget.DismissFailed -> {
                    "Remove ${targetRecord.request.gameName} from the Downloads list."
                }

                is RemovalTarget.RemoveCompleted -> {
                    "Remove ${targetRecord.request.gameName} from Downloads. Optionally delete its downloaded files from storage."
                }
            }
        val confirmLabel =
            when (pendingRemoval) {
                is RemovalTarget.CancelActive, is RemovalTarget.CancelPaused -> "Cancel Download"
                is RemovalTarget.DismissFailed -> "Remove"
                is RemovalTarget.RemoveCompleted -> if (deleteFilesChecked) "Delete Files" else "Remove"
            }

        AlertDialog(
            onDismissRequest = { removalTarget = null },
            title = { Text(dialogTitle) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(
                        text = dialogMessage,
                        style = MaterialTheme.typography.bodyMedium,
                        color = palette.muted,
                    )
                    Row(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .background(palette.surface)
                                .clickable { deleteFilesChecked = !deleteFilesChecked }
                                .padding(horizontal = 8.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(
                            checked = deleteFilesChecked,
                            onCheckedChange = { deleteFilesChecked = it },
                        )
                        Column(modifier = Modifier.padding(start = 4.dp)) {
                            Text(
                                text =
                                    if (isCompleted) {
                                        "Also delete game files from storage"
                                    } else {
                                        "Delete downloaded & partial files"
                                    },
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
                        val shouldDelete = deleteFilesChecked
                        removalTarget = null
                        when (pendingRemoval) {
                            is RemovalTarget.CancelActive -> onCancelActive(shouldDelete)
                            is RemovalTarget.CancelPaused -> onCancelPaused(pendingRemoval.record.id, shouldDelete)
                            is RemovalTarget.DismissFailed -> onDismissFailed(pendingRemoval.record.id, shouldDelete)
                            is RemovalTarget.RemoveCompleted -> onRemoveCompleted(pendingRemoval.record.id, shouldDelete)
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = palette.danger, contentColor = Color.White),
                ) {
                    Text(confirmLabel)
                }
            },
            dismissButton = {
                TextButton(onClick = { removalTarget = null }) {
                    Text(if (isCompleted) "Keep" else "Keep Downloading")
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
                    if (record.currentFile.startsWith("Interrupted")) {
                        Text(
                            text = record.currentFile,
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.warning,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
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
private fun FailedTransferCard(
    record: TransferRecord,
    onRetry: () -> Unit,
    onDismiss: () -> Unit,
) {
    val palette = LocalMaritimePalette.current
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
                    Text(
                        text = record.errorMessage ?: "Transfer interrupted. Tap Retry to resume.",
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.danger,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                StatusPill(
                    text = "FAILED",
                    textColor = palette.danger,
                    backgroundColor = palette.dangerSoft,
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Button(
                    onClick = onRetry,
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
                        imageVector = Icons.Rounded.Refresh,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Retry", maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                OutlinedButton(
                    onClick = onDismiss,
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
                    Text("Remove", maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

@Composable
private fun CompletedTransferCard(
    record: TransferRecord,
    onVerify: () -> Unit,
    onRemove: () -> Unit,
) {
    val palette = LocalMaritimePalette.current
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
                    val sizePart =
                        if (record.downloadedBytes > 0L) {
                            "${Formatters.formatBytes(record.downloadedBytes)} · "
                        } else {
                            ""
                        }
                    Text(
                        text = "$sizePart${record.request.os.replaceFirstChar(Char::uppercase)} · ${record.request.branch}",
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.muted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = record.request.installDirectory,
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                        color = palette.muted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                StatusPill(
                    text = "READY",
                    textColor = palette.success,
                    backgroundColor = palette.successSoft,
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedButton(
                    onClick = onVerify,
                    modifier = Modifier.weight(1f).height(38.dp),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                    shape = RoundedCornerShape(8.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.VerifiedUser,
                        contentDescription = null,
                        modifier = Modifier.size(15.dp),
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Verify", maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                OutlinedButton(
                    onClick = onRemove,
                    modifier = Modifier.weight(1f).height(38.dp),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                    shape = RoundedCornerShape(8.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.DeleteOutline,
                        contentDescription = null,
                        modifier = Modifier.size(15.dp),
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Remove", maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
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
                    completed =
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
            onStartQueuedNow = {},
            onCancelActive = {},
            onCancelPaused = { _, _ -> },
            onRetryFailed = {},
            onDismissFailed = { _, _ -> },
            onRemoveQueued = {},
            onVerifyCompleted = {},
            onRemoveCompleted = { _, _ -> },
        )
    }
}
