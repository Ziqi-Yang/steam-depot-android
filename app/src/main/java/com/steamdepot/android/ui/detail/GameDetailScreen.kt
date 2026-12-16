package com.steamdepot.android.ui.detail

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.CloudUpload
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.steamdepot.android.cloud.CloudDiffCalculator
import com.steamdepot.android.cloud.CloudSyncEntry
import com.steamdepot.android.cloud.CloudUploadCandidate
import com.steamdepot.android.cloud.SaveSnapshot
import com.steamdepot.android.cloud.SaveSyncState
import com.steamdepot.android.download.DeletionRecord
import com.steamdepot.android.download.InstalledGameCopy
import com.steamdepot.android.download.InstalledGameInspector
import com.steamdepot.android.download.SelectionInstallState
import com.steamdepot.android.download.TransferRecord
import com.steamdepot.android.download.TransferStatus
import com.steamdepot.android.library.BranchInfo
import com.steamdepot.android.library.GameDetails
import com.steamdepot.android.ui.components.AllFilesAccessDialog
import com.steamdepot.android.ui.components.DetailSectionSkeleton
import com.steamdepot.android.ui.components.DirectoryPickerSheet
import com.steamdepot.android.ui.components.ExpressiveSegmentedPills
import com.steamdepot.android.ui.components.ExpressiveSurfaceCard
import com.steamdepot.android.ui.components.GameCoverArtwork
import com.steamdepot.android.ui.components.SectionLabel
import com.steamdepot.android.ui.components.SegmentedTabItem
import com.steamdepot.android.ui.components.StatusPill
import com.steamdepot.android.ui.components.expressiveCardColor
import com.steamdepot.android.ui.components.groupedCardShape
import com.steamdepot.android.ui.theme.DepotTheme
import com.steamdepot.android.util.Formatters
import java.io.File

private data class PendingGameDeleteTarget(
    val title: String,
    val installDirectory: String,
    val sizeBytes: Long,
    val isPartialTransfer: Boolean,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GameDetailScreen(
    state: GameDetailUiState,
    isHeroExpanded: Boolean,
    hasAllFilesAccess: Boolean,
    defaultDownloadRootPath: String,
    externalStorageRootPath: String,
    listSubdirectories: (File) -> List<File>,
    onRequestAllFilesAccess: () -> Unit,
    onBack: () -> Unit,
    onSetHeroExpanded: (Boolean) -> Unit,
    onForceRefresh: () -> Unit,
    onSelectOs: (String) -> Unit,
    onSelectBranch: (String) -> Unit,
    onBranchPasswordChange: (String) -> Unit,
    onToggleDepot: (Int) -> Unit,
    onSelectAllDepots: () -> Unit,
    onClearDepots: () -> Unit,
    onTogglePinManifest: () -> Unit,
    onSetPinnedManifest: (Int, String) -> Unit,
    onToggleVerify: (Boolean) -> Unit,
    onChangeInstallDirectory: (String) -> Unit,
    onResetInstallDirectory: () -> Unit,
    onStartDownload: () -> Unit,
    onOpenDownloads: () -> Unit,
    onVerifyInstallation: (InstalledGameCopy) -> Unit,
    onDeleteInstallation: (String) -> Unit,
    onCancelDeletion: (String) -> Unit,
    onResumeDeletion: (String) -> Unit,
    onRestoreInterruptedDeletion: (String) -> Unit,
    onPauseActive: () -> Unit,
    onResumePaused: (String) -> Unit,
    onRetryFailed: (String) -> Unit,
    onRemoveQueued: (String) -> Unit,
    onBindSaveTreeUri: (android.net.Uri) -> Unit,
    onResetSaveFolder: () -> Unit,
    onPullCloudSaves: () -> Unit,
    onPullSingleCloudSave: (CloudSyncEntry) -> Unit,
    onRequestPushReview: () -> Unit,
    onConfirmPush: () -> Unit,
    onDismissPush: () -> Unit,
    onDeleteLocalSaves: (relativePaths: List<String>, createBackup: Boolean) -> Unit,
    onRestoreSnapshot: (SaveSnapshot) -> Unit,
    onDeleteSnapshot: (SaveSnapshot) -> Unit,
    onRefreshCloud: () -> Unit,
    onDismissMessage: () -> Unit,
    onDarkStatusBarOverride: (Boolean) -> Unit = {},
    onArtworkMissing: (Int) -> Unit = {},
) {
    val colors = MaterialTheme.colorScheme
    val semantic = DepotTheme.colors
    var activeTab by rememberSaveable { mutableIntStateOf(0) }
    var showPermissionGate by rememberSaveable { mutableStateOf(false) }
    var showInstallDirPicker by rememberSaveable { mutableStateOf(false) }
    var showBranchSheet by rememberSaveable { mutableStateOf(false) }
    var pendingDeleteEntries by remember { mutableStateOf<List<CloudSyncEntry>?>(null) }
    var pendingOverwriteCloudEntry by remember { mutableStateOf<CloudSyncEntry?>(null) }
    var pendingDeleteGame by remember { mutableStateOf<PendingGameDeleteTarget?>(null) }

    val snackbarHostState = remember { SnackbarHostState() }
    val depotsScrollState = rememberScrollState()

    DisposableEffect(isHeroExpanded) {
        onDarkStatusBarOverride(isHeroExpanded)
        onDispose {
            onDarkStatusBarOverride(false)
        }
    }

    val folderPicker =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
            if (uri != null) onBindSaveTreeUri(uri)
        }

    LaunchedEffect(state.statusMessage, state.errorMessage) {
        val message = state.errorMessage ?: state.statusMessage
        if (message != null) {
            snackbarHostState.showSnackbar(message)
            onDismissMessage()
        }
    }

    val details = state.details
    val summary = state.summary
    val displayTitle = details?.name ?: summary?.name ?: "App ${state.appId}"
    val displayDeveloper = details?.developer?.takeIf { it.isNotBlank() } ?: summary?.developer.orEmpty()
    val displayBuildId = details?.latestBuildId?.takeIf { it > 0L } ?: summary?.latestBuildId ?: 0L
    val hasCloud = details?.hasCloudSaves ?: summary?.hasCloudSaves ?: false
    val playtimeStr = Formatters.formatPlaytime(summary?.playtimeMinutes ?: 0)
    val heroBannerUrl =
        details?.heroAssetPath?.let { details.heroBannerUrl }
            ?: summary?.heroAssetPath?.let { summary.heroBannerUrl }
            ?: details?.heroBannerUrl
            ?: summary?.heroBannerUrl
            ?: "https://shared.fastly.steamstatic.com/store_item_assets/steam/apps/${state.appId}/library_hero.jpg"
    val headerImageUrl =
        details?.headerAssetPath?.let { details.headerImageUrl }
            ?: summary?.headerAssetPath?.let { summary.headerImageUrl }
            ?: details?.headerImageUrl
            ?: summary?.headerImageUrl
            ?: "https://shared.fastly.steamstatic.com/store_item_assets/steam/apps/${state.appId}/header.jpg"

    val availablePlatforms = details?.availablePlatforms.orEmpty()
    val selectedDepots =
        details
            ?.depots
            ?.filter { it.depotId in state.selectedDepotIds }
            .orEmpty()
    val estimatedSizeBytes = selectedDepots.sumOf { it.sizeForBranch(state.selectedBranch) }
    val pullCount = CloudDiffCalculator.buildPullPlan(state.cloudEntries).size
    val pushCount = CloudDiffCalculator.buildPushPlan(state.cloudEntries).size
    val hasDownloadableDepots = details != null && availablePlatforms.isNotEmpty() && state.selectedDepotIds.isNotEmpty()

    val selectionInstallState =
        remember(
            state.selectedOs,
            state.selectedBranch,
            state.selectedDepotIds,
            state.installDirectory,
            state.defaultInstallDirectory,
            details,
            state.installedCopies,
        ) {
            InstalledGameInspector.evaluateSelectionStatus(
                selectedOs = state.selectedOs,
                selectedBranch = state.selectedBranch,
                selectedDepotIds = state.selectedDepotIds,
                installDirectory = state.installDirectory,
                defaultInstallDirectory = state.defaultInstallDirectory,
                details = details,
                installedCopies = state.installedCopies,
            )
        }
    val currentNormDir = InstalledGameInspector.normalizePath(state.installDirectory)
    val matchingActive =
        state.activeTransfer?.takeIf {
            InstalledGameInspector.normalizePath(it.request.installDirectory) == currentNormDir
        } ?: state.activeTransfer
    val matchingPaused =
        state.pausedTransfer?.takeIf {
            InstalledGameInspector.normalizePath(it.request.installDirectory) == currentNormDir
        }
    val matchingQueued =
        state.queuedTransfer?.takeIf {
            InstalledGameInspector.normalizePath(it.request.installDirectory) == currentNormDir
        }
    val matchingFailed =
        state.failedTransfer?.takeIf {
            InstalledGameInspector.normalizePath(it.request.installDirectory) == currentNormDir
        }
    val matchingActiveDeletion =
        state.activeDeletion?.takeIf {
            InstalledGameInspector.normalizePath(it.request.installDirectory) == currentNormDir
        } ?: state.activeDeletion
    val matchingInterruptedDeletion =
        state.interruptedDeletion?.takeIf {
            InstalledGameInspector.normalizePath(it.request.installDirectory) == currentNormDir
        } ?: state.interruptedDeletion

    Scaffold(
        containerColor = colors.surface,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        bottomBar = {
            when (activeTab) {
                0 -> {
                    DepotsBottomBar(
                        state = state,
                        availablePlatforms = availablePlatforms,
                        estimatedSizeBytes = estimatedSizeBytes,
                        hasDownloadableDepots = hasDownloadableDepots,
                        hasAllFilesAccess = hasAllFilesAccess,
                        selectionInstallState = selectionInstallState,
                        matchingActive = matchingActive,
                        matchingPaused = matchingPaused,
                        matchingQueued = matchingQueued,
                        matchingFailed = matchingFailed,
                        matchingActiveDeletion = matchingActiveDeletion,
                        matchingInterruptedDeletion = matchingInterruptedDeletion,
                        onRequirePermission = { showPermissionGate = true },
                        onStartDownload = onStartDownload,
                        onOpenDownloads = onOpenDownloads,
                        onForceRefresh = onForceRefresh,
                        onVerifyInstallation = onVerifyInstallation,
                        onRequestDeleteGame = { dir, size, isPartial ->
                            pendingDeleteGame =
                                PendingGameDeleteTarget(
                                    title = displayTitle,
                                    installDirectory = dir,
                                    sizeBytes = size,
                                    isPartialTransfer = isPartial,
                                )
                        },
                        onCancelDeletion = onCancelDeletion,
                        onResumeDeletion = onResumeDeletion,
                        onRestoreInterruptedDeletion = onRestoreInterruptedDeletion,
                        onPauseActive = onPauseActive,
                        onResumePaused = onResumePaused,
                        onRetryFailed = onRetryFailed,
                        onRemoveQueued = onRemoveQueued,
                    )
                }

                1 -> {
                    val pullEnabled = state.cloudOperationLabel == null && pullCount > 0
                    val pushEnabled = state.cloudOperationLabel == null && pushCount > 0
                    Column(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .background(expressiveCardColor())
                                .navigationBarsPadding(),
                    ) {
                        HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.7f))
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Button(
                                    onClick = onPullCloudSaves,
                                    enabled = pullEnabled,
                                    modifier = Modifier.weight(1f).height(48.dp),
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                                    shape = CircleShape,
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.CloudDownload,
                                        contentDescription = null,
                                        modifier = Modifier.size(17.dp),
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = if (pullCount > 0) "Pull ($pullCount)" else "Up to Date",
                                        maxLines = 1,
                                        softWrap = false,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                FilledTonalButton(
                                    onClick = onRequestPushReview,
                                    enabled = pushEnabled,
                                    modifier = Modifier.weight(1f).height(48.dp),
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                                    shape = CircleShape,
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.CloudUpload,
                                        contentDescription = null,
                                        modifier = Modifier.size(17.dp),
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = if (pushCount > 0) "Push ($pushCount)" else "Up to Date",
                                        maxLines = 1,
                                        softWrap = false,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                            Text(
                                text =
                                    if (state.autoSnapshotEnabled) {
                                        "Auto-zip snapshot saved before any overwrite"
                                    } else {
                                        "Auto-snapshot disabled in Settings"
                                    },
                                style = MaterialTheme.typography.labelSmall,
                                color = if (state.autoSnapshotEnabled) semantic.success else semantic.warning,
                                textAlign = TextAlign.Center,
                            )
                        }
                    }
                }

                else -> {
                    Spacer(modifier = Modifier.navigationBarsPadding())
                }
            }
        },
    ) { innerPadding ->
        Column(
            modifier =
                Modifier
                    .fillMaxSize()
                    .padding(bottom = innerPadding.calculateBottomPadding())
                    .background(colors.surface),
        ) {
            val cloudTotalBytes = state.cloudEntries.sumOf { it.cloudFile?.sizeBytes ?: 0L }
            val cloudFileCount = state.cloudEntries.size
            val cloudFileWord = if (cloudFileCount == 1) "file" else "files"
            val snapshotCount = state.snapshots.size
            val backupWord = if (snapshotCount == 1) "backup" else "backups"
            val heroSubtitle =
                when (activeTab) {
                    1 -> {
                        "$cloudFileCount cloud $cloudFileWord · ${Formatters.formatBytes(cloudTotalBytes)}"
                    }

                    2 -> {
                        "$snapshotCount local $backupWord"
                    }

                    else -> {
                        buildList {
                            if (displayDeveloper.isNotBlank()) add(displayDeveloper)
                            if (displayBuildId > 0L) add("Build $displayBuildId")
                            if (playtimeStr.isNotBlank()) add(playtimeStr)
                        }.joinToString(" · ").ifBlank { "Steam Depot Metadata" }
                    }
                }
            val compactSubtitle =
                when (activeTab) {
                    1 -> {
                        "${state.appId} · $cloudFileCount $cloudFileWord · ${Formatters.formatBytes(cloudTotalBytes)}"
                    }

                    2 -> {
                        "${state.appId} · $snapshotCount $backupWord"
                    }

                    else -> {
                        buildList {
                            add("APP ${state.appId}")
                            if (displayDeveloper.isNotBlank()) {
                                add(displayDeveloper)
                            } else if (displayBuildId > 0L) {
                                add("Build $displayBuildId")
                            }
                        }.joinToString(" · ")
                    }
                }
            val headerRefreshing = if (activeTab == 1) state.isLoadingCloud else state.isRefreshingDetails
            val headerRefreshAction = if (activeTab == 1) onRefreshCloud else onForceRefresh

            val installStatusBadge: Triple<String, Color, Color>? =
                when {
                    state.activeDeletion != null -> {
                        Triple("DELETING", Color(0xFFFFD8D6), Color(0xFFA62019).copy(alpha = 0.88f))
                    }

                    state.interruptedDeletion != null -> {
                        Triple("PARTIAL", Color(0xFFFFE5C2), Color(0xFFB3590F).copy(alpha = 0.85f))
                    }

                    state.activeTransfer != null -> {
                        Triple("DOWNLOADING", Color(0xFFD6EBFF), Color(0xFF165291).copy(alpha = 0.85f))
                    }

                    state.pausedTransfer != null -> {
                        Triple("PAUSED", Color(0xFFFFE5C2), Color(0xFFB3590F).copy(alpha = 0.85f))
                    }

                    state.installedCopies.isNotEmpty() -> {
                        Triple("INSTALLED", Color(0xFFC3F5E1), Color(0xFF16795A).copy(alpha = 0.85f))
                    }

                    else -> {
                        null
                    }
                }

            // Persistent Hero Banner with explicit Minimize / Expand toggle across all tabs
            AnimatedContent(
                targetState = isHeroExpanded,
                transitionSpec = { fadeIn() togetherWith fadeOut() },
                label = "detailHeaderMode",
            ) { expanded ->
                if (expanded) {
                    ExpandedHeroHeader(
                        appId = state.appId,
                        title = displayTitle,
                        subtitle = heroSubtitle,
                        hasCloud = hasCloud,
                        installStatusBadge = installStatusBadge,
                        heroBannerUrl = heroBannerUrl,
                        headerImageUrl = headerImageUrl,
                        isRefreshing = headerRefreshing,
                        onBack = onBack,
                        onToggleExpand = { onSetHeroExpanded(false) },
                        onRefresh = headerRefreshAction,
                        onArtworkMissing = { onArtworkMissing(state.appId) },
                    )
                } else {
                    CompactDetailHeader(
                        appId = state.appId,
                        title = displayTitle,
                        subtitle = compactSubtitle,
                        headerImageUrl = headerImageUrl,
                        isRefreshing = headerRefreshing,
                        onBack = onBack,
                        onToggleExpand = { onSetHeroExpanded(true) },
                        onRefresh = headerRefreshAction,
                        onArtworkMissing = { onArtworkMissing(state.appId) },
                    )
                }
            }

            // Expressive pill tabs matching Paper Artboards 03 & 04
            ExpressiveSegmentedPills(
                items =
                    listOf(
                        SegmentedTabItem("Depots"),
                        SegmentedTabItem("Cloud Saves"),
                        SegmentedTabItem("Backups (${state.snapshots.size})"),
                    ),
                selectedIndex = activeTab,
                onSelect = { activeTab = it },
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
            )

            if (state.cloudOperationLabel != null) {
                Column(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp)
                            .padding(bottom = 8.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(colors.primaryContainer)
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = state.cloudOperationLabel,
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.onPrimaryContainer,
                    )
                    LinearProgressIndicator(
                        modifier = Modifier.fillMaxWidth().height(4.dp).clip(CircleShape),
                        color = colors.primary,
                        trackColor = colors.surface.copy(alpha = 0.5f),
                    )
                }
            }

            when (activeTab) {
                0 -> {
                    DepotsTabContent(
                        state = state,
                        availablePlatforms = availablePlatforms,
                        selectionInstallState = selectionInstallState,
                        scrollState = depotsScrollState,
                        onSelectOs = onSelectOs,
                        onOpenBranchSheet = { showBranchSheet = true },
                        onBranchPasswordChange = onBranchPasswordChange,
                        onToggleDepot = onToggleDepot,
                        onSelectAllDepots = onSelectAllDepots,
                        onClearDepots = onClearDepots,
                        onTogglePinManifest = onTogglePinManifest,
                        onSetPinnedManifest = onSetPinnedManifest,
                        onToggleVerify = onToggleVerify,
                        onChangeInstallDirectory = { showInstallDirPicker = true },
                        onUseSuggestedDirectory = onChangeInstallDirectory,
                        onRetryMetadata = onForceRefresh,
                        onVerifyCopy = { copy ->
                            if (!hasAllFilesAccess) {
                                showPermissionGate = true
                            } else {
                                onVerifyInstallation(copy)
                            }
                        },
                        onRequestDeleteCopy = { copy ->
                            pendingDeleteGame =
                                PendingGameDeleteTarget(
                                    title = displayTitle,
                                    installDirectory = copy.installDirectory,
                                    sizeBytes = copy.sizeBytes,
                                    isPartialTransfer = false,
                                )
                        },
                    )
                }

                1 -> {
                    CloudSavesTabContent(
                        state = state,
                        onPickFolder = { folderPicker.launch(null) },
                        onResetFolder = onResetSaveFolder,
                        onDownloadEntry = { entry ->
                            if (entry.syncState == SaveSyncState.LOCAL_NEWER) {
                                pendingOverwriteCloudEntry = entry
                            } else {
                                onPullSingleCloudSave(entry)
                            }
                        },
                        onRequestDeleteEntry = { entry -> pendingDeleteEntries = listOf(entry) },
                        onRequestDeleteAllLocal = {
                            val localEntries = state.cloudEntries.filter { it.localSizeBytes != null }
                            if (localEntries.isNotEmpty()) {
                                pendingDeleteEntries = localEntries
                            }
                        },
                        onRefresh = onRefreshCloud,
                    )
                }

                else -> {
                    SnapshotsTabContent(
                        snapshots = state.snapshots,
                        onRestore = onRestoreSnapshot,
                        onDelete = onDeleteSnapshot,
                    )
                }
            }
        }
    }

    if (showBranchSheet) {
        BranchPickerSheet(
            branches = details?.branches.orEmpty(),
            selectedBranch = state.selectedBranch,
            onSelect = { branch ->
                onSelectBranch(branch)
                showBranchSheet = false
            },
            onDismiss = { showBranchSheet = false },
        )
    }

    val pendingPush = state.pendingPushCandidates
    if (pendingPush != null) {
        PushConfirmationDialog(
            candidates = pendingPush,
            autoSnapshotEnabled = state.autoSnapshotEnabled,
            onConfirm = onConfirmPush,
            onDismiss = onDismissPush,
        )
    }

    val overwriteEntry = pendingOverwriteCloudEntry
    if (overwriteEntry != null) {
        ConfirmOverwriteLocalSaveDialog(
            entry = overwriteEntry,
            autoSnapshotEnabled = state.autoSnapshotEnabled,
            onConfirm = {
                pendingOverwriteCloudEntry = null
                onPullSingleCloudSave(overwriteEntry)
            },
            onDismiss = { pendingOverwriteCloudEntry = null },
        )
    }

    val deleteTargets = pendingDeleteEntries
    if (deleteTargets != null) {
        DeleteLocalSavesDialog(
            entries = deleteTargets,
            defaultBackupEnabled = state.autoSnapshotEnabled,
            onConfirm = { backupFirst ->
                val paths = deleteTargets.map { it.relativePath }
                pendingDeleteEntries = null
                onDeleteLocalSaves(paths, backupFirst)
            },
            onDismiss = { pendingDeleteEntries = null },
        )
    }

    val deleteGameTarget = pendingDeleteGame
    if (deleteGameTarget != null) {
        DeleteInstalledGameDialog(
            target = deleteGameTarget,
            onConfirm = {
                val targetDir = deleteGameTarget.installDirectory
                pendingDeleteGame = null
                onDeleteInstallation(targetDir)
            },
            onDismiss = { pendingDeleteGame = null },
        )
    }

    if (showPermissionGate) {
        AllFilesAccessDialog(
            defaultPath = defaultDownloadRootPath,
            onGrant = {
                showPermissionGate = false
                onRequestAllFilesAccess()
            },
            onDismiss = { showPermissionGate = false },
        )
    }

    if (showInstallDirPicker) {
        DirectoryPickerSheet(
            title = "Destination Folder",
            currentPath = state.installDirectory,
            defaultPath = state.defaultInstallDirectory,
            externalRootPath = externalStorageRootPath,
            hasAllFilesAccess = hasAllFilesAccess,
            listSubdirectories = listSubdirectories,
            onConfirm = onChangeInstallDirectory,
            onResetDefault = onResetInstallDirectory,
            onDismiss = { showInstallDirPicker = false },
        )
    }
}

@Composable
private fun ExpandedHeroHeader(
    appId: Int,
    title: String,
    subtitle: String,
    hasCloud: Boolean,
    installStatusBadge: Triple<String, Color, Color>?,
    heroBannerUrl: String,
    headerImageUrl: String,
    isRefreshing: Boolean,
    onBack: () -> Unit,
    onToggleExpand: () -> Unit,
    onRefresh: () -> Unit,
    onArtworkMissing: () -> Unit,
) {
    Box(
        modifier = Modifier.fillMaxWidth().height(228.dp),
    ) {
        GameCoverArtwork(
            appId = appId,
            name = title,
            primaryUrl = heroBannerUrl,
            fallbackUrl = headerImageUrl,
            showMonogramOnFallback = false,
            onAllUrlsFailed = onArtworkMissing,
            modifier = Modifier.fillMaxSize(),
        )

        // Smooth vertical scrim for status bar + top actions + bottom display title
        Box(
            modifier =
                Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            0.0f to Color(0xFF0A111A).copy(alpha = 0.68f),
                            0.4f to Color(0xFF0A111A).copy(alpha = 0.22f),
                            0.72f to Color(0xFF0D1724).copy(alpha = 0.74f),
                            1.0f to Color(0xFF0D1724).copy(alpha = 0.94f),
                        ),
                    ),
        )

        Column(
            modifier = Modifier.fillMaxSize().statusBarsPadding(),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Box(
                    modifier =
                        Modifier
                            .size(38.dp)
                            .clip(CircleShape)
                            .background(Color(0xFF101B29).copy(alpha = 0.56f))
                            .clickable(onClick = onBack),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                        contentDescription = "Back",
                        tint = Color.White,
                        modifier = Modifier.size(20.dp),
                    )
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Box(
                        modifier =
                            Modifier
                                .clip(CircleShape)
                                .background(Color(0xFF101B29).copy(alpha = 0.56f))
                                .padding(horizontal = 10.dp, vertical = 5.dp),
                    ) {
                        Text(
                            text = "APP $appId",
                            style = MaterialTheme.typography.labelMedium,
                            color = Color.White.copy(alpha = 0.92f),
                        )
                    }
                    Box(
                        modifier =
                            Modifier
                                .size(38.dp)
                                .clip(CircleShape)
                                .background(Color(0xFF101B29).copy(alpha = 0.56f))
                                .clickable(onClick = onToggleExpand),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.KeyboardArrowUp,
                            contentDescription = "Minimize cover",
                            tint = Color.White,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                    Box(
                        modifier =
                            Modifier
                                .size(38.dp)
                                .clip(CircleShape)
                                .background(Color(0xFF101B29).copy(alpha = 0.56f))
                                .clickable(enabled = !isRefreshing, onClick = onRefresh),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (isRefreshing) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                color = Color.White,
                                strokeWidth = 2.dp,
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Rounded.Refresh,
                                contentDescription = "Refresh metadata",
                                tint = Color.White,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                }
            }

            Column(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.headlineMedium,
                    color = Color.White,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = Color(0xFFE8F0F8).copy(alpha = 0.86f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (installStatusBadge != null) {
                        Box(
                            modifier =
                                Modifier
                                    .clip(CircleShape)
                                    .background(installStatusBadge.third)
                                    .padding(horizontal = 8.dp, vertical = 2.dp),
                        ) {
                            Text(
                                text = installStatusBadge.first,
                                style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp, fontWeight = FontWeight.Bold),
                                color = installStatusBadge.second,
                            )
                        }
                    }
                    if (hasCloud) {
                        Box(
                            modifier =
                                Modifier
                                    .clip(CircleShape)
                                    .background(Color(0xFF7CC4FF).copy(alpha = 0.24f))
                                    .padding(horizontal = 8.dp, vertical = 2.dp),
                        ) {
                            Text(
                                text = "CLOUD",
                                style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp, fontWeight = FontWeight.Bold),
                                color = Color(0xFFC2E5FF),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CompactDetailHeader(
    appId: Int,
    title: String,
    subtitle: String,
    headerImageUrl: String,
    isRefreshing: Boolean,
    onBack: () -> Unit,
    onToggleExpand: () -> Unit,
    onRefresh: () -> Unit,
    onArtworkMissing: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(
            modifier =
                Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .background(colors.surfaceContainer)
                    .clickable(onClick = onBack),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                contentDescription = "Back",
                tint = colors.onSurface,
                modifier = Modifier.size(19.dp),
            )
        }
        GameCoverArtwork(
            appId = appId,
            name = title,
            primaryUrl = headerImageUrl,
            onAllUrlsFailed = onArtworkMissing,
            modifier = Modifier.width(56.dp).height(30.dp).clip(RoundedCornerShape(8.dp)),
            monogramFontSizeSp = 10,
        )
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(1.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium.copy(fontSize = 16.sp, fontWeight = FontWeight.Bold),
                color = colors.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = colors.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Box(
            modifier =
                Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .background(colors.surfaceContainer)
                    .clickable(onClick = onToggleExpand),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Rounded.KeyboardArrowDown,
                contentDescription = "Expand cover",
                tint = colors.onSurface,
                modifier = Modifier.size(20.dp),
            )
        }
        Box(
            modifier =
                Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .background(colors.surfaceContainer)
                    .clickable(enabled = !isRefreshing, onClick = onRefresh),
            contentAlignment = Alignment.Center,
        ) {
            if (isRefreshing) {
                CircularProgressIndicator(
                    modifier = Modifier.size(16.dp),
                    strokeWidth = 2.dp,
                )
            } else {
                Icon(
                    imageVector = Icons.Rounded.Refresh,
                    contentDescription = "Refresh",
                    tint = colors.onSurface,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}

@Composable
private fun DepotsBottomBar(
    state: GameDetailUiState,
    availablePlatforms: List<String>,
    estimatedSizeBytes: Long,
    hasDownloadableDepots: Boolean,
    hasAllFilesAccess: Boolean,
    selectionInstallState: SelectionInstallState,
    matchingActive: TransferRecord?,
    matchingPaused: TransferRecord?,
    matchingQueued: TransferRecord?,
    matchingFailed: TransferRecord?,
    matchingActiveDeletion: DeletionRecord?,
    matchingInterruptedDeletion: DeletionRecord?,
    onRequirePermission: () -> Unit,
    onStartDownload: () -> Unit,
    onOpenDownloads: () -> Unit,
    onForceRefresh: () -> Unit,
    onVerifyInstallation: (InstalledGameCopy) -> Unit,
    onRequestDeleteGame: (installDirectory: String, sizeBytes: Long, isPartial: Boolean) -> Unit,
    onCancelDeletion: (String) -> Unit,
    onResumeDeletion: (String) -> Unit,
    onRestoreInterruptedDeletion: (String) -> Unit,
    onPauseActive: () -> Unit,
    onResumePaused: (String) -> Unit,
    onRetryFailed: (String) -> Unit,
    onRemoveQueued: (String) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val semantic = DepotTheme.colors
    val details = state.details
    val sizePart = if (estimatedSizeBytes > 0L) " ${Formatters.formatBytes(estimatedSizeBytes)}" else ""
    val osLabel = formatOsDisplayName(state.selectedOs)

    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .background(expressiveCardColor())
                .navigationBarsPadding(),
    ) {
        HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.7f))
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            when {
                matchingActiveDeletion != null -> {
                    val pct = (matchingActiveDeletion.progressFraction * 100f).toInt().coerceIn(0, 100)
                    val countText =
                        if (matchingActiveDeletion.totalFiles > 0) {
                            "${matchingActiveDeletion.deletedFiles} / ${matchingActiveDeletion.totalFiles} files"
                        } else if (matchingActiveDeletion.deletedFiles > 0) {
                            "${matchingActiveDeletion.deletedFiles} files removed"
                        } else {
                            "Scanning files..."
                        }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text =
                                if (matchingActiveDeletion.totalFiles > 0) {
                                    "Deleting $pct%"
                                } else {
                                    "Deleting game files..."
                                },
                            style = MaterialTheme.typography.labelMedium,
                            color = semantic.danger,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            text = countText,
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.onSurfaceVariant,
                        )
                    }
                    if (matchingActiveDeletion.totalFiles <= 0) {
                        LinearProgressIndicator(
                            modifier = Modifier.fillMaxWidth().height(4.dp).clip(CircleShape),
                            color = semantic.danger,
                            trackColor = colors.surfaceContainerHigh,
                        )
                    } else {
                        LinearProgressIndicator(
                            progress = { matchingActiveDeletion.progressFraction.coerceIn(0f, 1f) },
                            modifier = Modifier.fillMaxWidth().height(4.dp).clip(CircleShape),
                            color = semantic.danger,
                            trackColor = colors.surfaceContainerHigh,
                        )
                    }
                    if (matchingActiveDeletion.currentPath.isNotBlank()) {
                        Text(
                            text = matchingActiveDeletion.currentPath,
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                            color = colors.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        FilledTonalButton(
                            onClick = { onCancelDeletion(matchingActiveDeletion.id) },
                            modifier = Modifier.weight(1f).height(48.dp),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                            shape = CircleShape,
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = null,
                                modifier = Modifier.size(17.dp),
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Cancel", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                        }
                        Button(
                            onClick = onOpenDownloads,
                            modifier = Modifier.weight(1.2f).height(48.dp),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                            shape = CircleShape,
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Download,
                                contentDescription = null,
                                modifier = Modifier.size(17.dp),
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("View Downloads", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }

                matchingInterruptedDeletion != null -> {
                    val progressNote =
                        if (matchingInterruptedDeletion.totalFiles > 0) {
                            "${matchingInterruptedDeletion.deletedFiles} / ${matchingInterruptedDeletion.totalFiles} files removed"
                        } else if (matchingInterruptedDeletion.deletedFiles > 0) {
                            "${matchingInterruptedDeletion.deletedFiles} files removed"
                        } else {
                            "Partial files remain on disk"
                        }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Button(
                            onClick = {
                                if (!hasAllFilesAccess) {
                                    onRequirePermission()
                                } else {
                                    onRestoreInterruptedDeletion(matchingInterruptedDeletion.id)
                                }
                            },
                            modifier = Modifier.weight(1.25f).height(48.dp),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                            shape = CircleShape,
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Download,
                                contentDescription = null,
                                modifier = Modifier.size(17.dp),
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Re-download", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                        }
                        FilledTonalButton(
                            onClick = { onResumeDeletion(matchingInterruptedDeletion.id) },
                            modifier = Modifier.weight(1.25f).height(48.dp),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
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
                                modifier = Modifier.size(17.dp),
                            )
                            Spacer(modifier = Modifier.width(5.dp))
                            Text("Continue Delete", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    Text(
                        text = "Deletion paused · $progressNote · Surviving files kept",
                        style = MaterialTheme.typography.labelSmall,
                        color = semantic.warning,
                        textAlign = TextAlign.Center,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                matchingActive != null -> {
                    val pct = (matchingActive.progressFraction * 100f).toInt().coerceIn(0, 100)
                    val speedStr =
                        if (matchingActive.bytesPerSecond > 0L) {
                            " · ${Formatters.formatSpeed(matchingActive.bytesPerSecond)}"
                        } else {
                            ""
                        }
                    val statusLabel =
                        when (matchingActive.status) {
                            TransferStatus.PREPARING -> "Preparing download..."
                            TransferStatus.VALIDATING -> "Verifying files..."
                            else -> "Downloading $pct%$speedStr"
                        }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = statusLabel,
                            style = MaterialTheme.typography.labelMedium,
                            color = colors.primary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        if (matchingActive.totalBytes > 0L) {
                            Text(
                                text =
                                    "${Formatters.formatBytes(matchingActive.downloadedBytes)} / " +
                                        Formatters.formatBytes(matchingActive.totalBytes),
                                style = MaterialTheme.typography.labelSmall,
                                color = colors.onSurfaceVariant,
                            )
                        }
                    }
                    if (matchingActive.totalBytes <= 0L) {
                        LinearProgressIndicator(
                            modifier = Modifier.fillMaxWidth().height(4.dp).clip(CircleShape),
                            color = colors.primary,
                            trackColor = colors.surfaceContainerHigh,
                        )
                    } else {
                        LinearProgressIndicator(
                            progress = { matchingActive.progressFraction.coerceIn(0f, 1f) },
                            modifier = Modifier.fillMaxWidth().height(4.dp).clip(CircleShape),
                            color = colors.primary,
                            trackColor = colors.surfaceContainerHigh,
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        FilledTonalButton(
                            onClick = onPauseActive,
                            modifier = Modifier.weight(1f).height(48.dp),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                            shape = CircleShape,
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Pause,
                                contentDescription = null,
                                modifier = Modifier.size(17.dp),
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Pause", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                        }
                        Button(
                            onClick = onOpenDownloads,
                            modifier = Modifier.weight(1.2f).height(48.dp),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                            shape = CircleShape,
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Download,
                                contentDescription = null,
                                modifier = Modifier.size(17.dp),
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("View Downloads", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }

                matchingPaused != null -> {
                    val pct = (matchingPaused.progressFraction * 100f).toInt().coerceIn(0, 100)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Button(
                            onClick = {
                                if (!hasAllFilesAccess) {
                                    onRequirePermission()
                                } else {
                                    onResumePaused(matchingPaused.id)
                                }
                            },
                            enabled = !state.isDeletingFiles,
                            modifier = Modifier.weight(1.35f).height(48.dp),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                            shape = CircleShape,
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.PlayArrow,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Resume ($pct%)", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                        }
                        FilledTonalButton(
                            onClick = {
                                onRequestDeleteGame(
                                    matchingPaused.request.installDirectory,
                                    matchingPaused.downloadedBytes,
                                    true,
                                )
                            },
                            enabled = !state.isDeletingFiles,
                            modifier = Modifier.weight(1f).height(48.dp),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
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
                                modifier = Modifier.size(17.dp),
                            )
                            Spacer(modifier = Modifier.width(5.dp))
                            Text("Delete", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    val totalStr = if (matchingPaused.totalBytes > 0L) Formatters.formatBytes(matchingPaused.totalBytes) else "—"
                    Text(
                        text =
                            "Paused · ${Formatters.formatBytes(matchingPaused.downloadedBytes)} / $totalStr · " +
                                "${formatOsDisplayName(matchingPaused.request.os)} (${matchingPaused.request.branch})",
                        style = MaterialTheme.typography.labelSmall,
                        color = semantic.warning,
                        textAlign = TextAlign.Center,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                matchingQueued != null -> {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Button(
                            onClick = onOpenDownloads,
                            modifier = Modifier.weight(1.25f).height(48.dp),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                            shape = CircleShape,
                        ) {
                            Text("View Queue", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                        }
                        FilledTonalButton(
                            onClick = { onRemoveQueued(matchingQueued.id) },
                            modifier = Modifier.weight(1f).height(48.dp),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                            shape = CircleShape,
                            colors =
                                ButtonDefaults.filledTonalButtonColors(
                                    containerColor = semantic.dangerSoft,
                                    contentColor = semantic.danger,
                                ),
                        ) {
                            Text("Cancel", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    Text(
                        text = "Queued · ${formatOsDisplayName(matchingQueued.request.os)} (${matchingQueued.request.branch})",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.primary,
                        textAlign = TextAlign.Center,
                    )
                }

                matchingFailed != null -> {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Button(
                            onClick = {
                                if (!hasAllFilesAccess) {
                                    onRequirePermission()
                                } else {
                                    onRetryFailed(matchingFailed.id)
                                }
                            },
                            enabled = !state.isDeletingFiles,
                            modifier = Modifier.weight(1.25f).height(48.dp),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                            shape = CircleShape,
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Refresh,
                                contentDescription = null,
                                modifier = Modifier.size(17.dp),
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Retry Download", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                        }
                        FilledTonalButton(
                            onClick = {
                                onRequestDeleteGame(
                                    matchingFailed.request.installDirectory,
                                    matchingFailed.downloadedBytes,
                                    true,
                                )
                            },
                            enabled = !state.isDeletingFiles,
                            modifier = Modifier.weight(1f).height(48.dp),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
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
                                modifier = Modifier.size(17.dp),
                            )
                            Spacer(modifier = Modifier.width(5.dp))
                            Text("Delete", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    Text(
                        text = matchingFailed.errorMessage ?: "Previous download failed.",
                        style = MaterialTheme.typography.labelSmall,
                        color = semantic.danger,
                        textAlign = TextAlign.Center,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                details == null && state.isLoadingDetails -> {
                    Button(
                        onClick = {},
                        enabled = false,
                        modifier = Modifier.fillMaxWidth().height(50.dp),
                        shape = CircleShape,
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Text(
                            text = if (state.isConnectingToSteam) "Connecting to Steam..." else "Loading Steam metadata...",
                            style = MaterialTheme.typography.labelLarge.copy(fontSize = 14.sp),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }

                details == null && !state.isLoadingDetails -> {
                    val existingCopy = (selectionInstallState as? SelectionInstallState.InstalledUpToDate)?.copy
                    if (existingCopy != null) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            FilledTonalButton(
                                onClick = onForceRefresh,
                                modifier = Modifier.weight(1.2f).height(48.dp),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                                shape = CircleShape,
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Refresh,
                                    contentDescription = null,
                                    modifier = Modifier.size(17.dp),
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Retry Metadata", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                            }
                            FilledTonalButton(
                                onClick = {
                                    onRequestDeleteGame(existingCopy.installDirectory, existingCopy.sizeBytes, false)
                                },
                                enabled = !state.isDeletingFiles,
                                modifier = Modifier.weight(1f).height(48.dp),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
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
                                    modifier = Modifier.size(17.dp),
                                )
                                Spacer(modifier = Modifier.width(5.dp))
                                Text("Delete", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    } else {
                        FilledTonalButton(
                            onClick = onForceRefresh,
                            modifier = Modifier.fillMaxWidth().height(50.dp),
                            shape = CircleShape,
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Refresh,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "Retry Loading Metadata",
                                style = MaterialTheme.typography.labelLarge.copy(fontSize = 15.sp),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }

                selectionInstallState is SelectionInstallState.InstalledUpToDate -> {
                    val copy = selectionInstallState.copy
                    val isVerifying = state.activeVerification != null
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        FilledTonalButton(
                            onClick = {
                                if (!hasAllFilesAccess) {
                                    onRequirePermission()
                                } else {
                                    onVerifyInstallation(copy)
                                }
                            },
                            enabled = !isVerifying && !state.isDeletingFiles,
                            modifier = Modifier.weight(1f).height(48.dp),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                            shape = CircleShape,
                        ) {
                            if (isVerifying) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(15.dp),
                                    strokeWidth = 2.dp,
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Verifying...", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                            } else {
                                Icon(
                                    imageVector = Icons.Rounded.VerifiedUser,
                                    contentDescription = null,
                                    modifier = Modifier.size(17.dp),
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Verify", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                            }
                        }
                        FilledTonalButton(
                            onClick = {
                                onRequestDeleteGame(copy.installDirectory, copy.sizeBytes, false)
                            },
                            enabled = !isVerifying && !state.isDeletingFiles,
                            modifier = Modifier.weight(1f).height(48.dp),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                            shape = CircleShape,
                            colors =
                                ButtonDefaults.filledTonalButtonColors(
                                    containerColor = semantic.dangerSoft,
                                    contentColor = semantic.danger,
                                ),
                        ) {
                            if (state.isDeletingFiles) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(15.dp),
                                    strokeWidth = 2.dp,
                                    color = semantic.danger,
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Deleting...", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                            } else {
                                Icon(
                                    imageVector = Icons.Rounded.DeleteOutline,
                                    contentDescription = null,
                                    modifier = Modifier.size(17.dp),
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Delete", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                    val installedCaption =
                        buildList {
                            add("Installed")
                            if (copy.sizeBytes > 0L) add(Formatters.formatBytes(copy.sizeBytes))
                            val platformStr =
                                buildList {
                                    copy.os?.let { add(formatOsDisplayName(it)) }
                                    copy.branch?.let { add(it) }
                                }.joinToString(" · ")
                            if (platformStr.isNotBlank()) add(platformStr)
                        }.joinToString(" · ")
                    Text(
                        text = installedCaption,
                        style = MaterialTheme.typography.labelSmall,
                        color = semantic.success,
                        textAlign = TextAlign.Center,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                selectionInstallState is SelectionInstallState.UpdateAvailable -> {
                    val copy = selectionInstallState.copy
                    val actionLabel =
                        if (selectionInstallState.isBranchSwitch) {
                            "Switch to ${state.selectedBranch}"
                        } else {
                            "Update"
                        }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Button(
                            onClick = {
                                if (!hasAllFilesAccess) {
                                    onRequirePermission()
                                } else {
                                    onStartDownload()
                                }
                            },
                            enabled = hasDownloadableDepots && !state.isDeletingFiles,
                            modifier = Modifier.weight(1.35f).height(48.dp),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                            shape = CircleShape,
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Download,
                                contentDescription = null,
                                modifier = Modifier.size(17.dp),
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(actionLabel, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                        }
                        FilledTonalButton(
                            onClick = {
                                onRequestDeleteGame(copy.installDirectory, copy.sizeBytes, false)
                            },
                            enabled = !state.isDeletingFiles,
                            modifier = Modifier.weight(1f).height(48.dp),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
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
                                modifier = Modifier.size(17.dp),
                            )
                            Spacer(modifier = Modifier.width(5.dp))
                            Text("Delete", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    Text(
                        text =
                            if (selectionInstallState.isBranchSwitch) {
                                "Installed: ${copy.branch ?: "public"} · Switch branch in place"
                            } else {
                                "Newer Steam build available for $osLabel (${state.selectedBranch})"
                            },
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.primary,
                        textAlign = TextAlign.Center,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                selectionInstallState is SelectionInstallState.DifferentConfigInFolder -> {
                    val copy = selectionInstallState.copy
                    val existingOsLabel = copy.os?.let(::formatOsDisplayName) ?: "Another platform"
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Button(
                            onClick = {
                                if (!hasAllFilesAccess) {
                                    onRequirePermission()
                                } else {
                                    onStartDownload()
                                }
                            },
                            enabled = hasDownloadableDepots && !state.isDeletingFiles,
                            modifier = Modifier.weight(1.4f).height(48.dp),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                            shape = CircleShape,
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Download,
                                contentDescription = null,
                                modifier = Modifier.size(17.dp),
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = if (sizePart.isNotBlank()) "Download$sizePart" else "Download · $osLabel",
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        FilledTonalButton(
                            onClick = {
                                onRequestDeleteGame(copy.installDirectory, copy.sizeBytes, false)
                            },
                            enabled = !state.isDeletingFiles,
                            modifier = Modifier.weight(0.95f).height(48.dp),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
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
                                modifier = Modifier.size(17.dp),
                            )
                            Spacer(modifier = Modifier.width(5.dp))
                            Text("Delete", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    Text(
                        text = "$existingOsLabel is installed in this folder — change folder to keep both",
                        style = MaterialTheme.typography.labelSmall,
                        color = semantic.warning,
                        textAlign = TextAlign.Center,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                else -> {
                    val buttonText =
                        when {
                            availablePlatforms.isEmpty() -> "No Downloadable Depots"
                            state.selectedDepotIds.isEmpty() -> "Select at Least 1 Depot"
                            else -> "Download$sizePart · $osLabel"
                        }
                    Button(
                        onClick = {
                            if (!hasAllFilesAccess) {
                                onRequirePermission()
                            } else {
                                onStartDownload()
                            }
                        },
                        enabled = !state.isLoadingDetails && hasDownloadableDepots,
                        modifier = Modifier.fillMaxWidth().height(50.dp),
                        shape = CircleShape,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Download,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = buttonText,
                            style = MaterialTheme.typography.labelLarge.copy(fontSize = 15.sp),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (!hasAllFilesAccess) {
                        Text(
                            text = "All Files Access will be requested before downloading",
                            style = MaterialTheme.typography.labelSmall,
                            color = semantic.warning,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DepotsTabContent(
    state: GameDetailUiState,
    availablePlatforms: List<String>,
    selectionInstallState: SelectionInstallState,
    scrollState: androidx.compose.foundation.ScrollState,
    onSelectOs: (String) -> Unit,
    onOpenBranchSheet: () -> Unit,
    onBranchPasswordChange: (String) -> Unit,
    onToggleDepot: (Int) -> Unit,
    onSelectAllDepots: () -> Unit,
    onClearDepots: () -> Unit,
    onTogglePinManifest: () -> Unit,
    onSetPinnedManifest: (Int, String) -> Unit,
    onToggleVerify: (Boolean) -> Unit,
    onChangeInstallDirectory: () -> Unit,
    onUseSuggestedDirectory: (String) -> Unit,
    onRetryMetadata: () -> Unit,
    onVerifyCopy: (InstalledGameCopy) -> Unit,
    onRequestDeleteCopy: (InstalledGameCopy) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val semantic = DepotTheme.colors
    val details = state.details

    Column(
        modifier =
            Modifier
                .fillMaxSize()
                .verticalScroll(scrollState)
                .padding(horizontal = 16.dp, vertical = 6.dp)
                .padding(bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        if (state.installedCopies.isNotEmpty()) {
            InstalledOnDeviceSection(
                copies = state.installedCopies,
                currentInstallDirectory = state.installDirectory,
                selectionInstallState = selectionInstallState,
                activeVerification = state.activeVerification,
                isDeletingFiles = state.isDeletingFiles,
                onSelectCopyDirectory = onUseSuggestedDirectory,
                onVerifyCopy = onVerifyCopy,
                onDeleteCopy = onRequestDeleteCopy,
            )
        }

        if (state.isLoadingDetails && details == null) {
            if (state.isConnectingToSteam) {
                ExpressiveSurfaceCard(shape = RoundedCornerShape(16.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        Text(
                            text = "Connecting to Steam to fetch platforms and depots...",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurfaceVariant,
                        )
                    }
                }
            }
            DetailSectionSkeleton()
            return@Column
        }

        if (details == null) {
            ExpressiveSurfaceCard(shape = RoundedCornerShape(20.dp)) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text = "Steam Metadata Unavailable",
                        style = MaterialTheme.typography.titleSmall,
                        color = colors.onSurface,
                    )
                    Text(
                        text =
                            state.metadataLoadError
                                ?: "Could not load supported platforms, branches, and depots from Steam. " +
                                "Check your connection or sign in, then retry.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.onSurfaceVariant,
                    )
                    FilledTonalButton(onClick = onRetryMetadata, shape = CircleShape) {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Retry")
                    }
                }
            }
            return@Column
        }

        val branches = details.branches
        val activeBranchInfo = branches.firstOrNull { it.name == state.selectedBranch }
        val matchingDepots =
            if (availablePlatforms.isEmpty()) {
                emptyList()
            } else {
                details.depots.filter { it.matchesOs(state.selectedOs) }
            }
        val installedOses =
            remember(state.installedCopies) {
                state.installedCopies.mapNotNull { it.os?.lowercase() }.toSet()
            }
        val currentFolderInstalledDepots =
            remember(state.installedCopies, state.installDirectory) {
                val target = InstalledGameInspector.normalizePath(state.installDirectory)
                state.installedCopies
                    .firstOrNull { InstalledGameInspector.normalizePath(it.installDirectory) == target }
                    ?.installedDepotIds
                    .orEmpty()
            }

        // Grouped Platform + Branch M3 Expressive card (Artboard 03)
        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            ExpressiveSurfaceCard(shape = groupedCardShape(0, 2)) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    SectionLabel("Target Platform")
                    when {
                        availablePlatforms.isEmpty() -> {
                            Text(
                                text = "No downloadable Windows, Linux, or macOS depots are listed for this AppID.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = colors.onSurfaceVariant,
                            )
                        }

                        availablePlatforms.size == 1 -> {
                            val onlyPlatform = availablePlatforms.first()
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Text(
                                        text = formatOsDisplayName(onlyPlatform),
                                        style = MaterialTheme.typography.titleSmall,
                                        color = colors.onSurface,
                                    )
                                    if (onlyPlatform in installedOses) {
                                        Box(
                                            modifier =
                                                Modifier
                                                    .size(7.dp)
                                                    .clip(CircleShape)
                                                    .background(semantic.success),
                                        )
                                    }
                                }
                                StatusPill(
                                    text = "ONLY AVAILABLE",
                                    textColor = colors.onPrimaryContainer,
                                    backgroundColor = colors.primaryContainer,
                                )
                            }
                        }

                        else -> {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                availablePlatforms.forEach { key ->
                                    val selected = state.selectedOs == key
                                    val isOsInstalled = key in installedOses
                                    Row(
                                        modifier =
                                            Modifier
                                                .weight(1f)
                                                .height(38.dp)
                                                .clip(CircleShape)
                                                .background(if (selected) colors.primary else colors.surfaceContainer)
                                                .clickable { onSelectOs(key) }
                                                .padding(horizontal = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterHorizontally),
                                    ) {
                                        if (isOsInstalled) {
                                            Box(
                                                modifier =
                                                    Modifier
                                                        .size(6.dp)
                                                        .clip(CircleShape)
                                                        .background(if (selected) colors.onPrimary else semantic.success),
                                            )
                                        }
                                        Text(
                                            text = formatOsDisplayName(key),
                                            style = MaterialTheme.typography.labelLarge,
                                            color = if (selected) colors.onPrimary else colors.onSurface,
                                            maxLines = 1,
                                            softWrap = false,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            ExpressiveSurfaceCard(
                shape = groupedCardShape(1, 2),
                onClick = if (branches.isNotEmpty()) onOpenBranchSheet else null,
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 13.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(
                            modifier = Modifier.weight(1f).padding(end = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Text(
                                text =
                                    if (state.selectedBranch == "public") {
                                        "public (default)"
                                    } else {
                                        state.selectedBranch
                                    },
                                style = MaterialTheme.typography.titleSmall,
                                color = colors.onSurface,
                            )
                            val meta =
                                if (activeBranchInfo != null) {
                                    "Build ${activeBranchInfo.buildId} · Updated ${Formatters.formatTimestamp(
                                        activeBranchInfo.timeUpdatedEpochSec * 1000L,
                                    )}"
                                } else {
                                    "Default Steam branch"
                                }
                            Text(
                                text = meta,
                                style = MaterialTheme.typography.labelSmall,
                                color = colors.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        if (branches.isNotEmpty()) {
                            Box(
                                modifier =
                                    Modifier
                                        .clip(CircleShape)
                                        .background(colors.surfaceContainer)
                                        .padding(horizontal = 11.dp, vertical = 6.dp),
                            ) {
                                Text(
                                    text = "Branch",
                                    style = MaterialTheme.typography.labelLarge.copy(fontSize = 12.sp),
                                    color = colors.primary,
                                )
                            }
                        }
                    }

                    if (activeBranchInfo?.passwordRequired == true) {
                        OutlinedTextField(
                            value = state.branchPassword,
                            onValueChange = onBranchPasswordChange,
                            label = { Text("Beta Branch Password") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(14.dp),
                        )
                    }
                }
            }
        }

        if (selectionInstallState is SelectionInstallState.DifferentConfigInFolder) {
            val existingOs = selectionInstallState.copy.os?.let(::formatOsDisplayName) ?: "Another platform"
            val existingBranch = selectionInstallState.copy.branch ?: "public"
            val suggestedPath = selectionInstallState.suggestedAlternateDirectory
            val suggestedFolderName = File(suggestedPath).name
            ExpressiveSurfaceCard(
                shape = RoundedCornerShape(18.dp),
                borderColor = semantic.warning.copy(alpha = 0.55f),
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.Top,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.WarningAmber,
                            contentDescription = null,
                            tint = semantic.warning,
                            modifier = Modifier.size(18.dp).padding(top = 1.dp),
                        )
                        Text(
                            text =
                                "$existingOs ($existingBranch) is already installed in this folder. " +
                                    "Use a separate folder to keep both platforms side by side.",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurface,
                        )
                    }
                    Row(
                        modifier =
                            Modifier
                                .clip(CircleShape)
                                .background(colors.primaryContainer)
                                .clickable { onUseSuggestedDirectory(suggestedPath) }
                                .padding(horizontal = 12.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "Use .../$suggestedFolderName",
                            style = MaterialTheme.typography.labelLarge.copy(fontSize = 12.sp),
                            color = colors.onPrimaryContainer,
                        )
                    }
                }
            }
        }

        // Depots section
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                SectionLabel("Depots · ${state.selectedDepotIds.size} selected")
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    if (matchingDepots.size > 1) {
                        val allSelected = matchingDepots.all { it.depotId in state.selectedDepotIds }
                        Text(
                            text = if (allSelected) "Clear" else "Select All",
                            style = MaterialTheme.typography.labelLarge.copy(fontSize = 12.sp),
                            color = colors.onSurfaceVariant,
                            modifier = Modifier.clickable { if (allSelected) onClearDepots() else onSelectAllDepots() },
                        )
                    }
                    Text(
                        text = if (state.showPinManifestInputs) "Hide Pin" else "Pin Manifest",
                        style = MaterialTheme.typography.labelLarge.copy(fontSize = 12.sp),
                        color = colors.primary,
                        modifier = Modifier.clickable(onClick = onTogglePinManifest),
                    )
                }
            }

            if (matchingDepots.isEmpty()) {
                ExpressiveSurfaceCard(shape = RoundedCornerShape(20.dp)) {
                    Text(
                        text = "No depots available for ${formatOsDisplayName(state.selectedOs)}.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.onSurfaceVariant,
                        modifier = Modifier.padding(16.dp),
                    )
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    matchingDepots.forEachIndexed { index, depot ->
                        val checked = depot.depotId in state.selectedDepotIds
                        val isDepotInstalled = depot.depotId in currentFolderInstalledDepots
                        ExpressiveSurfaceCard(
                            shape = groupedCardShape(index, matchingDepots.size),
                            onClick = { onToggleDepot(depot.depotId) },
                        ) {
                            Column(
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 13.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    Column(
                                        modifier = Modifier.weight(1f),
                                        verticalArrangement = Arrangement.spacedBy(3.dp),
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        ) {
                                            Text(
                                                text = depot.name.ifBlank { "Depot ${depot.depotId}" },
                                                style = MaterialTheme.typography.titleSmall,
                                                color = colors.onSurface,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.weight(1f, fill = false),
                                            )
                                            if (isDepotInstalled) {
                                                StatusPill(
                                                    text = "INSTALLED",
                                                    textColor = semantic.success,
                                                    backgroundColor = semantic.successSoft,
                                                )
                                            }
                                        }
                                        val branchSizeBytes = depot.sizeForBranch(state.selectedBranch)
                                        val branchDownloadBytes = depot.downloadSizeForBranch(state.selectedBranch) ?: 0L
                                        val sizeStr =
                                            if (branchSizeBytes > 0L) {
                                                val dlPart =
                                                    if (branchDownloadBytes > 0L && branchDownloadBytes < branchSizeBytes) {
                                                        " (~${Formatters.formatBytes(branchDownloadBytes)} DL)"
                                                    } else {
                                                        ""
                                                    }
                                                " · ${Formatters.formatBytes(branchSizeBytes)}$dlPart"
                                            } else {
                                                ""
                                            }
                                        Text(
                                            text = "Depot ${depot.depotId}$sizeStr",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = colors.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                    Box(
                                        modifier =
                                            Modifier
                                                .size(24.dp)
                                                .clip(RoundedCornerShape(8.dp))
                                                .background(if (checked) colors.primary else colors.surfaceContainer)
                                                .then(
                                                    if (!checked) {
                                                        Modifier.border(1.dp, colors.outlineVariant, RoundedCornerShape(8.dp))
                                                    } else {
                                                        Modifier
                                                    },
                                                ),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        if (checked) {
                                            Icon(
                                                imageVector = Icons.Rounded.Check,
                                                contentDescription = null,
                                                tint = colors.onPrimary,
                                                modifier = Modifier.size(15.dp),
                                            )
                                        }
                                    }
                                }

                                if (state.showPinManifestInputs && checked) {
                                    val defaultGid = depot.manifestForBranch(state.selectedBranch)?.toString().orEmpty()
                                    OutlinedTextField(
                                        value = state.pinnedManifests[depot.depotId].orEmpty(),
                                        onValueChange = { onSetPinnedManifest(depot.depotId, it) },
                                        label = { Text("Pinned Manifest ID (optional)") },
                                        placeholder = {
                                            if (defaultGid.isNotBlank()) Text("Latest: $defaultGid")
                                        },
                                        singleLine = true,
                                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                        textStyle = MaterialTheme.typography.labelSmall,
                                        modifier = Modifier.fillMaxWidth(),
                                        shape = RoundedCornerShape(12.dp),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // Destination Folder + Checksum verification grouped card
        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            ExpressiveSurfaceCard(
                shape = groupedCardShape(0, 2),
                onClick = onChangeInstallDirectory,
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 13.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = "Destination Folder",
                            style = MaterialTheme.typography.titleSmall,
                            color = colors.onSurface,
                        )
                        Text(
                            text = state.installDirectory,
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Box(
                        modifier =
                            Modifier
                                .clip(CircleShape)
                                .background(colors.surfaceContainer)
                                .padding(horizontal = 12.dp, vertical = 6.dp),
                    ) {
                        Text(
                            text = "Change",
                            style = MaterialTheme.typography.labelLarge.copy(fontSize = 12.sp),
                            color = colors.onSurface,
                        )
                    }
                }
            }

            ExpressiveSurfaceCard(shape = groupedCardShape(1, 2)) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = "Verify file checksums",
                            style = MaterialTheme.typography.titleSmall,
                            color = colors.onSurface,
                        )
                        Text(
                            text = "Validate files against Steam depot manifest.",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurfaceVariant,
                        )
                    }
                    Switch(checked = state.verifyChecksums, onCheckedChange = onToggleVerify)
                }
            }
        }
    }
}

@Composable
private fun InstalledOnDeviceSection(
    copies: List<InstalledGameCopy>,
    currentInstallDirectory: String,
    selectionInstallState: SelectionInstallState,
    activeVerification: com.steamdepot.android.download.VerificationProgress?,
    isDeletingFiles: Boolean,
    onSelectCopyDirectory: (String) -> Unit,
    onVerifyCopy: (InstalledGameCopy) -> Unit,
    onDeleteCopy: (InstalledGameCopy) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val semantic = DepotTheme.colors
    val currentNorm = InstalledGameInspector.normalizePath(currentInstallDirectory)

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (copies.size > 1) {
            SectionLabel("Installed Copies · ${copies.size}", modifier = Modifier.padding(horizontal = 4.dp))
        }
        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            copies.forEachIndexed { idx, copy ->
                val copyNorm = InstalledGameInspector.normalizePath(copy.installDirectory)
                val isSelectedCopy = copyNorm == currentNorm
                val copyVerification =
                    activeVerification?.takeIf {
                        InstalledGameInspector.normalizePath(it.installDirectory) == copyNorm
                    }
                val isVerifyingCopy = copyVerification != null
                val hasUpdate =
                    isSelectedCopy &&
                        selectionInstallState is SelectionInstallState.UpdateAvailable &&
                        !selectionInstallState.isBranchSwitch
                val metaLine =
                    buildList {
                        copy.os?.let { add(formatOsDisplayName(it)) }
                        copy.branch?.let { add(it) }
                        if (copy.sizeBytes > 0L) add(Formatters.formatBytes(copy.sizeBytes))
                    }.joinToString(" · ").ifBlank { "Local installation detected" }

                ExpressiveSurfaceCard(
                    shape = groupedCardShape(idx, copies.size),
                    borderColor =
                        if (isSelectedCopy && copies.size > 1) {
                            semantic.success.copy(alpha = 0.45f)
                        } else {
                            null
                        },
                    onClick = if (copies.size > 1) ({ onSelectCopyDirectory(copy.installDirectory) }) else null,
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 13.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(2.dp),
                            ) {
                                Text(
                                    text = if (copies.size > 1) metaLine else "Installed on Device",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = colors.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                if (copies.size == 1) {
                                    Text(
                                        text = metaLine,
                                        style = MaterialTheme.typography.labelMedium,
                                        color = semantic.success,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                            if (isVerifyingCopy) {
                                val verifyPct = ((copyVerification?.fraction ?: 0f) * 100f).toInt().coerceIn(0, 100)
                                StatusPill(
                                    text = if (verifyPct > 0) "$verifyPct%" else "CHK",
                                    textColor = colors.onPrimaryContainer,
                                    backgroundColor = colors.primaryContainer,
                                )
                            } else if (hasUpdate) {
                                StatusPill(
                                    text = "UPDATE",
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
                            if (copies.size > 1) {
                                IconButton(
                                    onClick = { onVerifyCopy(copy) },
                                    enabled = activeVerification == null && !isDeletingFiles,
                                    modifier = Modifier.size(30.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.VerifiedUser,
                                        contentDescription = "Verify copy",
                                        tint = colors.primary,
                                        modifier = Modifier.size(17.dp),
                                    )
                                }
                                IconButton(
                                    onClick = { onDeleteCopy(copy) },
                                    enabled = !isVerifyingCopy && !isDeletingFiles,
                                    modifier = Modifier.size(30.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.DeleteOutline,
                                        contentDescription = "Delete copy",
                                        tint = semantic.danger,
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                            }
                        }

                        if (isVerifyingCopy) {
                            val fileHint =
                                copyVerification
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
                            val frac = copyVerification?.fraction ?: 0f
                            if (frac <= 0f) {
                                LinearProgressIndicator(
                                    modifier = Modifier.fillMaxWidth().height(4.dp).clip(CircleShape),
                                    color = colors.primary,
                                    trackColor = colors.surfaceContainerHigh,
                                )
                            } else {
                                LinearProgressIndicator(
                                    progress = { frac.coerceIn(0f, 1f) },
                                    modifier = Modifier.fillMaxWidth().height(4.dp).clip(CircleShape),
                                    color = colors.primary,
                                    trackColor = colors.surfaceContainerHigh,
                                )
                            }
                        } else {
                            Text(
                                text = copy.installDirectory,
                                style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                                color = colors.onSurfaceVariant,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DeleteInstalledGameDialog(
    target: PendingGameDeleteTarget,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val semantic = DepotTheme.colors
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text =
                    if (target.isPartialTransfer) {
                        "Cancel & delete ${target.title}?"
                    } else {
                        "Delete ${target.title}?"
                    },
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                val sizeNote =
                    if (target.sizeBytes > 0L) {
                        " (${Formatters.formatBytes(target.sizeBytes)})"
                    } else {
                        ""
                    }
                Text(
                    text =
                        if (target.isPartialTransfer) {
                            "This cancels the transfer and permanently deletes downloaded partial files$sizeNote from storage."
                        } else {
                            "This permanently deletes downloaded game files$sizeNote from storage. " +
                                "Your Steam Cloud saves and local save backups will not be affected."
                        },
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.onSurfaceVariant,
                )
                Column(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(colors.surfaceContainer)
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = "FOLDER TO DELETE",
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                        color = colors.onSurfaceVariant,
                    )
                    Text(
                        text = target.installDirectory,
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                        color = colors.onSurface,
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = onConfirm,
                shape = CircleShape,
                colors = ButtonDefaults.buttonColors(containerColor = semantic.danger, contentColor = Color.White),
            ) {
                Text("Delete Files")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BranchPickerSheet(
    branches: List<BranchInfo>,
    selectedBranch: String,
    onSelect: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = colors.surface,
    ) {
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = "Select Steam Branch",
                style = MaterialTheme.typography.titleLarge,
                color = colors.onSurface,
                modifier = Modifier.padding(bottom = 6.dp),
            )
            Column(
                modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                branches.forEachIndexed { idx, branch ->
                    val selected = branch.name == selectedBranch
                    ExpressiveSurfaceCard(
                        shape = groupedCardShape(idx, branches.size),
                        containerColor = if (selected) colors.primaryContainer.copy(alpha = 0.55f) else expressiveCardColor(),
                        onClick = { onSelect(branch.name) },
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            RadioButton(
                                selected = selected,
                                onClick = { onSelect(branch.name) },
                            )
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Text(
                                        text = if (branch.name == "public") "public (default)" else branch.name,
                                        style = MaterialTheme.typography.titleSmall,
                                        color = colors.onSurface,
                                    )
                                    if (branch.passwordRequired) {
                                        Icon(
                                            imageVector = Icons.Rounded.Lock,
                                            contentDescription = "Password protected",
                                            tint = colors.onSurfaceVariant,
                                            modifier = Modifier.size(14.dp),
                                        )
                                    }
                                }
                                Text(
                                    text =
                                        "Build ${branch.buildId} · Updated ${Formatters.formatTimestamp(
                                            branch.timeUpdatedEpochSec * 1000L,
                                        )}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = colors.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CloudSavesTabContent(
    state: GameDetailUiState,
    onPickFolder: () -> Unit,
    onResetFolder: () -> Unit,
    onDownloadEntry: (CloudSyncEntry) -> Unit,
    onRequestDeleteEntry: (CloudSyncEntry) -> Unit,
    onRequestDeleteAllLocal: () -> Unit,
    onRefresh: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val semantic = DepotTheme.colors
    val localCount = state.cloudEntries.count { it.localSizeBytes != null }
    val syncedCount = state.cloudEntries.count { it.syncState == SaveSyncState.SYNCED }
    val modifiedCount =
        state.cloudEntries.count {
            it.syncState == SaveSyncState.LOCAL_NEWER || it.syncState == SaveSyncState.LOCAL_ONLY
        }
    val cloudNewCount =
        state.cloudEntries.count {
            it.syncState == SaveSyncState.CLOUD_ONLY || it.syncState == SaveSyncState.CLOUD_NEWER
        }
    val distinctCloudPrefixes =
        state.cloudEntries
            .filter { it.cloudFile != null }
            .map { it.pathPrefix.trimEnd('/') }
            .distinct()
    val hasMultiplePrefixes = distinctCloudPrefixes.size > 1
    val cloudPrefix =
        if (hasMultiplePrefixes) {
            ""
        } else {
            distinctCloudPrefixes.firstOrNull().orEmpty()
        }

    PullToRefreshBox(
        isRefreshing = state.isLoadingCloud,
        onRefresh = onRefresh,
        modifier = Modifier.fillMaxSize(),
    ) {
        Column(
            modifier =
                Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 6.dp)
                    .padding(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // Sync Summary Strip matching Paper Artboard 04
            ExpressiveSurfaceCard(shape = RoundedCornerShape(14.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        SummaryDotItem(count = syncedCount, label = "Synced", color = semantic.success)
                        SummaryDotItem(count = modifiedCount, label = "Mod", color = semantic.warning)
                        SummaryDotItem(count = cloudNewCount, label = "New", color = colors.primary)
                    }
                    StatusPill(
                        text = if (state.autoSnapshotEnabled) "BACKUP ON" else "BACKUP OFF",
                        textColor = if (state.autoSnapshotEnabled) semantic.success else semantic.warning,
                        backgroundColor = if (state.autoSnapshotEnabled) semantic.successSoft else semantic.warningSoft,
                    )
                }
            }

            // Mapped Local Save Folder card
            ExpressiveSurfaceCard(shape = RoundedCornerShape(20.dp)) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 13.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = "Mapped Local Save Folder",
                                style = MaterialTheme.typography.titleSmall,
                                color = colors.onSurface,
                            )
                            Text(
                                text = state.mappedSaveFolderLabel.ifBlank { "Default SteamDepot saves folder" },
                                style = MaterialTheme.typography.labelSmall,
                                color = colors.onSurfaceVariant,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Box(
                            modifier =
                                Modifier
                                    .clip(CircleShape)
                                    .background(colors.surfaceContainer)
                                    .clickable(onClick = onPickFolder)
                                    .padding(horizontal = 12.dp, vertical = 6.dp),
                        ) {
                            Text(
                                text = "Change",
                                style = MaterialTheme.typography.labelLarge.copy(fontSize = 12.sp),
                                color = colors.onSurface,
                            )
                        }
                    }
                    if (state.mappedSaveFolderLabel.startsWith("SAF:")) {
                        TextButton(
                            onClick = onResetFolder,
                            contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp),
                        ) {
                            Text("Reset to default /SteamDepot/saves/${state.appId}", fontSize = 12.sp)
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                SectionLabel(
                    text = cloudPrefix.ifBlank { "Steam Cloud Files" },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).padding(end = 8.dp),
                )
                if (localCount > 0) {
                    Row(
                        modifier =
                            Modifier
                                .clip(CircleShape)
                                .background(semantic.dangerSoft)
                                .clickable(enabled = state.cloudOperationLabel == null, onClick = onRequestDeleteAllLocal)
                                .padding(horizontal = 10.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.DeleteOutline,
                            contentDescription = "Delete all local saves",
                            tint = semantic.danger,
                            modifier = Modifier.size(13.dp),
                        )
                        Text(
                            text = "Clear Local ($localCount)",
                            style = MaterialTheme.typography.labelLarge.copy(fontSize = 11.sp),
                            color = semantic.danger,
                        )
                    }
                }
            }

            if (state.isLoadingCloud && state.cloudEntries.isEmpty()) {
                DetailSectionSkeleton()
            } else if (state.cloudEntries.isEmpty()) {
                ExpressiveSurfaceCard(shape = RoundedCornerShape(20.dp)) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = "No cloud or local save files found yet.",
                            style = MaterialTheme.typography.titleSmall,
                            color = colors.onSurface,
                        )
                        Text(
                            text =
                                "Sign into Steam to enumerate Steam Cloud saves for AppID ${state.appId}, " +
                                    "or map a local save directory above.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.onSurfaceVariant,
                        )
                        FilledTonalButton(onClick = onRefresh, shape = CircleShape) {
                            Text("Refresh Cloud Saves")
                        }
                    }
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    val actionsEnabled = state.cloudOperationLabel == null && state.downloadingCloudPaths.isEmpty()
                    state.cloudEntries.forEachIndexed { index, entry ->
                        CloudFileRow(
                            entry = entry,
                            showPathPrefix = hasMultiplePrefixes,
                            shape = groupedCardShape(index, state.cloudEntries.size),
                            actionsEnabled = actionsEnabled,
                            isDownloading = entry.relativePath in state.downloadingCloudPaths,
                            onDownloadCloud = { onDownloadEntry(entry) },
                            onDeleteLocal = { onRequestDeleteEntry(entry) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SummaryDotItem(
    count: Int,
    label: String,
    color: Color,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Box(modifier = Modifier.size(7.dp).clip(CircleShape).background(color))
        Text(
            text = "$count $label",
            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}

@Composable
private fun CloudFileRow(
    entry: CloudSyncEntry,
    showPathPrefix: Boolean,
    shape: RoundedCornerShape,
    actionsEnabled: Boolean,
    isDownloading: Boolean,
    onDownloadCloud: () -> Unit,
    onDeleteLocal: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val semantic = DepotTheme.colors
    val (pillLabel, pillFg, pillBg) =
        when (entry.syncState) {
            SaveSyncState.SYNCED -> Triple("SYNCED", semantic.success, semantic.successSoft)
            SaveSyncState.CLOUD_ONLY -> Triple("CLOUD", colors.onPrimaryContainer, colors.primaryContainer)
            SaveSyncState.LOCAL_ONLY -> Triple("LOCAL NEW", semantic.warning, semantic.warningSoft)
            SaveSyncState.LOCAL_NEWER -> Triple("MODIFIED", semantic.warning, semantic.warningSoft)
            SaveSyncState.CLOUD_NEWER -> Triple("OUTDATED", colors.onPrimaryContainer, colors.primaryContainer)
        }

    val displaySize = entry.cloudFile?.sizeBytes ?: entry.localSizeBytes ?: 0L
    val displayTime = entry.cloudFile?.timestampMs ?: entry.localModifiedMs ?: 0L
    val displaySha = entry.cloudFile?.sha1Hex ?: entry.localSha1Hex.orEmpty()
    val hasLocalFile = entry.localSizeBytes != null
    val hasCloudFile = entry.cloudFile != null
    val downloadTint =
        when (entry.syncState) {
            SaveSyncState.CLOUD_ONLY, SaveSyncState.CLOUD_NEWER -> colors.primary
            SaveSyncState.LOCAL_NEWER -> semantic.warning
            else -> colors.onSurfaceVariant.copy(alpha = 0.72f)
        }
    val prefixPart =
        if (showPathPrefix && hasCloudFile) {
            "${entry.pathPrefix.trimEnd('/').ifBlank { "root" }} · "
        } else {
            ""
        }

    ExpressiveSurfaceCard(shape = shape) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 13.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    text = entry.relativePath,
                    style = MaterialTheme.typography.labelLarge.copy(fontFamily = FontFamily.Monospace),
                    color = colors.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text =
                        "$prefixPart${Formatters.formatBytes(displaySize)} · ${Formatters.formatTimestamp(displayTime)} · " +
                            Formatters.shortSha(displaySha).take(4),
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            StatusPill(
                text = pillLabel,
                textColor = pillFg,
                backgroundColor = pillBg,
                minWidth = 70.dp,
            )
            // Fixed-width trailing action lane so status pills align vertically across all rows
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Box(
                    modifier = Modifier.size(30.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    if (isDownloading) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = colors.primary,
                        )
                    } else if (hasCloudFile) {
                        IconButton(
                            onClick = onDownloadCloud,
                            enabled = actionsEnabled,
                            modifier = Modifier.size(30.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.CloudDownload,
                                contentDescription = "Download ${entry.relativePath} from Steam Cloud",
                                tint = downloadTint,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                }
                Box(
                    modifier = Modifier.size(30.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    if (hasLocalFile) {
                        IconButton(
                            onClick = onDeleteLocal,
                            enabled = actionsEnabled,
                            modifier = Modifier.size(30.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.DeleteOutline,
                                contentDescription = "Delete local ${entry.relativePath}",
                                tint = colors.onSurfaceVariant,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ConfirmOverwriteLocalSaveDialog(
    entry: CloudSyncEntry,
    autoSnapshotEnabled: Boolean,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val semantic = DepotTheme.colors
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Overwrite newer local save?") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = entry.relativePath,
                    style = MaterialTheme.typography.labelLarge.copy(fontFamily = FontFamily.Monospace),
                    color = colors.onSurface,
                )
                Text(
                    text =
                        if (autoSnapshotEnabled) {
                            "Your local file is newer than the Steam Cloud copy. A local zip snapshot will be saved before overwriting it."
                        } else {
                            "Your local file is newer than the Steam Cloud copy. Auto-snapshot is disabled, so local changes will be replaced."
                        },
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            Button(
                onClick = onConfirm,
                shape = CircleShape,
                colors = ButtonDefaults.buttonColors(containerColor = semantic.warning, contentColor = Color.White),
            ) {
                Text("Download & Overwrite")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        },
    )
}

@Composable
private fun SnapshotsTabContent(
    snapshots: List<SaveSnapshot>,
    onRestore: (SaveSnapshot) -> Unit,
    onDelete: (SaveSnapshot) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Column(
        modifier =
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 6.dp)
                .padding(bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        SectionLabel("Local Zip Snapshots · ${snapshots.size}", modifier = Modifier.padding(horizontal = 4.dp))
        if (snapshots.isEmpty()) {
            ExpressiveSurfaceCard(shape = RoundedCornerShape(20.dp)) {
                Text(
                    text =
                        "No snapshots recorded for this game yet. Steam Depot automatically saves a " +
                            "timestamped zip snapshot before overwriting local saves during a cloud pull or push.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.onSurfaceVariant,
                    modifier = Modifier.padding(16.dp),
                )
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                snapshots.forEachIndexed { index, snapshot ->
                    ExpressiveSurfaceCard(shape = groupedCardShape(index, snapshots.size)) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    text = snapshot.id,
                                    style = MaterialTheme.typography.labelLarge.copy(fontFamily = FontFamily.Monospace),
                                    color = colors.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text =
                                        "${snapshot.fileCount} files · ${Formatters.formatBytes(snapshot.sizeBytes)} · " +
                                            Formatters.formatTimestamp(snapshot.createdAtMs),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = colors.onSurfaceVariant,
                                )
                            }
                            IconButton(onClick = { onRestore(snapshot) }) {
                                Icon(
                                    imageVector = Icons.Rounded.Restore,
                                    contentDescription = "Restore snapshot",
                                    tint = colors.primary,
                                )
                            }
                            IconButton(onClick = { onDelete(snapshot) }) {
                                Icon(
                                    imageVector = Icons.Rounded.DeleteOutline,
                                    contentDescription = "Delete snapshot",
                                    tint = colors.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DeleteLocalSavesDialog(
    entries: List<CloudSyncEntry>,
    defaultBackupEnabled: Boolean,
    onConfirm: (backupFirst: Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val semantic = DepotTheme.colors
    var backupBeforeDelete by rememberSaveable(entries.size, defaultBackupEnabled) {
        mutableStateOf(defaultBackupEnabled)
    }
    val localOnlyCount = entries.count { it.syncState == SaveSyncState.LOCAL_ONLY }
    val single = entries.singleOrNull()

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text =
                    if (single != null) {
                        "Delete local save file?"
                    } else {
                        "Delete ${entries.size} local save files?"
                    },
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (single != null) {
                    Text(
                        text = single.relativePath,
                        style = MaterialTheme.typography.labelLarge.copy(fontFamily = FontFamily.Monospace),
                        color = colors.onSurface,
                    )
                }
                Text(
                    text = "Only local file(s) on this device will be removed. Your Steam Cloud saves will not be affected.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.onSurfaceVariant,
                )
                if (localOnlyCount > 0) {
                    Text(
                        text =
                            if (localOnlyCount == 1 && single != null) {
                                "Warning: This file only exists locally and has not been pushed to Steam Cloud."
                            } else {
                                "Warning: $localOnlyCount of these file(s) exist only locally and are not in Steam Cloud."
                            },
                        style = MaterialTheme.typography.bodySmall,
                        color = semantic.warning,
                    )
                }
                Row(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(colors.surfaceContainer)
                            .clickable { backupBeforeDelete = !backupBeforeDelete }
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(
                        checked = backupBeforeDelete,
                        onCheckedChange = { backupBeforeDelete = it },
                    )
                    Text(
                        text = "Save a zip backup before deleting",
                        style = MaterialTheme.typography.labelLarge,
                        color = colors.onSurface,
                        modifier = Modifier.padding(start = 4.dp),
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(backupBeforeDelete) },
                shape = CircleShape,
                colors = ButtonDefaults.buttonColors(containerColor = semantic.danger, contentColor = Color.White),
            ) {
                Text("Delete Local")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        },
    )
}

@Composable
private fun PushConfirmationDialog(
    candidates: List<CloudUploadCandidate>,
    autoSnapshotEnabled: Boolean,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val semantic = DepotTheme.colors
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Push ${candidates.size} File(s) to Steam Cloud?") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text =
                        if (autoSnapshotEnabled) {
                            "A local backup zip snapshot will be created before uploading these files to your Steam Cloud account:"
                        } else {
                            "Review carefully — uploading will overwrite matching Steam Cloud files:"
                        },
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.onSurfaceVariant,
                )
                candidates.take(8).forEach { item ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = item.relativePath,
                            style = MaterialTheme.typography.labelSmall,
                            modifier = Modifier.weight(1f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = if (item.isOverwrite) "OVERWRITE" else "NEW",
                            style = MaterialTheme.typography.labelMedium,
                            color = if (item.isOverwrite) semantic.warning else semantic.success,
                        )
                    }
                }
                if (candidates.size > 8) {
                    Text(
                        text = "...and ${candidates.size - 8} more file(s)",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.onSurfaceVariant,
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = onConfirm,
                shape = CircleShape,
            ) {
                Text("Upload to Steam Cloud")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        },
    )
}

private fun formatOsDisplayName(osKey: String): String =
    when (osKey.lowercase()) {
        "windows" -> "Windows"
        "linux" -> "Linux"
        "macos" -> "macOS"
        else -> osKey.replaceFirstChar(Char::uppercase)
    }
