package com.steamdepot.android.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.CreateNewFolder
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import com.steamdepot.android.ui.theme.LocalMaritimePalette
import java.io.File

@Composable
fun AllFilesAccessDialog(
    defaultPath: String,
    onGrant: () -> Unit,
    onDismiss: () -> Unit,
) {
    val palette = LocalMaritimePalette.current
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("All Files Access Required") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text =
                        "Steam Depot requires Android's All Files Access permission before downloading PC game depots. " +
                            "This allows direct chunk writing, resume verification, and sharing downloaded files with external launchers.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = palette.muted,
                )
                Column(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(palette.surface)
                            .border(1.dp, palette.border, RoundedCornerShape(8.dp))
                            .padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = "DEFAULT DOWNLOAD DIRECTORY",
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                        color = palette.muted,
                    )
                    Text(
                        text = defaultPath,
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                        color = MaterialTheme.colorScheme.onBackground,
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = onGrant,
                colors =
                    ButtonDefaults.buttonColors(
                        containerColor = palette.primary,
                        contentColor = palette.onPrimary,
                    ),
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

@Composable
fun DirectoryPickerDialog(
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
    val palette = LocalMaritimePalette.current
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

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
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
                    shape = RoundedCornerShape(10.dp),
                )

                if (presets.isNotEmpty()) {
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        presets.forEach { (label, presetPath) ->
                            val selected = pathInput.trim().trimEnd('/') == presetPath.trimEnd('/')
                            Box(
                                modifier =
                                    Modifier
                                        .clip(RoundedCornerShape(999.dp))
                                        .background(if (selected) palette.primary else palette.surface)
                                        .border(
                                            1.dp,
                                            if (selected) palette.primary else palette.border,
                                            RoundedCornerShape(999.dp),
                                        ).clickable {
                                            pathInput = presetPath
                                            folderError = null
                                        }.padding(horizontal = 10.dp, vertical = 5.dp),
                            ) {
                                Text(
                                    text = label,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (selected) palette.onPrimary else MaterialTheme.colorScheme.onBackground,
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
                            text = "Browsing: ${browseDir.absolutePath}",
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
                            color = palette.muted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f).padding(end = 8.dp),
                        )
                        Row(
                            modifier =
                                Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(palette.surface)
                                    .clickable {
                                        showNewFolderRow = !showNewFolderRow
                                        folderError = null
                                    }.padding(horizontal = 8.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.CreateNewFolder,
                                contentDescription = "New Folder",
                                tint = palette.secondary,
                                modifier = Modifier.size(14.dp),
                            )
                            Text(
                                text = "New",
                                style = MaterialTheme.typography.labelSmall,
                                color = palette.secondary,
                            )
                        }
                    }

                    if (showNewFolderRow) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            OutlinedTextField(
                                value = newFolderName,
                                onValueChange = { newFolderName = it },
                                placeholder = { Text("Folder name") },
                                singleLine = true,
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(8.dp),
                            )
                            TextButton(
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
                            ) {
                                Text("Create")
                            }
                        }
                    }

                    if (folderError != null) {
                        Text(
                            text = folderError!!,
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.danger,
                        )
                    }

                    Column(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .heightIn(min = 90.dp, max = 210.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .border(1.dp, palette.border, RoundedCornerShape(10.dp))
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
                                        }.padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.ArrowUpward,
                                    contentDescription = "Up",
                                    tint = palette.secondary,
                                    modifier = Modifier.size(16.dp),
                                )
                                Text(
                                    text = ".. (Parent folder)",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = palette.secondary,
                                )
                            }
                            HorizontalDivider(color = palette.border)
                        }

                        if (subdirs.isEmpty()) {
                            Text(
                                text = "No subfolders here. Tap \"Use Folder\" to pick this directory or tap \"New\" to create one.",
                                style = MaterialTheme.typography.labelSmall,
                                color = palette.muted,
                                modifier = Modifier.padding(12.dp),
                            )
                        } else {
                            subdirs.forEachIndexed { idx, dir ->
                                Row(
                                    modifier =
                                        Modifier
                                            .fillMaxWidth()
                                            .clickable { pathInput = dir.absolutePath }
                                            .padding(horizontal = 12.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Folder,
                                        contentDescription = null,
                                        tint = palette.primary,
                                        modifier = Modifier.size(18.dp),
                                    )
                                    Text(
                                        text = dir.name,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onBackground,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                if (idx < subdirs.lastIndex) {
                                    HorizontalDivider(color = palette.border)
                                }
                            }
                        }
                    }
                } else {
                    Text(
                        text = "Grant All Files Access to browse device folders, or edit the path manually above.",
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.muted,
                    )
                }

                if (pathInput.trim().trimEnd('/') != defaultPath.trimEnd('/')) {
                    TextButton(
                        onClick = {
                            onResetDefault()
                            onDismiss()
                        },
                    ) {
                        Text("Reset to default ($defaultPath)", maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        },
        confirmButton = {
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
                colors =
                    ButtonDefaults.buttonColors(
                        containerColor = palette.primary,
                        contentColor = palette.onPrimary,
                    ),
            ) {
                Text("Use Folder")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        },
    )
}
