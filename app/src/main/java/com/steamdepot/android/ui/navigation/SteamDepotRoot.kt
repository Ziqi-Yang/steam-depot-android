package com.steamdepot.android.ui.navigation

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import coil3.SingletonImageLoader
import com.steamdepot.android.AppContainer
import com.steamdepot.android.library.shouldAutoSyncLibrary
import com.steamdepot.android.steam.AuthState
import com.steamdepot.android.storage.StorageSettings
import com.steamdepot.android.storage.StorageVolumeStats
import com.steamdepot.android.ui.components.MiniActiveTransferBar
import com.steamdepot.android.ui.detail.GameDetailScreen
import com.steamdepot.android.ui.detail.GameDetailViewModel
import com.steamdepot.android.ui.downloads.DownloadsScreen
import com.steamdepot.android.ui.library.LibraryScreen
import com.steamdepot.android.ui.settings.SettingsScreen
import com.steamdepot.android.ui.signin.SignInScreen
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private object Routes {
    const val SIGN_IN = "signin"
    const val MAIN = "main"
    const val DETAIL = "detail/{appId}"

    fun detail(appId: Int): String = "detail/$appId"
}

private enum class MainTab(
    val label: String,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
) {
    LIBRARY("Library", Icons.Rounded.GridView, Icons.Outlined.GridView),
    DOWNLOADS("Downloads", Icons.Rounded.Download, Icons.Outlined.Download),
    SETTINGS("Settings", Icons.Rounded.Settings, Icons.Outlined.Settings),
}

@Composable
fun SteamDepotRoot(
    container: AppContainer,
    onDarkStatusBarOverride: (Boolean) -> Unit = {},
) {
    val colors = MaterialTheme.colorScheme
    val navController = rememberNavController()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val authState by container.authManager.authState.collectAsStateWithLifecycle()
    val isReconnecting by container.authManager.isReconnecting.collectAsStateWithLifecycle()
    val reconnectAttempt by container.authManager.reconnectAttempt.collectAsStateWithLifecycle()
    val connectionError by container.authManager.lastConnectionError.collectAsStateWithLifecycle()
    val connectionState by container.steamClientManager.connectionState.collectAsStateWithLifecycle()
    val licenses by container.steamClientManager.licenses.collectAsStateWithLifecycle()
    val games by container.libraryRepository.games.collectAsStateWithLifecycle()
    val isRefreshingLibrary by container.libraryRepository.isRefreshing.collectAsStateWithLifecycle()
    val librarySyncProgress by container.libraryRepository.syncProgress.collectAsStateWithLifecycle()
    val librarySyncError by container.libraryRepository.syncError.collectAsStateWithLifecycle()
    val lastCleanSyncKey by container.libraryRepository.lastCleanSyncKey.collectAsStateWithLifecycle()
    val downloadState by container.downloadCoordinator.state.collectAsStateWithLifecycle()
    val activeSpeedHistory by container.downloadCoordinator.activeSpeedHistory.collectAsStateWithLifecycle()
    val activeVerification by container.downloadCoordinator.activeVerification.collectAsStateWithLifecycle()
    val verificationOutcome by container.downloadCoordinator.verificationOutcome.collectAsStateWithLifecycle()
    val storageSettings by container.storageManager.settings.collectAsStateWithLifecycle(initialValue = StorageSettings())

    var selectedTab by rememberSaveable { mutableStateOf(MainTab.LIBRARY) }
    var hasAllFilesAccess by remember { mutableStateOf(container.storageManager.hasAllFilesAccess()) }
    var resumeTrigger by rememberSaveable { mutableIntStateOf(0) }
    var cacheBytes by remember { mutableLongStateOf(0L) }
    var storageStats by remember { mutableStateOf<StorageVolumeStats?>(null) }

    val gamesById = remember(games) { games.associateBy { it.appId } }
    val resolveHeaderUrl: (Int) -> String =
        remember(gamesById) {
            { appId ->
                gamesById[appId]?.headerImageUrl
                    ?: "https://shared.fastly.steamstatic.com/store_item_assets/steam/apps/$appId/header.jpg"
            }
        }
    val hasSavedOrLoggedInSession =
        authState is AuthState.LoggedIn || container.sessionStore.hasSavedSessionSync()
    val currentSteamId =
        (authState as? AuthState.LoggedIn)?.steamId?.takeIf { it != 0L }
            ?: container.steamClientManager.currentSteamId
    val hasLicenses = licenses.isNotEmpty()
    val isAuthBusy = authState is AuthState.Connecting || authState is AuthState.Authenticating
    val authError = (authState as? AuthState.Error)?.message
    val accountUsername =
        (authState as? AuthState.LoggedIn)?.username
            ?: if (hasSavedOrLoggedInSession) container.sessionStore.savedUsernameSync() else null

    // Synchronous frame-1 start destination — eliminates cold-start blank screen completely
    val initialDestination =
        remember {
            if (container.sessionStore.hasSavedSessionSync()) Routes.MAIN else Routes.SIGN_IN
        }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer =
            LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_RESUME) {
                    hasAllFilesAccess = container.storageManager.hasAllFilesAccess()
                    resumeTrigger += 1
                    container.authManager.notifyAppResumed()
                }
            }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // Hydrate cached library & resume Steam session asynchronously without blocking frame 1
    LaunchedEffect(Unit) {
        launch { container.libraryRepository.loadCachedLibrary() }
        val hasSession =
            if (container.sessionStore.hasSavedSessionSync()) {
                true
            } else {
                container.sessionStore.resolveHasSavedSession()
            }
        if (hasSession) {
            container.authManager.resumeSavedSession(silent = true)
            if (navController.currentBackStackEntry?.destination?.route == Routes.SIGN_IN) {
                navController.navigate(Routes.MAIN) {
                    popUpTo(Routes.SIGN_IN) { inclusive = true }
                }
            }
        }
    }

    LaunchedEffect(authState) {
        if (authState is AuthState.LoggedIn) {
            val currentRoute = navController.currentBackStackEntry?.destination?.route
            if (currentRoute == Routes.SIGN_IN) {
                if (!navController.popBackStack(Routes.MAIN, inclusive = false)) {
                    navController.navigate(Routes.MAIN) {
                        popUpTo(Routes.SIGN_IN) { inclusive = true }
                    }
                }
            }
        }
    }

    LaunchedEffect(currentSteamId, connectionState, hasLicenses, games.isEmpty(), isRefreshingLibrary, lastCleanSyncKey) {
        if (shouldAutoSyncLibrary(
                steamId = currentSteamId,
                connectionState = connectionState,
                hasLicenses = hasLicenses,
                isGamesEmpty = games.isEmpty(),
                isRefreshing = isRefreshingLibrary,
                lastCleanSyncKey = lastCleanSyncKey,
            )
        ) {
            container.libraryRepository.triggerRefreshOwnedGames()
        }
    }

    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = navBackStackEntry?.destination?.route

    val defaultDownloadRoot = remember { container.storageManager.defaultPublicBaseDir().absolutePath }
    val externalStorageRoot = remember { container.storageManager.externalStorageRoot().absolutePath }
    val suggestedDownloadRoots = remember { container.storageManager.suggestedDownloadRoots() }
    val resolvedDownloadRoot =
        remember(storageSettings.customRootPath, hasAllFilesAccess, resumeTrigger) {
            container.storageManager.resolveDownloadBaseDir(storageSettings.customRootPath).absolutePath
        }

    LaunchedEffect(resolvedDownloadRoot, currentRoute, selectedTab, resumeTrigger) {
        if (currentRoute == Routes.MAIN && (selectedTab == MainTab.DOWNLOADS || selectedTab == MainTab.SETTINGS)) {
            storageStats =
                withContext(Dispatchers.IO) {
                    container.storageManager.readStorageStats(resolvedDownloadRoot)
                }
        }
        if (currentRoute == Routes.MAIN && selectedTab == MainTab.SETTINGS) {
            cacheBytes =
                withContext(Dispatchers.IO) {
                    container.storageManager.calculateCacheBytes()
                }
        }
    }

    val openAllFilesSettings: () -> Unit = {
        runCatching {
            context.startActivity(container.storageManager.buildAllFilesAccessIntent())
        }
    }

    val tabStateHolder = rememberSaveableStateHolder()

    // Telegram-style horizontal parallax transitions across both tap-back and Android predictive back swipes.
    // The NavigationBar lives inside Routes.MAIN so Detail slides cleanly over the entire tab shell without resizing.
    NavHost(
        navController = navController,
        startDestination = initialDestination,
        modifier = Modifier.fillMaxSize().background(colors.surface),
        enterTransition = {
            slideInHorizontally(animationSpec = tween(280, easing = FastOutSlowInEasing)) { it }
        },
        exitTransition = {
            slideOutHorizontally(animationSpec = tween(280, easing = FastOutSlowInEasing)) { -it / 4 }
        },
        popEnterTransition = {
            slideInHorizontally(animationSpec = tween(260, easing = FastOutSlowInEasing)) { -it / 4 }
        },
        popExitTransition = {
            slideOutHorizontally(animationSpec = tween(260, easing = FastOutSlowInEasing)) { it }
        },
        predictivePopEnterTransition = { _ ->
            slideInHorizontally(animationSpec = tween(260, easing = LinearEasing)) { -it / 4 }
        },
        predictivePopExitTransition = { _ ->
            slideOutHorizontally(animationSpec = tween(260, easing = LinearEasing)) { it }
        },
        sizeTransform = null,
    ) {
        composable(Routes.SIGN_IN) {
            Surface(
                modifier = Modifier.fillMaxSize(),
                color = colors.surface,
                shadowElevation = 14.dp,
            ) {
                SignInScreen(
                    authState = authState,
                    onPrewarmConnection = { container.authManager.prewarmConnection() },
                    onStartQrLogin = { container.authManager.startQrLogin() },
                    onLoginWithCredentials = { user, pass ->
                        container.authManager.startCredentialsLogin(user, pass)
                    },
                    onSubmitGuardCode = { container.authManager.submitGuardCode(it) },
                    onCheckApprovalNow = { container.authManager.triggerPollNow() },
                    onUseGuardCode = { container.authManager.switchToGuardCode() },
                    onCancelAuth = { container.authManager.cancelActiveAttempt() },
                    onContinueOffline = {
                        if (!navController.popBackStack(Routes.MAIN, inclusive = false)) {
                            navController.navigate(Routes.MAIN) {
                                popUpTo(Routes.SIGN_IN) { inclusive = true }
                            }
                        }
                    },
                )
            }
        }

        composable(Routes.MAIN) {
            BackHandler(enabled = selectedTab != MainTab.LIBRARY) {
                selectedTab = MainTab.LIBRARY
            }

            Scaffold(
                containerColor = colors.surface,
                contentWindowInsets = WindowInsets(0, 0, 0, 0),
                modifier = Modifier.fillMaxSize(),
                bottomBar = {
                    Column(modifier = Modifier.fillMaxWidth().background(colors.surface)) {
                        val activeDownload = downloadState.active
                        AnimatedVisibility(
                            visible = activeDownload != null && selectedTab != MainTab.DOWNLOADS,
                            enter = expandVertically() + fadeIn(),
                            exit = shrinkVertically() + fadeOut(),
                        ) {
                            if (activeDownload != null) {
                                MiniActiveTransferBar(
                                    record = activeDownload,
                                    headerImageUrl = resolveHeaderUrl(activeDownload.request.appId),
                                    onOpenDownloads = { selectedTab = MainTab.DOWNLOADS },
                                    onPause = { container.downloadCoordinator.pauseActive() },
                                )
                            }
                        }

                        HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.65f))
                        NavigationBar(
                            containerColor = colors.surfaceContainer,
                            tonalElevation = 0.dp,
                        ) {
                            MainTab.entries.forEach { tab ->
                                val selected = selectedTab == tab
                                val badgeCount = if (tab == MainTab.DOWNLOADS) downloadState.badgeCount else 0
                                NavigationBarItem(
                                    selected = selected,
                                    onClick = { selectedTab = tab },
                                    icon = {
                                        BadgedBox(
                                            badge = {
                                                if (badgeCount > 0) {
                                                    Badge(
                                                        containerColor = colors.primary,
                                                        contentColor = colors.onPrimary,
                                                    ) {
                                                        Text(text = badgeCount.toString(), fontSize = 10.sp)
                                                    }
                                                }
                                            },
                                        ) {
                                            Icon(
                                                imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                                contentDescription = tab.label,
                                            )
                                        }
                                    },
                                    label = {
                                        Text(
                                            text = tab.label,
                                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                            fontSize = 11.sp,
                                        )
                                    },
                                    colors =
                                        NavigationBarItemDefaults.colors(
                                            selectedIconColor = colors.onPrimaryContainer,
                                            selectedTextColor = colors.onSurface,
                                            indicatorColor = colors.primaryContainer,
                                            unselectedIconColor = colors.onSurfaceVariant,
                                            unselectedTextColor = colors.onSurfaceVariant,
                                        ),
                                )
                            }
                        }
                    }
                },
            ) { innerPadding ->
                Box(
                    modifier =
                        Modifier
                            .fillMaxSize()
                            .padding(bottom = innerPadding.calculateBottomPadding())
                            .statusBarsPadding(),
                ) {
                    AnimatedContent(
                        targetState = selectedTab,
                        transitionSpec = { fadeIn(tween(150)) togetherWith fadeOut(tween(120)) },
                        label = "mainTabContent",
                    ) { tab ->
                        tabStateHolder.SaveableStateProvider(tab.name) {
                            when (tab) {
                                MainTab.LIBRARY -> {
                                    LibraryScreen(
                                        games = games,
                                        accountUsername = accountUsername,
                                        connectionState = connectionState,
                                        isRefreshing = isRefreshingLibrary,
                                        syncProgress = librarySyncProgress,
                                        downloadState = downloadState,
                                        viewMode = storageSettings.libraryViewMode,
                                        isSignedIn = hasSavedOrLoggedInSession,
                                        isReconnecting = isReconnecting,
                                        reconnectAttempt = reconnectAttempt,
                                        isAuthBusy = isAuthBusy,
                                        connectionError = connectionError,
                                        syncError = librarySyncError,
                                        authError = authError,
                                        onChangeViewMode = { mode ->
                                            scope.launch { container.storageManager.setLibraryViewMode(mode) }
                                        },
                                        onRefresh = {
                                            container.libraryRepository.triggerRefreshOwnedGames()
                                        },
                                        onReconnect = {
                                            container.authManager.resumeSavedSession(silent = false)
                                        },
                                        onArtworkMissing = { appId ->
                                            container.libraryRepository.requestMissingArtworkResolution(appId)
                                        },
                                        onOpenGame = { appId ->
                                            navController.navigate(Routes.detail(appId))
                                        },
                                        onOpenSignIn = {
                                            navController.navigate(Routes.SIGN_IN)
                                        },
                                    )
                                }

                                MainTab.DOWNLOADS -> {
                                    DownloadsScreen(
                                        queueState = downloadState,
                                        activeSpeedHistory = activeSpeedHistory,
                                        storageRootPath = resolvedDownloadRoot,
                                        storageStats = storageStats,
                                        hasAllFilesAccess = hasAllFilesAccess,
                                        activeVerification = activeVerification,
                                        verificationOutcome = verificationOutcome,
                                        resolveHeaderUrl = resolveHeaderUrl,
                                        onDismissVerificationOutcome = {
                                            container.downloadCoordinator.clearVerificationOutcome()
                                        },
                                        onOpenGame = { appId -> navController.navigate(Routes.detail(appId)) },
                                        onRequestAllFilesAccess = openAllFilesSettings,
                                        onPauseActive = { container.downloadCoordinator.pauseActive() },
                                        onResumePaused = { container.downloadCoordinator.resumePaused(it) },
                                        onStartQueuedNow = { container.downloadCoordinator.startQueuedNow(it) },
                                        onCancelActive = { deleteFiles ->
                                            container.downloadCoordinator.cancelActive(deleteFiles)
                                        },
                                        onCancelPaused = { id, deleteFiles ->
                                            container.downloadCoordinator.cancelPaused(id, deleteFiles)
                                        },
                                        onRetryFailed = { container.downloadCoordinator.retryFailed(it) },
                                        onDismissFailed = { id, deleteFiles ->
                                            container.downloadCoordinator.dismissFailed(id, deleteFiles)
                                        },
                                        onRemoveQueued = { container.downloadCoordinator.removeQueued(it) },
                                        onVerifyCompleted = { container.downloadCoordinator.verifyCompleted(it) },
                                        onRemoveCompleted = { id, deleteFiles ->
                                            container.downloadCoordinator.removeCompleted(id, deleteFiles)
                                        },
                                        onCancelDeletion = { container.downloadCoordinator.cancelDeletion(it) },
                                        onResumeDeletion = { container.downloadCoordinator.resumeDeletion(it) },
                                        onRestoreInterruptedDeletion = {
                                            container.downloadCoordinator.restoreFromInterruptedDeletion(it)
                                        },
                                    )
                                }

                                MainTab.SETTINGS -> {
                                    SettingsScreen(
                                        authState = authState,
                                        storageSettings = storageSettings,
                                        storageRootPath = resolvedDownloadRoot,
                                        storageStats = storageStats,
                                        cacheBytes = cacheBytes,
                                        defaultDownloadRootPath = defaultDownloadRoot,
                                        externalStorageRootPath = externalStorageRoot,
                                        suggestedDownloadRoots = suggestedDownloadRoots,
                                        hasAllFilesAccess = hasAllFilesAccess,
                                        listSubdirectories = container.storageManager::listSubdirectories,
                                        onSignIn = { navController.navigate(Routes.SIGN_IN) },
                                        onSignOut = {
                                            container.authManager.signOut()
                                            container.libraryRepository.clearSyncState()
                                            navController.navigate(Routes.SIGN_IN) {
                                                popUpTo(0) { inclusive = true }
                                            }
                                        },
                                        onRequestAllFilesAccess = openAllFilesSettings,
                                        onSetCustomRootPath = { picked ->
                                            scope.launch {
                                                container.storageManager.setCustomRootPath(picked)
                                                container.libraryRepository.refreshLocalStatusBadges()
                                            }
                                        },
                                        onSetMaxDownloads = { count ->
                                            scope.launch { container.storageManager.setMaxConcurrentDownloads(count) }
                                        },
                                        onSetVerifyDownloads = { enabled ->
                                            scope.launch { container.storageManager.setVerifyAfterDownload(enabled) }
                                        },
                                        onSetAutoSnapshot = { enabled ->
                                            scope.launch { container.storageManager.setAutoSnapshotBeforeSync(enabled) }
                                        },
                                        onSetDownloadRegionCellId = { cellId ->
                                            scope.launch { container.storageManager.setDownloadRegionCellId(cellId) }
                                        },
                                        onSetThemeMode = { mode ->
                                            scope.launch { container.storageManager.setThemeMode(mode) }
                                        },
                                        onSetUseDynamicColor = { enabled ->
                                            scope.launch { container.storageManager.setUseDynamicColor(enabled) }
                                        },
                                        onSetAmoledDark = { enabled ->
                                            scope.launch { container.storageManager.setAmoledDark(enabled) }
                                        },
                                        onSetLibraryViewMode = { mode ->
                                            scope.launch { container.storageManager.setLibraryViewMode(mode) }
                                        },
                                        onSetDetailCoverExpanded = { expanded ->
                                            scope.launch { container.storageManager.setDetailCoverExpanded(expanded) }
                                        },
                                        onResetCdnCache = {
                                            container.storageManager.resetCdnProbeCache()
                                        },
                                        onClearMetadataCache = {
                                            scope.launch {
                                                withContext(Dispatchers.IO) {
                                                    container.libraryRepository.clearMemoryDetailsCache()
                                                    container.storageManager.clearMetadataAndImageCache()
                                                    runCatching { SingletonImageLoader.get(context).memoryCache?.clear() }
                                                    cacheBytes = container.storageManager.calculateCacheBytes()
                                                }
                                            }
                                        },
                                        connectionState = connectionState,
                                        isReconnecting = isReconnecting,
                                        onReconnect = {
                                            container.authManager.resumeSavedSession(silent = false)
                                        },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        composable(
            route = Routes.DETAIL,
            arguments = listOf(navArgument("appId") { type = NavType.IntType }),
        ) { entry ->
            val appId = entry.arguments?.getInt("appId") ?: return@composable
            val detailVm: GameDetailViewModel =
                viewModel(
                    key = "game_detail_$appId",
                    factory = GameDetailViewModel.factory(appId, container),
                )
            LaunchedEffect(storageSettings.customRootPath, hasAllFilesAccess, resumeTrigger) {
                detailVm.refreshInstallPathFromSettings()
            }
            val detailState by detailVm.state.collectAsStateWithLifecycle()
            Surface(
                modifier = Modifier.fillMaxSize(),
                color = colors.surface,
                shadowElevation = 14.dp,
            ) {
                GameDetailScreen(
                    state = detailState,
                    isHeroExpanded = storageSettings.detailCoverExpanded,
                    hasAllFilesAccess = hasAllFilesAccess,
                    defaultDownloadRootPath = resolvedDownloadRoot,
                    externalStorageRootPath = externalStorageRoot,
                    listSubdirectories = container.storageManager::listSubdirectories,
                    onRequestAllFilesAccess = openAllFilesSettings,
                    onBack = { navController.popBackStack() },
                    onSetHeroExpanded = { expanded ->
                        scope.launch { container.storageManager.setDetailCoverExpanded(expanded) }
                    },
                    onForceRefresh = { detailVm.loadAll(forceRefresh = true) },
                    onSelectOs = detailVm::selectOs,
                    onSelectBranch = detailVm::selectBranch,
                    onBranchPasswordChange = detailVm::setBranchPassword,
                    onToggleDepot = detailVm::toggleDepot,
                    onSelectAllDepots = detailVm::selectAllMatchingDepots,
                    onClearDepots = detailVm::clearSelectedDepots,
                    onTogglePinManifest = detailVm::togglePinManifestInputs,
                    onSetPinnedManifest = detailVm::setPinnedManifest,
                    onToggleVerify = detailVm::toggleVerifyChecksums,
                    onChangeInstallDirectory = detailVm::setInstallDirectory,
                    onResetInstallDirectory = detailVm::resetInstallDirectory,
                    onStartDownload = {
                        if (detailVm.enqueueDownload()) {
                            selectedTab = MainTab.DOWNLOADS
                            navController.popBackStack()
                        }
                    },
                    onOpenDownloads = {
                        selectedTab = MainTab.DOWNLOADS
                        navController.popBackStack()
                    },
                    onVerifyInstallation = { copy -> detailVm.verifyInstallation(copy) },
                    onDeleteInstallation = detailVm::deleteInstallation,
                    onCancelDeletion = detailVm::cancelActiveDeletion,
                    onResumeDeletion = detailVm::resumeInterruptedDeletion,
                    onRestoreInterruptedDeletion = { deletionId ->
                        if (detailVm.restoreInterruptedDeletion(deletionId)) {
                            selectedTab = MainTab.DOWNLOADS
                            navController.popBackStack()
                        }
                    },
                    onPauseActive = detailVm::pauseActiveTransfer,
                    onResumePaused = { recordId ->
                        if (detailVm.resumePausedTransfer(recordId)) {
                            selectedTab = MainTab.DOWNLOADS
                            navController.popBackStack()
                        }
                    },
                    onRetryFailed = { recordId ->
                        if (detailVm.retryFailedTransfer(recordId)) {
                            selectedTab = MainTab.DOWNLOADS
                            navController.popBackStack()
                        }
                    },
                    onRemoveQueued = detailVm::removeQueuedTransfer,
                    onBindSaveTreeUri = detailVm::bindSaveTreeUri,
                    onResetSaveFolder = detailVm::resetSaveFolderToDefault,
                    onPullCloudSaves = detailVm::pullAllCloudSaves,
                    onPullSingleCloudSave = detailVm::pullSingleCloudSave,
                    onRequestPushReview = detailVm::requestPushReview,
                    onConfirmPush = detailVm::confirmPushSaves,
                    onDismissPush = detailVm::dismissPushReview,
                    onDeleteLocalSaves = detailVm::deleteLocalSaves,
                    onRestoreSnapshot = detailVm::restoreSnapshot,
                    onDeleteSnapshot = detailVm::deleteSnapshot,
                    onRefreshCloud = detailVm::refreshCloud,
                    onDismissMessage = detailVm::dismissMessage,
                    onDarkStatusBarOverride = onDarkStatusBarOverride,
                    onArtworkMissing = { missingAppId ->
                        container.libraryRepository.requestMissingArtworkResolution(missingAppId)
                    },
                )
            }
        }
    }
}
