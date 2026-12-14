package com.steamdepot.android.ui.detail

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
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
import com.steamdepot.android.library.GameDetails
import com.steamdepot.android.ui.components.AllFilesAccessDialog
import com.steamdepot.android.ui.components.BorderedContainer
import com.steamdepot.android.ui.components.DirectoryPickerDialog
import com.steamdepot.android.ui.components.GameThumbnail
import com.steamdepot.android.ui.components.SectionLabel
import com.steamdepot.android.ui.components.SegmentedTabs
import com.steamdepot.android.ui.components.StatusPill
import com.steamdepot.android.ui.theme.LocalMaritimePalette
import com.steamdepot.android.util.Formatters
import java.io.File

@Composable
fun GameDetailScreen(
    state: GameDetailUiState,
    hasAllFilesAccess: Boolean,
    defaultDownloadRootPath: String,
    externalStorageRootPath: String,
    listSubdirectories: (File) -> List<File>,
    onRequestAllFilesAccess: () -> Unit,
    onBack: () -> Unit,
    onSelectOs: (String) -> Unit,
    onSelectBranch: (String) -> Unit,
    onBranchPasswordChange: (String) -> Unit,
    onToggleDepot: (Int) -> Unit,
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
) {
    val palette = LocalMaritimePalette.current
    var activeTab by rememberSaveable { mutableIntStateOf(0) }
    var showPermissionGate by rememberSaveable { mutableStateOf(false) }
    var showInstallDirPicker by rememberSaveable { mutableStateOf(false) }
    var pendingDeleteEntries by remember { mutableStateOf<List<CloudSyncEntry>?>(null) }

    val folderPicker =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
            if (uri != null) onBindSaveTreeUri(uri)
        }

    val details = state.details
    val availablePlatforms = details?.availablePlatforms ?: GameDetails.CANONICAL_PLATFORMS
    val selectedDepots =
        details
            ?.depots
            ?.filter { it.depotId in state.selectedDepotIds }
            .orEmpty()
    val estimatedSizeBytes = selectedDepots.sumOf { it.maxSizeBytes }
    val pushCount = CloudDiffCalculator.buildPushPlan(state.cloudEntries).size
    val hasDownloadableDepots = details == null || (availablePlatforms.isNotEmpty() && state.selectedDepotIds.isNotEmpty())

    Scaffold(
        containerColor = palette.bg,
        // Outer SteamDepotRoot Scaffold already handles system bar insets
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        bottomBar = {
            when (activeTab) {
                0 -> {
                    Column(modifier = Modifier.fillMaxWidth().background(palette.bg)) {
                        HorizontalDivider(color = palette.border)
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            val sizePart =
                                if (estimatedSizeBytes > 0L) " ${Formatters.formatBytes(estimatedSizeBytes)}" else ""
                            val osLabel = formatOsDisplayName(state.selectedOs)
                            val buttonText =
                                when {
                                    details != null && availablePlatforms.isEmpty() -> "No Downloadable Depots"
                                    details != null && state.selectedDepotIds.isEmpty() -> "Select at Least 1 Depot"
                                    else -> "Download$sizePart ($osLabel)"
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
                                shape = RoundedCornerShape(12.dp),
                                colors =
                                    ButtonDefaults.buttonColors(
                                        containerColor = palette.primary,
                                        contentColor = palette.onPrimary,
                                    ),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Download,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp).padding(end = 4.dp),
                                )
                                Text(
                                    text = buttonText,
                                    style = MaterialTheme.typography.labelLarge.copy(fontSize = 15.sp),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            Text(
                                text =
                                    if (!hasAllFilesAccess) {
                                        "All Files Access will be requested before downloading to Download/"
                                    } else if (state.verifyChecksums) {
                                        "SHA-1 verified · Foreground service"
                                    } else {
                                        "Fast transfer · Foreground service"
                                    },
                                style = MaterialTheme.typography.labelSmall,
                                color = if (!hasAllFilesAccess) palette.warning else palette.muted,
                                textAlign = TextAlign.Center,
                            )
                        }
                    }
                }

                1 -> {
                    val pullEnabled = state.cloudOperationLabel == null && state.cloudEntries.any { it.cloudFile != null }
                    val pushEnabled = state.cloudOperationLabel == null && pushCount > 0
                    Column(modifier = Modifier.fillMaxWidth().background(palette.bg)) {
                        HorizontalDivider(color = palette.border)
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 14.dp),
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
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                                    shape = RoundedCornerShape(12.dp),
                                    colors =
                                        ButtonDefaults.buttonColors(
                                            containerColor = palette.primary,
                                            contentColor = palette.onPrimary,
                                        ),
                                ) {
                                    Text(
                                        text = "Pull from Cloud",
                                        maxLines = 1,
                                        softWrap = false,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                OutlinedButton(
                                    onClick = onRequestPushReview,
                                    enabled = pushEnabled,
                                    modifier = Modifier.weight(1f).height(48.dp),
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                                    shape = RoundedCornerShape(12.dp),
                                    border =
                                        ButtonDefaults
                                            .outlinedButtonBorder(enabled = pushEnabled)
                                            .copy(
                                                brush = SolidColor(if (pushEnabled) palette.primary else palette.border),
                                            ),
                                ) {
                                    Text(
                                        text = if (pushCount > 0) "Review Push ($pushCount)" else "Up to Date",
                                        color = if (pushEnabled) palette.primary else palette.muted,
                                        maxLines = 1,
                                        softWrap = false,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                            Text(
                                text =
                                    if (state.autoSnapshotEnabled) {
                                        "Automatic zip snapshot saved before any overwrite"
                                    } else {
                                        "Auto-snapshot disabled in Settings"
                                    },
                                style = MaterialTheme.typography.labelSmall,
                                color = if (state.autoSnapshotEnabled) palette.success else palette.warning,
                                textAlign = TextAlign.Center,
                            )
                        }
                    }
                }

                else -> {
                    Unit
                }
            }
        },
    ) { innerPadding ->
        Column(
            modifier =
                Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .background(palette.bg),
        ) {
            // Header matching Paper Artboards 03 & 04
            Column(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(
                        modifier = Modifier.clickable(onClick = onBack).padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowLeft,
                            contentDescription = "Back",
                            tint = MaterialTheme.colorScheme.onBackground,
                            modifier = Modifier.size(22.dp),
                        )
                        Text(
                            text = "Library",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onBackground,
                        )
                    }
                    Text(
                        text = "APP ${state.appId}",
                        style = MaterialTheme.typography.labelMedium,
                        color = palette.muted,
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    GameThumbnail(
                        appId = state.appId,
                        name = details?.name ?: "App ${state.appId}",
                        headerImageUrl =
                            details?.headerImageUrl
                                ?: "https://shared.fastly.steamstatic.com/store_item_assets/steam/apps/${state.appId}/header.jpg",
                        width = 72.dp,
                        height = 48.dp,
                    )
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        Text(
                            text = details?.name ?: "App ${state.appId}",
                            style = MaterialTheme.typography.titleLarge,
                            color = MaterialTheme.colorScheme.onBackground,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        val subtitle =
                            if (activeTab == 1) {
                                val totalBytes = state.cloudEntries.sumOf { it.cloudFile?.sizeBytes ?: 0L }
                                "${state.cloudEntries.size} files · ${Formatters.formatBytes(totalBytes)}"
                            } else {
                                buildList {
                                    details?.developer?.takeIf { it.isNotBlank() }?.let(::add)
                                    details?.latestBuildId?.takeIf { it > 0L }?.let { add("Build $it") }
                                    if (details?.hasCloudSaves == true) add("Cloud")
                                }.joinToString(" · ").ifBlank { "Steam Depot Metadata" }
                            }
                        Text(
                            text = subtitle,
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.muted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }

                SegmentedTabs(
                    options = listOf("Depots", "Cloud Saves", "Backups (${state.snapshots.size})"),
                    selectedIndex = activeTab,
                    onSelect = { activeTab = it },
                )
            }

            HorizontalDivider(color = palette.border)

            if (state.cloudOperationLabel != null) {
                Column(
                    modifier = Modifier.fillMaxWidth().background(palette.secondarySoft).padding(horizontal = 20.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = state.cloudOperationLabel,
                        style = MaterialTheme.typography.labelMedium,
                        color = palette.secondary,
                    )
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = palette.secondary)
                }
            }

            if (state.statusMessage != null) {
                BannerBox(
                    text = state.statusMessage,
                    textColor = palette.success,
                    bgColor = palette.successSoft,
                    onDismiss = onDismissMessage,
                )
            }

            if (state.errorMessage != null) {
                BannerBox(
                    text = state.errorMessage,
                    textColor = palette.danger,
                    bgColor = palette.dangerSoft,
                    onDismiss = onDismissMessage,
                )
            }

            when (activeTab) {
                0 -> {
                    DepotsTabContent(
                        state = state,
                        availablePlatforms = availablePlatforms,
                        onSelectOs = onSelectOs,
                        onSelectBranch = onSelectBranch,
                        onBranchPasswordChange = onBranchPasswordChange,
                        onToggleDepot = onToggleDepot,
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
        DirectoryPickerDialog(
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

private fun formatOsDisplayName(osKey: String): String =
    when (osKey.lowercase()) {
        "windows" -> "Windows"
        "linux" -> "Linux"
        "macos" -> "macOS"
        else -> osKey.replaceFirstChar(Char::uppercase)
    }

@Composable
private fun DepotsTabContent(
    state: GameDetailUiState,
    availablePlatforms: List<String>,
    onSelectOs: (String) -> Unit,
    onSelectBranch: (String) -> Unit,
    onBranchPasswordChange: (String) -> Unit,
    onToggleDepot: (Int) -> Unit,
    onTogglePinManifest: () -> Unit,
    onSetPinnedManifest: (Int, String) -> Unit,
    onToggleVerify: (Boolean) -> Unit,
    onChangeInstallDirectory: () -> Unit,
) {
    val palette = LocalMaritimePalette.current
    var branchMenuExpanded by rememberSaveable { mutableStateOf(false) }

    if (state.isLoadingDetails) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator(color = palette.primary)
        }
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
                .verticalScroll(rememberScrollState())
                .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SectionLabel("Target Platform")
            when {
                availablePlatforms.isEmpty() && details != null -> {
                    BorderedContainer(backgroundColor = palette.surface) {
                        Text(
                            text = "No downloadable Windows, Linux, or macOS depots are listed for this AppID.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = palette.muted,
                            modifier = Modifier.padding(14.dp),
                        )
                    }
                }

                availablePlatforms.size == 1 -> {
                    val onlyPlatform = availablePlatforms.first()
                    Row(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(palette.surface)
                                .border(1.dp, palette.border, RoundedCornerShape(10.dp))
                                .padding(horizontal = 14.dp, vertical = 11.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = formatOsDisplayName(onlyPlatform),
                            style = MaterialTheme.typography.labelLarge.copy(fontSize = 14.sp),
                            color = MaterialTheme.colorScheme.onBackground,
                        )
                        StatusPill(
                            text = "ONLY AVAILABLE",
                            textColor = palette.secondary,
                            backgroundColor = palette.secondarySoft,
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
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(if (selected) palette.primary else palette.surface)
                                        .border(
                                            width = 1.dp,
                                            color = if (selected) palette.primary else palette.border,
                                            shape = RoundedCornerShape(8.dp),
                                        ).clickable { onSelectOs(key) }
                                        .padding(vertical = 10.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = formatOsDisplayName(key),
                                    style = MaterialTheme.typography.labelLarge,
                                    color = if (selected) palette.onPrimary else MaterialTheme.colorScheme.onBackground,
                                    maxLines = 1,
                                    softWrap = false,
                                )
                            }
                        }
                    }
                }
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SectionLabel("Branch & Build")
            Box {
                Row(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(palette.surface)
                            .border(1.dp, palette.border, RoundedCornerShape(10.dp))
                            .clickable(enabled = branches.isNotEmpty()) { branchMenuExpanded = true }
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text =
                                if (state.selectedBranch == "public") {
                                    "public (default)"
                                } else {
                                    state.selectedBranch
                                },
                            style = MaterialTheme.typography.labelLarge.copy(fontSize = 14.sp),
                            color = MaterialTheme.colorScheme.onBackground,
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
                            color = palette.muted,
                        )
                    }
                    Icon(
                        imageVector = Icons.Rounded.KeyboardArrowDown,
                        contentDescription = null,
                        tint = palette.muted,
                    )
                }

                DropdownMenu(
                    expanded = branchMenuExpanded,
                    onDismissRequest = { branchMenuExpanded = false },
                ) {
                    branches.forEach { branch ->
                        DropdownMenuItem(
                            text = {
                                Column {
                                    Text(branch.name, fontWeight = FontWeight.SemiBold)
                                    Text(
                                        text = "Build ${branch.buildId}${if (branch.passwordRequired) " · Password" else ""}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = palette.muted,
                                    )
                                }
                            },
                            onClick = {
                                onSelectBranch(branch.name)
                                branchMenuExpanded = false
                            },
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
                    shape = RoundedCornerShape(10.dp),
                )
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                SectionLabel("Depots (${state.selectedDepotIds.size} selected)")
                Text(
                    text = if (state.showPinManifestInputs) "HIDE PINNING" else "PIN MANIFEST",
                    style = MaterialTheme.typography.labelMedium,
                    color = palette.secondary,
                    modifier = Modifier.clickable(onClick = onTogglePinManifest),
                )
            }

            if (matchingDepots.isEmpty()) {
                BorderedContainer(backgroundColor = palette.surface) {
                    Text(
                        text =
                            if (details == null) {
                                "Depot metadata has not been loaded (offline or Steam request failed). " +
                                    "Sign in and refresh or let DepotDownloader resolve matching depots automatically."
                            } else {
                                "No depots available for ${formatOsDisplayName(state.selectedOs)}."
                            },
                        style = MaterialTheme.typography.bodyMedium,
                        color = palette.muted,
                        modifier = Modifier.padding(14.dp),
                    )
                }
            } else {
                BorderedContainer {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        matchingDepots.forEachIndexed { index, depot ->
                            val checked = depot.depotId in state.selectedDepotIds
                            Column(
                                modifier =
                                    Modifier
                                        .fillMaxWidth()
                                        .clickable { onToggleDepot(depot.depotId) }
                                        .padding(horizontal = 14.dp, vertical = 12.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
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
                                            text = "Depot ${depot.depotId}",
                                            style = MaterialTheme.typography.labelLarge.copy(fontFamily = FontFamily.Monospace),
                                            color = MaterialTheme.colorScheme.onBackground,
                                        )
                                        val sizeStr =
                                            if (depot.maxSizeBytes > 0L) " · ${Formatters.formatBytes(depot.maxSizeBytes)}" else ""
                                        Text(
                                            text = "${depot.name}$sizeStr",
                                            style = MaterialTheme.typography.bodyMedium.copy(fontSize = 12.sp),
                                            color = palette.muted,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                    Box(
                                        modifier =
                                            Modifier
                                                .size(22.dp)
                                                .clip(RoundedCornerShape(5.dp))
                                                .background(if (checked) palette.primary else palette.surface)
                                                .border(
                                                    width = 1.dp,
                                                    color = if (checked) palette.primary else palette.border,
                                                    shape = RoundedCornerShape(5.dp),
                                                ),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        if (checked) {
                                            Icon(
                                                imageVector = Icons.Rounded.Check,
                                                contentDescription = null,
                                                tint = palette.onPrimary,
                                                modifier = Modifier.size(14.dp),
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
                                        shape = RoundedCornerShape(8.dp),
                                    )
                                }
                            }
                            if (index < matchingDepots.lastIndex) {
                                HorizontalDivider(color = palette.border)
                            }
                        }
                    }
                }
            }
        }

        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(palette.surface)
                    .border(1.dp, palette.border, RoundedCornerShape(10.dp))
                    .clickable(onClick = onChangeInstallDirectory)
                    .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    text = "Destination Folder",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onBackground,
                )
                Text(
                    text = state.installDirectory,
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                    color = palette.muted,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Box(
                modifier =
                    Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(palette.bg)
                        .border(1.dp, palette.border, RoundedCornerShape(6.dp))
                        .padding(horizontal = 10.dp, vertical = 6.dp),
            ) {
                Text(
                    text = "Change",
                    style = MaterialTheme.typography.labelLarge.copy(fontSize = 12.sp),
                    color = MaterialTheme.colorScheme.onBackground,
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
                Text(
                    text = "Verify file checksums",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onBackground,
                )
                Text(
                    text = "Re-check existing files against depot manifest before finalizing.",
                    style = MaterialTheme.typography.bodyMedium.copy(fontSize = 12.sp),
                    color = palette.muted,
                )
            }
            Switch(checked = state.verifyChecksums, onCheckedChange = onToggleVerify)
        }
    }
}

@Composable
private fun CloudSavesTabContent(
    state: GameDetailUiState,
    onPickFolder: () -> Unit,
    onResetFolder: () -> Unit,
    onRequestDeleteEntry: (CloudSyncEntry) -> Unit,
    onRequestDeleteAllLocal: () -> Unit,
    onRefresh: () -> Unit,
) {
    val palette = LocalMaritimePalette.current
    val localCount = state.cloudEntries.count { it.localSizeBytes != null }
    val cloudPrefix =
        state.cloudEntries
            .firstOrNull { it.pathPrefix.isNotBlank() }
            ?.pathPrefix
            ?.trimEnd('/')
            .orEmpty()

    Column(
        modifier =
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(palette.surface)
                    .border(1.dp, palette.border, RoundedCornerShape(10.dp))
                    .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = "Mapped Local Save Folder",
                    style = MaterialTheme.typography.labelLarge.copy(fontSize = 12.sp),
                    color = MaterialTheme.colorScheme.onBackground,
                )
                Text(
                    text = state.mappedSaveFolderLabel.ifBlank { "Default SteamDepot saves folder" },
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                    color = palette.muted,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Box(
                modifier =
                    Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(palette.bg)
                        .border(1.dp, palette.border, RoundedCornerShape(6.dp))
                        .clickable(onClick = onPickFolder)
                        .padding(horizontal = 10.dp, vertical = 6.dp),
            ) {
                Text(
                    text = "Change",
                    style = MaterialTheme.typography.labelLarge.copy(fontSize = 12.sp),
                    color = MaterialTheme.colorScheme.onBackground,
                )
            }
        }

        if (state.mappedSaveFolderLabel.startsWith("SAF:")) {
            TextButton(onClick = onResetFolder) {
                Text("Reset to default /SteamDepot/saves/${state.appId}")
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                SectionLabel(
                    text = "Steam Cloud Files",
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                StatusPill(
                    text = if (state.autoSnapshotEnabled) "AUTO-BACKUP ON" else "BACKUP OFF",
                    textColor = if (state.autoSnapshotEnabled) palette.success else palette.warning,
                    backgroundColor = if (state.autoSnapshotEnabled) palette.successSoft else palette.warningSoft,
                )
            }
            if (cloudPrefix.isNotBlank()) {
                Text(
                    text = "Cloud path: $cloudPrefix",
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace, fontSize = 11.sp),
                    color = palette.muted,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (localCount > 0) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                ) {
                    Row(
                        modifier =
                            Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(palette.dangerSoft)
                                .clickable(enabled = state.cloudOperationLabel == null, onClick = onRequestDeleteAllLocal)
                                .padding(horizontal = 10.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.DeleteOutline,
                            contentDescription = "Delete all local saves",
                            tint = palette.danger,
                            modifier = Modifier.size(14.dp),
                        )
                        Text(
                            text = "Clear Local ($localCount)",
                            style = MaterialTheme.typography.labelMedium,
                            color = palette.danger,
                        )
                    }
                }
            }
        }

        if (state.isLoadingCloud) {
            Box(modifier = Modifier.fillMaxWidth().padding(vertical = 32.dp), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = palette.primary)
            }
        } else if (state.cloudEntries.isEmpty()) {
            BorderedContainer(backgroundColor = palette.surface) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = "No cloud or local save files found yet.",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onBackground,
                    )
                    Text(
                        text =
                            "Sign into Steam to enumerate Steam Cloud saves for AppID ${state.appId}, " +
                                "or map a local save directory above.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = palette.muted,
                    )
                    TextButton(onClick = onRefresh) {
                        Text("Refresh Cloud Saves")
                    }
                }
            }
        } else {
            BorderedContainer {
                Column(modifier = Modifier.fillMaxWidth()) {
                    state.cloudEntries.forEachIndexed { index, entry ->
                        CloudFileRow(
                            entry = entry,
                            deleteEnabled = state.cloudOperationLabel == null,
                            onDeleteLocal = { onRequestDeleteEntry(entry) },
                        )
                        if (index < state.cloudEntries.lastIndex) {
                            HorizontalDivider(color = palette.border)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CloudFileRow(
    entry: CloudSyncEntry,
    deleteEnabled: Boolean,
    onDeleteLocal: () -> Unit,
) {
    val palette = LocalMaritimePalette.current
    val (pillLabel, pillFg, pillBg) =
        when (entry.syncState) {
            SaveSyncState.SYNCED -> Triple("SYNCED", palette.success, palette.successSoft)
            SaveSyncState.CLOUD_ONLY -> Triple("CLOUD NEW", palette.secondary, palette.secondarySoft)
            SaveSyncState.LOCAL_ONLY -> Triple("LOCAL NEW", palette.warning, palette.warningSoft)
            SaveSyncState.LOCAL_NEWER -> Triple("MODIFIED", palette.warning, palette.warningSoft)
            SaveSyncState.CLOUD_NEWER -> Triple("OUTDATED", palette.secondary, palette.secondarySoft)
        }

    val displaySize = entry.cloudFile?.sizeBytes ?: entry.localSizeBytes ?: 0L
    val displayTime = entry.cloudFile?.timestampMs ?: entry.localModifiedMs ?: 0L
    val displaySha = entry.cloudFile?.sha1Hex ?: entry.localSha1Hex.orEmpty()
    val hasLocalFile = entry.localSizeBytes != null

    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(
                text = entry.relativePath,
                style = MaterialTheme.typography.labelLarge.copy(fontFamily = FontFamily.Monospace),
                color = MaterialTheme.colorScheme.onBackground,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = "${Formatters.formatBytes(
                    displaySize,
                )} · ${Formatters.formatTimestamp(displayTime)} · sha1:${Formatters.shortSha(displaySha)}",
                style = MaterialTheme.typography.labelSmall,
                color = palette.muted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        StatusPill(
            text = pillLabel,
            textColor = pillFg,
            backgroundColor = pillBg,
            minWidth = 80.dp,
        )
        if (hasLocalFile) {
            IconButton(
                onClick = onDeleteLocal,
                enabled = deleteEnabled,
                modifier = Modifier.size(32.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.DeleteOutline,
                    contentDescription = "Delete local ${entry.relativePath}",
                    tint = palette.muted,
                    modifier = Modifier.size(18.dp),
                )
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
    val palette = LocalMaritimePalette.current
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
                        color = MaterialTheme.colorScheme.onBackground,
                    )
                }
                Text(
                    text = "Only local file(s) on this device will be removed. Your Steam Cloud saves will not be affected.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = palette.muted,
                )
                if (localOnlyCount > 0) {
                    Text(
                        text =
                            if (localOnlyCount == 1 && single != null) {
                                "Warning: This file only exists locally and has not been pushed to Steam Cloud."
                            } else {
                                "Warning: $localOnlyCount of these file(s) exist only locally and are not in Steam Cloud."
                            },
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.warning,
                    )
                }
                Row(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(palette.surface)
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
                        color = MaterialTheme.colorScheme.onBackground,
                        modifier = Modifier.padding(start = 4.dp),
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(backupBeforeDelete) },
                colors =
                    ButtonDefaults.buttonColors(
                        containerColor = palette.danger,
                        contentColor = androidx.compose.ui.graphics.Color.White,
                    ),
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
private fun SnapshotsTabContent(
    snapshots: List<SaveSnapshot>,
    onRestore: (SaveSnapshot) -> Unit,
    onDelete: (SaveSnapshot) -> Unit,
) {
    val palette = LocalMaritimePalette.current
    Column(
        modifier =
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        SectionLabel("Local Zip Snapshots (${snapshots.size})")
        if (snapshots.isEmpty()) {
            BorderedContainer(backgroundColor = palette.surface) {
                Text(
                    text =
                        "No snapshots recorded for this game yet. Steam Depot automatically saves a " +
                            "timestamped zip snapshot before overwriting local saves during a cloud pull or push.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = palette.muted,
                    modifier = Modifier.padding(16.dp),
                )
            }
        } else {
            BorderedContainer {
                Column(modifier = Modifier.fillMaxWidth()) {
                    snapshots.forEachIndexed { index, snapshot ->
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    text = snapshot.id,
                                    style = MaterialTheme.typography.labelLarge.copy(fontFamily = FontFamily.Monospace),
                                    color = MaterialTheme.colorScheme.onBackground,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = "${snapshot.fileCount} files · ${Formatters.formatBytes(
                                        snapshot.sizeBytes,
                                    )} · ${Formatters.formatTimestamp(snapshot.createdAtMs)}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = palette.muted,
                                )
                            }
                            IconButton(onClick = { onRestore(snapshot) }) {
                                Icon(
                                    imageVector = Icons.Rounded.Restore,
                                    contentDescription = "Restore snapshot",
                                    tint = palette.primary,
                                )
                            }
                            IconButton(onClick = { onDelete(snapshot) }) {
                                Icon(
                                    imageVector = Icons.Rounded.DeleteOutline,
                                    contentDescription = "Delete snapshot",
                                    tint = palette.muted,
                                )
                            }
                        }
                        if (index < snapshots.lastIndex) {
                            HorizontalDivider(color = palette.border)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PushConfirmationDialog(
    candidates: List<CloudUploadCandidate>,
    autoSnapshotEnabled: Boolean,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val palette = LocalMaritimePalette.current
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
                    color = palette.muted,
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
                            color = if (item.isOverwrite) palette.warning else palette.success,
                        )
                    }
                }
                if (candidates.size > 8) {
                    Text(
                        text = "...and ${candidates.size - 8} more file(s)",
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.muted,
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = onConfirm,
                colors = ButtonDefaults.buttonColors(containerColor = palette.primary, contentColor = palette.onPrimary),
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

@Composable
private fun BannerBox(
    text: String,
    textColor: androidx.compose.ui.graphics.Color,
    bgColor: androidx.compose.ui.graphics.Color,
    onDismiss: () -> Unit,
) {
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .background(bgColor)
                .clickable(onClick = onDismiss)
                .padding(horizontal = 20.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium.copy(fontSize = 13.sp),
            color = textColor,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = "OK",
            style = MaterialTheme.typography.labelMedium,
            color = textColor,
            modifier = Modifier.padding(start = 12.dp),
        )
    }
}
