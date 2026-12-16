package com.steamdepot.android.ui.detail

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.steamdepot.android.AppContainer
import com.steamdepot.android.cloud.CloudDiffCalculator
import com.steamdepot.android.cloud.CloudSyncEntry
import com.steamdepot.android.cloud.CloudUploadCandidate
import com.steamdepot.android.cloud.SaveSnapshot
import com.steamdepot.android.download.AppDownloadRequest
import com.steamdepot.android.download.DeletionRecord
import com.steamdepot.android.download.DeletionStatus
import com.steamdepot.android.download.InstalledGameCopy
import com.steamdepot.android.download.InstalledGameInspector
import com.steamdepot.android.download.TransferRecord
import com.steamdepot.android.download.VerificationProgress
import com.steamdepot.android.library.GameDetails
import com.steamdepot.android.library.GameSummary
import com.steamdepot.android.logging.AppLog
import com.steamdepot.android.steam.ConnectionState
import com.steamdepot.android.storage.SaveFolderBinding
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

data class GameDetailUiState(
    val appId: Int,
    val summary: GameSummary? = null,
    val isLoadingDetails: Boolean = true,
    val isRefreshingDetails: Boolean = false,
    val isConnectingToSteam: Boolean = false,
    val metadataLoadError: String? = null,
    val details: GameDetails? = null,
    val selectedOs: String = "windows",
    val selectedBranch: String = "public",
    val branchPassword: String = "",
    val selectedDepotIds: Set<Int> = emptySet(),
    val pinnedManifests: Map<Int, String> = emptyMap(),
    val showPinManifestInputs: Boolean = false,
    val verifyChecksums: Boolean = true,
    val installDirectory: String = "",
    val defaultInstallDirectory: String = "",
    val hasCustomInstallDirectory: Boolean = false,
    val installedCopies: List<InstalledGameCopy> = emptyList(),
    val activeTransfer: TransferRecord? = null,
    val pausedTransfer: TransferRecord? = null,
    val queuedTransfer: TransferRecord? = null,
    val failedTransfer: TransferRecord? = null,
    val activeDeletion: DeletionRecord? = null,
    val interruptedDeletion: DeletionRecord? = null,
    val activeVerification: VerificationProgress? = null,
    val isLoadingCloud: Boolean = false,
    val cloudEntries: List<CloudSyncEntry> = emptyList(),
    val snapshots: List<SaveSnapshot> = emptyList(),
    val mappedSaveFolderLabel: String = "",
    val autoSnapshotEnabled: Boolean = true,
    val cloudOperationLabel: String? = null,
    val downloadingCloudPaths: Set<String> = emptySet(),
    val pendingPushCandidates: List<CloudUploadCandidate>? = null,
    val statusMessage: String? = null,
    val errorMessage: String? = null,
) {
    val isDeletingFiles: Boolean
        get() = activeDeletion != null
}

class GameDetailViewModel(
    private val appId: Int,
    private val container: AppContainer,
) : ViewModel() {
    companion object {
        private const val TAG = "GameDetailVM"
        private const val STEAM_LOGIN_WAIT_TIMEOUT_MS = 15_000L

        fun factory(
            appId: Int,
            container: AppContainer,
        ): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T = GameDetailViewModel(appId, container) as T
            }
    }

    private val _state =
        MutableStateFlow(
            GameDetailUiState(
                appId = appId,
                summary = container.libraryRepository.getCachedGameSummary(appId),
                details = container.libraryRepository.getCachedGameDetailsInMemory(appId),
                isLoadingDetails = container.libraryRepository.getCachedGameDetailsInMemory(appId) == null,
            ),
        )
    val state: StateFlow<GameDetailUiState> = _state.asStateFlow()

    private var detailsLoadJob: Job? = null
    private var localScanJob: Job? = null

    init {
        viewModelScope.launch {
            container.libraryRepository.games.collect { list ->
                val updated = list.firstOrNull { it.appId == appId } ?: return@collect
                _state.update { current ->
                    if (current.summary == updated) current else current.copy(summary = updated)
                }
            }
        }
        viewModelScope.launch {
            container.steamClientManager.connectionState.collect { connState ->
                val connecting = connState == ConnectionState.CONNECTING || connState == ConnectionState.CONNECTED
                _state.update { current ->
                    if (current.isConnectingToSteam == connecting) current else current.copy(isConnectingToSteam = connecting)
                }
                if (connState == ConnectionState.LOGGED_IN) {
                    val snapshot = _state.value
                    if (snapshot.details == null && detailsLoadJob?.isActive != true) {
                        loadAll(forceRefresh = false)
                    } else if (snapshot.cloudEntries.isEmpty() && !snapshot.isLoadingCloud) {
                        refreshCloud()
                    }
                }
            }
        }
        viewModelScope.launch {
            var lastStructuralKey: String? = null
            container.downloadCoordinator.state.collect { dlState ->
                val active = dlState.active?.takeIf { it.request.appId == appId }
                val paused = dlState.paused.firstOrNull { it.request.appId == appId }
                val queued = dlState.queued.firstOrNull { it.request.appId == appId }
                val failed = dlState.failed.firstOrNull { it.request.appId == appId }
                val activeDeletion =
                    dlState.deletions.firstOrNull {
                        it.request.appId == appId && it.status == DeletionStatus.DELETING
                    }
                val interruptedDeletion =
                    dlState.deletions.firstOrNull {
                        it.request.appId == appId && it.status == DeletionStatus.INTERRUPTED
                    }
                val completedDirs =
                    dlState.completed
                        .filter { it.request.appId == appId }
                        .joinToString(",") { "${it.id}:${it.request.installDirectory}" }
                val structuralKey =
                    listOf(
                        active?.id,
                        active?.status,
                        paused?.id,
                        queued?.id,
                        failed?.id,
                        activeDeletion?.id,
                        activeDeletion?.status,
                        interruptedDeletion?.id,
                        interruptedDeletion?.status,
                        completedDirs,
                    ).joinToString("|")
                val shouldRefreshLocal = structuralKey != lastStructuralKey
                lastStructuralKey = structuralKey
                _state.update { current ->
                    current.copy(
                        activeTransfer = active,
                        pausedTransfer = paused,
                        queuedTransfer = queued,
                        failedTransfer = failed,
                        activeDeletion = activeDeletion,
                        interruptedDeletion = interruptedDeletion,
                    )
                }
                if (shouldRefreshLocal) {
                    refreshLocalInstallState()
                }
            }
        }
        viewModelScope.launch {
            container.downloadCoordinator.activeVerification.collect { progress ->
                val matching = progress?.takeIf { it.appId == appId }
                _state.update { current ->
                    if (current.activeVerification == matching) current else current.copy(activeVerification = matching)
                }
            }
        }
        viewModelScope.launch {
            container.downloadCoordinator.verificationOutcome.collect { outcome ->
                if (outcome != null && outcome.appId == appId) {
                    _state.update { current ->
                        if (outcome.allIntact) {
                            current.copy(statusMessage = outcome.message)
                        } else {
                            current.copy(errorMessage = outcome.message)
                        }
                    }
                    container.downloadCoordinator.clearVerificationOutcome()
                }
            }
        }
        loadAll()
    }

    private fun applyLoadedDetails(
        details: GameDetails,
        defaultDir: String,
        installedCopies: List<InstalledGameCopy>,
        keepExistingSelection: Boolean,
    ) {
        val platforms = details.availablePlatforms
        val currentSnapshot = _state.value
        val activeOrPaused =
            currentSnapshot.activeTransfer
                ?: currentSnapshot.pausedTransfer
                ?: currentSnapshot.queuedTransfer
                ?: currentSnapshot.failedTransfer
        val preferredCopy =
            installedCopies.firstOrNull {
                InstalledGameInspector.normalizePath(it.installDirectory) == InstalledGameInspector.normalizePath(defaultDir)
            } ?: installedCopies.firstOrNull()

        val preferredOs =
            activeOrPaused
                ?.request
                ?.os
                ?.lowercase()
                ?.takeIf { it in platforms }
                ?: preferredCopy?.os?.lowercase()?.takeIf { it in platforms }
        val initialOs =
            when {
                preferredOs != null -> preferredOs
                "windows" in platforms -> "windows"
                platforms.isNotEmpty() -> platforms.first()
                else -> "windows"
            }

        val preferredBranch =
            activeOrPaused?.request?.branch?.takeIf { name -> details.branches.any { it.name == name } }
                ?: preferredCopy?.branch?.takeIf { name -> details.branches.any { it.name == name } }
        val initialBranch =
            preferredBranch
                ?: details.branches.firstOrNull { it.name == "public" }?.name
                ?: details.branches.firstOrNull()?.name
                ?: "public"

        val matchingDepots =
            if (platforms.isEmpty()) {
                emptySet()
            } else {
                details.depots
                    .filter { it.matchesOs(initialOs) }
                    .map { it.depotId }
                    .toSet()
            }

        val preferredInstallDir =
            activeOrPaused?.request?.installDirectory?.takeIf { it.isNotBlank() }
                ?: preferredCopy?.installDirectory?.takeIf { it.isNotBlank() }
                ?: defaultDir

        _state.update { current ->
            val preserveSelection = keepExistingSelection && current.details != null && current.selectedDepotIds.isNotEmpty()
            val resolvedOs = if (preserveSelection && current.selectedOs in platforms) current.selectedOs else initialOs
            val resolvedBranch =
                if (preserveSelection && details.branches.any { it.name == current.selectedBranch }) {
                    current.selectedBranch
                } else {
                    initialBranch
                }
            val resolvedDepots =
                if (preserveSelection && current.selectedOs in platforms) {
                    current.selectedDepotIds
                } else {
                    matchingDepots
                }
            val resolvedInstallDir =
                if (current.hasCustomInstallDirectory) {
                    current.installDirectory
                } else {
                    preferredInstallDir
                }
            val isCustomDir =
                InstalledGameInspector.normalizePath(resolvedInstallDir) !=
                    InstalledGameInspector.normalizePath(defaultDir)

            current.copy(
                isLoadingDetails = false,
                isRefreshingDetails = false,
                isConnectingToSteam = false,
                metadataLoadError = null,
                details = details,
                selectedOs = resolvedOs,
                selectedBranch = resolvedBranch,
                selectedDepotIds = resolvedDepots,
                defaultInstallDirectory = defaultDir,
                installDirectory = resolvedInstallDir,
                hasCustomInstallDirectory = isCustomDir,
                installedCopies = installedCopies,
            )
        }
    }

    fun loadAll(forceRefresh: Boolean = false) {
        detailsLoadJob?.cancel()
        detailsLoadJob =
            viewModelScope.launch {
                val settings = container.storageManager.settings.first()
                val cachedDetails =
                    if (!forceRefresh) {
                        container.libraryRepository.getCachedGameDetails(appId)
                    } else {
                        _state.value.details
                    }
                val cachedSummary = container.libraryRepository.getCachedGameSummary(appId)
                val initialName = cachedDetails?.name ?: cachedSummary?.name ?: _state.value.summary?.name ?: "app_$appId"
                val initialDefaultDir = container.storageManager.defaultGameDir(appId, initialName).absolutePath
                val initialCurrentDir =
                    if (_state.value.hasCustomInstallDirectory) _state.value.installDirectory else initialDefaultDir
                val initialCopies =
                    inspectCopiesOnIo(
                        defaultDir = initialDefaultDir,
                        currentDir = initialCurrentDir,
                        details = cachedDetails,
                    )

                _state.update { current ->
                    current.copy(
                        summary = cachedSummary ?: current.summary,
                        verifyChecksums = settings.verifyAfterDownload,
                        autoSnapshotEnabled = settings.autoSnapshotBeforeSync,
                        defaultInstallDirectory = initialDefaultDir,
                        installDirectory = if (current.hasCustomInstallDirectory) current.installDirectory else initialDefaultDir,
                        installedCopies = initialCopies,
                        metadataLoadError = null,
                        errorMessage = null,
                    )
                }

                if (cachedDetails != null) {
                    applyLoadedDetails(
                        details = cachedDetails,
                        defaultDir = initialDefaultDir,
                        installedCopies = initialCopies,
                        keepExistingSelection = _state.value.details != null && !forceRefresh,
                    )
                }

                val needsNetworkFetch = forceRefresh || cachedDetails == null
                if (!needsNetworkFetch) return@launch

                if (!container.steamClientManager.isLoggedIn) {
                    val hasSavedSession =
                        container.sessionStore.hasSavedSessionSync() || container.sessionStore.resolveHasSavedSession()
                    if (!hasSavedSession) {
                        _state.update { current ->
                            current.copy(
                                isLoadingDetails = false,
                                isRefreshingDetails = false,
                                isConnectingToSteam = false,
                                metadataLoadError =
                                    if (current.details == null) {
                                        "Sign in to Steam to load platforms, branches, and depots."
                                    } else {
                                        null
                                    },
                            )
                        }
                        return@launch
                    }

                    _state.update { current ->
                        current.copy(
                            isLoadingDetails = current.details == null,
                            isRefreshingDetails = current.details != null,
                            isConnectingToSteam = true,
                            metadataLoadError = null,
                        )
                    }
                    container.authManager.resumeSavedSession(silent = true)
                    val loggedIn =
                        withTimeoutOrNull(STEAM_LOGIN_WAIT_TIMEOUT_MS) {
                            container.steamClientManager.connectionState.first { it == ConnectionState.LOGGED_IN }
                        } != null
                    if (!loggedIn) {
                        _state.update { current ->
                            current.copy(
                                isLoadingDetails = false,
                                isRefreshingDetails = false,
                                isConnectingToSteam = false,
                                metadataLoadError =
                                    if (current.details == null) {
                                        "Could not connect to Steam to load depot metadata. Check your network and retry."
                                    } else {
                                        null
                                    },
                                errorMessage =
                                    if (forceRefresh) {
                                        "Could not reconnect to Steam to refresh metadata."
                                    } else {
                                        null
                                    },
                            )
                        }
                        return@launch
                    }
                }

                _state.update {
                    it.copy(
                        isLoadingDetails = it.details == null,
                        isRefreshingDetails = it.details != null,
                        isConnectingToSteam = false,
                        metadataLoadError = null,
                    )
                }
                runCatching {
                    container.libraryRepository.fetchGameDetails(appId, forceRefresh)
                }.onSuccess { details ->
                    val defaultDir = container.storageManager.defaultGameDir(appId, details.name).absolutePath
                    val currentDir =
                        if (_state.value.hasCustomInstallDirectory) _state.value.installDirectory else defaultDir
                    val refreshedCopies =
                        inspectCopiesOnIo(
                            defaultDir = defaultDir,
                            currentDir = currentDir,
                            details = details,
                        )
                    applyLoadedDetails(
                        details = details,
                        defaultDir = defaultDir,
                        installedCopies = refreshedCopies,
                        keepExistingSelection = cachedDetails != null,
                    )
                }.onFailure { error ->
                    AppLog.w(TAG, "Failed to load PICS details for AppID $appId", error)
                    val fallbackName = _state.value.summary?.name ?: "app_$appId"
                    val fallbackDir = container.storageManager.defaultGameDir(appId, fallbackName).absolutePath
                    val errorMsg = error.message ?: "Could not load Steam metadata for AppID $appId."
                    _state.update { current ->
                        current.copy(
                            isLoadingDetails = false,
                            isRefreshingDetails = false,
                            isConnectingToSteam = false,
                            defaultInstallDirectory = current.defaultInstallDirectory.ifBlank { fallbackDir },
                            installDirectory =
                                if (current.hasCustomInstallDirectory) {
                                    current.installDirectory
                                } else {
                                    current.defaultInstallDirectory.ifBlank { fallbackDir }
                                },
                            metadataLoadError = if (current.details == null) errorMsg else null,
                            errorMessage = if (current.details != null) errorMsg else null,
                        )
                    }
                }
            }
        refreshCloud()
    }

    fun refreshLocalInstallState() {
        localScanJob?.cancel()
        localScanJob =
            viewModelScope.launch {
                val current = _state.value
                val gameName = current.details?.name ?: current.summary?.name ?: "app_$appId"
                val defaultDir =
                    current.defaultInstallDirectory.ifBlank {
                        container.storageManager.defaultGameDir(appId, gameName).absolutePath
                    }
                val currentDir = current.installDirectory.ifBlank { defaultDir }
                val copies =
                    inspectCopiesOnIo(
                        defaultDir = defaultDir,
                        currentDir = currentDir,
                        details = current.details,
                    )
                _state.update { latest ->
                    if (latest.installedCopies == copies) latest else latest.copy(installedCopies = copies)
                }
            }
    }

    private suspend fun inspectCopiesOnIo(
        defaultDir: String,
        currentDir: String,
        details: GameDetails?,
    ): List<InstalledGameCopy> =
        withContext(Dispatchers.IO) {
            val dlState = container.downloadCoordinator.state.value
            val inProgressDirs =
                buildSet {
                    dlState.active?.takeIf { it.request.appId == appId }?.let { add(it.request.installDirectory) }
                    dlState.paused.filter { it.request.appId == appId }.forEach { add(it.request.installDirectory) }
                    dlState.queued.filter { it.request.appId == appId }.forEach { add(it.request.installDirectory) }
                    dlState.failed.filter { it.request.appId == appId }.forEach { add(it.request.installDirectory) }
                    dlState.deletions.filter { it.request.appId == appId }.forEach { add(it.request.installDirectory) }
                }
            InstalledGameInspector.inspectGameInstallations(
                appId = appId,
                defaultInstallDirectory = defaultDir,
                currentInstallDirectory = currentDir,
                completedRecords = dlState.completed,
                inProgressDirectories = inProgressDirs,
                details = details,
            )
        }

    fun refreshInstallPathFromSettings() {
        viewModelScope.launch {
            val current = _state.value
            val gameName = current.details?.name ?: current.summary?.name ?: "app_$appId"
            val defaultDir = container.storageManager.defaultGameDir(appId, gameName).absolutePath
            _state.update {
                it.copy(
                    defaultInstallDirectory = defaultDir,
                    installDirectory = if (it.hasCustomInstallDirectory) it.installDirectory else defaultDir,
                )
            }
            refreshLocalInstallState()
        }
    }

    fun setInstallDirectory(path: String) {
        val cleaned = path.trim()
        if (cleaned.isBlank()) return
        _state.update {
            it.copy(
                installDirectory = cleaned,
                hasCustomInstallDirectory =
                    InstalledGameInspector.normalizePath(cleaned) !=
                        InstalledGameInspector.normalizePath(it.defaultInstallDirectory),
            )
        }
        refreshLocalInstallState()
    }

    fun resetInstallDirectory() {
        _state.update {
            it.copy(
                installDirectory = it.defaultInstallDirectory,
                hasCustomInstallDirectory = false,
            )
        }
        refreshLocalInstallState()
    }

    fun refreshCloud() {
        viewModelScope.launch {
            _state.update { it.copy(isLoadingCloud = true, errorMessage = null) }
            runCatching {
                container.cloudRepository.inspectAppCloud(appId)
            }.onSuccess { inspect ->
                _state.update {
                    it.copy(
                        isLoadingCloud = false,
                        cloudEntries = inspect.entries,
                        snapshots = inspect.snapshots,
                        mappedSaveFolderLabel = inspect.localTargetLabel,
                    )
                }
            }.onFailure { error ->
                AppLog.w(TAG, "Failed to inspect Steam Cloud for AppID $appId", error)
                _state.update {
                    it.copy(
                        isLoadingCloud = false,
                        errorMessage = error.message ?: "Failed to inspect Steam Cloud saves.",
                    )
                }
            }
        }
    }

    fun selectOs(os: String) {
        val current = _state.value
        val details = current.details
        val available = details?.availablePlatforms.orEmpty()
        if (available.isNotEmpty() && os !in available) {
            return
        }
        val matching =
            details
                ?.depots
                ?.filter { it.matchesOs(os) }
                ?.map { it.depotId }
                ?.toSet()
                ?: emptySet()

        // If an installed copy already exists for this OS, jump directly to its folder;
        // otherwise if the current folder was a sibling or another installed copy's folder, fall back to defaultDir.
        val matchingCopy = current.installedCopies.firstOrNull { it.os.equals(os, ignoreCase = true) }
        val currentNorm = InstalledGameInspector.normalizePath(current.installDirectory)
        val defaultNorm = InstalledGameInspector.normalizePath(current.defaultInstallDirectory)
        val knownPlatformSiblings =
            GameDetails.CANONICAL_PLATFORMS
                .map { platform ->
                    InstalledGameInspector.normalizePath(
                        InstalledGameInspector.buildPlatformSiblingPath(current.defaultInstallDirectory, platform),
                    )
                }.toSet()
        val isManagedDir =
            currentNorm == defaultNorm ||
                currentNorm in knownPlatformSiblings ||
                current.installedCopies.any { InstalledGameInspector.normalizePath(it.installDirectory) == currentNorm }

        val nextInstallDir =
            when {
                matchingCopy != null -> matchingCopy.installDirectory
                isManagedDir && current.defaultInstallDirectory.isNotBlank() -> current.defaultInstallDirectory
                else -> current.installDirectory
            }
        val nextHasCustom =
            InstalledGameInspector.normalizePath(nextInstallDir) != defaultNorm

        _state.update {
            it.copy(
                selectedOs = os,
                selectedDepotIds = matching,
                installDirectory = nextInstallDir,
                hasCustomInstallDirectory = nextHasCustom,
            )
        }
    }

    fun selectBranch(branch: String) {
        _state.update { it.copy(selectedBranch = branch) }
    }

    fun setBranchPassword(password: String) {
        _state.update { it.copy(branchPassword = password) }
    }

    fun toggleDepot(depotId: Int) {
        _state.update { current ->
            val updated =
                if (depotId in current.selectedDepotIds) {
                    current.selectedDepotIds - depotId
                } else {
                    current.selectedDepotIds + depotId
                }
            current.copy(selectedDepotIds = updated)
        }
    }

    fun selectAllMatchingDepots() {
        val current = _state.value
        val matching =
            current.details
                ?.depots
                ?.filter { it.matchesOs(current.selectedOs) }
                ?.map { it.depotId }
                ?.toSet()
                .orEmpty()
        _state.update { it.copy(selectedDepotIds = matching) }
    }

    fun clearSelectedDepots() {
        _state.update { it.copy(selectedDepotIds = emptySet()) }
    }

    fun togglePinManifestInputs() {
        _state.update { it.copy(showPinManifestInputs = !it.showPinManifestInputs) }
    }

    fun setPinnedManifest(
        depotId: Int,
        manifestText: String,
    ) {
        val digitsOnly = manifestText.filter { it.isDigit() }
        _state.update { current ->
            val updated = current.pinnedManifests.toMutableMap()
            if (digitsOnly.isEmpty()) {
                updated.remove(depotId)
            } else {
                updated[depotId] = digitsOnly
            }
            current.copy(pinnedManifests = updated)
        }
    }

    fun toggleVerifyChecksums(enabled: Boolean) {
        _state.update { it.copy(verifyChecksums = enabled) }
    }

    fun enqueueDownload(): Boolean {
        if (!container.storageManager.hasAllFilesAccess()) {
            return false
        }
        val current = _state.value
        val details = current.details
        if (details == null) {
            _state.update {
                it.copy(errorMessage = "Load Steam metadata before starting a download.")
            }
            return false
        }
        if (details.availablePlatforms.isNotEmpty() && current.selectedOs !in details.availablePlatforms) {
            _state.update {
                it.copy(errorMessage = "${details.name} does not support ${current.selectedOs}.")
            }
            return false
        }
        if (current.selectedDepotIds.isEmpty()) {
            _state.update {
                it.copy(errorMessage = "Select at least one depot to download.")
            }
            return false
        }
        val gameName = details.name.ifBlank { current.summary?.name ?: "App $appId" }
        val orderedDepots = current.selectedDepotIds.sorted()
        val pinnedList = mutableListOf<Long>()
        val depotsWithPins = mutableListOf<Int>()

        if (current.pinnedManifests.isNotEmpty()) {
            for (depotId in orderedDepots) {
                val pinned = current.pinnedManifests[depotId]?.toLongOrNull()
                if (pinned != null) {
                    depotsWithPins += depotId
                    pinnedList += pinned
                }
            }
        }

        val finalDepots = if (pinnedList.isNotEmpty()) depotsWithPins else orderedDepots
        val request =
            AppDownloadRequest(
                appId = appId,
                gameName = gameName,
                installDirectory = current.installDirectory,
                os = current.selectedOs,
                branch = current.selectedBranch,
                branchPassword = current.branchPassword.takeIf { it.isNotBlank() },
                depotIds = finalDepots,
                manifestIds = pinnedList,
                verify = current.verifyChecksums,
            )
        container.downloadCoordinator.enqueue(request)
        _state.update {
            it.copy(statusMessage = "Queued $gameName (${current.selectedOs} / ${current.selectedBranch}) for download.")
        }
        return true
    }

    fun verifyInstallation(copy: InstalledGameCopy): Boolean {
        if (!container.storageManager.hasAllFilesAccess()) {
            return false
        }
        val current = _state.value
        val gameName = current.details?.name ?: current.summary?.name ?: "App $appId"
        val resolvedOs = copy.os ?: current.selectedOs
        val resolvedBranch = copy.branch ?: current.selectedBranch
        val depotIds =
            copy.installedDepotIds
                .sorted()
                .ifEmpty {
                    current.details
                        ?.depots
                        ?.filter { it.matchesOs(resolvedOs) }
                        ?.map { it.depotId }
                        ?.sorted()
                        .orEmpty()
                }
        val request =
            AppDownloadRequest(
                appId = appId,
                gameName = gameName,
                installDirectory = copy.installDirectory,
                os = resolvedOs,
                branch = resolvedBranch,
                branchPassword = current.branchPassword.takeIf { it.isNotBlank() },
                depotIds = depotIds,
                verify = true,
            )
        val recordId =
            copy.completedRecordId
                ?: "install:$appId:${InstalledGameInspector.normalizePath(copy.installDirectory)}"
        val started = container.downloadCoordinator.verifyInstallation(request, recordId)
        if (!started) {
            _state.update { it.copy(statusMessage = "Another file verification is already in progress.") }
        }
        return started
    }

    fun deleteInstallation(installDirectory: String) {
        if (installDirectory.isBlank()) return
        val current = _state.value
        val gameName = current.details?.name ?: current.summary?.name ?: "App $appId"
        val normTarget = InstalledGameInspector.normalizePath(installDirectory)
        val matchingCopy =
            current.installedCopies.firstOrNull {
                InstalledGameInspector.normalizePath(it.installDirectory) == normTarget
            }
        val resolvedOs = matchingCopy?.os ?: current.selectedOs
        val resolvedBranch = matchingCopy?.branch ?: current.selectedBranch
        val resolvedDepots =
            matchingCopy
                ?.installedDepotIds
                ?.sorted()
                ?.ifEmpty { current.selectedDepotIds.sorted() }
                ?: current.selectedDepotIds.sorted()
        val fallbackRequest =
            AppDownloadRequest(
                appId = appId,
                gameName = gameName,
                installDirectory = installDirectory,
                os = resolvedOs,
                branch = resolvedBranch,
                branchPassword = current.branchPassword.takeIf { it.isNotBlank() },
                depotIds = resolvedDepots,
                verify = true,
            )
        container.downloadCoordinator.deleteInstallation(
            appId = appId,
            installDirectory = installDirectory,
            fallbackRequest = fallbackRequest,
        )
        _state.update { it.copy(errorMessage = null, statusMessage = "Deleting $gameName files...") }
    }

    fun cancelActiveDeletion(deletionId: String) {
        container.downloadCoordinator.cancelDeletion(deletionId)
    }

    fun resumeInterruptedDeletion(deletionId: String) {
        container.downloadCoordinator.resumeDeletion(deletionId)
    }

    fun restoreInterruptedDeletion(deletionId: String): Boolean {
        if (!container.storageManager.hasAllFilesAccess()) return false
        return container.downloadCoordinator.restoreFromInterruptedDeletion(deletionId) != null
    }

    fun pauseActiveTransfer() {
        container.downloadCoordinator.pauseActive()
    }

    fun resumePausedTransfer(recordId: String): Boolean {
        if (!container.storageManager.hasAllFilesAccess()) return false
        return container.downloadCoordinator.resumePaused(recordId) != null
    }

    fun retryFailedTransfer(recordId: String): Boolean {
        if (!container.storageManager.hasAllFilesAccess()) return false
        return container.downloadCoordinator.retryFailed(recordId) != null
    }

    fun removeQueuedTransfer(recordId: String) {
        container.downloadCoordinator.removeQueued(recordId)
        _state.update { it.copy(statusMessage = "Removed from download queue.") }
    }

    fun bindSaveTreeUri(treeUri: Uri) {
        viewModelScope.launch {
            val label = container.storageManager.persistSafTreePermission(treeUri)
            container.storageManager.setSaveBinding(
                SaveFolderBinding(
                    appId = appId,
                    treeUri = treeUri.toString(),
                    displayLabel = "SAF: $label",
                ),
            )
            refreshCloud()
            _state.update { it.copy(statusMessage = "Mapped local save folder to SAF: $label") }
        }
    }

    fun resetSaveFolderToDefault() {
        viewModelScope.launch {
            container.storageManager.clearSaveBinding(appId)
            refreshCloud()
            _state.update { it.copy(statusMessage = "Reset local save folder to default SteamDepot path.") }
        }
    }

    fun pullAllCloudSaves() {
        val filesToPull = CloudDiffCalculator.buildPullPlan(_state.value.cloudEntries)
        if (filesToPull.isEmpty()) {
            _state.update { it.copy(statusMessage = "All Steam Cloud saves are already up to date.") }
            return
        }
        val targetPaths = filesToPull.map { it.normalizedRelativePath }.toSet()
        viewModelScope.launch {
            _state.update {
                it.copy(
                    cloudOperationLabel = "Pulling ${filesToPull.size} file(s)...",
                    downloadingCloudPaths = targetPaths,
                    errorMessage = null,
                )
            }
            runCatching {
                container.cloudRepository.pullCloudSaves(appId, filesToPull) { done, total, current ->
                    _state.update {
                        val suffix = if (current.isNotBlank()) ": $current" else ""
                        it.copy(cloudOperationLabel = "Pulling $done/$total$suffix")
                    }
                }
            }.onSuccess { result ->
                val snapNote = if (result.snapshot != null) " Backup saved: ${result.snapshot.id}" else ""
                if (result.failedFiles.isEmpty()) {
                    _state.update {
                        it.copy(
                            cloudOperationLabel = null,
                            downloadingCloudPaths = emptySet(),
                            statusMessage = "Pulled ${result.pulledCount} cloud save file(s).$snapNote",
                        )
                    }
                } else {
                    val firstFailure = result.failedFiles.first()
                    val extra =
                        if (result.failedFiles.size > 1) {
                            " (+${result.failedFiles.size - 1} more)"
                        } else {
                            ""
                        }
                    _state.update {
                        it.copy(
                            cloudOperationLabel = null,
                            downloadingCloudPaths = emptySet(),
                            errorMessage =
                                "Pulled ${result.pulledCount}/${result.requestedCount} files; " +
                                    "failed: ${firstFailure.first} (${firstFailure.second})$extra",
                        )
                    }
                }
                refreshCloud()
            }.onFailure { error ->
                AppLog.e(TAG, "Cloud pull failed for AppID $appId", error)
                _state.update {
                    it.copy(
                        cloudOperationLabel = null,
                        downloadingCloudPaths = emptySet(),
                        errorMessage = error.message ?: "Steam Cloud pull failed.",
                    )
                }
                refreshCloud()
            }
        }
    }

    fun pullSingleCloudSave(entry: CloudSyncEntry) {
        val cloudFile = entry.cloudFile ?: return
        if (_state.value.cloudOperationLabel != null || _state.value.downloadingCloudPaths.isNotEmpty()) return
        val relPath = entry.relativePath
        viewModelScope.launch {
            _state.update {
                it.copy(
                    cloudOperationLabel = "Pulling $relPath...",
                    downloadingCloudPaths = setOf(relPath),
                    errorMessage = null,
                )
            }
            runCatching {
                container.cloudRepository.pullCloudSaves(appId, listOf(cloudFile))
            }.onSuccess { result ->
                val snapNote = if (result.snapshot != null) " Backup saved: ${result.snapshot.id}" else ""
                if (result.failedFiles.isEmpty()) {
                    _state.update {
                        it.copy(
                            cloudOperationLabel = null,
                            downloadingCloudPaths = emptySet(),
                            statusMessage = "Downloaded $relPath.$snapNote",
                        )
                    }
                } else {
                    val reason = result.failedFiles.first().second
                    _state.update {
                        it.copy(
                            cloudOperationLabel = null,
                            downloadingCloudPaths = emptySet(),
                            errorMessage = "Failed to download $relPath: $reason",
                        )
                    }
                }
                refreshCloud()
            }.onFailure { error ->
                AppLog.e(TAG, "Single cloud pull failed for $relPath (AppID $appId)", error)
                _state.update {
                    it.copy(
                        cloudOperationLabel = null,
                        downloadingCloudPaths = emptySet(),
                        errorMessage = error.message ?: "Failed to download $relPath.",
                    )
                }
                refreshCloud()
            }
        }
    }

    fun requestPushReview() {
        val plan = CloudDiffCalculator.buildPushPlan(_state.value.cloudEntries)
        if (plan.isEmpty()) {
            _state.update { it.copy(statusMessage = "All local save files are already synced with Steam Cloud.") }
            return
        }
        _state.update { it.copy(pendingPushCandidates = plan) }
    }

    fun dismissPushReview() {
        _state.update { it.copy(pendingPushCandidates = null) }
    }

    fun confirmPushSaves() {
        val candidates = _state.value.pendingPushCandidates ?: return
        _state.update {
            it.copy(
                pendingPushCandidates = null,
                cloudOperationLabel = "Uploading ${candidates.size} file(s)...",
                errorMessage = null,
            )
        }
        viewModelScope.launch {
            runCatching {
                container.cloudRepository.pushLocalSaves(appId, candidates) { done, total, current ->
                    _state.update {
                        it.copy(cloudOperationLabel = "Uploading $done/$total: $current")
                    }
                }
            }.onSuccess { snapshot ->
                val snapNote = if (snapshot != null) " Backup saved: ${snapshot.id}" else ""
                _state.update {
                    it.copy(
                        cloudOperationLabel = null,
                        statusMessage = "Uploaded ${candidates.size} save file(s) to Steam Cloud.$snapNote",
                    )
                }
                refreshCloud()
            }.onFailure { error ->
                AppLog.e(TAG, "Cloud push failed for AppID $appId", error)
                _state.update {
                    it.copy(
                        cloudOperationLabel = null,
                        errorMessage = error.message ?: "Steam Cloud upload failed.",
                    )
                }
            }
        }
    }

    fun restoreSnapshot(snapshot: SaveSnapshot) {
        viewModelScope.launch {
            _state.update { it.copy(cloudOperationLabel = "Restoring ${snapshot.id}...", errorMessage = null) }
            runCatching {
                container.cloudRepository.restoreSnapshot(appId, snapshot)
            }.onSuccess { count ->
                _state.update {
                    it.copy(
                        cloudOperationLabel = null,
                        statusMessage = "Restored $count file(s) from ${snapshot.id}.",
                    )
                }
                refreshCloud()
            }.onFailure { error ->
                _state.update {
                    it.copy(
                        cloudOperationLabel = null,
                        errorMessage = error.message ?: "Failed to restore snapshot.",
                    )
                }
            }
        }
    }

    fun deleteSnapshot(snapshot: SaveSnapshot) {
        viewModelScope.launch {
            container.backupManager.deleteSnapshot(snapshot)
            refreshCloud()
        }
    }

    fun deleteLocalSaves(
        relativePaths: List<String>,
        createBackup: Boolean,
    ) {
        if (relativePaths.isEmpty()) return
        viewModelScope.launch {
            _state.update {
                it.copy(
                    cloudOperationLabel = "Deleting ${relativePaths.size} local save file(s)...",
                    errorMessage = null,
                )
            }
            runCatching {
                container.cloudRepository.deleteLocalSaves(
                    appId = appId,
                    relativePaths = relativePaths,
                    createSnapshotFirst = createBackup,
                )
            }.onSuccess { (deletedCount, snapshot) ->
                val snapNote = if (snapshot != null) " Backup saved: ${snapshot.id}" else ""
                _state.update {
                    it.copy(
                        cloudOperationLabel = null,
                        statusMessage = "Deleted $deletedCount local save file(s).$snapNote",
                    )
                }
                refreshCloud()
            }.onFailure { error ->
                AppLog.e(TAG, "Failed to delete local saves for AppID $appId", error)
                _state.update {
                    it.copy(
                        cloudOperationLabel = null,
                        errorMessage = error.message ?: "Failed to delete local save file(s).",
                    )
                }
            }
        }
    }

    fun dismissMessage() {
        _state.update { it.copy(statusMessage = null, errorMessage = null) }
    }
}
