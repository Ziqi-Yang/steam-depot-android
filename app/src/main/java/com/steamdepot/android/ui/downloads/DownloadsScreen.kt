package com.steamdepot.android.ui.downloads

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.DownloadDone
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.steamdepot.android.download.AppDownloadRequest
import com.steamdepot.android.download.DeletionRecord
import com.steamdepot.android.download.DeletionStatus
import com.steamdepot.android.download.DownloadQueueState
import com.steamdepot.android.download.TransferRecord
import com.steamdepot.android.download.TransferStatus
import com.steamdepot.android.download.VerificationOutcome
import com.steamdepot.android.download.VerificationProgress
import com.steamdepot.android.storage.StorageVolumeStats
import com.steamdepot.android.ui.components.AllFilesAccessDialog
import com.steamdepot.android.ui.components.ExpressiveSurfaceCard
import com.steamdepot.android.ui.components.GameCoverArtwork
import com.steamdepot.android.ui.components.SectionLabel
import com.steamdepot.android.ui.components.StatusPill
import com.steamdepot.android.ui.components.groupedCardShape
import com.steamdepot.android.ui.theme.DepotTheme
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
    activeSpeedHistory: List<Long>,
    storageRootPath: String,
    storageStats: StorageVolumeStats?,
    hasAllFilesAccess: Boolean,
    activeVerification: VerificationProgress? = null,
    verificationOutcome: VerificationOutcome? = null,
    resolveHeaderUrl: (Int) -> String = { appId ->
        "https://shared.fastly.steamstatic.com/store_item_assets/steam/apps/$appId/header.jpg"
    },
    onDismissVerificationOutcome: () -> Unit = {},
    onOpenGame: (Int) -> Unit,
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
    onCancelDeletion: (String) -> Unit = {},
    onResumeDeletion: (String) -> Unit = {},
    onRestoreInterruptedDeletion: (String) -> Unit = {},
) {
    val colors = MaterialTheme.colorScheme
    val semantic = DepotTheme.colors
    var removalTarget by remember { mutableStateOf<RemovalTarget?>(null) }
    var deleteFilesChecked by rememberSaveable { mutableStateOf(true) }
    var showPermissionGate by rememberSaveable { mutableStateOf(false) }
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(verificationOutcome?.id) {
        val outcome = verificationOutcome ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(
            message = outcome.message,
            withDismissAction = true,
            duration = SnackbarDuration.Long,
        )
        onDismissVerificationOutcome()
    }

    Scaffold(
        containerColor = colors.surface,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
    ) { innerPadding ->
        Column(
            modifier =
                Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .background(colors.surface)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            // Header + Storage Capacity card matching Paper Artboard 05
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "Downloads",
                        style = MaterialTheme.typography.headlineLarge,
                        color = colors.onSurface,
                    )
                    val (badgeText, badgeFg, badgeBg) =
                        when {
                            queueState.activeCount > 0 -> {
                                Triple("${queueState.activeCount} ACTIVE", colors.onPrimaryContainer, colors.primaryContainer)
                            }

                            queueState.activeDeletionsCount > 0 -> {
                                Triple("${queueState.activeDeletionsCount} DELETING", semantic.danger, semantic.dangerSoft)
                            }

                            activeVerification != null -> {
                                Triple("VERIFYING", colors.onPrimaryContainer, colors.primaryContainer)
                            }

                            queueState.pausedCount > 0 -> {
                                Triple("${queueState.pausedCount} PAUSED", semantic.warning, semantic.warningSoft)
                            }

                            queueState.interruptedDeletionsCount > 0 -> {
                                Triple("${queueState.interruptedDeletionsCount} PAUSED", semantic.warning, semantic.warningSoft)
                            }

                            queueState.failed.isNotEmpty() -> {
                                Triple("${queueState.failed.size} FAILED", semantic.danger, semantic.dangerSoft)
                            }

                            queueState.completed.isNotEmpty() -> {
                                Triple("${queueState.completed.size} READY", semantic.success, semantic.successSoft)
                            }

                            else -> {
                                Triple("IDLE", colors.onSurfaceVariant, colors.surfaceContainer)
                            }
                        }
                    StatusPill(
                        text = badgeText,
                        textColor = badgeFg,
                        backgroundColor = badgeBg,
                    )
                }

                ExpressiveSurfaceCard(
                    shape = RoundedCornerShape(18.dp),
                    onClick = if (!hasAllFilesAccess) onRequestAllFilesAccess else null,
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text =
                                    if (storageStats != null) {
                                        "${Formatters.formatBytes(storageStats.freeBytes)} free · Internal Storage"
                                    } else if (hasAllFilesAccess) {
                                        "Download Directory · Ready"
                                    } else {
                                        "All Files Access Required"
                                    },
                                style = MaterialTheme.typography.titleSmall,
                                color = colors.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f).padding(end = 8.dp),
                            )
                            StatusPill(
                                text = if (hasAllFilesAccess) "GRANTED" else "GRANT",
                                textColor = if (hasAllFilesAccess) semantic.success else semantic.warning,
                                backgroundColor = if (hasAllFilesAccess) semantic.successSoft else semantic.warningSoft,
                            )
                        }
                        if (storageStats != null) {
                            Box(
                                modifier =
                                    Modifier
                                        .fillMaxWidth()
                                        .height(5.dp)
                                        .clip(CircleShape)
                                        .background(colors.surfaceContainerHigh),
                            ) {
                                Box(
                                    modifier =
                                        Modifier
                                            .fillMaxWidth(storageStats.usedFraction)
                                            .height(5.dp)
                                            .clip(CircleShape)
                                            .background(
                                                if (storageStats.usedFraction > 0.9f) semantic.warning else colors.secondary,
                                            ),
                                )
                            }
                        }
                        Text(
                            text = storageRootPath,
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }

            val hasAnyTransfers =
                queueState.active != null ||
                    queueState.paused.isNotEmpty() ||
                    queueState.failed.isNotEmpty() ||
                    queueState.queued.isNotEmpty() ||
                    queueState.completed.isNotEmpty() ||
                    queueState.deletions.isNotEmpty()

            val active = queueState.active
            if (active != null) {
                ActiveTransferHeroCard(
                    record = active,
                    headerImageUrl = resolveHeaderUrl(active.request.appId),
                    speedHistory = activeSpeedHistory,
                    onOpenGame = { onOpenGame(active.request.appId) },
                    onPause = onPauseActive,
                    onCancel = {
                        deleteFilesChecked = true
                        removalTarget = RemovalTarget.CancelActive(active)
                    },
                )
            } else if (!hasAnyTransfers) {
                ExpressiveSurfaceCard(shape = RoundedCornerShape(22.dp)) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(22.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Box(
                            modifier =
                                Modifier
                                    .size(52.dp)
                                    .clip(RoundedCornerShape(16.dp))
                                    .background(colors.primaryContainer),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.DownloadDone,
                                contentDescription = null,
                                tint = colors.onPrimaryContainer,
                                modifier = Modifier.size(26.dp),
                            )
                        }
                        Text(
                            text = "No depot downloads yet",
                            style = MaterialTheme.typography.titleMedium,
                            color = colors.onSurface,
                        )
                        Text(
                            text = "Pick any owned game in Library to pull its PC game depot files directly into shared storage.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.onSurfaceVariant,
                        )
                    }
                }
            }

            val activeDeletions = queueState.deletions.filter { it.status == DeletionStatus.DELETING }
            val interruptedDeletions = queueState.deletions.filter { it.status == DeletionStatus.INTERRUPTED }

            if (activeDeletions.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SectionLabel("Deleting · ${activeDeletions.size}", modifier = Modifier.padding(horizontal = 4.dp))
                    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        activeDeletions.forEachIndexed { idx, deletion ->
                            ActiveDeletionCard(
                                record = deletion,
                                headerImageUrl = resolveHeaderUrl(deletion.request.appId),
                                shape = groupedCardShape(idx, activeDeletions.size),
                                onOpenGame = { onOpenGame(deletion.request.appId) },
                                onCancel = { onCancelDeletion(deletion.id) },
                            )
                        }
                    }
                }
            }

            if (interruptedDeletions.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SectionLabel(
                        "Interrupted Deletions · ${interruptedDeletions.size}",
                        modifier = Modifier.padding(horizontal = 4.dp),
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        interruptedDeletions.forEachIndexed { idx, deletion ->
                            InterruptedDeletionCard(
                                record = deletion,
                                headerImageUrl = resolveHeaderUrl(deletion.request.appId),
                                shape = groupedCardShape(idx, interruptedDeletions.size),
                                onOpenGame = { onOpenGame(deletion.request.appId) },
                                onRestore = {
                                    if (hasAllFilesAccess) {
                                        onRestoreInterruptedDeletion(deletion.id)
                                    } else {
                                        showPermissionGate = true
                                    }
                                },
                                onContinueDelete = { onResumeDeletion(deletion.id) },
                            )
                        }
                    }
                }
            }

            if (queueState.paused.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SectionLabel("Paused · ${queueState.paused.size}", modifier = Modifier.padding(horizontal = 4.dp))
                    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        queueState.paused.forEachIndexed { idx, pausedItem ->
                            PausedTransferCard(
                                record = pausedItem,
                                headerImageUrl = resolveHeaderUrl(pausedItem.request.appId),
                                shape = groupedCardShape(idx, queueState.paused.size),
                                onOpenGame = { onOpenGame(pausedItem.request.appId) },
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
            }

            if (queueState.failed.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SectionLabel("Needs Attention · ${queueState.failed.size}", modifier = Modifier.padding(horizontal = 4.dp))
                    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        queueState.failed.forEachIndexed { idx, failedItem ->
                            FailedTransferCard(
                                record = failedItem,
                                headerImageUrl = resolveHeaderUrl(failedItem.request.appId),
                                shape = groupedCardShape(idx, queueState.failed.size),
                                onOpenGame = { onOpenGame(failedItem.request.appId) },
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
            }

            if (queueState.queued.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SectionLabel("Queued · ${queueState.queued.size}", modifier = Modifier.padding(horizontal = 4.dp))
                    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        queueState.queued.forEachIndexed { idx, item ->
                            ExpressiveSurfaceCard(
                                shape = groupedCardShape(idx, queueState.queued.size),
                                onClick = { onOpenGame(item.request.appId) },
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    GameCoverArtwork(
                                        appId = item.request.appId,
                                        name = item.request.gameName,
                                        primaryUrl = resolveHeaderUrl(item.request.appId),
                                        fallbackUrl =
                                            "https://shared.fastly.steamstatic.com/store_item_assets/steam/apps/" +
                                                "${item.request.appId}/header.jpg",
                                        modifier = Modifier.width(78.dp).height(36.dp).clip(RoundedCornerShape(9.dp)),
                                        monogramFontSizeSp = 10,
                                    )
                                    Column(
                                        modifier = Modifier.weight(1f),
                                        verticalArrangement = Arrangement.spacedBy(2.dp),
                                    ) {
                                        Text(
                                            text = item.request.gameName,
                                            style = MaterialTheme.typography.titleSmall,
                                            color = colors.onSurface,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        Text(
                                            text = "${item.request.os.replaceFirstChar(
                                                Char::uppercase,
                                            )} · ${item.request.branch} · App ${item.request.appId}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = colors.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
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
                                    Box(
                                        modifier =
                                            Modifier
                                                .size(32.dp)
                                                .clip(CircleShape)
                                                .background(colors.surfaceContainer)
                                                .clickable { onRemoveQueued(item.id) },
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.Close,
                                            contentDescription = "Remove from queue",
                                            tint = colors.onSurfaceVariant,
                                            modifier = Modifier.size(16.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            if (queueState.completed.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SectionLabel("Downloaded · ${queueState.completed.size}", modifier = Modifier.padding(horizontal = 4.dp))
                    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        queueState.completed.forEachIndexed { idx, doneItem ->
                            val itemVerification =
                                activeVerification?.takeIf { it.recordId == doneItem.id }
                            CompletedTransferCard(
                                record = doneItem,
                                headerImageUrl = resolveHeaderUrl(doneItem.request.appId),
                                verification = itemVerification,
                                isAnyVerificationRunning = activeVerification != null,
                                shape = groupedCardShape(idx, queueState.completed.size),
                                onOpenGame = { onOpenGame(doneItem.request.appId) },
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
                        color = colors.onSurfaceVariant,
                    )
                    Row(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(colors.surfaceContainer)
                                .clickable { deleteFilesChecked = !deleteFilesChecked }
                                .padding(horizontal = 8.dp, vertical = 8.dp),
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
                                color = colors.onSurface,
                            )
                            Text(
                                text = targetRecord.request.installDirectory,
                                style = MaterialTheme.typography.labelSmall,
                                color = colors.onSurfaceVariant,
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
                    shape = CircleShape,
                    colors = ButtonDefaults.buttonColors(containerColor = semantic.danger, contentColor = Color.White),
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
    headerImageUrl: String,
    speedHistory: List<Long>,
    onOpenGame: () -> Unit,
    onPause: () -> Unit,
    onCancel: () -> Unit,
) {
    val semantic = DepotTheme.colors
    val percent = (record.progressFraction * 100).toInt().coerceIn(0, 100)
    val animatedProgress by animateFloatAsState(
        targetValue = record.progressFraction.coerceIn(0f, 1f),
        animationSpec = tween(durationMillis = 250),
        label = "heroProgress",
    )
    val remainingBytes = (record.totalBytes - record.downloadedBytes).coerceAtLeast(0L)
    val eta = Formatters.formatEta(remainingBytes, record.bytesPerSecond)
    val totalStr = if (record.totalBytes > 0L) Formatters.formatBytes(record.totalBytes) else "—"

    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(24.dp))
                .background(semantic.heroCardBg)
                .border(1.dp, semantic.heroCardBorder, RoundedCornerShape(24.dp))
                .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().clickable(onClick = onOpenGame),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            GameCoverArtwork(
                appId = record.request.appId,
                name = record.request.gameName,
                primaryUrl = headerImageUrl,
                fallbackUrl =
                    "https://shared.fastly.steamstatic.com/store_item_assets/steam/apps/${record.request.appId}/header.jpg",
                modifier = Modifier.width(82.dp).height(38.dp).clip(RoundedCornerShape(9.dp)),
                monogramFontSizeSp = 11,
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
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
                    color = semantic.heroCardSubtle,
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
                color = semantic.heroCardAccent,
            )
        }

        // Live throughput sparkline panel matching Paper Artboard 05
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(Color(0xFF101B29))
                    .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text =
                        when {
                            record.bytesPerSecond > 0L -> Formatters.formatSpeed(record.bytesPerSecond)
                            record.status == TransferStatus.VALIDATING -> "Validating..."
                            record.status == TransferStatus.PREPARING -> "Connecting..."
                            else -> "0 B/s"
                        },
                    style = MaterialTheme.typography.titleSmall.copy(fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold),
                    color = semantic.heroCardAccent,
                )
                val rightTelemetry =
                    buildList {
                        if (eta.isNotBlank()) add("$eta left")
                        add("${Formatters.formatBytes(record.downloadedBytes)} / $totalStr")
                    }.joinToString(" · ")
                Text(
                    text = rightTelemetry,
                    style = MaterialTheme.typography.labelSmall,
                    color = Color(0xFF95A7BC),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            ThroughputSparkline(
                samples = speedHistory,
                lineColor = semantic.heroCardAccent,
                modifier = Modifier.fillMaxWidth().height(34.dp),
            )
        }

        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (
                (record.status == TransferStatus.PREPARING || record.status == TransferStatus.VALIDATING) &&
                record.progressFraction <= 0f
            ) {
                LinearProgressIndicator(
                    modifier = Modifier.fillMaxWidth().height(6.dp).clip(CircleShape),
                    color = semantic.heroCardAccent,
                    trackColor = semantic.heroCardTrack,
                )
            } else {
                LinearProgressIndicator(
                    progress = { animatedProgress },
                    modifier = Modifier.fillMaxWidth().height(6.dp).clip(CircleShape),
                    color = semantic.heroCardAccent,
                    trackColor = semantic.heroCardTrack,
                )
            }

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
                    color = semantic.heroCardSubtle,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier =
                    Modifier
                        .weight(1f)
                        .height(42.dp)
                        .clip(CircleShape)
                        .background(Color(0xFF0F3A66))
                        .clickable(onClick = onPause),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
            ) {
                Icon(
                    imageVector = Icons.Rounded.Pause,
                    contentDescription = null,
                    tint = Color(0xFFD6EBFF),
                    modifier = Modifier.size(16.dp),
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = "Pause",
                    style = MaterialTheme.typography.labelLarge,
                    color = Color(0xFFD6EBFF),
                )
            }
            Row(
                modifier =
                    Modifier
                        .weight(1f)
                        .height(42.dp)
                        .clip(CircleShape)
                        .background(Color(0xFF233040))
                        .clickable(onClick = onCancel),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
            ) {
                Icon(
                    imageVector = Icons.Rounded.Close,
                    contentDescription = null,
                    tint = Color(0xFFE8F0F8),
                    modifier = Modifier.size(16.dp),
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = "Cancel",
                    style = MaterialTheme.typography.labelLarge,
                    color = Color(0xFFE8F0F8),
                )
            }
        }
    }
}

@Composable
private fun ThroughputSparkline(
    samples: List<Long>,
    lineColor: Color,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        if (w <= 0f || h <= 0f) return@Canvas

        if (samples.size < 2) {
            val midY = h * 0.72f
            drawLine(
                color = lineColor.copy(alpha = 0.35f),
                start =
                    androidx.compose.ui.geometry
                        .Offset(0f, midY),
                end =
                    androidx.compose.ui.geometry
                        .Offset(w, midY),
                strokeWidth = 2.dp.toPx(),
                cap = StrokeCap.Round,
            )
            return@Canvas
        }

        val maxVal = samples.maxOrNull()?.coerceAtLeast(1L) ?: 1L
        val topPad = 4.dp.toPx()
        val bottomPad = 2.dp.toPx()
        val usableH = (h - topPad - bottomPad).coerceAtLeast(1f)
        val stepX = w / (samples.size - 1).coerceAtLeast(1)

        val linePath = Path()
        val fillPath = Path()
        samples.forEachIndexed { idx, value ->
            val x = idx * stepX
            val normalized = (value.toFloat() / maxVal.toFloat()).coerceIn(0f, 1f)
            val y = topPad + usableH * (1f - normalized)
            if (idx == 0) {
                linePath.moveTo(x, y)
                fillPath.moveTo(x, h)
                fillPath.lineTo(x, y)
            } else {
                linePath.lineTo(x, y)
                fillPath.lineTo(x, y)
            }
        }
        fillPath.lineTo(w, h)
        fillPath.close()

        drawPath(
            path = fillPath,
            brush =
                Brush.verticalGradient(
                    colors = listOf(lineColor.copy(alpha = 0.25f), Color.Transparent),
                ),
        )
        drawPath(
            path = linePath,
            color = lineColor,
            style =
                Stroke(
                    width = 2.dp.toPx(),
                    cap = StrokeCap.Round,
                    join = StrokeJoin.Round,
                ),
        )
    }
}

@Composable
private fun ActiveDeletionCard(
    record: DeletionRecord,
    headerImageUrl: String,
    shape: RoundedCornerShape,
    onOpenGame: () -> Unit,
    onCancel: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val semantic = DepotTheme.colors
    val percent = (record.progressFraction * 100f).toInt().coerceIn(0, 100)
    val animatedProgress by animateFloatAsState(
        targetValue = record.progressFraction.coerceIn(0f, 1f),
        animationSpec = tween(durationMillis = 180),
        label = "deleteProgress",
    )

    ExpressiveSurfaceCard(shape = shape, onClick = onOpenGame) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                GameCoverArtwork(
                    appId = record.request.appId,
                    name = record.request.gameName,
                    primaryUrl = headerImageUrl,
                    fallbackUrl =
                        "https://shared.fastly.steamstatic.com/store_item_assets/steam/apps/${record.request.appId}/header.jpg",
                    modifier = Modifier.width(78.dp).height(36.dp).clip(RoundedCornerShape(9.dp)),
                    monogramFontSizeSp = 10,
                )
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = record.request.gameName,
                        style = MaterialTheme.typography.titleSmall,
                        color = colors.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val filesSummary =
                        if (record.totalFiles > 0) {
                            "${record.deletedFiles} / ${record.totalFiles} files removed"
                        } else if (record.deletedFiles > 0) {
                            "${record.deletedFiles} files removed"
                        } else {
                            "Preparing deletion..."
                        }
                    Text(
                        text = filesSummary,
                        style = MaterialTheme.typography.labelSmall,
                        color = semantic.danger,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (record.currentPath.isNotBlank()) {
                        Text(
                            text = record.currentPath,
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                            color = colors.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                StatusPill(
                    text = if (record.totalFiles > 0) "$percent%" else "DEL",
                    textColor = semantic.danger,
                    backgroundColor = semantic.dangerSoft,
                )
            }

            if (record.totalFiles <= 0) {
                LinearProgressIndicator(
                    modifier = Modifier.fillMaxWidth().height(4.dp).clip(CircleShape),
                    color = semantic.danger,
                    trackColor = colors.surfaceContainerHigh,
                )
            } else {
                LinearProgressIndicator(
                    progress = { animatedProgress },
                    modifier = Modifier.fillMaxWidth().height(4.dp).clip(CircleShape),
                    color = semantic.danger,
                    trackColor = colors.surfaceContainerHigh,
                )
            }

            FilledTonalButton(
                onClick = onCancel,
                modifier = Modifier.fillMaxWidth().height(38.dp),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                shape = CircleShape,
            ) {
                Icon(
                    imageVector = Icons.Rounded.Close,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text("Cancel Deletion", maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun InterruptedDeletionCard(
    record: DeletionRecord,
    headerImageUrl: String,
    shape: RoundedCornerShape,
    onOpenGame: () -> Unit,
    onRestore: () -> Unit,
    onContinueDelete: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val semantic = DepotTheme.colors
    val percent = (record.progressFraction * 100f).toInt().coerceIn(0, 100)

    ExpressiveSurfaceCard(shape = shape, onClick = onOpenGame) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                GameCoverArtwork(
                    appId = record.request.appId,
                    name = record.request.gameName,
                    primaryUrl = headerImageUrl,
                    fallbackUrl =
                        "https://shared.fastly.steamstatic.com/store_item_assets/steam/apps/${record.request.appId}/header.jpg",
                    modifier = Modifier.width(78.dp).height(36.dp).clip(RoundedCornerShape(9.dp)),
                    monogramFontSizeSp = 10,
                )
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = record.request.gameName,
                        style = MaterialTheme.typography.titleSmall,
                        color = colors.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val summary =
                        if (record.totalFiles > 0) {
                            "${record.deletedFiles} / ${record.totalFiles} files removed · Surviving files kept"
                        } else if (record.deletedFiles > 0) {
                            "${record.deletedFiles} files removed · Surviving files kept"
                        } else {
                            "Deletion interrupted · Partial files remain on disk"
                        }
                    Text(
                        text = summary,
                        style = MaterialTheme.typography.labelSmall,
                        color = semantic.warning,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                StatusPill(
                    text = if (record.totalFiles > 0) "$percent%" else "PAUSED",
                    textColor = semantic.warning,
                    backgroundColor = semantic.warningSoft,
                )
            }

            if (record.totalFiles > 0) {
                LinearProgressIndicator(
                    progress = { record.progressFraction.coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth().height(4.dp).clip(CircleShape),
                    color = semantic.warning,
                    trackColor = colors.surfaceContainerHigh,
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Button(
                    onClick = onRestore,
                    modifier = Modifier.weight(1f).height(38.dp),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                    shape = CircleShape,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Download,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Re-download", maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                FilledTonalButton(
                    onClick = onContinueDelete,
                    modifier = Modifier.weight(1f).height(38.dp),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                    shape = CircleShape,
                    colors =
                        ButtonDefaults.filledTonalButtonColors(
                            containerColor = semantic.dangerSoft,
                            contentColor = semantic.danger,
                        ),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.DeleteOutline,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Continue Delete", maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

@Composable
private fun PausedTransferCard(
    record: TransferRecord,
    headerImageUrl: String,
    shape: RoundedCornerShape,
    onOpenGame: () -> Unit,
    onResume: () -> Unit,
    onCancel: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val semantic = DepotTheme.colors
    val percent = (record.progressFraction * 100).toInt().coerceIn(0, 100)

    ExpressiveSurfaceCard(shape = shape, onClick = onOpenGame) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                GameCoverArtwork(
                    appId = record.request.appId,
                    name = record.request.gameName,
                    primaryUrl = headerImageUrl,
                    fallbackUrl =
                        "https://shared.fastly.steamstatic.com/store_item_assets/steam/apps/${record.request.appId}/header.jpg",
                    modifier = Modifier.width(78.dp).height(36.dp).clip(RoundedCornerShape(9.dp)),
                    monogramFontSizeSp = 10,
                )
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = record.request.gameName,
                        style = MaterialTheme.typography.titleSmall,
                        color = colors.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val totalStr = if (record.totalBytes > 0L) Formatters.formatBytes(record.totalBytes) else "—"
                    Text(
                        text =
                            "${Formatters.formatBytes(record.downloadedBytes)} / $totalStr · " +
                                "${record.request.os.replaceFirstChar(Char::uppercase)} · ${record.request.branch}",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (record.currentFile.startsWith("Interrupted")) {
                        Text(
                            text = record.currentFile,
                            style = MaterialTheme.typography.labelSmall,
                            color = semantic.warning,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                StatusPill(
                    text = "$percent%",
                    textColor = semantic.warning,
                    backgroundColor = semantic.warningSoft,
                )
            }

            LinearProgressIndicator(
                progress = { record.progressFraction.coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth().height(4.dp).clip(CircleShape),
                color = semantic.warning,
                trackColor = colors.surfaceContainerHigh,
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Button(
                    onClick = onResume,
                    modifier = Modifier.weight(1f).height(38.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                    shape = CircleShape,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.PlayArrow,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Resume", maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Box(
                    modifier =
                        Modifier
                            .size(width = 44.dp, height = 38.dp)
                            .clip(CircleShape)
                            .background(colors.surfaceContainer)
                            .clickable(onClick = onCancel),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "Cancel paused download",
                        tint = colors.onSurfaceVariant,
                        modifier = Modifier.size(17.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun FailedTransferCard(
    record: TransferRecord,
    headerImageUrl: String,
    shape: RoundedCornerShape,
    onOpenGame: () -> Unit,
    onRetry: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val semantic = DepotTheme.colors
    ExpressiveSurfaceCard(shape = shape, onClick = onOpenGame) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                GameCoverArtwork(
                    appId = record.request.appId,
                    name = record.request.gameName,
                    primaryUrl = headerImageUrl,
                    fallbackUrl =
                        "https://shared.fastly.steamstatic.com/store_item_assets/steam/apps/${record.request.appId}/header.jpg",
                    modifier = Modifier.width(78.dp).height(36.dp).clip(RoundedCornerShape(9.dp)),
                    monogramFontSizeSp = 10,
                )
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = record.request.gameName,
                        style = MaterialTheme.typography.titleSmall,
                        color = colors.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = record.errorMessage ?: "Transfer interrupted. Tap Retry to resume.",
                        style = MaterialTheme.typography.labelSmall,
                        color = semantic.danger,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                StatusPill(
                    text = "FAILED",
                    textColor = semantic.danger,
                    backgroundColor = semantic.dangerSoft,
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Button(
                    onClick = onRetry,
                    modifier = Modifier.weight(1f).height(38.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                    shape = CircleShape,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Refresh,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Retry", maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Box(
                    modifier =
                        Modifier
                            .size(width = 44.dp, height = 38.dp)
                            .clip(CircleShape)
                            .background(colors.surfaceContainer)
                            .clickable(onClick = onDismiss),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "Dismiss failed transfer",
                        tint = colors.onSurfaceVariant,
                        modifier = Modifier.size(17.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun CompletedTransferCard(
    record: TransferRecord,
    headerImageUrl: String,
    verification: VerificationProgress?,
    isAnyVerificationRunning: Boolean,
    shape: RoundedCornerShape,
    onOpenGame: () -> Unit,
    onVerify: () -> Unit,
    onRemove: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val semantic = DepotTheme.colors
    val isVerifying = verification != null
    val verifyPercent = ((verification?.fraction ?: 0f) * 100f).toInt().coerceIn(0, 100)
    val animatedVerifyProgress by animateFloatAsState(
        targetValue = (verification?.fraction ?: 0f).coerceIn(0f, 1f),
        animationSpec = tween(durationMillis = 180),
        label = "verifyProgress",
    )

    ExpressiveSurfaceCard(shape = shape, onClick = onOpenGame) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                GameCoverArtwork(
                    appId = record.request.appId,
                    name = record.request.gameName,
                    primaryUrl = headerImageUrl,
                    fallbackUrl =
                        "https://shared.fastly.steamstatic.com/store_item_assets/steam/apps/${record.request.appId}/header.jpg",
                    modifier = Modifier.width(78.dp).height(36.dp).clip(RoundedCornerShape(9.dp)),
                    monogramFontSizeSp = 10,
                )
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = record.request.gameName,
                        style = MaterialTheme.typography.titleSmall,
                        color = colors.onSurface,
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
                        color = colors.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (isVerifying) {
                        val fileHint =
                            verification
                                ?.currentFile
                                ?.takeIf { it.isNotBlank() }
                                ?.let { "Verifying: $it" }
                                ?: "Verifying depot files..."
                        Text(
                            text = fileHint,
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.primary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    } else {
                        Text(
                            text = record.request.installDirectory,
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                            color = colors.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                if (isVerifying) {
                    StatusPill(
                        text = if (verifyPercent > 0) "$verifyPercent%" else "CHK",
                        textColor = colors.onPrimaryContainer,
                        backgroundColor = colors.primaryContainer,
                    )
                } else {
                    StatusPill(
                        text = "READY",
                        textColor = semantic.success,
                        backgroundColor = semantic.successSoft,
                    )
                }
            }

            if (isVerifying) {
                if ((verification?.fraction ?: 0f) <= 0f) {
                    LinearProgressIndicator(
                        modifier = Modifier.fillMaxWidth().height(4.dp).clip(CircleShape),
                        color = colors.primary,
                        trackColor = colors.surfaceContainerHigh,
                    )
                } else {
                    LinearProgressIndicator(
                        progress = { animatedVerifyProgress },
                        modifier = Modifier.fillMaxWidth().height(4.dp).clip(CircleShape),
                        color = colors.primary,
                        trackColor = colors.surfaceContainerHigh,
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilledTonalButton(
                    onClick = onVerify,
                    enabled = !isAnyVerificationRunning,
                    modifier = Modifier.weight(1f).height(36.dp),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                    shape = CircleShape,
                ) {
                    if (isVerifying) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(14.dp),
                            strokeWidth = 2.dp,
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Verifying...", maxLines = 1, overflow = TextOverflow.Ellipsis)
                    } else {
                        Icon(
                            imageVector = Icons.Rounded.VerifiedUser,
                            contentDescription = null,
                            modifier = Modifier.size(15.dp),
                        )
                        Spacer(modifier = Modifier.width(5.dp))
                        Text("Verify", maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                FilledTonalButton(
                    onClick = onRemove,
                    enabled = !isVerifying,
                    modifier = Modifier.weight(1f).height(36.dp),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                    shape = CircleShape,
                    colors =
                        ButtonDefaults.filledTonalButtonColors(
                            containerColor = colors.surfaceContainer,
                            contentColor = colors.onSurfaceVariant,
                        ),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.DeleteOutline,
                        contentDescription = null,
                        modifier = Modifier.size(15.dp),
                    )
                    Spacer(modifier = Modifier.width(5.dp))
                    Text("Remove", maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

@Preview(showBackground = true)
@Composable
fun DownloadsScreenDarkPreview() {
    SteamDepotTheme(darkTheme = true) {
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
                            activeHost = "Shanghai",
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
            activeSpeedHistory = listOf(5_000_000L, 9_000_000L, 12_000_000L, 16_000_000L, 18_400_000L, 17_800_000L, 19_200_000L),
            storageRootPath = "/storage/emulated/0/Download/SteamDepot",
            storageStats = StorageVolumeStats(freeBytes = 48_200_000_000L, totalBytes = 128_000_000_000L),
            hasAllFilesAccess = true,
            onOpenGame = {},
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
