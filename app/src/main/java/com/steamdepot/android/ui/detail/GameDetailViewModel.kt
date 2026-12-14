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
import com.steamdepot.android.library.GameDetails
import com.steamdepot.android.logging.AppLog
import com.steamdepot.android.storage.SaveFolderBinding
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class GameDetailUiState(
    val appId: Int,
    val isLoadingDetails: Boolean = true,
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
    val isLoadingCloud: Boolean = false,
    val cloudEntries: List<CloudSyncEntry> = emptyList(),
    val snapshots: List<SaveSnapshot> = emptyList(),
    val mappedSaveFolderLabel: String = "",
    val autoSnapshotEnabled: Boolean = true,
    val cloudOperationLabel: String? = null,
    val pendingPushCandidates: List<CloudUploadCandidate>? = null,
    val statusMessage: String? = null,
    val errorMessage: String? = null,
)

class GameDetailViewModel(
    private val appId: Int,
    private val container: AppContainer,
) : ViewModel() {
    companion object {
        private const val TAG = "GameDetailVM"

        fun factory(
            appId: Int,
            container: AppContainer,
        ): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T = GameDetailViewModel(appId, container) as T
            }
    }

    private val _state = MutableStateFlow(GameDetailUiState(appId = appId))
    val state: StateFlow<GameDetailUiState> = _state.asStateFlow()

    init {
        loadAll()
    }

    fun loadAll(forceRefresh: Boolean = false) {
        viewModelScope.launch {
            val settings = container.storageManager.settings.first()
            _state.update {
                it.copy(
                    isLoadingDetails = true,
                    verifyChecksums = settings.verifyAfterDownload,
                    autoSnapshotEnabled = settings.autoSnapshotBeforeSync,
                    errorMessage = null,
                )
            }

            if (container.steamClientManager.isLoggedIn) {
                runCatching {
                    container.libraryRepository.fetchGameDetails(appId, forceRefresh)
                }.onSuccess { details ->
                    val defaultDir = container.storageManager.defaultGameDir(appId, details.name).absolutePath
                    val initialBranch =
                        details.branches.firstOrNull { it.name == "public" }?.name
                            ?: details.branches.firstOrNull()?.name
                            ?: "public"
                    val platforms = details.availablePlatforms
                    val initialOs =
                        when {
                            "windows" in platforms -> "windows"
                            platforms.isNotEmpty() -> platforms.first()
                            else -> "windows"
                        }
                    val matchingDepots =
                        if (platforms.isEmpty()) {
                            emptySet()
                        } else {
                            details.depots
                                .filter { it.matchesOs(initialOs) }
                                .map { it.depotId }
                                .toSet()
                        }
                    _state.update { current ->
                        current.copy(
                            isLoadingDetails = false,
                            details = details,
                            selectedOs = initialOs,
                            selectedBranch = initialBranch,
                            selectedDepotIds = matchingDepots,
                            defaultInstallDirectory = defaultDir,
                            installDirectory = if (current.hasCustomInstallDirectory) current.installDirectory else defaultDir,
                        )
                    }
                }.onFailure { error ->
                    AppLog.w(TAG, "Failed to load PICS details for AppID $appId", error)
                    val fallbackDir = container.storageManager.defaultGameDir(appId, "app_$appId").absolutePath
                    _state.update { current ->
                        current.copy(
                            isLoadingDetails = false,
                            defaultInstallDirectory = fallbackDir,
                            installDirectory = if (current.hasCustomInstallDirectory) current.installDirectory else fallbackDir,
                            errorMessage = error.message ?: "Could not load Steam metadata for AppID $appId.",
                        )
                    }
                }
            } else {
                val fallbackDir = container.storageManager.defaultGameDir(appId, "app_$appId").absolutePath
                _state.update { current ->
                    current.copy(
                        isLoadingDetails = false,
                        defaultInstallDirectory = fallbackDir,
                        installDirectory = if (current.hasCustomInstallDirectory) current.installDirectory else fallbackDir,
                    )
                }
            }
            refreshCloud()
        }
    }

    fun refreshInstallPathFromSettings() {
        viewModelScope.launch {
            val current = _state.value
            val gameName = current.details?.name ?: "app_$appId"
            val defaultDir = container.storageManager.defaultGameDir(appId, gameName).absolutePath
            _state.update {
                it.copy(
                    defaultInstallDirectory = defaultDir,
                    installDirectory = if (it.hasCustomInstallDirectory) it.installDirectory else defaultDir,
                )
            }
        }
    }

    fun setInstallDirectory(path: String) {
        val cleaned = path.trim()
        if (cleaned.isBlank()) return
        _state.update {
            it.copy(
                installDirectory = cleaned,
                hasCustomInstallDirectory = cleaned.trimEnd('/') != it.defaultInstallDirectory.trimEnd('/'),
            )
        }
    }

    fun resetInstallDirectory() {
        _state.update {
            it.copy(
                installDirectory = it.defaultInstallDirectory,
                hasCustomInstallDirectory = false,
            )
        }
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
        val details = _state.value.details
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
        _state.update {
            it.copy(
                selectedOs = os,
                selectedDepotIds = matching,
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
        if (current.details != null && current.selectedDepotIds.isEmpty()) {
            _state.update {
                it.copy(errorMessage = "Select at least one depot to download.")
            }
            return false
        }
        val gameName = current.details?.name ?: "App $appId"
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
        val filesToPull = _state.value.cloudEntries.mapNotNull { it.cloudFile }
        if (filesToPull.isEmpty()) {
            _state.update { it.copy(statusMessage = "No Steam Cloud files available to pull.") }
            return
        }
        viewModelScope.launch {
            _state.update { it.copy(cloudOperationLabel = "Pulling ${filesToPull.size} file(s)...", errorMessage = null) }
            runCatching {
                container.cloudRepository.pullCloudSaves(appId, filesToPull) { done, total, current ->
                    _state.update {
                        it.copy(cloudOperationLabel = "Pulling $done/$total: $current")
                    }
                }
            }.onSuccess { snapshot ->
                val snapNote = if (snapshot != null) " Backup saved: ${snapshot.id}" else ""
                _state.update {
                    it.copy(
                        cloudOperationLabel = null,
                        statusMessage = "Pulled ${filesToPull.size} cloud save file(s).$snapNote",
                    )
                }
                refreshCloud()
            }.onFailure { error ->
                AppLog.e(TAG, "Cloud pull failed for AppID $appId", error)
                _state.update {
                    it.copy(
                        cloudOperationLabel = null,
                        errorMessage = error.message ?: "Steam Cloud pull failed.",
                    )
                }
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
