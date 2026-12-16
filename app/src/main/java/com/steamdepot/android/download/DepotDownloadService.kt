package com.steamdepot.android.download

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import com.steamdepot.android.MainActivity
import com.steamdepot.android.R
import com.steamdepot.android.SteamDepotApp
import com.steamdepot.android.logging.AppLog
import com.steamdepot.android.steam.ConnectionState
import com.steamdepot.android.util.Formatters
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import java.io.File
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

data class VerificationProgress(
    val recordId: String,
    val appId: Int = 0,
    val installDirectory: String = "",
    val gameName: String,
    val fraction: Float = 0f,
    val currentFile: String = "",
)

data class VerificationOutcome(
    val id: Long = System.nanoTime(),
    val recordId: String,
    val appId: Int = 0,
    val installDirectory: String = "",
    val gameName: String,
    val allIntact: Boolean,
    val message: String,
)

class DownloadCoordinator internal constructor(
    private val serviceLauncher: (action: String, deleteFiles: Boolean) -> Unit,
    private val deletionServiceLauncher: (action: String, deletionId: String?) -> Unit = { action, _ ->
        serviceLauncher(action, false)
    },
    private val stateStorageFile: File? = null,
    private val legacyPausedStorageFile: File? = null,
    private val directoryExists: (File) -> Boolean = { dir -> dir.isDirectory },
    private val readCheckpointBytes: (File) -> Long = { dir -> OrderedDepotWriter.readCheckpointProgressBytes(dir) },
    private val verifyExecutor: (
        suspend (
            request: AppDownloadRequest,
            onProgress: (fraction: Float, currentFile: String) -> Unit,
        ) -> VerifyResult
    )? = null,
) {
    constructor(
        context: Context,
        verifyExecutor: (
            suspend (
                request: AppDownloadRequest,
                onProgress: (fraction: Float, currentFile: String) -> Unit,
            ) -> VerifyResult
        )? = null,
    ) : this(
        serviceLauncher = { action, deleteFiles ->
            val intent =
                Intent(context, DepotDownloadService::class.java)
                    .setAction(action)
                    .putExtra(DepotDownloadService.EXTRA_DELETE_FILES, deleteFiles)
            if (action == DepotDownloadService.ACTION_PROCESS && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        },
        deletionServiceLauncher = { action, deletionId ->
            val intent =
                Intent(context, DepotDownloadService::class.java)
                    .setAction(action)
                    .apply {
                        if (deletionId != null) {
                            putExtra(DepotDownloadService.EXTRA_DELETION_ID, deletionId)
                        }
                    }
            if (action == DepotDownloadService.ACTION_PROCESS_DELETIONS && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        },
        stateStorageFile = File(context.filesDir, "downloads_state_v1.json"),
        legacyPausedStorageFile = File(context.filesDir, "paused_downloads_v1.json"),
        verifyExecutor = verifyExecutor,
    )

    companion object {
        private const val TAG = "DownloadCoord"
        private const val ACTIVE_PERSIST_INTERVAL_MS = 3_000L
        private const val DELETION_PERSIST_INTERVAL_MS = 2_000L
        private const val MAX_COMPLETED_ENTRIES = 50
        private const val MAX_SPEED_HISTORY_SAMPLES = 32
        private val json =
            Json {
                ignoreUnknownKeys = true
                encodeDefaults = true
            }

        private fun targetKey(request: AppDownloadRequest): Pair<Int, String> =
            request.appId to InstalledGameInspector.normalizePath(request.installDirectory)

        internal fun safeDeleteDownloadDirectory(dir: File) {
            FastDirectoryDeleter.deleteGameDirectory(dir)
        }

        internal fun buildStagingDirectory(installDir: File): File? {
            val normalized = runCatching { installDir.canonicalFile }.getOrElse { installDir.absoluteFile }
            if (FastDirectoryDeleter.isProtectedDirectory(normalized)) return null
            val parent = normalized.parentFile ?: return null
            val name = normalized.name
            if (name.isBlank() || name.startsWith(".deleting_")) return null
            return File(parent, ".deleting_$name")
        }

        internal fun restoreStagingDirectoryIfNeeded(record: DeletionRecord) {
            val stagingPath = record.stagingDirectory ?: return
            val stagingDir = File(stagingPath)
            val targetDir = File(record.request.installDirectory)
            if (stagingDir.exists() && !targetDir.exists()) {
                if (!stagingDir.renameTo(targetDir)) {
                    AppLog.w(TAG, "Failed to restore staging directory $stagingPath -> ${targetDir.path}")
                }
            }
        }
    }

    private val coordinatorScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val persistLock = Any()
    private val lastActivePersistMs = AtomicLong(0L)
    private val lastDeletionPersistMs = AtomicLong(0L)
    private val _state = MutableStateFlow(loadPersistedState())
    val state: StateFlow<DownloadQueueState> = _state.asStateFlow()

    private val _activeSpeedHistory = MutableStateFlow<List<Long>>(emptyList())
    val activeSpeedHistory: StateFlow<List<Long>> = _activeSpeedHistory.asStateFlow()

    private val _activeVerification = MutableStateFlow<VerificationProgress?>(null)
    val activeVerification: StateFlow<VerificationProgress?> = _activeVerification.asStateFlow()

    private val _verificationOutcome = MutableStateFlow<VerificationOutcome?>(null)
    val verificationOutcome: StateFlow<VerificationOutcome?> = _verificationOutcome.asStateFlow()

    @Volatile
    private var verificationJob: Job? = null

    init {
        // If cold-start recovery promoted an interrupted active transfer or deletion, flush recovered state cleanly
        if (stateStorageFile != null && hasAnyEntries(_state.value)) {
            persistState()
        }
    }

    fun enqueue(request: AppDownloadRequest): TransferRecord {
        val key = targetKey(request)
        val record =
            TransferRecord(
                id = UUID.randomUUID().toString(),
                request = request,
                status = TransferStatus.QUEUED,
            )
        _state.update { current ->
            current.copy(
                queued = current.queued.filterNot { targetKey(it.request) == key } + record,
                paused = current.paused.filterNot { targetKey(it.request) == key },
                failed = current.failed.filterNot { targetKey(it.request) == key },
                completed = current.completed.filterNot { targetKey(it.request) == key },
                deletions =
                    current.deletions.filterNot {
                        targetKey(it.request) == key && it.status == DeletionStatus.INTERRUPTED
                    },
            )
        }
        persistState()
        serviceLauncher(DepotDownloadService.ACTION_PROCESS, false)
        return record
    }

    fun pauseActive() {
        if (_state.value.active == null) return
        serviceLauncher(DepotDownloadService.ACTION_PAUSE_ACTIVE, false)
    }

    fun resumePaused(id: String): TransferRecord? {
        var resumedRecord: TransferRecord? = null
        _state.update { current ->
            val target = current.paused.firstOrNull { it.id == id } ?: return@update current
            val queuedItem =
                target.copy(
                    status = TransferStatus.QUEUED,
                    request = target.request.copy(verify = true),
                    bytesPerSecond = 0L,
                    errorMessage = null,
                    currentFile = "Resuming from checkpoint...",
                )
            resumedRecord = queuedItem
            current.copy(
                paused = current.paused.filterNot { it.id == id },
                queued = current.queued + queuedItem,
            )
        }
        if (resumedRecord != null) {
            persistState()
            serviceLauncher(DepotDownloadService.ACTION_PROCESS, false)
        }
        return resumedRecord
    }

    fun startQueuedNow(id: String): Boolean {
        var found = false
        _state.update { current ->
            val target = current.queued.firstOrNull { it.id == id } ?: return@update current
            found = true
            current.copy(
                queued = listOf(target) + current.queued.filterNot { it.id == id },
            )
        }
        if (found) {
            persistState()
            serviceLauncher(DepotDownloadService.ACTION_PROCESS, false)
        }
        return found
    }

    fun cancelActive(deleteFiles: Boolean = true) {
        if (_state.value.active == null) return
        serviceLauncher(DepotDownloadService.ACTION_CANCEL_ACTIVE, deleteFiles)
    }

    fun cancelPaused(
        id: String,
        deleteFiles: Boolean = true,
    ) {
        val target = _state.value.paused.firstOrNull { it.id == id } ?: return
        if (deleteFiles) {
            startDeletion(request = target.request, originalRecord = target)
            return
        }
        _state.update { current ->
            current.copy(paused = current.paused.filterNot { it.id == id })
        }
        persistState()
    }

    fun retryFailed(id: String): TransferRecord? {
        var retried: TransferRecord? = null
        _state.update { current ->
            val target = current.failed.firstOrNull { it.id == id } ?: return@update current
            val queuedItem =
                target.copy(
                    status = TransferStatus.QUEUED,
                    request = target.request.copy(verify = true),
                    bytesPerSecond = 0L,
                    errorMessage = null,
                    currentFile = "Retrying from checkpoint...",
                )
            retried = queuedItem
            current.copy(
                failed = current.failed.filterNot { it.id == id },
                queued = current.queued + queuedItem,
            )
        }
        if (retried != null) {
            persistState()
            serviceLauncher(DepotDownloadService.ACTION_PROCESS, false)
        }
        return retried
    }

    fun dismissFailed(
        id: String,
        deleteFiles: Boolean = false,
    ) {
        val target = _state.value.failed.firstOrNull { it.id == id } ?: return
        if (deleteFiles) {
            startDeletion(request = target.request, originalRecord = target)
            return
        }
        _state.update { current ->
            current.copy(failed = current.failed.filterNot { it.id == id })
        }
        persistState()
    }

    fun clearVerificationOutcome() {
        _verificationOutcome.value = null
    }

    /**
     * Verifies a completed game's files in-place right inside its Completed card without jumping
     * into the Active Download hero card. Only starts a repair download if damaged or missing files
     * are actually found.
     */
    fun verifyCompleted(id: String): Boolean {
        val target = _state.value.completed.firstOrNull { it.id == id } ?: return false
        return verifyInstallation(request = target.request, recordId = target.id)
    }

    /**
     * Verifies any installed game folder in-place (whether tracked in `completed` or discovered
     * directly on disk). Only starts a repair download if damaged or missing files are found.
     */
    fun verifyInstallation(
        request: AppDownloadRequest,
        recordId: String = "install:${request.appId}:${InstalledGameInspector.normalizePath(request.installDirectory)}",
    ): Boolean {
        val executor = verifyExecutor
        if (executor == null) {
            enqueue(request.copy(verify = true))
            return true
        }
        if (verificationJob?.isActive == true) {
            return false
        }
        val normalizedDir = InstalledGameInspector.normalizePath(request.installDirectory)
        _activeVerification.value =
            VerificationProgress(
                recordId = recordId,
                appId = request.appId,
                installDirectory = normalizedDir,
                gameName = request.gameName,
                fraction = 0f,
                currentFile = "Checking files...",
            )
        verificationJob =
            coordinatorScope.launch {
                try {
                    val result =
                        executor(request) { fraction, currentFile ->
                            _activeVerification.value =
                                VerificationProgress(
                                    recordId = recordId,
                                    appId = request.appId,
                                    installDirectory = normalizedDir,
                                    gameName = request.gameName,
                                    fraction = fraction,
                                    currentFile = currentFile,
                                )
                        }
                    _activeVerification.value = null
                    if (result.damagedOrMissingFiles == 0) {
                        _verificationOutcome.value =
                            VerificationOutcome(
                                recordId = recordId,
                                appId = request.appId,
                                installDirectory = normalizedDir,
                                gameName = request.gameName,
                                allIntact = true,
                                message = "${request.gameName} verified — all ${result.intactFiles} files intact",
                            )
                    } else {
                        val repairSize =
                            if (result.bytesToRepair > 0L) " (${Formatters.formatBytes(result.bytesToRepair)})" else ""
                        _verificationOutcome.value =
                            VerificationOutcome(
                                recordId = recordId,
                                appId = request.appId,
                                installDirectory = normalizedDir,
                                gameName = request.gameName,
                                allIntact = false,
                                message =
                                    "Found ${result.damagedOrMissingFiles} damaged/missing file(s) in " +
                                        "${request.gameName}$repairSize — repairing now",
                            )
                        enqueue(request.copy(verify = true))
                    }
                } catch (e: CancellationException) {
                    _activeVerification.value = null
                    throw e
                } catch (e: Exception) {
                    AppLog.w(TAG, "In-place verification failed for ${request.gameName}", e)
                    _activeVerification.value = null
                    _verificationOutcome.value =
                        VerificationOutcome(
                            recordId = recordId,
                            appId = request.appId,
                            installDirectory = normalizedDir,
                            gameName = request.gameName,
                            allIntact = false,
                            message = e.message ?: "Verification failed for ${request.gameName}.",
                        )
                }
            }
        return true
    }

    /**
     * Starts an asynchronous, persisted, cancellable deletion for `(appId, installDirectory)`.
     * Other platform copies of the same game in separate folders are left untouched.
     */
    fun deleteInstallation(
        appId: Int,
        installDirectory: String,
        fallbackRequest: AppDownloadRequest? = null,
    ): DeletionRecord? {
        val key = appId to InstalledGameInspector.normalizePath(installDirectory)
        val snapshot = _state.value
        val active = snapshot.active
        if (active != null && targetKey(active.request) == key) {
            cancelActive(deleteFiles = true)
            return null
        }
        val existingRecord =
            snapshot.completed.firstOrNull { targetKey(it.request) == key }
                ?: snapshot.paused.firstOrNull { targetKey(it.request) == key }
                ?: snapshot.failed.firstOrNull { targetKey(it.request) == key }
                ?: snapshot.queued.firstOrNull { targetKey(it.request) == key }
        val resolvedRequest =
            existingRecord?.request
                ?: fallbackRequest
                ?: AppDownloadRequest(
                    appId = appId,
                    gameName = "App $appId",
                    installDirectory = installDirectory,
                )
        return startDeletion(
            request = resolvedRequest,
            originalRecord = existingRecord,
        )
    }

    /**
     * Persists a [DeletionRecord] in [DeletionStatus.DELETING] and dispatches [DepotDownloadService]
     * to run fast parallel deletion off the UI thread.
     */
    fun startDeletion(
        request: AppDownloadRequest,
        originalRecord: TransferRecord? = null,
    ): DeletionRecord {
        val key = targetKey(request)
        val existing = _state.value.deletions.firstOrNull { targetKey(it.request) == key }
        if (existing != null && existing.status == DeletionStatus.DELETING) {
            deletionServiceLauncher(DepotDownloadService.ACTION_PROCESS_DELETIONS, existing.id)
            return existing
        }

        val initialEstimate =
            existing?.totalFiles?.takeIf { it > 0 }
                ?: runCatching {
                    FastDirectoryDeleter.estimateFileCountFromMetadata(File(request.installDirectory))
                }.getOrDefault(0)
        val record =
            if (existing != null) {
                existing.copy(
                    status = DeletionStatus.DELETING,
                    totalFiles = maxOf(existing.totalFiles, initialEstimate),
                    currentPath = "",
                )
            } else {
                DeletionRecord(
                    id = UUID.randomUUID().toString(),
                    request = request,
                    status = DeletionStatus.DELETING,
                    deletedFiles = 0,
                    totalFiles = initialEstimate,
                    currentPath = "",
                    originalRecord = originalRecord,
                )
            }

        _state.update { current ->
            current.copy(
                queued = current.queued.filterNot { targetKey(it.request) == key },
                paused = current.paused.filterNot { targetKey(it.request) == key },
                failed = current.failed.filterNot { targetKey(it.request) == key },
                completed = current.completed.filterNot { targetKey(it.request) == key },
                deletions = current.deletions.filterNot { targetKey(it.request) == key } + record,
            )
        }
        persistState()
        deletionServiceLauncher(DepotDownloadService.ACTION_PROCESS_DELETIONS, record.id)
        return record
    }

    fun cancelDeletion(id: String) {
        val target = _state.value.deletions.firstOrNull { it.id == id } ?: return
        if (target.status != DeletionStatus.DELETING) return
        deletionServiceLauncher(DepotDownloadService.ACTION_CANCEL_DELETION, id)
    }

    fun resumeDeletion(id: String): DeletionRecord? {
        var resumed: DeletionRecord? = null
        _state.update { current ->
            val target = current.deletions.firstOrNull { it.id == id } ?: return@update current
            if (target.status == DeletionStatus.DELETING) {
                resumed = target
                return@update current
            }
            val updated = target.copy(status = DeletionStatus.DELETING, currentPath = "")
            resumed = updated
            current.copy(
                deletions = current.deletions.map { if (it.id == id) updated else it },
            )
        }
        val active = resumed ?: return null
        persistState()
        deletionServiceLauncher(DepotDownloadService.ACTION_PROCESS_DELETIONS, active.id)
        return active
    }

    /**
     * Cancels an interrupted deletion and enqueues a repair download for the deleted files.
     * Because `.DepotDownloader/` is preserved until Stage 2 of deletion, `OrderedDepotWriter`
     * skips surviving files on disk and re-downloads only the missing/deleted parts.
     */
    fun restoreFromInterruptedDeletion(id: String): TransferRecord? {
        val target = _state.value.deletions.firstOrNull { it.id == id } ?: return null
        if (target.status != DeletionStatus.INTERRUPTED) return null
        restoreStagingDirectoryIfNeeded(target)
        _state.update { current ->
            current.copy(deletions = current.deletions.filterNot { it.id == id })
        }
        return enqueue(target.request.copy(verify = true))
    }

    fun removeCompleted(
        id: String,
        deleteFiles: Boolean = false,
    ) {
        val target = _state.value.completed.firstOrNull { it.id == id } ?: return
        if (deleteFiles) {
            startDeletion(request = target.request, originalRecord = target)
            return
        }
        _state.update { current ->
            current.copy(completed = current.completed.filterNot { it.id == id })
        }
        persistState()
    }

    fun removeQueued(id: String) {
        _state.update { current ->
            current.copy(queued = current.queued.filterNot { it.id == id })
        }
        persistState()
    }

    internal fun nextPendingDeletion(): DeletionRecord? = _state.value.deletions.firstOrNull { it.status == DeletionStatus.DELETING }

    internal fun setDeletionStagingDirectory(
        id: String,
        stagingPath: String,
    ) {
        var changed = false
        _state.update { current ->
            val idx = current.deletions.indexOfFirst { it.id == id }
            if (idx < 0) return@update current
            val existing = current.deletions[idx]
            if (existing.stagingDirectory == stagingPath) return@update current
            changed = true
            val list = current.deletions.toMutableList()
            list[idx] = existing.copy(stagingDirectory = stagingPath)
            current.copy(deletions = list)
        }
        if (changed) {
            persistState()
        }
    }

    internal fun updateDeletionProgress(
        id: String,
        deletedFiles: Int,
        totalFiles: Int,
        currentPath: String,
    ) {
        var changed = false
        _state.update { current ->
            val idx = current.deletions.indexOfFirst { it.id == id }
            if (idx < 0) return@update current
            val existing = current.deletions[idx]
            if (existing.status != DeletionStatus.DELETING) return@update current
            val updated =
                existing.copy(
                    deletedFiles = maxOf(existing.deletedFiles, deletedFiles),
                    totalFiles = maxOf(existing.totalFiles, totalFiles, deletedFiles),
                    currentPath = currentPath,
                )
            if (updated == existing) return@update current
            changed = true
            val list = current.deletions.toMutableList()
            list[idx] = updated
            current.copy(deletions = list)
        }
        if (changed) {
            val now = System.currentTimeMillis()
            if (now - lastDeletionPersistMs.get() >= DELETION_PERSIST_INTERVAL_MS) {
                lastDeletionPersistMs.set(now)
                persistState()
            }
        }
    }

    internal fun completeDeletion(id: String) {
        var removed = false
        _state.update { current ->
            if (current.deletions.none { it.id == id }) return@update current
            removed = true
            current.copy(deletions = current.deletions.filterNot { it.id == id })
        }
        if (removed) {
            persistState()
        }
    }

    /**
     * Handles cancellation or interruption of an in-flight deletion:
     * - If 0 files were deleted in total (cancelled before touching disk), cleanly rolls back and
     *   restores [DeletionRecord.originalRecord] if one existed.
     * - If >= 1 file was deleted and files still remain on disk, transitions to [DeletionStatus.INTERRUPTED].
     */
    internal fun markDeletionInterruptedOrRollback(
        id: String,
        totalDeletedFiles: Int,
        totalFiles: Int,
        directoryStillExists: Boolean = true,
    ) {
        var changed = false
        _state.update { current ->
            val target = current.deletions.firstOrNull { it.id == id } ?: return@update current
            changed = true
            if (!directoryStillExists) {
                return@update current.copy(deletions = current.deletions.filterNot { it.id == id })
            }
            val effectiveDeleted = maxOf(target.deletedFiles, totalDeletedFiles)
            val effectiveTotal = maxOf(target.totalFiles, totalFiles, effectiveDeleted)
            if (effectiveDeleted == 0) {
                restoreStagingDirectoryIfNeeded(target)
                val orig = target.originalRecord
                val withoutDeletion = current.copy(deletions = current.deletions.filterNot { it.id == id })
                if (orig == null) {
                    withoutDeletion
                } else {
                    val key = targetKey(orig.request)
                    when (orig.status) {
                        TransferStatus.COMPLETED -> {
                            withoutDeletion.copy(
                                completed =
                                    (listOf(orig) + withoutDeletion.completed.filterNot { targetKey(it.request) == key })
                                        .take(MAX_COMPLETED_ENTRIES),
                            )
                        }

                        TransferStatus.PAUSED -> {
                            withoutDeletion.copy(
                                paused = listOf(orig) + withoutDeletion.paused.filterNot { targetKey(it.request) == key },
                            )
                        }

                        TransferStatus.FAILED -> {
                            withoutDeletion.copy(
                                failed = listOf(orig) + withoutDeletion.failed.filterNot { targetKey(it.request) == key },
                            )
                        }

                        else -> {
                            withoutDeletion
                        }
                    }
                }
            } else {
                val interrupted =
                    target.copy(
                        status = DeletionStatus.INTERRUPTED,
                        deletedFiles = effectiveDeleted,
                        totalFiles = effectiveTotal,
                        currentPath = "",
                    )
                current.copy(
                    deletions = current.deletions.map { if (it.id == id) interrupted else it },
                )
            }
        }
        if (changed) {
            persistState()
        }
    }

    internal fun interruptAllActiveDeletions() {
        var changed = false
        _state.update { current ->
            if (current.deletions.none { it.status == DeletionStatus.DELETING }) return@update current
            changed = true
            current.copy(
                deletions =
                    current.deletions.map { rec ->
                        if (rec.status == DeletionStatus.DELETING) {
                            rec.copy(status = DeletionStatus.INTERRUPTED, currentPath = "")
                        } else {
                            rec
                        }
                    },
            )
        }
        if (changed) {
            persistState()
        }
    }

    internal fun takeNextQueued(): TransferRecord? {
        var next: TransferRecord? = null
        _state.update { current ->
            if (current.active != null || current.queued.isEmpty()) {
                current
            } else {
                next = current.queued.first().copy(status = TransferStatus.PREPARING)
                current.copy(active = next, queued = current.queued.drop(1))
            }
        }
        if (next != null) {
            _activeSpeedHistory.value = emptyList()
            lastActivePersistMs.set(System.currentTimeMillis())
            persistState()
        }
        return next
    }

    internal fun updateActive(transform: (TransferRecord) -> TransferRecord) {
        var statusChanged = false
        var sampledSpeed: Long? = null
        _state.update { current ->
            val act = current.active ?: return@update current
            val updated = transform(act)
            if (updated.status != act.status || updated.activeDepotId != act.activeDepotId) {
                statusChanged = true
            }
            if (updated.status == TransferStatus.DOWNLOADING && updated.bytesPerSecond > 0L) {
                sampledSpeed = updated.bytesPerSecond
            }
            current.copy(active = updated)
        }
        sampledSpeed?.let { bps ->
            _activeSpeedHistory.update { history ->
                if (history.size >= MAX_SPEED_HISTORY_SAMPLES) {
                    history.drop(history.size - MAX_SPEED_HISTORY_SAMPLES + 1) + bps
                } else {
                    history + bps
                }
            }
        }
        val now = System.currentTimeMillis()
        if (statusChanged || now - lastActivePersistMs.get() >= ACTIVE_PERSIST_INTERVAL_MS) {
            lastActivePersistMs.set(now)
            persistState()
        }
    }

    internal fun pauseCurrentActive(): TransferRecord? {
        var pausedRecord: TransferRecord? = null
        _state.update { current ->
            val act = current.active ?: return@update current
            val paused =
                act.copy(
                    status = TransferStatus.PAUSED,
                    bytesPerSecond = 0L,
                    errorMessage = null,
                )
            pausedRecord = paused
            val key = targetKey(paused.request)
            current.copy(
                active = null,
                paused = listOf(paused) + current.paused.filterNot { it.id == paused.id || targetKey(it.request) == key },
            )
        }
        if (pausedRecord != null) {
            _activeSpeedHistory.value = emptyList()
            persistState()
        }
        return pausedRecord
    }

    internal fun finishActive(
        status: TransferStatus,
        errorMessage: String? = null,
    ): TransferRecord? {
        var finishedRecord: TransferRecord? = null
        _state.update { current ->
            val act = current.active ?: return@update current
            val finished =
                act.copy(
                    status = status,
                    progressFraction = if (status == TransferStatus.COMPLETED) 1f else act.progressFraction,
                    downloadedBytes =
                        if (status == TransferStatus.COMPLETED && act.totalBytes > 0L) {
                            act.totalBytes
                        } else {
                            act.downloadedBytes
                        },
                    bytesPerSecond = 0L,
                    currentFile = if (status == TransferStatus.COMPLETED) "" else act.currentFile,
                    errorMessage = errorMessage,
                    completedAtMs = System.currentTimeMillis(),
                )
            finishedRecord = finished
            val key = targetKey(finished.request)
            when (status) {
                TransferStatus.COMPLETED -> {
                    current.copy(
                        active = null,
                        paused = current.paused.filterNot { targetKey(it.request) == key },
                        failed = current.failed.filterNot { targetKey(it.request) == key },
                        completed =
                            (listOf(finished) + current.completed.filterNot { targetKey(it.request) == key })
                                .take(MAX_COMPLETED_ENTRIES),
                    )
                }

                TransferStatus.FAILED -> {
                    current.copy(
                        active = null,
                        failed = listOf(finished) + current.failed.filterNot { targetKey(it.request) == key },
                    )
                }

                else -> {
                    // CANCELLED: cleanly remove without leaving dead history log rows
                    current.copy(active = null)
                }
            }
        }
        if (finishedRecord != null) {
            _activeSpeedHistory.value = emptyList()
            persistState()
        }
        return finishedRecord
    }

    private fun loadPersistedState(): DownloadQueueState {
        val file = stateStorageFile
        if (file != null && file.isFile) {
            val loaded =
                runCatching {
                    json.decodeFromString<PersistedDownloadState>(file.readText())
                }.getOrNull()
            if (loaded != null) {
                return recoverStateOnColdStart(loaded)
            }
        }

        // Seamless migration from Phase 3/4 legacy paused_downloads_v1.json
        val legacyFile = legacyPausedStorageFile
        if (legacyFile != null && legacyFile.isFile) {
            val legacyPaused =
                runCatching {
                    json.decodeFromString<List<TransferRecord>>(legacyFile.readText())
                }.getOrNull()
            if (legacyPaused != null) {
                runCatching { legacyFile.delete() }
                return recoverStateOnColdStart(PersistedDownloadState(paused = legacyPaused))
            }
        }
        return DownloadQueueState()
    }

    /**
     * Recovers persisted transfers and deletions when the process starts fresh (after crash, kill, or reboot):
     * - Any previously `active` transfer is automatically promoted to `paused` so the user
     *   immediately sees it on DownloadsScreen with Resume/Cancel controls.
     * - Any previously `DELETING` or `INTERRUPTED` deletion whose install folder still exists is
     *   promoted to `INTERRUPTED` so the user can choose "Continue Deleting" or "Re-download Missing".
     * - Reconciles paused/failed byte progress with on-disk `.DepotDownloader/resume_*_v1.json`.
     * - Prunes completed entries and deletions whose install folder was deleted externally.
     */
    private fun recoverStateOnColdStart(persisted: PersistedDownloadState): DownloadQueueState {
        val recoveredPaused = mutableListOf<TransferRecord>()
        val seenKeys = HashSet<Pair<Int, String>>()

        persisted.active?.let { interrupted ->
            val key = targetKey(interrupted.request)
            if (seenKeys.add(key)) {
                recoveredPaused +=
                    reconcileRecordWithDisk(
                        interrupted.copy(
                            status = TransferStatus.PAUSED,
                            bytesPerSecond = 0L,
                            errorMessage = null,
                            currentFile = "Interrupted — tap Resume to continue",
                        ),
                    )
            }
        }

        for (item in persisted.paused) {
            val key = targetKey(item.request)
            if (seenKeys.add(key)) {
                recoveredPaused +=
                    reconcileRecordWithDisk(
                        item.copy(status = TransferStatus.PAUSED, bytesPerSecond = 0L),
                    )
            }
        }

        val recoveredQueued =
            persisted.queued
                .filter { seenKeys.add(targetKey(it.request)) }
                .map { it.copy(status = TransferStatus.QUEUED, bytesPerSecond = 0L) }

        val recoveredFailed =
            persisted.failed
                .filter { seenKeys.add(targetKey(it.request)) }
                .map { reconcileRecordWithDisk(it.copy(status = TransferStatus.FAILED, bytesPerSecond = 0L)) }

        val recoveredDeletions =
            persisted.deletions
                .filter { seenKeys.add(targetKey(it.request)) }
                .filter { rec ->
                    val stagingExists = rec.stagingDirectory?.let { directoryExists(File(it)) } == true
                    stagingExists || directoryExists(File(rec.request.installDirectory))
                }.map { rec ->
                    rec.copy(
                        status = DeletionStatus.INTERRUPTED,
                        currentPath = "",
                    )
                }

        val recoveredCompleted =
            persisted.completed
                .filter { seenKeys.add(targetKey(it.request)) }
                .filter { directoryExists(File(it.request.installDirectory)) }
                .map { it.copy(status = TransferStatus.COMPLETED, bytesPerSecond = 0L) }
                .take(MAX_COMPLETED_ENTRIES)

        return DownloadQueueState(
            active = null,
            queued = recoveredQueued,
            paused = recoveredPaused,
            failed = recoveredFailed,
            completed = recoveredCompleted,
            deletions = recoveredDeletions,
        )
    }

    private fun reconcileRecordWithDisk(record: TransferRecord): TransferRecord {
        val diskBytes = runCatching { readCheckpointBytes(File(record.request.installDirectory)) }.getOrDefault(0L)
        if (diskBytes <= record.downloadedBytes) return record
        val clampedBytes = if (record.totalBytes > 0L) minOf(diskBytes, record.totalBytes) else diskBytes
        val updatedFraction =
            if (record.totalBytes > 0L) {
                (clampedBytes.toFloat() / record.totalBytes.toFloat()).coerceIn(0f, 1f)
            } else {
                record.progressFraction
            }
        return record.copy(
            downloadedBytes = clampedBytes,
            progressFraction = updatedFraction,
        )
    }

    private fun hasAnyEntries(snapshot: DownloadQueueState): Boolean =
        snapshot.active != null ||
            snapshot.queued.isNotEmpty() ||
            snapshot.paused.isNotEmpty() ||
            snapshot.failed.isNotEmpty() ||
            snapshot.completed.isNotEmpty() ||
            snapshot.deletions.isNotEmpty()

    private fun persistState() {
        val file = stateStorageFile ?: return
        val snapshot = _state.value
        synchronized(persistLock) {
            runCatching {
                if (!hasAnyEntries(snapshot)) {
                    if (file.exists()) file.delete()
                    return
                }
                val payload =
                    PersistedDownloadState(
                        version = 1,
                        active = snapshot.active,
                        queued = snapshot.queued,
                        paused = snapshot.paused,
                        failed = snapshot.failed,
                        completed = snapshot.completed,
                        deletions = snapshot.deletions,
                    )
                val encoded = json.encodeToString(payload)
                file.parentFile?.mkdirs()
                val tmp = File(file.parentFile, "${file.name}.tmp")
                tmp.writeText(encoded)
                if (!tmp.renameTo(file)) {
                    file.writeText(encoded)
                    tmp.delete()
                }
            }.onFailure { err ->
                AppLog.w(TAG, "Failed to persist download queue state", err)
            }
        }
    }
}

class DepotDownloadService : Service() {
    companion object {
        private const val TAG = "DepotDownloadSvc"
        private const val NOTIFICATION_ID = 4101
        private const val DELETION_NOTIFICATION_ID = 4102
        private const val WAKELOCK_TIMEOUT_MS = 4L * 60L * 60L * 1000L // 4 hours safety ceiling
        private const val LOGIN_WAIT_TIMEOUT_MS = 20_000L
        const val ACTION_PROCESS = "com.steamdepot.android.action.PROCESS_DOWNLOADS"
        const val ACTION_PAUSE_ACTIVE = "com.steamdepot.android.action.PAUSE_ACTIVE"
        const val ACTION_CANCEL_ACTIVE = "com.steamdepot.android.action.CANCEL_ACTIVE"
        const val ACTION_PROCESS_DELETIONS = "com.steamdepot.android.action.PROCESS_DELETIONS"
        const val ACTION_CANCEL_DELETION = "com.steamdepot.android.action.CANCEL_DELETION"
        const val EXTRA_DELETE_FILES = "com.steamdepot.android.extra.DELETE_FILES"
        const val EXTRA_DELETION_ID = "com.steamdepot.android.extra.DELETION_ID"
    }

    private enum class StopAction {
        PAUSE,
        CANCEL_KEEP_FILES,
        CANCEL_DELETE_FILES,
    }

    private val serviceScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val activeTransferJob = AtomicReference<Job?>(null)
    private val activeDeletionJob = AtomicReference<Job?>(null)
    private val activeDeletionId = AtomicReference<String?>(null)
    private val activeDeletionCancelled = AtomicBoolean(false)
    private val pendingStopAction = AtomicReference<StopAction?>(null)
    private val wakeLockGuard = Any()
    private var wakeLock: PowerManager.WakeLock? = null

    @Volatile
    private var inForeground: Boolean = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(
        intent: Intent?,
        flags: Int,
        startId: Int,
    ): Int {
        when (intent?.action) {
            ACTION_PAUSE_ACTIVE -> {
                AppLog.i(TAG, "Pause requested for active depot transfer")
                handleStopRequest(StopAction.PAUSE)
            }

            ACTION_CANCEL_ACTIVE -> {
                val deleteFiles = intent.getBooleanExtra(EXTRA_DELETE_FILES, false)
                AppLog.i(TAG, "Cancellation requested for active depot transfer (deleteFiles=$deleteFiles)")
                handleStopRequest(
                    if (deleteFiles) StopAction.CANCEL_DELETE_FILES else StopAction.CANCEL_KEEP_FILES,
                )
            }

            ACTION_PROCESS_DELETIONS -> {
                if (!inForeground) {
                    val deletionId = intent.getStringExtra(EXTRA_DELETION_ID)
                    startForegroundWithNotification(
                        buildDeletionNotification(
                            title = "Deleting game files...",
                            progressPercent = 0,
                            indeterminate = true,
                            deletionId = deletionId,
                        ),
                    )
                }
                processDeletionsIfIdle()
            }

            ACTION_CANCEL_DELETION -> {
                val deletionId = intent.getStringExtra(EXTRA_DELETION_ID)
                AppLog.i(TAG, "Cancellation requested for game deletion id=$deletionId")
                handleCancelDeletion(deletionId)
            }

            else -> {
                startForegroundWithNotification(
                    buildDownloadNotification("Preparing Steam depot transfer...", 0, true),
                )
                processQueueIfIdle()
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        pendingStopAction.compareAndSet(null, StopAction.PAUSE)
        activeDeletionCancelled.set(true)
        activeTransferJob.getAndSet(null)?.cancel()
        activeDeletionJob.getAndSet(null)?.cancel()
        runCatching {
            val app = application as? SteamDepotApp
            app?.container?.downloadCoordinator?.pauseCurrentActive()
            app?.container?.downloadCoordinator?.interruptAllActiveDeletions()
        }
        cancelSecondaryDeletionNotification()
        releaseWakeLock()
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun acquireWakeLock() {
        synchronized(wakeLockGuard) {
            runCatching {
                val existing = wakeLock
                if (existing != null && existing.isHeld) return
                val pm = getSystemService(PowerManager::class.java) ?: return
                val lock =
                    pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "SteamDepot:DepotTransfer").apply {
                        setReferenceCounted(false)
                        acquire(WAKELOCK_TIMEOUT_MS)
                    }
                wakeLock = lock
            }.onFailure { err ->
                AppLog.w(TAG, "Could not acquire download WakeLock", err)
            }
        }
    }

    private fun releaseWakeLock() {
        synchronized(wakeLockGuard) {
            runCatching {
                val existing = wakeLock
                if (existing != null && existing.isHeld) {
                    existing.release()
                }
                wakeLock = null
            }
        }
    }

    private fun stopSelfIfAllIdle() {
        val transferRunning = activeTransferJob.get()?.isActive == true
        val deletionRunning = activeDeletionJob.get()?.isActive == true
        if (transferRunning || deletionRunning) return
        val app = application as? SteamDepotApp
        val coordinator = app?.container?.downloadCoordinator
        if (coordinator != null) {
            if (coordinator.state.value.queued
                    .isNotEmpty()
            ) {
                processQueueIfIdle()
                return
            }
            if (coordinator.nextPendingDeletion() != null) {
                processDeletionsIfIdle()
                return
            }
        }
        cancelSecondaryDeletionNotification()
        releaseWakeLock()
        if (inForeground) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            inForeground = false
        }
        stopSelf()
    }

    private fun handleStopRequest(action: StopAction) {
        val currentJob = activeTransferJob.get()
        if (currentJob != null && currentJob.isActive) {
            pendingStopAction.set(action)
            currentJob.cancel(CancellationException("Transfer stopped by user: $action"))
        } else {
            val app = application as SteamDepotApp
            val coordinator = app.container.downloadCoordinator
            when (action) {
                StopAction.PAUSE -> {
                    coordinator.pauseCurrentActive()
                }

                StopAction.CANCEL_KEEP_FILES -> {
                    coordinator.finishActive(status = TransferStatus.CANCELLED)
                }

                StopAction.CANCEL_DELETE_FILES -> {
                    val finished = coordinator.finishActive(status = TransferStatus.CANCELLED)
                    if (finished != null) {
                        coordinator.startDeletion(request = finished.request, originalRecord = null)
                    }
                }
            }
            processQueueIfIdle()
        }
    }

    private fun handleCancelDeletion(deletionId: String?) {
        val app = application as SteamDepotApp
        val coordinator = app.container.downloadCoordinator
        val targetId = deletionId ?: activeDeletionId.get() ?: return
        if (activeDeletionId.get() == targetId && activeDeletionJob.get()?.isActive == true) {
            activeDeletionCancelled.set(true)
            return
        }
        val queuedRecord =
            coordinator.state.value.deletions
                .firstOrNull { it.id == targetId }
        if (queuedRecord != null && queuedRecord.status == DeletionStatus.DELETING) {
            val activeDirExists =
                queuedRecord.stagingDirectory?.let { File(it).exists() } == true ||
                    File(queuedRecord.request.installDirectory).exists()
            coordinator.markDeletionInterruptedOrRollback(
                id = queuedRecord.id,
                totalDeletedFiles = queuedRecord.deletedFiles,
                totalFiles = queuedRecord.totalFiles,
                directoryStillExists = activeDirExists,
            )
        }
        stopSelfIfAllIdle()
    }

    private fun processQueueIfIdle() {
        if (activeTransferJob.get()?.isActive == true) return
        val app = application as SteamDepotApp
        val coordinator = app.container.downloadCoordinator
        val next = coordinator.takeNextQueued()
        if (next == null) {
            stopSelfIfAllIdle()
            return
        }

        val job =
            serviceScope.launch {
                acquireWakeLock()
                try {
                    runSingleTransfer(app, next)
                } finally {
                    activeTransferJob.set(null)
                    withContext(NonCancellable) {
                        processQueueIfIdle()
                    }
                }
            }
        activeTransferJob.set(job)
    }

    private fun processDeletionsIfIdle() {
        if (activeDeletionJob.get()?.isActive == true) return
        val app = application as SteamDepotApp
        val coordinator = app.container.downloadCoordinator
        val next = coordinator.nextPendingDeletion()
        if (next == null) {
            cancelSecondaryDeletionNotification()
            stopSelfIfAllIdle()
            return
        }

        activeDeletionId.set(next.id)
        activeDeletionCancelled.set(false)
        val job =
            serviceScope.launch {
                acquireWakeLock()
                try {
                    runSingleDeletion(app, next)
                } finally {
                    activeDeletionId.set(null)
                    activeDeletionJob.set(null)
                    withContext(NonCancellable) {
                        processDeletionsIfIdle()
                    }
                }
            }
        activeDeletionJob.set(job)
    }

    private suspend fun runSingleDeletion(
        app: SteamDepotApp,
        record: DeletionRecord,
    ) {
        val container = app.container
        val coordinator = container.downloadCoordinator
        val gameName = record.request.gameName
        var lastNotifMs = 0L

        fun postDeletionNotification(
            deleted: Int,
            total: Int,
            force: Boolean = false,
        ) {
            val now = System.currentTimeMillis()
            if (!force && now - lastNotifMs < 500L) return
            lastNotifMs = now
            val pct =
                if (total > 0) ((deleted.toFloat() / total.toFloat()) * 100f).toInt().coerceIn(0, 100) else 0
            val title =
                if (total > 0) {
                    "Deleting $gameName · $pct% ($deleted/$total files)"
                } else {
                    "Deleting $gameName · $deleted files removed"
                }
            val notif =
                buildDeletionNotification(
                    title = title,
                    progressPercent = pct,
                    indeterminate = total <= 0,
                    deletionId = record.id,
                )
            val nm = getSystemService(NotificationManager::class.java)
            if (activeTransferJob.get()?.isActive == true) {
                nm.notify(DELETION_NOTIFICATION_ID, notif)
            } else {
                nm.notify(NOTIFICATION_ID, notif)
            }
        }

        postDeletionNotification(record.deletedFiles, record.totalFiles, force = true)

        // Stage visible game folders into a dot-hidden sibling (`.deleting_<name>`) so Android
        // MediaProvider FUSE skips per-file MediaStore SQLite lookups (~2x faster on .png/.ogg/.wav).
        // The staging path is persisted so cancellation or force-stop can still resume deleting or
        // atomically rename back for "Re-download Missing".
        val targetDir = resolveOrStageDeletionDir(coordinator, record)

        val result =
            FastDirectoryDeleter.deleteGameDirectory(
                dir = targetDir,
                priorDeletedFiles = record.deletedFiles,
                priorTotalFiles = record.totalFiles,
                isCancelled = { activeDeletionCancelled.get() },
            ) { progress ->
                coordinator.updateDeletionProgress(
                    id = record.id,
                    deletedFiles = progress.deletedFiles,
                    totalFiles = progress.totalFiles,
                    currentPath = progress.currentPath,
                )
                postDeletionNotification(progress.deletedFiles, progress.totalFiles)
            }

        withContext(NonCancellable) {
            if (result.completed || !result.directoryStillExists) {
                coordinator.completeDeletion(record.id)
                runCatching { container.libraryRepository.refreshLocalStatusBadges() }
            } else {
                coordinator.markDeletionInterruptedOrRollback(
                    id = record.id,
                    totalDeletedFiles = result.totalDeletedFiles,
                    totalFiles = result.totalFiles,
                    directoryStillExists = result.directoryStillExists,
                )
                runCatching { container.libraryRepository.refreshLocalStatusBadges() }
            }
        }
    }

    private fun resolveOrStageDeletionDir(
        coordinator: DownloadCoordinator,
        record: DeletionRecord,
    ): File {
        val existingStaging = record.stagingDirectory?.let(::File)
        if (existingStaging != null && existingStaging.exists()) {
            return existingStaging
        }
        val installDir = File(record.request.installDirectory)
        if (!installDir.exists()) {
            return existingStaging ?: installDir
        }
        val candidateStaging = DownloadCoordinator.buildStagingDirectory(installDir)
        if (candidateStaging != null && !candidateStaging.exists() && !activeDeletionCancelled.get()) {
            if (installDir.renameTo(candidateStaging)) {
                coordinator.setDeletionStagingDirectory(record.id, candidateStaging.path)
                AppLog.i(TAG, "Staged deletion folder to dot-hidden ${candidateStaging.name} for faster FUSE unlink")
                return candidateStaging
            }
        }
        return installDir
    }

    private suspend fun runSingleTransfer(
        app: SteamDepotApp,
        record: TransferRecord,
    ) {
        val container = app.container
        val coordinator = container.downloadCoordinator
        val clientManager = container.steamClientManager
        val request = record.request

        pendingStopAction.set(null)

        if (!container.storageManager.hasAllFilesAccess()) {
            coordinator.finishActive(
                status = TransferStatus.FAILED,
                errorMessage = "All Files Access permission is required before downloading game depots.",
            )
            return
        }

        // Wait cleanly for silent Steam session restore if user tapped Resume right after cold launch
        if (!clientManager.isLoggedIn) {
            val hasSession =
                container.sessionStore.hasSavedSessionSync() || container.sessionStore.resolveHasSavedSession()
            if (hasSession) {
                coordinator.updateActive { current ->
                    current.copy(
                        status = TransferStatus.PREPARING,
                        currentFile = "Reconnecting to Steam...",
                    )
                }
                container.authManager.resumeSavedSession(silent = true)
                withTimeoutOrNull(LOGIN_WAIT_TIMEOUT_MS) {
                    clientManager.connectionState.first { it == ConnectionState.LOGGED_IN }
                }
            }
            if (!clientManager.isLoggedIn) {
                coordinator.finishActive(
                    status = TransferStatus.FAILED,
                    errorMessage = "Not signed into Steam. Sign in and retry.",
                )
                return
            }
        }

        val settings = container.storageManager.settings.first()
        var lastNotifMs = 0L

        val downloader =
            FastDepotDownloader(
                clientManager = clientManager,
                libraryRepository = container.libraryRepository,
                probeCacheFile = container.storageManager.cdnProbeCacheFile(),
            )

        try {
            downloader.download(
                request = request,
                maxConcurrentDownloads = settings.maxConcurrentDownloads,
                overrideCellId = settings.downloadRegionCellId,
            ) { snap ->
                if (pendingStopAction.get() != null) return@download
                coordinator.updateActive { current ->
                    current.copy(
                        status = snap.status,
                        activeDepotId = snap.activeDepotId ?: current.activeDepotId,
                        progressFraction =
                            if (snap.totalBytes > 0L) snap.progressFraction else current.progressFraction,
                        downloadedBytes =
                            if (snap.totalBytes > 0L) snap.downloadedBytes else current.downloadedBytes,
                        totalBytes = if (snap.totalBytes > 0L) snap.totalBytes else current.totalBytes,
                        bytesPerSecond = snap.bytesPerSecond,
                        currentFile = snap.currentFile.ifBlank { current.currentFile },
                        activeHost = snap.activeHost.ifBlank { current.activeHost },
                    )
                }

                val now = System.currentTimeMillis()
                if (now - lastNotifMs >= 1_000L) {
                    lastNotifMs = now
                    val pct = (snap.progressFraction * 100).toInt().coerceIn(0, 100)
                    val title =
                        when (snap.status) {
                            TransferStatus.PREPARING -> "Preparing ${request.gameName}..."
                            TransferStatus.VALIDATING -> "Verifying ${request.gameName}..."
                            else -> "${request.gameName} · $pct% (${Formatters.formatSpeed(snap.bytesPerSecond)})"
                        }
                    updateDownloadNotification(
                        title = title,
                        progressPercent = pct,
                        indeterminate = snap.totalBytes <= 0L,
                    )
                }
            }

            val stopAction = pendingStopAction.getAndSet(null)
            if (stopAction != null) {
                finalizeStopAction(stopAction, coordinator, request)
            } else {
                coordinator.finishActive(status = TransferStatus.COMPLETED)
                container.libraryRepository.refreshLocalStatusBadges()
            }
        } catch (_: CancellationException) {
            val stopAction = pendingStopAction.getAndSet(null) ?: StopAction.PAUSE
            withContext(NonCancellable) {
                finalizeStopAction(stopAction, coordinator, request)
            }
        } catch (e: Exception) {
            val stopAction = pendingStopAction.getAndSet(null)
            if (stopAction != null) {
                withContext(NonCancellable) {
                    finalizeStopAction(stopAction, coordinator, request)
                }
            } else {
                AppLog.e(TAG, "Depot transfer failed for ${request.gameName}", e)
                coordinator.finishActive(
                    status = TransferStatus.FAILED,
                    errorMessage = e.message ?: "Depot transfer failed.",
                )
            }
        }
    }

    private fun finalizeStopAction(
        stopAction: StopAction,
        coordinator: DownloadCoordinator,
        request: AppDownloadRequest,
    ) {
        when (stopAction) {
            StopAction.PAUSE -> {
                AppLog.i(TAG, "Transfer paused cleanly (checkpoint saved): ${request.gameName}")
                coordinator.pauseCurrentActive()
            }

            StopAction.CANCEL_KEEP_FILES -> {
                AppLog.i(TAG, "Transfer cancelled (keeping files): ${request.gameName}")
                coordinator.finishActive(status = TransferStatus.CANCELLED)
            }

            StopAction.CANCEL_DELETE_FILES -> {
                AppLog.i(TAG, "Transfer cancelled (queueing background deletion): ${request.gameName}")
                val cancelled = coordinator.finishActive(status = TransferStatus.CANCELLED)
                coordinator.startDeletion(
                    request = cancelled?.request ?: request,
                    originalRecord = null,
                )
            }
        }
    }

    private fun startForegroundWithNotification(notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
        inForeground = true
    }

    private fun updateDownloadNotification(
        title: String,
        progressPercent: Int,
        indeterminate: Boolean,
    ) {
        val nm = getSystemService(NotificationManager::class.java)
        nm.notify(NOTIFICATION_ID, buildDownloadNotification(title, progressPercent, indeterminate))
    }

    private fun cancelSecondaryDeletionNotification() {
        runCatching {
            val nm = getSystemService(NotificationManager::class.java)
            nm?.cancel(DELETION_NOTIFICATION_ID)
        }
    }

    private fun buildDownloadNotification(
        title: String,
        progressPercent: Int,
        indeterminate: Boolean,
    ): Notification {
        val openIntent =
            PendingIntent.getActivity(
                this,
                0,
                Intent(this, MainActivity::class.java),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        val pauseIntent =
            PendingIntent.getService(
                this,
                1,
                Intent(this, DepotDownloadService::class.java).setAction(ACTION_PAUSE_ACTIVE),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        val cancelIntent =
            PendingIntent.getService(
                this,
                2,
                Intent(this, DepotDownloadService::class.java)
                    .setAction(ACTION_CANCEL_ACTIVE)
                    .putExtra(EXTRA_DELETE_FILES, false),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        return NotificationCompat
            .Builder(this, SteamDepotApp.CHANNEL_DOWNLOADS)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle(title)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setProgress(100, progressPercent, indeterminate)
            .setContentIntent(openIntent)
            .addAction(0, "Pause", pauseIntent)
            .addAction(0, "Cancel", cancelIntent)
            .build()
    }

    private fun buildDeletionNotification(
        title: String,
        progressPercent: Int,
        indeterminate: Boolean,
        deletionId: String?,
    ): Notification {
        val openIntent =
            PendingIntent.getActivity(
                this,
                0,
                Intent(this, MainActivity::class.java),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        val stopDeleteIntent =
            PendingIntent.getService(
                this,
                3,
                Intent(this, DepotDownloadService::class.java)
                    .setAction(ACTION_CANCEL_DELETION)
                    .apply {
                        if (deletionId != null) putExtra(EXTRA_DELETION_ID, deletionId)
                    },
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        return NotificationCompat
            .Builder(this, SteamDepotApp.CHANNEL_DOWNLOADS)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle(title)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setProgress(100, progressPercent, indeterminate)
            .setContentIntent(openIntent)
            .addAction(0, "Stop", stopDeleteIntent)
            .build()
    }
}
