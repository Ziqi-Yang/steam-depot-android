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
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.CloudUpload
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Restore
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GameDetailScreen(
    state: GameDetailUiState,
    hasAllFilesAccess: Boolean,
    defaultDownloadRootPath: String,
    externalStorageRootPath: String,
    listSubdirectories: (File) -> List<File>,
    onRequestAllFilesAccess: () -> Unit,
    onBack: () -> Unit,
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
    onBindSaveTreeUri: (android.net.Uri) -> Unit,
    onResetSaveFolder: () -> Unit,
    onPullCloudSaves: () -> Unit,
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
    var isHeroExpanded by rememberSaveable { mutableStateOf(true) }
    var showPermissionGate by rememberSaveable { mutableStateOf(false) }
    var showInstallDirPicker by rememberSaveable { mutableStateOf(false) }
    var showBranchSheet by rememberSaveable { mutableStateOf(false) }
    var pendingDeleteEntries by remember { mutableStateOf<List<CloudSyncEntry>?>(null) }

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

    val availablePlatforms = details?.availablePlatforms ?: GameDetails.CANONICAL_PLATFORMS
    val selectedDepots =
        details
            ?.depots
            ?.filter { it.depotId in state.selectedDepotIds }
            .orEmpty()
    val estimatedSizeBytes = selectedDepots.sumOf { it.sizeForBranch(state.selectedBranch) }
    val pushCount = CloudDiffCalculator.buildPushPlan(state.cloudEntries).size
    val hasDownloadableDepots = details == null || (availablePlatforms.isNotEmpty() && state.selectedDepotIds.isNotEmpty())

    Scaffold(
        containerColor = colors.surface,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        bottomBar = {
            when (activeTab) {
                0 -> {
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
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            val sizePart =
                                if (estimatedSizeBytes > 0L) " ${Formatters.formatBytes(estimatedSizeBytes)}" else ""
                            val osLabel = formatOsDisplayName(state.selectedOs)
                            val buttonText =
                                when {
                                    details != null && availablePlatforms.isEmpty() -> "No Downloadable Depots"
                                    details != null && state.selectedDepotIds.isEmpty() -> "Select at Least 1 Depot"
                                    else -> "Download$sizePart · $osLabel"
                                }
                            Button(
                                onClick = {
                                    if (!hasAllFilesAccess) {
                                        showPermissionGate = true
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

                1 -> {
                    val pullEnabled = state.cloudOperationLabel == null && state.cloudEntries.any { it.cloudFile != null }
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
                                        text = "Pull Cloud",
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
                        heroBannerUrl = heroBannerUrl,
                        headerImageUrl = headerImageUrl,
                        isRefreshing = headerRefreshing,
                        onBack = onBack,
                        onToggleExpand = { isHeroExpanded = false },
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
                        onToggleExpand = { isHeroExpanded = true },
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
                    )
                }

                1 -> {
                    CloudSavesTabContent(
                        state = state,
                        onPickFolder = { folderPicker.launch(null) },
                        onResetFolder = onResetSaveFolder,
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
private fun DepotsTabContent(
    state: GameDetailUiState,
    availablePlatforms: List<String>,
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
) {
    val colors = MaterialTheme.colorScheme
    if (state.isLoadingDetails && state.details == null) {
        DetailSectionSkeleton()
        return
    }

    val details = state.details
    val branches = details?.branches.orEmpty()
    val activeBranchInfo = branches.firstOrNull { it.name == state.selectedBranch }
    val matchingDepots =
        if (availablePlatforms.isEmpty() && details != null) {
            emptyList()
        } else {
            details?.depots?.filter { it.matchesOs(state.selectedOs) }.orEmpty()
        }

    Column(
        modifier =
            Modifier
                .fillMaxSize()
                .verticalScroll(scrollState)
                .padding(horizontal = 16.dp, vertical = 6.dp)
                .padding(bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        // Grouped Platform + Branch M3 Expressive card (Artboard 03)
        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            ExpressiveSurfaceCard(shape = groupedCardShape(0, 2)) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    SectionLabel("Target Platform")
                    when {
                        availablePlatforms.isEmpty() && details != null -> {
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
                                Text(
                                    text = formatOsDisplayName(onlyPlatform),
                                    style = MaterialTheme.typography.titleSmall,
                                    color = colors.onSurface,
                                )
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
                                    Box(
                                        modifier =
                                            Modifier
                                                .weight(1f)
                                                .height(38.dp)
                                                .clip(CircleShape)
                                                .background(if (selected) colors.primary else colors.surfaceContainer)
                                                .clickable { onSelectOs(key) },
                                        contentAlignment = Alignment.Center,
                                    ) {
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
                        text =
                            if (details == null) {
                                "Depot metadata has not been loaded (offline or Steam request failed). " +
                                    "Sign in and refresh or let DepotDownloader resolve matching depots automatically."
                            } else {
                                "No depots available for ${formatOsDisplayName(state.selectedOs)}."
                            },
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.onSurfaceVariant,
                        modifier = Modifier.padding(16.dp),
                    )
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    matchingDepots.forEachIndexed { index, depot ->
                        val checked = depot.depotId in state.selectedDepotIds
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
                                        Text(
                                            text = depot.name.ifBlank { "Depot ${depot.depotId}" },
                                            style = MaterialTheme.typography.titleSmall,
                                            color = colors.onSurface,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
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
    val cloudPrefix =
        state.cloudEntries
            .firstOrNull { it.pathPrefix.isNotBlank() }
            ?.pathPrefix
            ?.trimEnd('/')
            .orEmpty()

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
                    state.cloudEntries.forEachIndexed { index, entry ->
                        CloudFileRow(
                            entry = entry,
                            shape = groupedCardShape(index, state.cloudEntries.size),
                            deleteEnabled = state.cloudOperationLabel == null,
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
    shape: RoundedCornerShape,
    deleteEnabled: Boolean,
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

    ExpressiveSurfaceCard(shape = shape) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 13.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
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
                        "${Formatters.formatBytes(displaySize)} · ${Formatters.formatTimestamp(displayTime)} · " +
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
                minWidth = 76.dp,
            )
            // Fixed-width trailing lane so status pills align vertically across all rows (Artboard 04)
            Box(
                modifier = Modifier.size(30.dp),
                contentAlignment = Alignment.Center,
            ) {
                if (hasLocalFile) {
                    IconButton(
                        onClick = onDeleteLocal,
                        enabled = deleteEnabled,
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
