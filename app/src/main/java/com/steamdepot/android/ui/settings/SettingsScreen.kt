package com.steamdepot.android.ui.settings

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Backup
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Contrast
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.steamdepot.android.BuildConfig
import com.steamdepot.android.steam.AuthState
import com.steamdepot.android.steam.ConnectionState
import com.steamdepot.android.storage.LibraryViewMode
import com.steamdepot.android.storage.StorageManager
import com.steamdepot.android.storage.StorageSettings
import com.steamdepot.android.storage.StorageVolumeStats
import com.steamdepot.android.storage.ThemeMode
import com.steamdepot.android.ui.components.DirectoryPickerSheet
import com.steamdepot.android.ui.components.ExpressiveSurfaceCard
import com.steamdepot.android.ui.components.SectionLabel
import com.steamdepot.android.ui.components.StatusPill
import com.steamdepot.android.ui.components.computeMonogramInitials
import com.steamdepot.android.ui.components.expressiveCardColor
import com.steamdepot.android.ui.components.groupedCardShape
import com.steamdepot.android.ui.theme.DepotTheme
import com.steamdepot.android.util.Formatters
import java.io.File
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    authState: AuthState,
    storageSettings: StorageSettings,
    storageRootPath: String,
    storageStats: StorageVolumeStats?,
    cacheBytes: Long,
    defaultDownloadRootPath: String,
    externalStorageRootPath: String,
    suggestedDownloadRoots: List<Pair<String, String>>,
    hasAllFilesAccess: Boolean,
    listSubdirectories: (File) -> List<File>,
    onSignIn: () -> Unit,
    onSignOut: () -> Unit,
    onRequestAllFilesAccess: () -> Unit,
    onSetCustomRootPath: (String?) -> Unit,
    onSetMaxDownloads: (Int) -> Unit,
    onSetVerifyDownloads: (Boolean) -> Unit,
    onSetAutoSnapshot: (Boolean) -> Unit,
    onSetDownloadRegionCellId: (Int) -> Unit,
    onSetThemeMode: (ThemeMode) -> Unit,
    onSetUseDynamicColor: (Boolean) -> Unit,
    onSetAmoledDark: (Boolean) -> Unit,
    onSetLibraryViewMode: (LibraryViewMode) -> Unit,
    onSetDetailCoverExpanded: (Boolean) -> Unit,
    onResetCdnCache: () -> Unit,
    onClearMetadataCache: () -> Unit,
    connectionState: ConnectionState = ConnectionState.LOGGED_IN,
    isReconnecting: Boolean = false,
    onReconnect: () -> Unit = {},
) {
    val colors = MaterialTheme.colorScheme
    val semantic = DepotTheme.colors
    var showDirectoryPicker by rememberSaveable { mutableStateOf(false) }
    var showRegionSheet by rememberSaveable { mutableStateOf(false) }
    var showThemeSheet by rememberSaveable { mutableStateOf(false) }
    var showSignOutDialog by rememberSaveable { mutableStateOf(false) }
    var cdnResetFeedback by rememberSaveable { mutableStateOf(false) }
    var cacheClearedFeedback by rememberSaveable { mutableStateOf(false) }
    val supportsDynamicColor = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

    Column(
        modifier =
            Modifier
                .fillMaxSize()
                .background(colors.surface)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        // Header matching Paper Artboard 06
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = "Settings",
                style = MaterialTheme.typography.headlineLarge,
                color = colors.onSurface,
            )
            Text(
                text = "Steam Depot v${BuildConfig.VERSION_NAME} · Direct Steam3 + JavaSteam 1.8.0",
                style = MaterialTheme.typography.labelSmall,
                color = colors.onSurfaceVariant,
            )
        }

        // Account Card (Artboard 06)
        ExpressiveSurfaceCard(shape = RoundedCornerShape(22.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                val isLoggedIn = authState is AuthState.LoggedIn
                val isBusyConnecting =
                    isReconnecting ||
                        connectionState == ConnectionState.CONNECTING ||
                        connectionState == ConnectionState.CONNECTED
                val statusDotColor =
                    when {
                        connectionState == ConnectionState.LOGGED_IN -> semantic.success
                        isBusyConnecting -> colors.primary
                        else -> semantic.warning
                    }
                val statusLabel =
                    when {
                        connectionState == ConnectionState.LOGGED_IN -> "Online"
                        isBusyConnecting -> "Reconnecting..."
                        else -> "Disconnected"
                    }
                val initials =
                    if (authState is AuthState.LoggedIn) {
                        computeMonogramInitials(authState.username).take(2)
                    } else {
                        "?"
                    }
                Box(modifier = Modifier.size(44.dp)) {
                    Box(
                        modifier =
                            Modifier
                                .size(44.dp)
                                .clip(CircleShape)
                                .background(colors.primaryContainer),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = initials,
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                            color = colors.onPrimaryContainer,
                        )
                    }
                    if (isLoggedIn) {
                        Box(
                            modifier =
                                Modifier
                                    .align(Alignment.BottomEnd)
                                    .size(13.dp)
                                    .clip(CircleShape)
                                    .background(statusDotColor)
                                    .border(2.dp, expressiveCardColor(), CircleShape),
                        )
                    }
                }

                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    if (authState is AuthState.LoggedIn) {
                        Text(
                            text = authState.username,
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                            color = colors.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = "${authState.steamId} · $statusLabel",
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    } else {
                        Text(
                            text = "Not signed in",
                            style = MaterialTheme.typography.titleMedium,
                            color = colors.onSurface,
                        )
                        Text(
                            text = "Sign in via QR code or Steam Guard",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurfaceVariant,
                        )
                    }
                }

                if (isLoggedIn) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        if (connectionState == ConnectionState.DISCONNECTED && !isReconnecting) {
                            Box(
                                modifier =
                                    Modifier
                                        .clip(CircleShape)
                                        .background(colors.primary)
                                        .clickable(onClick = onReconnect)
                                        .padding(horizontal = 12.dp, vertical = 8.dp),
                            ) {
                                Text(
                                    text = "Reconnect",
                                    style = MaterialTheme.typography.labelLarge.copy(fontSize = 12.sp),
                                    color = colors.onPrimary,
                                )
                            }
                        }
                        Box(
                            modifier =
                                Modifier
                                    .clip(CircleShape)
                                    .background(colors.surfaceContainer)
                                    .clickable { showSignOutDialog = true }
                                    .padding(horizontal = 13.dp, vertical = 8.dp),
                        ) {
                            Text(
                                text = "Sign Out",
                                style = MaterialTheme.typography.labelLarge.copy(fontSize = 12.sp),
                                color = colors.onSurface,
                            )
                        }
                    }
                } else {
                    Box(
                        modifier =
                            Modifier
                                .clip(CircleShape)
                                .background(colors.primary)
                                .clickable(onClick = onSignIn)
                                .padding(horizontal = 14.dp, vertical = 8.dp),
                    ) {
                        Text(
                            text = "Sign In",
                            style = MaterialTheme.typography.labelLarge.copy(fontSize = 12.sp),
                            color = colors.onPrimary,
                        )
                    }
                }
            }
        }

        // APPEARANCE Group (Artboard 06)
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SectionLabel("Appearance", modifier = Modifier.padding(horizontal = 4.dp))
            val appearanceCount = if (supportsDynamicColor) 4 else 3
            var rowIdx = 0
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                val amoledNote = if (storageSettings.amoledDark) "AMOLED Black On" else "AMOLED Black Off"
                SettingsActionRow(
                    icon = Icons.Rounded.Contrast,
                    iconTint = colors.onPrimaryContainer,
                    iconBg = colors.primaryContainer,
                    title = "Theme Mode",
                    subtitle = "${storageSettings.themeMode.label} · $amoledNote",
                    shape = groupedCardShape(rowIdx++, appearanceCount),
                    onClick = { showThemeSheet = true },
                    trailing = {
                        TonalPillLabel(storageSettings.themeMode.label)
                    },
                )

                if (supportsDynamicColor) {
                    SettingsToggleRow(
                        icon = Icons.Rounded.Palette,
                        iconTint = colors.onSurface,
                        iconBg = colors.surfaceContainer,
                        title = "Material You Dynamic Color",
                        subtitle = "Adapt palette to Android wallpaper",
                        shape = groupedCardShape(rowIdx++, appearanceCount),
                        checked = storageSettings.useDynamicColor,
                        onCheckedChange = onSetUseDynamicColor,
                    )
                }

                SettingsActionRow(
                    icon = Icons.Rounded.GridView,
                    iconTint = colors.onSurface,
                    iconBg = colors.surfaceContainer,
                    title = "Library Layout",
                    subtitle = "Poster Grid or Compact List",
                    shape = groupedCardShape(rowIdx++, appearanceCount),
                    onClick = {
                        val next =
                            if (storageSettings.libraryViewMode == LibraryViewMode.GRID) {
                                LibraryViewMode.LIST
                            } else {
                                LibraryViewMode.GRID
                            }
                        onSetLibraryViewMode(next)
                    },
                    trailing = {
                        TonalPillLabel(storageSettings.libraryViewMode.label)
                    },
                )

                SettingsToggleRow(
                    icon = Icons.Rounded.Image,
                    iconTint = colors.onSurface,
                    iconBg = colors.surfaceContainer,
                    title = "Game Detail Cover Banner",
                    subtitle =
                        if (storageSettings.detailCoverExpanded) {
                            "Show large hero artwork header on game pages"
                        } else {
                            "Use compact title header on game pages"
                        },
                    shape = groupedCardShape(rowIdx, appearanceCount),
                    checked = storageSettings.detailCoverExpanded,
                    onCheckedChange = onSetDetailCoverExpanded,
                )
            }
        }

        // STORAGE & NETWORK Group (Artboard 06)
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SectionLabel("Storage & Network", modifier = Modifier.padding(horizontal = 4.dp))
            val storageRows = 8
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                SettingsActionRow(
                    icon = Icons.Rounded.Security,
                    iconTint = if (hasAllFilesAccess) semantic.success else semantic.warning,
                    iconBg = if (hasAllFilesAccess) semantic.successSoft else semantic.warningSoft,
                    title = "All Files Access",
                    subtitle =
                        if (hasAllFilesAccess) {
                            "Enabled — downloads write directly to shared storage"
                        } else {
                            "Required before downloading game depots into Download/"
                        },
                    shape = groupedCardShape(0, storageRows),
                    onClick = onRequestAllFilesAccess,
                    trailing = {
                        StatusPill(
                            text = if (hasAllFilesAccess) "GRANTED" else "ENABLE",
                            textColor = if (hasAllFilesAccess) semantic.success else semantic.warning,
                            backgroundColor = if (hasAllFilesAccess) semantic.successSoft else semantic.warningSoft,
                        )
                    },
                )

                val freePart = storageStats?.let { " · ${Formatters.formatBytes(it.freeBytes)} free" }.orEmpty()
                SettingsActionRow(
                    icon = Icons.Rounded.Folder,
                    iconTint = semantic.success,
                    iconBg = semantic.successSoft,
                    title = "Download Directory",
                    subtitle = "$storageRootPath$freePart",
                    useMonospaceSubtitle = true,
                    shape = groupedCardShape(1, storageRows),
                    onClick = { showDirectoryPicker = true },
                    trailing = {
                        Icon(
                            imageVector = Icons.Rounded.ChevronRight,
                            contentDescription = null,
                            tint = colors.onSurfaceVariant,
                            modifier = Modifier.size(20.dp),
                        )
                    },
                )

                SettingsActionRow(
                    icon = Icons.Rounded.Public,
                    iconTint = colors.onSurface,
                    iconBg = colors.surfaceContainer,
                    title = "Download Region",
                    subtitle = StorageManager.downloadRegionLabel(storageSettings.downloadRegionCellId),
                    shape = groupedCardShape(2, storageRows),
                    onClick = { showRegionSheet = true },
                    trailing = {
                        Icon(
                            imageVector = Icons.Rounded.ChevronRight,
                            contentDescription = null,
                            tint = colors.onSurfaceVariant,
                            modifier = Modifier.size(20.dp),
                        )
                    },
                )

                ExpressiveSurfaceCard(shape = groupedCardShape(3, storageRows)) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            LeadingIconTile(
                                icon = Icons.Rounded.Tune,
                                tint = colors.onSurface,
                                bg = colors.surfaceContainer,
                            )
                            Text(
                                text = "Concurrent Chunk Downloads",
                                style = MaterialTheme.typography.titleSmall,
                                color = colors.onSurface,
                                modifier = Modifier.weight(1f),
                            )
                            Box(
                                modifier =
                                    Modifier
                                        .clip(CircleShape)
                                        .background(colors.primaryContainer)
                                        .padding(horizontal = 10.dp, vertical = 4.dp),
                            ) {
                                Text(
                                    text = "${storageSettings.maxConcurrentDownloads}",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = colors.onPrimaryContainer,
                                )
                            }
                        }
                        Slider(
                            value = storageSettings.maxConcurrentDownloads.toFloat().coerceIn(4f, 32f),
                            onValueChange = { onSetMaxDownloads(it.roundToInt()) },
                            valueRange = 4f..32f,
                            steps = 27,
                        )
                    }
                }

                SettingsToggleRow(
                    icon = Icons.Rounded.VerifiedUser,
                    iconTint = colors.onSurface,
                    iconBg = colors.surfaceContainer,
                    title = "Verify Depot Checksums",
                    subtitle = "Validate SHA-1 against Steam depot manifests",
                    shape = groupedCardShape(4, storageRows),
                    checked = storageSettings.verifyAfterDownload,
                    onCheckedChange = onSetVerifyDownloads,
                )

                SettingsToggleRow(
                    icon = Icons.Rounded.Backup,
                    iconTint = colors.onSurface,
                    iconBg = colors.surfaceContainer,
                    title = "Auto-Snapshot Saves Before Sync",
                    subtitle = "Save a timestamped local zip backup before overwriting saves",
                    shape = groupedCardShape(5, storageRows),
                    checked = storageSettings.autoSnapshotBeforeSync,
                    onCheckedChange = onSetAutoSnapshot,
                )

                SettingsActionRow(
                    icon = Icons.Rounded.Speed,
                    iconTint = colors.onSurface,
                    iconBg = colors.surfaceContainer,
                    title = "Steam CDN Speed Cache",
                    subtitle =
                        if (cdnResetFeedback) {
                            "Cleared — next download will re-probe fastest CDN edges"
                        } else {
                            "Re-probe fastest CDN servers after switching Wi-Fi, 5G, or VPN"
                        },
                    subtitleColor = if (cdnResetFeedback) semantic.success else colors.onSurfaceVariant,
                    shape = groupedCardShape(6, storageRows),
                    onClick = {
                        onResetCdnCache()
                        cdnResetFeedback = true
                    },
                    trailing = {
                        TonalPillLabel("Reset")
                    },
                )

                SettingsActionRow(
                    icon = Icons.Rounded.Storage,
                    iconTint = colors.onSurface,
                    iconBg = colors.surfaceContainer,
                    title = "Metadata & Art Cache",
                    subtitle =
                        if (cacheClearedFeedback) {
                            "Cleared — cover art and game details will refresh on demand"
                        } else {
                            "${Formatters.formatBytes(cacheBytes)} cached · instant detail load"
                        },
                    subtitleColor = if (cacheClearedFeedback) semantic.success else colors.onSurfaceVariant,
                    useMonospaceSubtitle = !cacheClearedFeedback,
                    shape = groupedCardShape(7, storageRows),
                    onClick = {
                        onClearMetadataCache()
                        cacheClearedFeedback = true
                    },
                    trailing = {
                        TonalPillLabel("Clear")
                    },
                )
            }
        }
    }

    if (showDirectoryPicker) {
        DirectoryPickerSheet(
            title = "Download Directory",
            currentPath = storageRootPath,
            defaultPath = defaultDownloadRootPath,
            externalRootPath = externalStorageRootPath,
            hasAllFilesAccess = hasAllFilesAccess,
            presets = suggestedDownloadRoots,
            listSubdirectories = listSubdirectories,
            onConfirm = { picked -> onSetCustomRootPath(picked) },
            onResetDefault = { onSetCustomRootPath(null) },
            onDismiss = { showDirectoryPicker = false },
        )
    }

    if (showThemeSheet) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { showThemeSheet = false },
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
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = "Theme & Contrast",
                    style = MaterialTheme.typography.titleLarge,
                    color = colors.onSurface,
                )
                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    ThemeMode.entries.forEachIndexed { idx, mode ->
                        val selected = mode == storageSettings.themeMode
                        ExpressiveSurfaceCard(
                            shape = groupedCardShape(idx, ThemeMode.entries.size),
                            containerColor = if (selected) colors.primaryContainer.copy(alpha = 0.55f) else expressiveCardColor(),
                            onClick = { onSetThemeMode(mode) },
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                RadioButton(selected = selected, onClick = { onSetThemeMode(mode) })
                                Text(
                                    text = mode.label,
                                    style = MaterialTheme.typography.titleSmall,
                                    color = colors.onSurface,
                                )
                            }
                        }
                    }
                }
                ExpressiveSurfaceCard(shape = RoundedCornerShape(20.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = "AMOLED Pure Black",
                                style = MaterialTheme.typography.titleSmall,
                                color = colors.onSurface,
                            )
                            Text(
                                text = "Use true #000000 canvas in Dark mode",
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.onSurfaceVariant,
                            )
                        }
                        Switch(
                            checked = storageSettings.amoledDark,
                            onCheckedChange = onSetAmoledDark,
                        )
                    }
                }
            }
        }
    }

    if (showRegionSheet) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { showRegionSheet = false },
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
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = "Download Region",
                    style = MaterialTheme.typography.titleLarge,
                    color = colors.onSurface,
                    modifier = Modifier.padding(bottom = 4.dp),
                )
                Column(
                    modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    StorageManager.DOWNLOAD_REGION_OPTIONS.forEachIndexed { idx, option ->
                        val selected = option.cellId == storageSettings.downloadRegionCellId
                        ExpressiveSurfaceCard(
                            shape = groupedCardShape(idx, StorageManager.DOWNLOAD_REGION_OPTIONS.size),
                            containerColor = if (selected) colors.primaryContainer.copy(alpha = 0.55f) else expressiveCardColor(),
                            onClick = {
                                onSetDownloadRegionCellId(option.cellId)
                                cdnResetFeedback = false
                                showRegionSheet = false
                            },
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                RadioButton(
                                    selected = selected,
                                    onClick = {
                                        onSetDownloadRegionCellId(option.cellId)
                                        cdnResetFeedback = false
                                        showRegionSheet = false
                                    },
                                )
                                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(
                                        text = option.label,
                                        style = MaterialTheme.typography.titleSmall,
                                        color = colors.onSurface,
                                    )
                                    Text(
                                        text = option.subtitle,
                                        style = MaterialTheme.typography.bodySmall,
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

    if (showSignOutDialog) {
        AlertDialog(
            onDismissRequest = { showSignOutDialog = false },
            title = { Text("Sign out of Steam?") },
            text = {
                Text(
                    text =
                        "Your encrypted Steam session token will be cleared from this device. " +
                            "Downloaded games and local save snapshots will remain intact.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.onSurfaceVariant,
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showSignOutDialog = false
                        onSignOut()
                    },
                    shape = CircleShape,
                    colors = ButtonDefaults.buttonColors(containerColor = semantic.danger, contentColor = Color.White),
                ) {
                    Text("Sign Out")
                }
            },
            dismissButton = {
                TextButton(onClick = { showSignOutDialog = false }) {
                    Text("Cancel")
                }
            },
        )
    }
}

@Composable
private fun LeadingIconTile(
    icon: ImageVector,
    tint: Color,
    bg: Color,
) {
    Box(
        modifier =
            Modifier
                .size(34.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(bg),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(18.dp),
        )
    }
}

@Composable
private fun TonalPillLabel(text: String) {
    val colors = MaterialTheme.colorScheme
    Box(
        modifier =
            Modifier
                .clip(CircleShape)
                .background(colors.surfaceContainer)
                .padding(horizontal = 10.dp, vertical = 5.dp),
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelLarge.copy(fontSize = 12.sp),
            color = colors.onSurface,
            maxLines = 1,
            softWrap = false,
        )
    }
}

@Composable
private fun SettingsActionRow(
    icon: ImageVector,
    iconTint: Color,
    iconBg: Color,
    title: String,
    subtitle: String,
    shape: RoundedCornerShape,
    onClick: () -> Unit,
    subtitleColor: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    useMonospaceSubtitle: Boolean = false,
    trailing: @Composable () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    ExpressiveSurfaceCard(shape = shape, onClick = onClick) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            LeadingIconTile(icon = icon, tint = iconTint, bg = iconBg)
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    color = colors.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = subtitle,
                    style = if (useMonospaceSubtitle) MaterialTheme.typography.labelSmall else MaterialTheme.typography.bodySmall,
                    color = subtitleColor,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            trailing()
        }
    }
}

@Composable
private fun SettingsToggleRow(
    icon: ImageVector,
    iconTint: Color,
    iconBg: Color,
    title: String,
    subtitle: String,
    shape: RoundedCornerShape,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    ExpressiveSurfaceCard(shape = shape, onClick = { onCheckedChange(!checked) }) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            LeadingIconTile(icon = icon, tint = iconTint, bg = iconBg)
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    color = colors.onSurface,
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                )
            }
            Switch(checked = checked, onCheckedChange = onCheckedChange)
        }
    }
}
