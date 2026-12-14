package com.steamdepot.android.ui.navigation

import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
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
import com.steamdepot.android.AppContainer
import com.steamdepot.android.steam.AuthState
import com.steamdepot.android.storage.StorageSettings
import com.steamdepot.android.ui.detail.GameDetailScreen
import com.steamdepot.android.ui.detail.GameDetailViewModel
import com.steamdepot.android.ui.downloads.DownloadsScreen
import com.steamdepot.android.ui.library.LibraryScreen
import com.steamdepot.android.ui.settings.SettingsScreen
import com.steamdepot.android.ui.signin.SignInScreen
import com.steamdepot.android.ui.theme.LocalMaritimePalette
import kotlinx.coroutines.launch

private object Routes {
    const val SIGN_IN = "signin"
    const val LIBRARY = "library"
    const val DOWNLOADS = "downloads"
    const val SETTINGS = "settings"
    const val DETAIL = "detail/{appId}"

    fun detail(appId: Int): String = "detail/$appId"
}

@Composable
fun SteamDepotRoot(container: AppContainer) {
    val palette = LocalMaritimePalette.current
    val navController = rememberNavController()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val authState by container.authManager.authState.collectAsStateWithLifecycle()
    val connectionState by container.steamClientManager.connectionState.collectAsStateWithLifecycle()
    val games by container.libraryRepository.games.collectAsStateWithLifecycle()
    val isRefreshingLibrary by container.libraryRepository.isRefreshing.collectAsStateWithLifecycle()
    val librarySyncProgress by container.libraryRepository.syncProgress.collectAsStateWithLifecycle()
    val downloadState by container.downloadCoordinator.state.collectAsStateWithLifecycle()
    val storageSettings by container.storageManager.settings.collectAsStateWithLifecycle(initialValue = StorageSettings())

    var hasAllFilesAccess by remember { mutableStateOf(container.storageManager.hasAllFilesAccess()) }
    var resumeTrigger by rememberSaveable { mutableIntStateOf(0) }
    var startDestination by remember { mutableStateOf<String?>(null) }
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

    LaunchedEffect(Unit) {
        val hasSession =
            if (container.sessionStore.hasSavedSessionSync()) {
                true
            } else {
                container.sessionStore.resolveHasSavedSession()
            }
        if (hasSession) {
            container.authManager.resumeSavedSession(silent = true)
        }
        container.libraryRepository.loadCachedLibrary()
        startDestination = if (hasSession) Routes.LIBRARY else Routes.SIGN_IN
    }

    val resolvedStartDestination = startDestination
    if (resolvedStartDestination == null) {
        Box(modifier = Modifier.fillMaxSize().background(palette.bg))
        return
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

    val openAllFilesSettings: () -> Unit = {
        runCatching {
            context.startActivity(container.storageManager.buildAllFilesAccessIntent())
        }
    }

    Scaffold(
        containerColor = palette.bg,
        modifier = Modifier.fillMaxSize().statusBarsPadding(),
        bottomBar = {
            if (showBottomBar) {
                MaritimeBottomBar(
                    currentRoute = currentRoute,
                    activeDownloadsCount = downloadState.badgeCount,
                    onSelect = { target ->
                        if (target != currentRoute) {
                            navController.navigate(target) {
                                popUpTo(Routes.LIBRARY) { saveState = true }
                                launchSingleTop = true
                                restoreState = true
                            }
                        }
                    },
                )
            }
        },
    ) { innerPadding ->
        Box(modifier = Modifier.fillMaxSize().padding(innerPadding)) {
            NavHost(
                navController = navController,
                startDestination = resolvedStartDestination,
            ) {
                composable(Routes.SIGN_IN) {
                    SignInScreen(
                        authState = authState,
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
                    LibraryScreen(
                        games = games,
                        connectionState = connectionState,
                        isRefreshing = isRefreshingLibrary,
                        syncProgress = librarySyncProgress,
                        downloadState = downloadState,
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
                    GameDetailScreen(
                        state = detailState,
                        hasAllFilesAccess = hasAllFilesAccess,
                        defaultDownloadRootPath = resolvedDownloadRoot,
                        externalStorageRootPath = externalStorageRoot,
                        listSubdirectories = container.storageManager::listSubdirectories,
                        onRequestAllFilesAccess = openAllFilesSettings,
                        onBack = { navController.popBackStack() },
                        onSelectOs = detailVm::selectOs,
                        onSelectBranch = detailVm::selectBranch,
                        onBranchPasswordChange = detailVm::setBranchPassword,
                        onToggleDepot = detailVm::toggleDepot,
                        onTogglePinManifest = detailVm::togglePinManifestInputs,
                        onSetPinnedManifest = detailVm::setPinnedManifest,
                        onToggleVerify = detailVm::toggleVerifyChecksums,
                        onChangeInstallDirectory = detailVm::setInstallDirectory,
                        onResetInstallDirectory = detailVm::resetInstallDirectory,
                        onStartDownload = {
                            if (detailVm.enqueueDownload()) {
                                navController.navigate(Routes.DOWNLOADS) {
                                    popUpTo(Routes.LIBRARY) { saveState = true }
                                    launchSingleTop = true
                                }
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
                    DownloadsScreen(
                        queueState = downloadState,
                        storageRootPath = resolvedDownloadRoot,
                        hasAllFilesAccess = hasAllFilesAccess,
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

                composable(Routes.SETTINGS) {
                    SettingsScreen(
                        authState = authState,
                        storageSettings = storageSettings,
                        storageRootPath = resolvedDownloadRoot,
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
                        onResetCdnCache = {
                            container.storageManager.resetCdnProbeCache()
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun MaritimeBottomBar(
    currentRoute: String?,
    activeDownloadsCount: Int,
    onSelect: (String) -> Unit,
) {
    val palette = LocalMaritimePalette.current
    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .background(palette.bg)
                .navigationBarsPadding(),
    ) {
        HorizontalDivider(color = palette.border)
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceAround,
        ) {
            BottomNavItem(
                label = "Library",
                icon = Icons.Rounded.GridView,
                selected = currentRoute == Routes.LIBRARY,
                badgeCount = 0,
                onClick = { onSelect(Routes.LIBRARY) },
                modifier = Modifier.weight(1f),
            )
            BottomNavItem(
                label = "Downloads",
                icon = Icons.Rounded.Download,
                selected = currentRoute == Routes.DOWNLOADS,
                badgeCount = activeDownloadsCount,
                onClick = { onSelect(Routes.DOWNLOADS) },
                modifier = Modifier.weight(1f),
            )
            BottomNavItem(
                label = "Settings",
                icon = Icons.Rounded.Settings,
                selected = currentRoute == Routes.SETTINGS,
                badgeCount = 0,
                onClick = { onSelect(Routes.SETTINGS) },
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun BottomNavItem(
    label: String,
    icon: ImageVector,
    selected: Boolean,
    badgeCount: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalMaritimePalette.current
    val tint = if (selected) MaterialTheme.colorScheme.onBackground else palette.muted
    Column(
        modifier = modifier.clickable(onClick = onClick).padding(vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        BadgedBox(
            badge = {
                if (badgeCount > 0) {
                    Badge(containerColor = palette.secondary) {
                        Text(text = badgeCount.toString(), fontSize = 10.sp)
                    }
                }
            },
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = tint,
                modifier = Modifier.size(22.dp),
            )
        }
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge.copy(fontSize = 11.sp),
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            color = tint,
        )
    }
}
