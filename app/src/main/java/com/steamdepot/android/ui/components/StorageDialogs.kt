package com.steamdepot.android.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.CreateNewFolder
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.steamdepot.android.ui.theme.DepotTheme
import java.io.File

@Composable
fun AllFilesAccessDialog(
    defaultPath: String,
    onGrant: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = {
            Icon(
                imageVector = Icons.Rounded.FolderOpen,
                contentDescription = null,
                tint = colors.primary,
            )
        },
        title = { Text("All Files Access Required") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    text =
                        "Steam Depot needs Android's All Files Access permission before downloading PC game depots. " +
                            "This enables direct chunk writes, resume checkpoints, and external launcher access.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.onSurfaceVariant,
                )
                Column(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(colors.surfaceContainer)
                            .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    Text(
                        text = "DEFAULT DOWNLOAD DIRECTORY",
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                        color = colors.onSurfaceVariant,
                    )
                    Text(
                        text = defaultPath,
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                        color = colors.onSurface,
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = onGrant,
                shape = CircleShape,
            ) {
                Text("Grant Permission")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Not Now")
            }
        },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DirectoryPickerSheet(
    title: String,
    currentPath: String,
    defaultPath: String,
    externalRootPath: String,
    hasAllFilesAccess: Boolean,
    presets: List<Pair<String, String>> = emptyList(),
    listSubdirectories: (File) -> List<File>,
    onConfirm: (String) -> Unit,
    onResetDefault: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val semantic = DepotTheme.colors
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var pathInput by remember(currentPath) { mutableStateOf(currentPath) }
    var refreshCounter by remember { mutableIntStateOf(0) }
    var showNewFolderRow by remember { mutableStateOf(false) }
    var newFolderName by remember { mutableStateOf("") }
    var folderError by remember { mutableStateOf<String?>(null) }

    val browseDir =
        remember(pathInput, externalRootPath, refreshCounter) {
            val candidate = File(pathInput.trim())
            when {
                candidate.isDirectory -> candidate
                candidate.parentFile?.isDirectory == true -> candidate.parentFile!!
                else -> File(externalRootPath)
            }
        }

    val subdirs =
        remember(browseDir, hasAllFilesAccess, refreshCounter) {
            if (hasAllFilesAccess) listSubdirectories(browseDir) else emptyList()
        }

    val canGoUp =
        remember(browseDir, externalRootPath) {
            val rootPath = File(externalRootPath).absolutePath.trimEnd('/')
            val curPath = browseDir.absolutePath.trimEnd('/')
            curPath.startsWith(rootPath) && curPath != rootPath && browseDir.parentFile != null
        }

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
                    .padding(bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleLarge,
                    color = colors.onSurface,
                )
                if (pathInput.trim().trimEnd('/') != defaultPath.trimEnd('/')) {
                    TextButton(
                        onClick = {
                            onResetDefault()
                            onDismiss()
                        },
                    ) {
                        Text("Reset Default")
                    }
                }
            }

            OutlinedTextField(
                value = pathInput,
                onValueChange = {
                    pathInput = it
                    folderError = null
                },
                label = { Text("Directory path") },
                singleLine = true,
                textStyle = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
            )

            if (presets.isNotEmpty()) {
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    presets.forEach { (label, presetPath) ->
                        val selected = pathInput.trim().trimEnd('/') == presetPath.trimEnd('/')
                        Box(
                            modifier =
                                Modifier
                                    .clip(CircleShape)
                                    .background(if (selected) colors.primary else colors.surfaceContainer)
                                    .clickable {
                                        pathInput = presetPath
                                        folderError = null
                                    }.padding(horizontal = 12.dp, vertical = 7.dp),
                        ) {
                            Text(
                                text = label,
                                style = MaterialTheme.typography.labelLarge.copy(fontSize = 12.sp),
                                color = if (selected) colors.onPrimary else colors.onSurface,
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                    }
                }
            }

            if (hasAllFilesAccess) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = browseDir.absolutePath,
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f).padding(end = 8.dp),
                    )
                    Row(
                        modifier =
                            Modifier
                                .clip(CircleShape)
                                .background(colors.primaryContainer)
                                .clickable {
                                    showNewFolderRow = !showNewFolderRow
                                    folderError = null
                                }.padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.CreateNewFolder,
                            contentDescription = "New Folder",
                            tint = colors.onPrimaryContainer,
                            modifier = Modifier.size(14.dp),
                        )
                        Text(
                            text = "New Folder",
                            style = MaterialTheme.typography.labelLarge.copy(fontSize = 11.sp),
                            color = colors.onPrimaryContainer,
                        )
                    }
                }

                if (showNewFolderRow) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedTextField(
                            value = newFolderName,
                            onValueChange = { newFolderName = it },
                            placeholder = { Text("Folder name") },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(12.dp),
                        )
                        FilledTonalButton(
                            onClick = {
                                val clean = newFolderName.trim().replace('/', '_').replace('\\', '_')
                                if (clean.isNotBlank()) {
                                    val target = File(browseDir, clean)
                                    if (target.exists() || target.mkdirs()) {
                                        pathInput = target.absolutePath
                                        newFolderName = ""
                                        showNewFolderRow = false
                                        folderError = null
                                        refreshCounter += 1
                                    } else {
                                        folderError = "Could not create folder ${target.name}."
                                    }
                                }
                            },
                            enabled = newFolderName.isNotBlank(),
                            shape = CircleShape,
                        ) {
                            Text("Create")
                        }
                    }
                }

                if (folderError != null) {
                    Text(
                        text = folderError!!,
                        style = MaterialTheme.typography.bodySmall,
                        color = semantic.danger,
                    )
                }

                Column(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .heightIn(min = 100.dp, max = 240.dp)
                            .clip(RoundedCornerShape(16.dp))
                            .background(expressiveCardColor())
                            .border(1.dp, colors.outlineVariant.copy(alpha = 0.6f), RoundedCornerShape(16.dp))
                            .verticalScroll(rememberScrollState()),
                ) {
                    if (canGoUp) {
                        Row(
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        browseDir.parentFile?.let { parent ->
                                            pathInput = parent.absolutePath
                                        }
                                    }.padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.ArrowUpward,
                                contentDescription = "Up",
                                tint = colors.primary,
                                modifier = Modifier.size(18.dp),
                            )
                            Text(
                                text = ".. (Parent folder)",
                                style = MaterialTheme.typography.labelLarge,
                                color = colors.primary,
                            )
                        }
                        HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.5f))
                    }

                    if (subdirs.isEmpty()) {
                        Text(
                            text = "No subfolders here. Tap \"Use Folder\" to pick this directory or create a new folder above.",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurfaceVariant,
                            modifier = Modifier.padding(14.dp),
                        )
                    } else {
                        subdirs.forEachIndexed { idx, dir ->
                            Row(
                                modifier =
                                    Modifier
                                        .fillMaxWidth()
                                        .clickable { pathInput = dir.absolutePath }
                                        .padding(horizontal = 14.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Folder,
                                    contentDescription = null,
                                    tint = colors.primary,
                                    modifier = Modifier.size(18.dp),
                                )
                                Text(
                                    text = dir.name,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = colors.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            if (idx < subdirs.lastIndex) {
                                HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.45f))
                            }
                        }
                    }
                }
            } else {
                Text(
                    text = "Grant All Files Access to browse device folders, or edit the path manually above.",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                FilledTonalButton(
                    onClick = onDismiss,
                    modifier = Modifier.weight(1f).height(48.dp),
                    shape = CircleShape,
                ) {
                    Text("Cancel")
                }
                Button(
                    onClick = {
                        val trimmed = pathInput.trim()
                        if (trimmed.startsWith("/")) {
                            onConfirm(trimmed)
                            onDismiss()
                        } else {
                            folderError = "Path must start with '/' (for example, /storage/emulated/0/Download/SteamDepot)."
                        }
                    },
                    enabled = pathInput.isNotBlank(),
                    modifier = Modifier.weight(1.4f).height(48.dp),
                    shape = CircleShape,
                ) {
                    Text("Use Folder")
                }
            }
        }
    }
}
