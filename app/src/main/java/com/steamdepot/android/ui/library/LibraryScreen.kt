package com.steamdepot.android.ui.library

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SwapVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.steamdepot.android.download.DownloadQueueState
import com.steamdepot.android.library.GameSummary
import com.steamdepot.android.library.LibrarySortMode
import com.steamdepot.android.library.LibrarySyncProgress
import com.steamdepot.android.library.SteamLibraryMerger
import com.steamdepot.android.steam.ConnectionState
import com.steamdepot.android.ui.components.GameThumbnail
import com.steamdepot.android.ui.components.StatusPill
import com.steamdepot.android.ui.theme.LocalMaritimePalette
import com.steamdepot.android.ui.theme.SteamDepotTheme

private enum class LibraryFilter(
    val label: String,
) {
    ALL("All"),
    DOWNLOADED("Local"),
    CLOUD("Cloud"),
}

@Composable
fun LibraryScreen(
    games: List<GameSummary>,
    connectionState: ConnectionState,
    isRefreshing: Boolean,
    syncProgress: LibrarySyncProgress?,
    downloadState: DownloadQueueState,
    onRefresh: () -> Unit,
    onOpenGame: (Int) -> Unit,
    onOpenSignIn: () -> Unit,
) {
    val palette = LocalMaritimePalette.current
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var selectedFilter by rememberSaveable { mutableStateOf(LibraryFilter.ALL) }
    var sortMode by rememberSaveable { mutableStateOf(LibrarySortMode.RECENT) }
    var showAppIdDialog by rememberSaveable { mutableStateOf(false) }
    var appIdInput by rememberSaveable { mutableStateOf("") }

    val filteredGames =
        remember(games, selectedFilter, searchQuery, sortMode) {
            val filtered =
                games.filter { game ->
                    val matchesFilter =
                        when (selectedFilter) {
                            LibraryFilter.ALL -> true
                            LibraryFilter.DOWNLOADED -> game.isDownloaded
                            LibraryFilter.CLOUD -> game.hasCloudSaves
                        }
                    val q = searchQuery.trim()
                    val matchesQuery =
                        q.isEmpty() ||
                            game.name.contains(q, ignoreCase = true) ||
                            game.appId.toString().contains(q)
                    matchesFilter && matchesQuery
                }
            SteamLibraryMerger.sortGames(filtered, sortMode)
        }

    val downloadedCount = remember(games) { games.count { it.isDownloaded } }

    Column(
        modifier =
            Modifier
                .fillMaxSize()
                .background(palette.bg),
    ) {
        // Header section matching Paper Artboard 02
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
                    text = "Library",
                    style = MaterialTheme.typography.headlineLarge,
                    color = MaterialTheme.colorScheme.onBackground,
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    when (connectionState) {
                        ConnectionState.LOGGED_IN -> {
                            StatusPill(
                                text = "CONNECTED",
                                textColor = palette.success,
                                backgroundColor = palette.successSoft,
                                dotColor = palette.success,
                            )
                        }

                        ConnectionState.CONNECTING -> {
                            StatusPill(
                                text = "CONNECTING",
                                textColor = palette.secondary,
                                backgroundColor = palette.secondarySoft,
                                dotColor = palette.secondary,
                            )
                        }

                        ConnectionState.CONNECTED, ConnectionState.DISCONNECTED -> {
                            StatusPill(
                                text = "SIGN IN",
                                textColor = palette.warning,
                                backgroundColor = palette.warningSoft,
                                dotColor = palette.warning,
                                modifier = Modifier.clickable(onClick = onOpenSignIn),
                            )
                        }
                    }
                    IconButton(onClick = onRefresh, enabled = !isRefreshing && connectionState == ConnectionState.LOGGED_IN) {
                        if (isRefreshing) {
                            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                        } else {
                            Icon(
                                imageVector = Icons.Rounded.Refresh,
                                contentDescription = "Refresh Library",
                                tint = palette.muted,
                            )
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    placeholder = {
                        Text(
                            text = "Search owned games or AppID...",
                            style = MaterialTheme.typography.bodyMedium,
                            color = palette.muted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Rounded.Search,
                            contentDescription = null,
                            tint = palette.muted,
                            modifier = Modifier.size(18.dp),
                        )
                    },
                    singleLine = true,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.weight(1f),
                )
                Box(
                    modifier =
                        Modifier
                            .height(54.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(palette.primary)
                            .clickable { showAppIdDialog = true }
                            .padding(horizontal = 14.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "#ID",
                        color = palette.onPrimary,
                        style = MaterialTheme.typography.labelMedium,
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    modifier = Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    LibraryFilter.entries.forEach { filter ->
                        val selected = filter == selectedFilter
                        val label =
                            when (filter) {
                                LibraryFilter.ALL -> "All (${games.size})"
                                LibraryFilter.DOWNLOADED -> "Local ($downloadedCount)"
                                LibraryFilter.CLOUD -> "Cloud"
                            }
                        Box(
                            modifier =
                                Modifier
                                    .clip(RoundedCornerShape(999.dp))
                                    .background(if (selected) palette.primary else palette.surface)
                                    .clickable { selectedFilter = filter }
                                    .padding(horizontal = 12.dp, vertical = 6.dp),
                        ) {
                            Text(
                                text = label,
                                style = MaterialTheme.typography.labelLarge,
                                color = if (selected) palette.onPrimary else MaterialTheme.colorScheme.onBackground,
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                    }
                }

                Row(
                    modifier =
                        Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(palette.surface)
                            .border(1.dp, palette.border, RoundedCornerShape(999.dp))
                            .clickable {
                                sortMode =
                                    if (sortMode == LibrarySortMode.RECENT) {
                                        LibrarySortMode.NAME
                                    } else {
                                        LibrarySortMode.RECENT
                                    }
                            }.padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.SwapVert,
                        contentDescription = "Sort order",
                        tint = palette.muted,
                        modifier = Modifier.size(14.dp),
                    )
                    Text(
                        text = if (sortMode == LibrarySortMode.RECENT) "Recent" else "A–Z",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onBackground,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }
        }

        HorizontalDivider(color = palette.border)

        // Non-blocking progressive sync status strip
        if (syncProgress != null) {
            Column(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .background(palette.secondarySoft)
                        .padding(horizontal = 20.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    val countPart =
                        if (syncProgress.total > 0) {
                            " · ${syncProgress.loaded} / ${syncProgress.total}"
                        } else {
                            "..."
                        }
                    Text(
                        text = "${syncProgress.stage}$countPart",
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
                        color = palette.secondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    if (games.isNotEmpty()) {
                        Text(
                            text = "${games.size} READY",
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
                            color = palette.secondary,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }
                val fraction = syncProgress.fraction
                if (fraction != null) {
                    LinearProgressIndicator(
                        progress = { fraction },
                        modifier = Modifier.fillMaxWidth().height(3.dp).clip(RoundedCornerShape(999.dp)),
                        color = palette.secondary,
                        trackColor = palette.bg,
                    )
                } else {
                    LinearProgressIndicator(
                        modifier = Modifier.fillMaxWidth().height(3.dp).clip(RoundedCornerShape(999.dp)),
                        color = palette.secondary,
                        trackColor = palette.bg,
                    )
                }
            }
            HorizontalDivider(color = palette.border)
        }

        if (filteredGames.isEmpty()) {
            Column(
                modifier = Modifier.fillMaxSize().padding(32.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    text =
                        when {
                            isRefreshing -> syncProgress?.stage ?: "Fetching your Steam library..."
                            connectionState != ConnectionState.LOGGED_IN -> "Sign in to load your Steam library"
                            games.isEmpty() -> "No owned games cached yet"
                            else -> "No games match your filter"
                        },
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onBackground,
                )
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = "You can also tap #ID above to inspect or download any owned Steam AppID directly.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = palette.muted,
                )
                if (connectionState != ConnectionState.LOGGED_IN) {
                    Spacer(modifier = Modifier.height(14.dp))
                    TextButton(onClick = onOpenSignIn) {
                        Text("Open Steam Sign-In")
                    }
                }
            }
        } else {
            LazyColumn(modifier = Modifier.fillMaxSize()) {
                items(filteredGames, key = { it.appId }) { game ->
                    val activeTransfer = downloadState.active?.takeIf { it.request.appId == game.appId }
                    val pausedTransfer = downloadState.paused.firstOrNull { it.request.appId == game.appId }
                    GameRow(
                        game = game,
                        activePercent = activeTransfer?.let { (it.progressFraction * 100).toInt() },
                        pausedPercent = pausedTransfer?.let { (it.progressFraction * 100).toInt() },
                        onClick = { onOpenGame(game.appId) },
                    )
                    HorizontalDivider(color = palette.border)
                }
            }
        }
    }

    if (showAppIdDialog) {
        AlertDialog(
            onDismissRequest = { showAppIdDialog = false },
            title = { Text("Jump to Steam AppID") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Enter any numeric Steam AppID (for example, 413150 for Stardew Valley or 2868840 for Slay the Spire 2).",
                        style = MaterialTheme.typography.bodyMedium,
                        color = palette.muted,
                    )
                    OutlinedTextField(
                        value = appIdInput,
                        onValueChange = { input -> appIdInput = input.filter { it.isDigit() } },
                        label = { Text("AppID") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val parsed = appIdInput.toIntOrNull()
                        if (parsed != null && parsed > 0) {
                            showAppIdDialog = false
                            appIdInput = ""
                            onOpenGame(parsed)
                        }
                    },
                    enabled = (appIdInput.toIntOrNull() ?: 0) > 0,
                ) {
                    Text("Open")
                }
            },
            dismissButton = {
                TextButton(onClick = { showAppIdDialog = false }) {
                    Text("Cancel")
                }
            },
        )
    }
}

@Composable
private fun GameRow(
    game: GameSummary,
    activePercent: Int?,
    pausedPercent: Int?,
    onClick: () -> Unit,
) {
    val palette = LocalMaritimePalette.current
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .clickable(onClick = onClick)
                .padding(horizontal = 20.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        GameThumbnail(
            appId = game.appId,
            name = game.name,
            headerImageUrl = game.headerImageUrl,
            width = 60.dp,
            height = 40.dp,
        )
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = game.name,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onBackground,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = game.appId.toString(),
                    style = MaterialTheme.typography.labelSmall,
                    color = palette.muted,
                    fontFamily = FontFamily.Monospace,
                )
                if (activePercent != null) {
                    StatusPill(
                        text = "$activePercent% DL",
                        textColor = palette.secondary,
                        backgroundColor = palette.secondarySoft,
                    )
                } else if (pausedPercent != null) {
                    StatusPill(
                        text = "$pausedPercent% PAUSED",
                        textColor = palette.warning,
                        backgroundColor = palette.warningSoft,
                    )
                }
                if (game.isDownloaded) {
                    StatusPill(
                        text = "LOCAL",
                        textColor = palette.success,
                        backgroundColor = palette.successSoft,
                    )
                }
                if (game.hasCloudSaves) {
                    StatusPill(
                        text = "CLOUD",
                        textColor = palette.muted,
                        backgroundColor = palette.surface,
                    )
                }
            }
        }
        Box(
            modifier = Modifier.width(20.dp),
            contentAlignment = Alignment.CenterEnd,
        ) {
            Icon(
                imageVector = Icons.Rounded.ChevronRight,
                contentDescription = null,
                tint = palette.muted,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

@Preview(showBackground = true)
@Composable
fun LibraryScreenPreview() {
    SteamDepotTheme(darkTheme = false) {
        LibraryScreen(
            games =
                listOf(
                    GameSummary(2868840, "Slay the Spire 2", "Mega Crit", hasCloudSaves = true, isDownloaded = false),
                    GameSummary(686060, "Mewgenics", "Edmund McMillen", hasCloudSaves = true, isDownloaded = true),
                    GameSummary(413150, "Stardew Valley", "ConcernedApe", hasCloudSaves = true, isDownloaded = true),
                ),
            connectionState = ConnectionState.LOGGED_IN,
            isRefreshing = true,
            syncProgress = LibrarySyncProgress("Syncing metadata", 45, 612),
            downloadState = DownloadQueueState(),
            onRefresh = {},
            onOpenGame = {},
            onOpenSignIn = {},
        )
    }
}
