package com.steamdepot.android.ui.navigation

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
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
    const val LIBRARY = "library"
    const val DOWNLOADS = "downloads"
    const val SETTINGS = "settings"
    const val DETAIL = "detail/{appId}"

    fun detail(appId: Int): String = "detail/$appId"
}

private data class TopLevelTab(
    val route: String,
    val label: String,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
)

private val TOP_LEVEL_TABS =
    listOf(
        TopLevelTab(Routes.LIBRARY, "Library", Icons.Rounded.GridView, Icons.Outlined.GridView),
        TopLevelTab(Routes.DOWNLOADS, "Downloads", Icons.Rounded.Download, Icons.Outlined.Download),
        TopLevelTab(Routes.SETTINGS, "Settings", Icons.Rounded.Settings, Icons.Outlined.Settings),
    )

@Composable
fun SteamDepotRoot(container: AppContainer) {
    val colors = MaterialTheme.colorScheme
    val navController = rememberNavController()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val authState by container.authManager.authState.collectAsStateWithLifecycle()
    val connectionState by container.steamClientManager.connectionState.collectAsStateWithLifecycle()
    val games by container.libraryRepository.games.collectAsStateWithLifecycle()
    val isRefreshingLibrary by container.libraryRepository.isRefreshing.collectAsStateWithLifecycle()
    val librarySyncProgress by container.libraryRepository.syncProgress.collectAsStateWithLifecycle()
    val downloadState by container.downloadCoordinator.state.collectAsStateWithLifecycle()
    val activeSpeedHistory by container.downloadCoordinator.activeSpeedHistory.collectAsStateWithLifecycle()
    val storageSettings by container.storageManager.settings.collectAsStateWithLifecycle(initialValue = StorageSettings())

    var hasAllFilesAccess by remember { mutableStateOf(container.storageManager.hasAllFilesAccess()) }
    var resumeTrigger by rememberSaveable { mutableIntStateOf(0) }
    var cacheBytes by remember { mutableLongStateOf(0L) }
    var storageStats by remember { mutableStateOf<StorageVolumeStats?>(null) }

    // Synchronous frame-1 start destination — eliminates cold-start blank screen completely
    val initialDestination =
        remember {
            if (container.sessionStore.hasSavedSessionSync()) Routes.LIBRARY else Routes.SIGN_IN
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
                navController.navigate(Routes.LIBRARY) {
                    popUpTo(Routes.SIGN_IN) { inclusive = true }
                }
            }
        }
    }

    LaunchedEffect(authState) {
        if (authState is AuthState.LoggedIn) {
            val currentRoute = navController.currentBackStackEntry?.destination?.route
            if (currentRoute == Routes.SIGN_IN) {
                navController.navigate(Routes.LIBRARY) {
                    popUpTo(Routes.SIGN_IN) { inclusive = true }
                }
            }
            if (games.isEmpty()) {
                container.libraryRepository.refreshOwnedGames()
            }
        }
    }

    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = navBackStackEntry?.destination?.route
    val showBottomBar = currentRoute in setOf(Routes.LIBRARY, Routes.DOWNLOADS, Routes.SETTINGS)

    val defaultDownloadRoot = remember { container.storageManager.defaultPublicBaseDir().absolutePath }
    val externalStorageRoot = remember { container.storageManager.externalStorageRoot().absolutePath }
    val suggestedDownloadRoots = remember { container.storageManager.suggestedDownloadRoots() }
    val resolvedDownloadRoot =
        remember(storageSettings.customRootPath, hasAllFilesAccess, resumeTrigger) {
            container.storageManager.resolveDownloadBaseDir(storageSettings.customRootPath).absolutePath
        }

    LaunchedEffect(resolvedDownloadRoot, currentRoute, resumeTrigger) {
        if (currentRoute == Routes.DOWNLOADS || currentRoute == Routes.SETTINGS) {
            storageStats =
                withContext(Dispatchers.IO) {
                    container.storageManager.readStorageStats(resolvedDownloadRoot)
                }
        }
        if (currentRoute == Routes.SETTINGS) {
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

    val navigateToTopLevel: (String) -> Unit = { target ->
        if (target != currentRoute) {
            navController.navigate(target) {
                popUpTo(Routes.LIBRARY) { saveState = true }
                launchSingleTop = true
                restoreState = true
            }
        }
    }

    Scaffold(
        containerColor = colors.surface,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        modifier = Modifier.fillMaxSize(),
        bottomBar = {
            if (showBottomBar) {
                Column(modifier = Modifier.fillMaxWidth().background(colors.surface)) {
                    val activeDownload = downloadState.active
                    AnimatedVisibility(
                        visible = activeDownload != null && currentRoute != Routes.DOWNLOADS,
                        enter = expandVertically() + fadeIn(),
                        exit = shrinkVertically() + fadeOut(),
                    ) {
                        if (activeDownload != null) {
                            MiniActiveTransferBar(
                                record = activeDownload,
                                onOpenDownloads = { navigateToTopLevel(Routes.DOWNLOADS) },
                                onPause = { container.downloadCoordinator.pauseActive() },
                            )
                        }
                    }

                    HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.65f))
                    NavigationBar(
                        containerColor = colors.surfaceContainer,
                        tonalElevation = 0.dp,
                    ) {
                        TOP_LEVEL_TABS.forEach { tab ->
                            val selected = currentRoute == tab.route
                            val badgeCount = if (tab.route == Routes.DOWNLOADS) downloadState.badgeCount else 0
                            NavigationBarItem(
                                selected = selected,
                                onClick = { navigateToTopLevel(tab.route) },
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
            }
        },
    ) { innerPadding ->
        Box(
            modifier =
                Modifier
                    .fillMaxSize()
                    .padding(bottom = innerPadding.calculateBottomPadding()),
        ) {
            NavHost(
                navController = navController,
                startDestination = initialDestination,
                enterTransition = { fadeIn(animationSpec = tween(180)) },
                exitTransition = { fadeOut(animationSpec = tween(160)) },
            ) {
                composable(Routes.SIGN_IN) {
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
                            navController.navigate(Routes.LIBRARY) {
                                popUpTo(Routes.SIGN_IN) { inclusive = true }
                            }
                        },
                    )
                }

                composable(Routes.LIBRARY) {
                    Box(modifier = Modifier.fillMaxSize().statusBarsPadding()) {
                        LibraryScreen(
                            games = games,
                            accountUsername = (authState as? AuthState.LoggedIn)?.username,
                            connectionState = connectionState,
                            isRefreshing = isRefreshingLibrary,
                            syncProgress = librarySyncProgress,
                            downloadState = downloadState,
                            viewMode = storageSettings.libraryViewMode,
                            onChangeViewMode = { mode ->
                                scope.launch { container.storageManager.setLibraryViewMode(mode) }
                            },
                            onRefresh = {
                                scope.launch { container.libraryRepository.refreshOwnedGames() }
                            },
                            onOpenGame = { appId ->
                                navController.navigate(Routes.detail(appId))
                            },
                            onOpenSignIn = {
                                navController.navigate(Routes.SIGN_IN)
                            },
                        )
                    }
                }

                composable(
                    route = Routes.DETAIL,
                    arguments = listOf(navArgument("appId") { type = NavType.IntType }),
                    enterTransition = {
                        slideInHorizontally(animationSpec = tween(220)) { it / 6 } + fadeIn(tween(200))
                    },
                    exitTransition = { fadeOut(tween(150)) },
                    popEnterTransition = { fadeIn(tween(180)) },
                    popExitTransition = {
                        slideOutHorizontally(animationSpec = tween(200)) { it / 6 } + fadeOut(tween(180))
                    },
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
                    GameDetailScreen(
                        state = detailState,
                        hasAllFilesAccess = hasAllFilesAccess,
                        defaultDownloadRootPath = resolvedDownloadRoot,
                        externalStorageRootPath = externalStorageRoot,
                        listSubdirectories = container.storageManager::listSubdirectories,
                        onRequestAllFilesAccess = openAllFilesSettings,
                        onBack = { navController.popBackStack() },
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
                                navigateToTopLevel(Routes.DOWNLOADS)
                            }
                        },
                        onBindSaveTreeUri = detailVm::bindSaveTreeUri,
                        onResetSaveFolder = detailVm::resetSaveFolderToDefault,
                        onPullCloudSaves = detailVm::pullAllCloudSaves,
                        onRequestPushReview = detailVm::requestPushReview,
                        onConfirmPush = detailVm::confirmPushSaves,
                        onDismissPush = detailVm::dismissPushReview,
                        onDeleteLocalSaves = detailVm::deleteLocalSaves,
                        onRestoreSnapshot = detailVm::restoreSnapshot,
                        onDeleteSnapshot = detailVm::deleteSnapshot,
                        onRefreshCloud = detailVm::refreshCloud,
                        onDismissMessage = detailVm::dismissMessage,
                    )
                }

                composable(Routes.DOWNLOADS) {
                    Box(modifier = Modifier.fillMaxSize().statusBarsPadding()) {
                        DownloadsScreen(
                            queueState = downloadState,
                            activeSpeedHistory = activeSpeedHistory,
                            storageRootPath = resolvedDownloadRoot,
                            storageStats = storageStats,
                            hasAllFilesAccess = hasAllFilesAccess,
                            onOpenGame = { appId -> navController.navigate(Routes.detail(appId)) },
                            onRequestAllFilesAccess = openAllFilesSettings,
                            onPauseActive = { container.downloadCoordinator.pauseActive() },
                            onResumePaused = { container.downloadCoordinator.resumePaused(it) },
                            onStartQueuedNow = { container.downloadCoordinator.startQueuedNow(it) },
                            onCancelActive = { deleteFiles -> container.downloadCoordinator.cancelActive(deleteFiles) },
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
                                if (deleteFiles) {
                                    scope.launch { container.libraryRepository.refreshLocalStatusBadges() }
                                }
                            },
                        )
                    }
                }

                composable(Routes.SETTINGS) {
                    Box(modifier = Modifier.fillMaxSize().statusBarsPadding()) {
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
                        )
                    }
                }
            }
        }
    }
}
