package com.steamdepot.android.ui.library

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.FormatListBulleted
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CloudDone
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SportsEsports
import androidx.compose.material.icons.rounded.SwapVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.steamdepot.android.download.DeletionStatus
import com.steamdepot.android.download.DownloadQueueState
import com.steamdepot.android.library.GameSummary
import com.steamdepot.android.library.LibrarySortMode
import com.steamdepot.android.library.LibrarySyncProgress
import com.steamdepot.android.library.SteamLibraryMerger
import com.steamdepot.android.steam.ConnectionState
import com.steamdepot.android.storage.LibraryViewMode
import com.steamdepot.android.ui.components.ExpressiveSurfaceCard
import com.steamdepot.android.ui.components.GameCoverArtwork
import com.steamdepot.android.ui.components.GameThumbnail
import com.steamdepot.android.ui.components.LibraryGridSkeleton
import com.steamdepot.android.ui.components.StatusPill
import com.steamdepot.android.ui.components.computeMonogramInitials
import com.steamdepot.android.ui.components.expressiveCardColor
import com.steamdepot.android.ui.components.groupedCardShape
import com.steamdepot.android.ui.theme.DepotTheme
import com.steamdepot.android.ui.theme.SteamDepotTheme
import com.steamdepot.android.util.Formatters

private enum class LibraryFilter(
    val label: String,
) {
    ALL("All"),
    DOWNLOADED("Local"),
    CLOUD("Cloud"),
}

internal enum class LibraryEmptyMode {
    NO_FILTER_MATCHES,
    SIGN_IN,
    CONNECTING,
    DISCONNECTED,
    SYNC_ERROR,
    EMPTY_LIBRARY,
}

internal fun resolveLibraryEmptyMode(
    hasGames: Boolean,
    isSignedIn: Boolean,
    connectionState: ConnectionState,
    isReconnecting: Boolean,
    isAuthBusy: Boolean,
    syncError: String?,
): LibraryEmptyMode =
    when {
        hasGames -> LibraryEmptyMode.NO_FILTER_MATCHES

        !isSignedIn -> LibraryEmptyMode.SIGN_IN

        isAuthBusy ||
            isReconnecting ||
            connectionState == ConnectionState.CONNECTING ||
            connectionState == ConnectionState.CONNECTED -> LibraryEmptyMode.CONNECTING

        connectionState == ConnectionState.DISCONNECTED -> LibraryEmptyMode.DISCONNECTED

        !syncError.isNullOrBlank() -> LibraryEmptyMode.SYNC_ERROR

        else -> LibraryEmptyMode.EMPTY_LIBRARY
    }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibraryScreen(
    games: List<GameSummary>,
    accountUsername: String?,
    connectionState: ConnectionState,
    isRefreshing: Boolean,
    syncProgress: LibrarySyncProgress?,
    downloadState: DownloadQueueState,
    viewMode: LibraryViewMode,
    onChangeViewMode: (LibraryViewMode) -> Unit,
    onRefresh: () -> Unit,
    onOpenGame: (Int) -> Unit,
    onOpenSignIn: () -> Unit,
    isSignedIn: Boolean = false,
    isReconnecting: Boolean = false,
    reconnectAttempt: Int = 0,
    isAuthBusy: Boolean = false,
    connectionError: String? = null,
    syncError: String? = null,
    authError: String? = null,
    onReconnect: () -> Unit = {},
    onArtworkMissing: (Int) -> Unit = {},
) {
    val colors = MaterialTheme.colorScheme
    val semantic = DepotTheme.colors
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var selectedFilter by rememberSaveable { mutableStateOf(LibraryFilter.ALL) }
    var sortMode by rememberSaveable { mutableStateOf(LibrarySortMode.RECENT) }
    var showSortSheet by rememberSaveable { mutableStateOf(false) }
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
    val accountInitials =
        remember(accountUsername) {
            accountUsername?.takeIf { it.isNotBlank() }?.let { computeMonogramInitials(it).take(2) } ?: "?"
        }

    Column(
        modifier =
            Modifier
                .fillMaxSize()
                .background(colors.surface),
    ) {
        // Docked M3 pill search bar + filter/view controls matching Paper Artboard 02
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .height(50.dp)
                        .clip(CircleShape)
                        .background(colors.surfaceContainer)
                        .padding(start = 16.dp, end = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Search,
                    contentDescription = null,
                    tint = colors.onSurfaceVariant,
                    modifier = Modifier.size(19.dp),
                )
                Box(
                    modifier = Modifier.weight(1f),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    if (searchQuery.isEmpty()) {
                        Text(
                            text =
                                if (games.isNotEmpty()) {
                                    "Search ${games.size} games or AppID..."
                                } else {
                                    "Search owned games or AppID..."
                                },
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    BasicTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        singleLine = true,
                        textStyle = MaterialTheme.typography.bodyMedium.copy(color = colors.onSurface),
                        cursorBrush = SolidColor(colors.primary),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                if (searchQuery.isNotEmpty()) {
                    IconButton(
                        onClick = { searchQuery = "" },
                        modifier = Modifier.size(30.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "Clear search",
                            tint = colors.onSurfaceVariant,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }
                Box(
                    modifier =
                        Modifier
                            .height(34.dp)
                            .clip(CircleShape)
                            .background(colors.primaryContainer)
                            .clickable { showAppIdDialog = true }
                            .padding(horizontal = 11.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "#ID",
                        color = colors.onPrimaryContainer,
                        style = MaterialTheme.typography.labelMedium,
                    )
                }
                Box(
                    modifier =
                        Modifier
                            .size(34.dp)
                            .clickable {
                                when {
                                    connectionState == ConnectionState.LOGGED_IN -> onRefresh()
                                    isSignedIn -> onReconnect()
                                    else -> onOpenSignIn()
                                }
                            },
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        modifier =
                            Modifier
                                .size(34.dp)
                                .clip(CircleShape)
                                .background(expressiveCardColor())
                                .border(1.dp, colors.outlineVariant, CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = accountInitials,
                            style = MaterialTheme.typography.labelLarge.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
                            color = colors.primary,
                        )
                    }
                    val statusDotColor =
                        when {
                            connectionState == ConnectionState.LOGGED_IN -> semantic.success
                            isReconnecting || isAuthBusy || connectionState == ConnectionState.CONNECTING -> colors.primary
                            else -> semantic.warning
                        }
                    Box(
                        modifier =
                            Modifier
                                .align(Alignment.BottomEnd)
                                .size(11.dp)
                                .clip(CircleShape)
                                .background(statusDotColor)
                                .border(2.dp, colors.surfaceContainer, CircleShape),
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
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    LibraryFilter.entries.forEach { filter ->
                        val selected = filter == selectedFilter
                        val label =
                            when (filter) {
                                LibraryFilter.ALL -> "All · ${games.size}"
                                LibraryFilter.DOWNLOADED -> "Local · $downloadedCount"
                                LibraryFilter.CLOUD -> "Cloud"
                            }
                        Row(
                            modifier =
                                Modifier
                                    .height(34.dp)
                                    .clip(CircleShape)
                                    .background(if (selected) colors.primary else expressiveCardColor())
                                    .then(
                                        if (!selected) {
                                            Modifier.border(1.dp, colors.outlineVariant, CircleShape)
                                        } else {
                                            Modifier
                                        },
                                    ).clickable { selectedFilter = filter }
                                    .padding(horizontal = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            if (selected) {
                                Icon(
                                    imageVector = Icons.Rounded.Check,
                                    contentDescription = null,
                                    tint = colors.onPrimary,
                                    modifier = Modifier.size(14.dp),
                                )
                            }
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

                Box(
                    modifier =
                        Modifier
                            .size(34.dp)
                            .clip(CircleShape)
                            .background(colors.surfaceContainer)
                            .clickable { showSortSheet = true },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.SwapVert,
                        contentDescription = "Sort library",
                        tint = colors.onSurface,
                        modifier = Modifier.size(17.dp),
                    )
                }

                Box(
                    modifier =
                        Modifier
                            .size(34.dp)
                            .clip(CircleShape)
                            .background(colors.primaryContainer)
                            .clickable {
                                val next =
                                    if (viewMode == LibraryViewMode.GRID) {
                                        LibraryViewMode.LIST
                                    } else {
                                        LibraryViewMode.GRID
                                    }
                                onChangeViewMode(next)
                            },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector =
                            if (viewMode == LibraryViewMode.GRID) {
                                Icons.Rounded.GridView
                            } else {
                                Icons.AutoMirrored.Rounded.FormatListBulleted
                            },
                        contentDescription = "Switch library view mode",
                        tint = colors.onPrimaryContainer,
                        modifier = Modifier.size(17.dp),
                    )
                }
            }
        }

        // Non-blocking progressive sync status pill
        if (syncProgress != null) {
            Column(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp)
                        .padding(bottom = 8.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(colors.primaryContainer.copy(alpha = 0.55f))
                        .padding(horizontal = 12.dp, vertical = 8.dp),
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
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.onPrimaryContainer,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    if (games.isNotEmpty()) {
                        Text(
                            text = "${games.size} READY",
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.onPrimaryContainer,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }
                val fraction = syncProgress.fraction
                if (fraction != null) {
                    LinearProgressIndicator(
                        progress = { fraction },
                        modifier = Modifier.fillMaxWidth().height(3.dp).clip(CircleShape),
                        color = colors.primary,
                        trackColor = colors.surface.copy(alpha = 0.6f),
                    )
                } else {
                    LinearProgressIndicator(
                        modifier = Modifier.fillMaxWidth().height(3.dp).clip(CircleShape),
                        color = colors.primary,
                        trackColor = colors.surface.copy(alpha = 0.6f),
                    )
                }
            }
        }

        val inlineError =
            when {
                connectionState != ConnectionState.LOGGED_IN && isSignedIn -> connectionError
                else -> syncError
            }
        if (syncProgress == null && games.isNotEmpty() && !inlineError.isNullOrBlank()) {
            val needsReconnect = connectionState != ConnectionState.LOGGED_IN && isSignedIn
            Row(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp)
                        .padding(bottom = 8.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(semantic.warningSoft)
                        .clickable {
                            if (needsReconnect) onReconnect() else onRefresh()
                        }.padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = inlineError,
                    style = MaterialTheme.typography.labelSmall,
                    color = semantic.warning,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = if (needsReconnect) "Reconnect" else "Retry",
                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                    color = semantic.warning,
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }

        PullToRefreshBox(
            isRefreshing = isRefreshing && games.isNotEmpty(),
            onRefresh = {
                when {
                    connectionState == ConnectionState.LOGGED_IN -> onRefresh()
                    isSignedIn -> onReconnect()
                }
            },
            modifier = Modifier.fillMaxSize(),
        ) {
            when {
                filteredGames.isEmpty() && isRefreshing && games.isEmpty() -> {
                    LibraryGridSkeleton()
                }

                filteredGames.isEmpty() -> {
                    LibraryEmptyState(
                        mode =
                            resolveLibraryEmptyMode(
                                hasGames = games.isNotEmpty(),
                                isSignedIn = isSignedIn,
                                connectionState = connectionState,
                                isReconnecting = isReconnecting,
                                isAuthBusy = isAuthBusy,
                                syncError = syncError,
                            ),
                        isReconnecting = isReconnecting,
                        reconnectAttempt = reconnectAttempt,
                        connectionError = connectionError,
                        syncError = syncError,
                        authError = authError,
                        onReconnect = onReconnect,
                        onRefresh = onRefresh,
                        onOpenSignIn = onOpenSignIn,
                        onResetFilters = {
                            searchQuery = ""
                            selectedFilter = LibraryFilter.ALL
                        },
                    )
                }

                viewMode == LibraryViewMode.GRID -> {
                    LazyVerticalGrid(
                        columns = GridCells.Fixed(2),
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        items(filteredGames, key = { it.appId }) { game ->
                            val activeTransfer = downloadState.active?.takeIf { it.request.appId == game.appId }
                            val pausedTransfer = downloadState.paused.firstOrNull { it.request.appId == game.appId }
                            val activeDeletion =
                                downloadState.deletions.firstOrNull {
                                    it.request.appId == game.appId && it.status == DeletionStatus.DELETING
                                }
                            val interruptedDeletion =
                                downloadState.deletions.firstOrNull {
                                    it.request.appId == game.appId && it.status == DeletionStatus.INTERRUPTED
                                }
                            GamePosterCard(
                                game = game,
                                activeFraction = activeTransfer?.progressFraction,
                                pausedPercent = pausedTransfer?.let { (it.progressFraction * 100).toInt() },
                                deletingFraction = activeDeletion?.progressFraction,
                                hasInterruptedDeletion = interruptedDeletion != null,
                                onArtworkMissing = { onArtworkMissing(game.appId) },
                                onClick = { onOpenGame(game.appId) },
                            )
                        }
                    }
                }

                else -> {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 16.dp),
                        verticalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        itemsIndexed(filteredGames, key = { _, g -> g.appId }) { index, game ->
                            val activeTransfer = downloadState.active?.takeIf { it.request.appId == game.appId }
                            val pausedTransfer = downloadState.paused.firstOrNull { it.request.appId == game.appId }
                            val activeDeletion =
                                downloadState.deletions.firstOrNull {
                                    it.request.appId == game.appId && it.status == DeletionStatus.DELETING
                                }
                            val interruptedDeletion =
                                downloadState.deletions.firstOrNull {
                                    it.request.appId == game.appId && it.status == DeletionStatus.INTERRUPTED
                                }
                            GameListRowCard(
                                game = game,
                                shape = groupedCardShape(index, filteredGames.size),
                                activePercent = activeTransfer?.let { (it.progressFraction * 100).toInt() },
                                pausedPercent = pausedTransfer?.let { (it.progressFraction * 100).toInt() },
                                deletingPercent = activeDeletion?.let { (it.progressFraction * 100).toInt() },
                                hasInterruptedDeletion = interruptedDeletion != null,
                                onArtworkMissing = { onArtworkMissing(game.appId) },
                                onClick = { onOpenGame(game.appId) },
                            )
                        }
                    }
                }
            }
        }
    }

    if (showSortSheet) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { showSortSheet = false },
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
                    text = "Sort Library",
                    style = MaterialTheme.typography.titleLarge,
                    color = colors.onSurface,
                    modifier = Modifier.padding(bottom = 6.dp),
                )
                LibrarySortMode.entries.forEachIndexed { idx, mode ->
                    val selected = mode == sortMode
                    ExpressiveSurfaceCard(
                        shape = groupedCardShape(idx, LibrarySortMode.entries.size),
                        containerColor = if (selected) colors.primaryContainer.copy(alpha = 0.55f) else expressiveCardColor(),
                        onClick = {
                            sortMode = mode
                            showSortSheet = false
                        },
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            RadioButton(
                                selected = selected,
                                onClick = {
                                    sortMode = mode
                                    showSortSheet = false
                                },
                            )
                            Text(
                                text = mode.label,
                                style = MaterialTheme.typography.titleSmall,
                                color = colors.onSurface,
                            )
                        }
                    }
                }
            }
        }
    }

    if (showAppIdDialog) {
        AlertDialog(
            onDismissRequest = { showAppIdDialog = false },
            title = { Text("Jump to Steam AppID") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "Enter any numeric Steam AppID (for example, 413150 for Stardew Valley or 2868840 for Slay the Spire 2).",
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.onSurfaceVariant,
                    )
                    OutlinedTextField(
                        value = appIdInput,
                        onValueChange = { input -> appIdInput = input.filter { it.isDigit() } },
                        label = { Text("Steam AppID") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val parsed = appIdInput.toIntOrNull()
                        if (parsed != null && parsed > 0) {
                            showAppIdDialog = false
                            appIdInput = ""
                            onOpenGame(parsed)
                        }
                    },
                    enabled = (appIdInput.toIntOrNull() ?: 0) > 0,
                    shape = CircleShape,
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
private fun GamePosterCard(
    game: GameSummary,
    activeFraction: Float?,
    pausedPercent: Int?,
    deletingFraction: Float? = null,
    hasInterruptedDeletion: Boolean = false,
    onArtworkMissing: () -> Unit,
    onClick: () -> Unit,
) {
    val semantic = DepotTheme.colors
    val activePercent = activeFraction?.let { (it * 100).toInt().coerceIn(0, 100) }
    val deletingPercent = deletingFraction?.let { (it * 100).toInt().coerceIn(0, 100) }
    val subtitle =
        remember(game.appId, game.developer, game.playtimeMinutes) {
            val playtime = Formatters.formatPlaytime(game.playtimeMinutes)
            buildList {
                add(game.appId.toString())
                when {
                    playtime.isNotBlank() -> add(playtime)
                    game.developer.isNotBlank() -> add(game.developer)
                }
            }.joinToString(" · ")
        }

    Box(
        modifier =
            Modifier
                .fillMaxWidth()
                .aspectRatio(0.68f)
                .clip(RoundedCornerShape(18.dp))
                .clickable(onClick = onClick),
    ) {
        GameCoverArtwork(
            appId = game.appId,
            name = game.name,
            primaryUrl = game.portraitCoverUrl,
            fallbackUrl = game.headerImageUrl,
            onAllUrlsFailed = onArtworkMissing,
            modifier = Modifier.fillMaxSize(),
            monogramFontSizeSp = 22,
        )

        // Bottom gradient scrim for crisp white typography over any cover artwork
        Box(
            modifier =
                Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            0.0f to Color.Black.copy(alpha = 0.24f),
                            0.35f to Color.Transparent,
                            0.62f to Color.Black.copy(alpha = 0.35f),
                            1.0f to Color(0xFF0A111A).copy(alpha = 0.92f),
                        ),
                    ),
        )

        // Top badges row
        Row(
            modifier = Modifier.fillMaxWidth().padding(10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            when {
                deletingPercent != null -> {
                    StatusPill(
                        text = if (deletingPercent > 0) "$deletingPercent% DEL" else "DELETING",
                        textColor = Color.White,
                        backgroundColor = Color(0xFFA62019).copy(alpha = 0.94f),
                    )
                }

                hasInterruptedDeletion -> {
                    StatusPill(
                        text = "PARTIAL",
                        textColor = Color.White,
                        backgroundColor = Color(0xFFB3590F).copy(alpha = 0.94f),
                    )
                }

                activePercent != null -> {
                    StatusPill(
                        text = "$activePercent% DL",
                        textColor = Color.White,
                        backgroundColor = Color(0xFF165291).copy(alpha = 0.94f),
                    )
                }

                pausedPercent != null -> {
                    StatusPill(
                        text = "$pausedPercent% PAUSED",
                        textColor = Color.White,
                        backgroundColor = Color(0xFFB3590F).copy(alpha = 0.94f),
                    )
                }

                game.isDownloaded -> {
                    StatusPill(
                        text = "LOCAL",
                        textColor = Color.White,
                        backgroundColor = Color(0xFF16795A).copy(alpha = 0.94f),
                    )
                }

                else -> {
                    Spacer(modifier = Modifier.width(1.dp))
                }
            }

            if (game.hasCloudSaves) {
                Box(
                    modifier =
                        Modifier
                            .size(26.dp)
                            .clip(CircleShape)
                            .background(Color(0xFF101B29).copy(alpha = 0.62f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.CloudDone,
                        contentDescription = "Steam Cloud enabled",
                        tint = Color(0xFFD5E7FF),
                        modifier = Modifier.size(14.dp),
                    )
                }
            }
        }

        // Bottom title + metadata + optional live progress bar
        Column(
            modifier = Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = game.name,
                style = MaterialTheme.typography.titleSmall.copy(fontSize = 15.sp, fontWeight = FontWeight.Bold),
                color = Color.White,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                color = Color(0xFFE8F0F8).copy(alpha = 0.8f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val barFraction = deletingFraction ?: activeFraction
            if (barFraction != null) {
                Box(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .padding(top = 2.dp)
                            .height(4.dp)
                            .clip(CircleShape)
                            .background(Color.White.copy(alpha = 0.24f)),
                ) {
                    Box(
                        modifier =
                            Modifier
                                .fillMaxWidth(barFraction.coerceIn(0f, 1f))
                                .height(4.dp)
                                .clip(CircleShape)
                                .background(if (deletingFraction != null) semantic.danger else semantic.heroCardAccent),
                    )
                }
            }
        }
    }
}

@Composable
private fun GameListRowCard(
    game: GameSummary,
    shape: RoundedCornerShape,
    activePercent: Int?,
    pausedPercent: Int?,
    deletingPercent: Int? = null,
    hasInterruptedDeletion: Boolean = false,
    onArtworkMissing: () -> Unit,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val semantic = DepotTheme.colors
    ExpressiveSurfaceCard(
        shape = shape,
        onClick = onClick,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            GameThumbnail(
                appId = game.appId,
                name = game.name,
                headerImageUrl = game.headerImageUrl,
                width = 86.dp,
                height = 40.dp,
                cornerRadius = 9.dp,
                onAllUrlsFailed = onArtworkMissing,
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = game.name,
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Text(
                        text = game.appId.toString(),
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.onSurfaceVariant,
                        fontFamily = FontFamily.Monospace,
                    )
                    if (deletingPercent != null) {
                        StatusPill(
                            text = if (deletingPercent > 0) "$deletingPercent% DEL" else "DELETING",
                            textColor = semantic.danger,
                            backgroundColor = semantic.dangerSoft,
                        )
                    } else if (hasInterruptedDeletion) {
                        StatusPill(
                            text = "PARTIAL",
                            textColor = semantic.warning,
                            backgroundColor = semantic.warningSoft,
                        )
                    } else if (activePercent != null) {
                        StatusPill(
                            text = "$activePercent% DL",
                            textColor = colors.onPrimaryContainer,
                            backgroundColor = colors.primaryContainer,
                        )
                    } else if (pausedPercent != null) {
                        StatusPill(
                            text = "$pausedPercent% PAUSED",
                            textColor = semantic.warning,
                            backgroundColor = semantic.warningSoft,
                        )
                    } else if (game.isDownloaded) {
                        StatusPill(
                            text = "LOCAL",
                            textColor = semantic.success,
                            backgroundColor = semantic.successSoft,
                        )
                    }
                    if (game.hasCloudSaves) {
                        StatusPill(
                            text = "CLOUD",
                            textColor = colors.onSurfaceVariant,
                            backgroundColor = colors.surfaceContainer,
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
                    tint = colors.onSurfaceVariant,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
    }
}

@Composable
private fun LibraryEmptyState(
    mode: LibraryEmptyMode,
    isReconnecting: Boolean,
    reconnectAttempt: Int,
    connectionError: String?,
    syncError: String?,
    authError: String?,
    onReconnect: () -> Unit,
    onRefresh: () -> Unit,
    onOpenSignIn: () -> Unit,
    onResetFilters: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Column(
        modifier =
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier =
                Modifier
                    .size(64.dp)
                    .clip(RoundedCornerShape(20.dp))
                    .background(colors.primaryContainer),
            contentAlignment = Alignment.Center,
        ) {
            if (mode == LibraryEmptyMode.CONNECTING) {
                CircularProgressIndicator(
                    modifier = Modifier.size(26.dp),
                    color = colors.onPrimaryContainer,
                    strokeWidth = 2.6.dp,
                )
            } else {
                Icon(
                    imageVector = Icons.Rounded.SportsEsports,
                    contentDescription = null,
                    tint = colors.onPrimaryContainer,
                    modifier = Modifier.size(30.dp),
                )
            }
        }
        Spacer(modifier = Modifier.height(16.dp))
        Text(
            text =
                when (mode) {
                    LibraryEmptyMode.NO_FILTER_MATCHES -> {
                        "No games match your filter"
                    }

                    LibraryEmptyMode.SIGN_IN -> {
                        "Sign in to load your Steam library"
                    }

                    LibraryEmptyMode.CONNECTING -> {
                        if (isReconnecting) "Reconnecting to Steam..." else "Connecting to Steam..."
                    }

                    LibraryEmptyMode.DISCONNECTED -> {
                        "Disconnected from Steam"
                    }

                    LibraryEmptyMode.SYNC_ERROR -> {
                        "Couldn't load your library"
                    }

                    LibraryEmptyMode.EMPTY_LIBRARY -> {
                        "No owned games found yet"
                    }
                },
            style = MaterialTheme.typography.titleMedium,
            color = colors.onSurface,
            textAlign = TextAlign.Center,
        )
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text =
                when (mode) {
                    LibraryEmptyMode.NO_FILTER_MATCHES -> {
                        "Try clearing your search or switching back to All games."
                    }

                    LibraryEmptyMode.SIGN_IN -> {
                        authError?.takeIf { it.isNotBlank() }
                            ?: "You can also tap #ID in the search bar to inspect or download any owned Steam AppID directly."
                    }

                    LibraryEmptyMode.CONNECTING -> {
                        if (isReconnecting && reconnectAttempt > 0) {
                            "Attempt $reconnectAttempt — restoring your saved Steam session."
                        } else {
                            "Restoring your saved Steam session..."
                        }
                    }

                    LibraryEmptyMode.DISCONNECTED -> {
                        connectionError?.takeIf { it.isNotBlank() }
                            ?: "Your Steam session is saved. Tap below to reconnect without signing in again."
                    }

                    LibraryEmptyMode.SYNC_ERROR -> {
                        syncError?.takeIf { it.isNotBlank() }
                            ?: "Tap Retry Sync to fetch your owned Steam games again."
                    }

                    LibraryEmptyMode.EMPTY_LIBRARY -> {
                        "Pull down or tap Refresh to load your Steam library, or tap #ID in the search bar to inspect any owned AppID directly."
                    }
                },
            style = MaterialTheme.typography.bodyMedium,
            color = colors.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        Spacer(modifier = Modifier.height(18.dp))
        when (mode) {
            LibraryEmptyMode.SIGN_IN -> {
                Button(onClick = onOpenSignIn, shape = CircleShape) {
                    Text("Open Steam Sign-In")
                }
            }

            LibraryEmptyMode.CONNECTING -> {
                if (isReconnecting) {
                    FilledTonalButton(onClick = onReconnect, shape = CircleShape) {
                        Text("Retry Now")
                    }
                }
            }

            LibraryEmptyMode.DISCONNECTED -> {
                Button(onClick = onReconnect, shape = CircleShape) {
                    Text("Reconnect to Steam")
                }
                Spacer(modifier = Modifier.height(6.dp))
                TextButton(onClick = onOpenSignIn) {
                    Text("Switch Account")
                }
            }

            LibraryEmptyMode.SYNC_ERROR -> {
                Button(onClick = onRefresh, shape = CircleShape) {
                    Text("Retry Sync")
                }
            }

            LibraryEmptyMode.EMPTY_LIBRARY -> {
                Button(onClick = onRefresh, shape = CircleShape) {
                    Text("Refresh Library")
                }
            }

            LibraryEmptyMode.NO_FILTER_MATCHES -> {
                Button(onClick = onResetFilters, shape = CircleShape) {
                    Text("Reset Filters")
                }
            }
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
                    GameSummary(2379780, "Balatro", "LocalThunk", hasCloudSaves = true, isDownloaded = false),
                ),
            accountUsername = "meowking",
            connectionState = ConnectionState.LOGGED_IN,
            isRefreshing = false,
            syncProgress = null,
            downloadState = DownloadQueueState(),
            viewMode = LibraryViewMode.GRID,
            onChangeViewMode = {},
            onRefresh = {},
            onOpenGame = {},
            onOpenSignIn = {},
        )
    }
}
