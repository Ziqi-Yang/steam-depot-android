package com.steamdepot.android.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.steamdepot.android.BuildConfig
import com.steamdepot.android.steam.AuthState
import com.steamdepot.android.storage.StorageManager
import com.steamdepot.android.storage.StorageSettings
import com.steamdepot.android.ui.components.BorderedContainer
import com.steamdepot.android.ui.components.DirectoryPickerDialog
import com.steamdepot.android.ui.components.SectionLabel
import com.steamdepot.android.ui.components.StatusPill
import com.steamdepot.android.ui.theme.LocalMaritimePalette
import java.io.File
import kotlin.math.roundToInt

@Composable
fun SettingsScreen(
    authState: AuthState,
    storageSettings: StorageSettings,
    storageRootPath: String,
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
    onResetCdnCache: () -> Unit,
) {
    val palette = LocalMaritimePalette.current
    var showDirectoryPicker by rememberSaveable { mutableStateOf(false) }
    var showRegionPicker by rememberSaveable { mutableStateOf(false) }
    var cdnResetFeedback by rememberSaveable { mutableStateOf(false) }

    Column(
        modifier =
            Modifier
                .fillMaxSize()
                .background(palette.bg),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = "Settings",
                style = MaterialTheme.typography.headlineLarge,
                color = MaterialTheme.colorScheme.onBackground,
            )
            Text(
                text = "Steam Depot v${BuildConfig.VERSION_NAME} · Direct Steam3 + JavaSteam 1.8.0",
                style = MaterialTheme.typography.labelSmall,
                color = palette.muted,
            )
        }

        HorizontalDivider(color = palette.border)

        Column(
            modifier =
                Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            // Account
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SectionLabel("Steam Account")
                BorderedContainer(backgroundColor = palette.surface) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            if (authState is AuthState.LoggedIn) {
                                Text(
                                    text = authState.username,
                                    style = MaterialTheme.typography.titleMedium,
                                    color = MaterialTheme.colorScheme.onBackground,
                                )
                                Text(
                                    text = "SteamID64: ${authState.steamId}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = palette.muted,
                                )
                            } else {
                                Text(
                                    text = "Not signed in",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = MaterialTheme.colorScheme.onBackground,
                                )
                                Text(
                                    text = "Sign in via QR code or Steam Guard credentials.",
                                    style = MaterialTheme.typography.bodyMedium.copy(fontSize = 12.sp),
                                    color = palette.muted,
                                )
                            }
                        }
                        if (authState is AuthState.LoggedIn) {
                            OutlinedButton(onClick = onSignOut) {
                                Text("Sign Out")
                            }
                        } else {
                            OutlinedButton(onClick = onSignIn) {
                                Text("Sign In")
                            }
                        }
                    }
                }
            }

            // Storage & Transfers
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                SectionLabel("Storage & Transfers")
                BorderedContainer {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .clickable(onClick = onRequestAllFilesAccess)
                                    .padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column(modifier = Modifier.weight(1f).padding(end = 10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    text = "All Files Access",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.onBackground,
                                )
                                Text(
                                    text =
                                        if (hasAllFilesAccess) {
                                            "Enabled — downloads write directly to shared storage."
                                        } else {
                                            "Required before downloading game depots into Download/."
                                        },
                                    style = MaterialTheme.typography.bodyMedium.copy(fontSize = 12.sp),
                                    color = palette.muted,
                                )
                            }
                            StatusPill(
                                text = if (hasAllFilesAccess) "GRANTED" else "ENABLE",
                                textColor = if (hasAllFilesAccess) palette.success else palette.warning,
                                backgroundColor = if (hasAllFilesAccess) palette.successSoft else palette.warningSoft,
                            )
                        }

                        HorizontalDivider(color = palette.border)

                        Row(
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .clickable { showDirectoryPicker = true }
                                    .padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column(modifier = Modifier.weight(1f).padding(end = 10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    text = "Download Directory",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.onBackground,
                                )
                                Text(
                                    text = storageRootPath,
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
                                        .background(palette.surface)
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

                        HorizontalDivider(color = palette.border)

                        Column(modifier = Modifier.fillMaxWidth().padding(14.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    text = "Concurrent Chunk Downloads",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.onBackground,
                                )
                                Text(
                                    text = "${storageSettings.maxConcurrentDownloads}",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = palette.secondary,
                                )
                            }
                            Slider(
                                value = storageSettings.maxConcurrentDownloads.toFloat().coerceIn(4f, 32f),
                                onValueChange = { onSetMaxDownloads(it.roundToInt()) },
                                valueRange = 4f..32f,
                                steps = 27,
                                colors =
                                    SliderDefaults.colors(
                                        thumbColor = palette.primary,
                                        activeTrackColor = palette.primary,
                                        inactiveTrackColor = palette.border,
                                        activeTickColor = palette.onPrimary.copy(alpha = 0.6f),
                                        inactiveTickColor = palette.muted.copy(alpha = 0.4f),
                                    ),
                            )
                        }

                        HorizontalDivider(color = palette.border)

                        SettingsToggleRow(
                            title = "Verify depot checksums",
                            subtitle = "Validate downloaded files against Steam depot manifests.",
                            checked = storageSettings.verifyAfterDownload,
                            onCheckedChange = onSetVerifyDownloads,
                        )

                        HorizontalDivider(color = palette.border)

                        SettingsToggleRow(
                            title = "Auto-snapshot saves before sync",
                            subtitle = "Save a timestamped local zip backup before overwriting saves.",
                            checked = storageSettings.autoSnapshotBeforeSync,
                            onCheckedChange = onSetAutoSnapshot,
                        )

                        HorizontalDivider(color = palette.border)

                        Row(
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .clickable { showRegionPicker = true }
                                    .padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column(modifier = Modifier.weight(1f).padding(end = 10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    text = "Download Region",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.onBackground,
                                )
                                Text(
                                    text = StorageManager.downloadRegionLabel(storageSettings.downloadRegionCellId),
                                    style = MaterialTheme.typography.bodyMedium.copy(fontSize = 12.sp),
                                    color = palette.muted,
                                )
                            }
                            Box(
                                modifier =
                                    Modifier
                                        .clip(RoundedCornerShape(6.dp))
                                        .background(palette.surface)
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

                        HorizontalDivider(color = palette.border)

                        Row(
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        onResetCdnCache()
                                        cdnResetFeedback = true
                                    }.padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column(modifier = Modifier.weight(1f).padding(end = 10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    text = "Steam CDN Speed Cache",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.onBackground,
                                )
                                Text(
                                    text =
                                        if (cdnResetFeedback) {
                                            "Cleared — next download will re-probe fastest CDN servers."
                                        } else {
                                            "Re-probe fastest Steam CDN servers after switching Wi-Fi, 5G, or VPN."
                                        },
                                    style = MaterialTheme.typography.bodyMedium.copy(fontSize = 12.sp),
                                    color = if (cdnResetFeedback) palette.success else palette.muted,
                                )
                            }
                            Box(
                                modifier =
                                    Modifier
                                        .clip(RoundedCornerShape(6.dp))
                                        .background(palette.surface)
                                        .border(1.dp, palette.border, RoundedCornerShape(6.dp))
                                        .padding(horizontal = 10.dp, vertical = 6.dp),
                            ) {
                                Text(
                                    text = "Reset",
                                    style = MaterialTheme.typography.labelLarge.copy(fontSize = 12.sp),
                                    color = MaterialTheme.colorScheme.onBackground,
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (showDirectoryPicker) {
        DirectoryPickerDialog(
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

    if (showRegionPicker) {
        AlertDialog(
            onDismissRequest = { showRegionPicker = false },
            containerColor = palette.bg,
            title = {
                Text(
                    text = "Download Region",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onBackground,
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    for (option in StorageManager.DOWNLOAD_REGION_OPTIONS) {
                        val selected = option.cellId == storageSettings.downloadRegionCellId
                        Row(
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable {
                                        onSetDownloadRegionCellId(option.cellId)
                                        cdnResetFeedback = false
                                        showRegionPicker = false
                                    }.padding(horizontal = 6.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            RadioButton(
                                selected = selected,
                                onClick = {
                                    onSetDownloadRegionCellId(option.cellId)
                                    cdnResetFeedback = false
                                    showRegionPicker = false
                                },
                            )
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    text = option.label,
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.onBackground,
                                )
                                Text(
                                    text = option.subtitle,
                                    style = MaterialTheme.typography.bodyMedium.copy(fontSize = 11.sp),
                                    color = palette.muted,
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showRegionPicker = false }) {
                    Text("Close")
                }
            },
        )
    }
}

@Composable
private fun SettingsToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    val palette = LocalMaritimePalette.current
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onBackground,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodyMedium.copy(fontSize = 12.sp),
                color = palette.muted,
            )
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}
