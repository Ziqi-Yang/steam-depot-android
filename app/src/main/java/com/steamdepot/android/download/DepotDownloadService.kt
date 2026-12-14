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
    private val stateStorageFile: File? = null,
    private val legacyPausedStorageFile: File? = null,
    private val deleteDirectory: (File) -> Unit = { dir -> safeDeleteDownloadDirectory(dir) },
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
        stateStorageFile = File(context.filesDir, "downloads_state_v1.json"),
        legacyPausedStorageFile = File(context.filesDir, "paused_downloads_v1.json"),
        verifyExecutor = verifyExecutor,
    )

    companion object {
        private const val TAG = "DownloadCoord"
        private const val ACTIVE_PERSIST_INTERVAL_MS = 3_000L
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
            val normalized = runCatching { dir.canonicalFile }.getOrElse { dir.absoluteFile }
            val path = normalized.path
            // Safety guard: never wipe root storage or top-level Download/SteamDepot folders
            if (
                path == "/" ||
                path.endsWith("/Download") ||
                path.endsWith("/Downloads") ||
                path.endsWith("/SteamDepot") ||
                path.endsWith("/SteamDepot/games")
            ) {
                AppLog.w(TAG, "Refusing to recursively delete protected directory: $path")
                return
            }
            if (normalized.exists()) {
                runCatching { normalized.deleteRecursively() }
                    .onFailure { AppLog.w(TAG, "Failed to delete partial download directory: $path", it) }
            }
        }
    }

    private val coordinatorScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val persistLock = Any()
    private val lastActivePersistMs = AtomicLong(0L)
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
        // If cold-start recovery promoted an interrupted active entry to paused, flush recovered state cleanly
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
        var removed: TransferRecord? = null
        _state.update { current ->
            val target = current.paused.firstOrNull { it.id == id } ?: return@update current
            removed = target
            current.copy(
                paused = current.paused.filterNot { it.id == id },
            )
        }
        persistState()
        val cancelled = removed ?: return
        if (deleteFiles) {
            deleteDirectory(File(cancelled.request.installDirectory))
        }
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
        var removed: TransferRecord? = null
        _state.update { current ->
            val target = current.failed.firstOrNull { it.id == id } ?: return@update current
            removed = target
            current.copy(failed = current.failed.filterNot { it.id == id })
        }
        persistState()
        val dismissed = removed ?: return
        if (deleteFiles) {
            deleteDirectory(File(dismissed.request.installDirectory))
        }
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
     * Removes any download records matching `(appId, installDirectory)` and deletes the directory
     * from storage. Other platform copies of the same game in separate folders are left untouched.
     */
    fun deleteInstallation(
        appId: Int,
        installDirectory: String,
    ) {
        val key = appId to InstalledGameInspector.normalizePath(installDirectory)
        val active = _state.value.active
        if (active != null && targetKey(active.request) == key) {
            cancelActive(deleteFiles = true)
            return
        }
        _state.update { current ->
            current.copy(
                queued = current.queued.filterNot { targetKey(it.request) == key },
                paused = current.paused.filterNot { targetKey(it.request) == key },
                failed = current.failed.filterNot { targetKey(it.request) == key },
                completed = current.completed.filterNot { targetKey(it.request) == key },
            )
        }
        persistState()
        deleteDirectory(File(installDirectory))
    }

    fun removeCompleted(
        id: String,
        deleteFiles: Boolean = false,
    ) {
        var removed: TransferRecord? = null
        _state.update { current ->
            val target = current.completed.firstOrNull { it.id == id } ?: return@update current
            removed = target
            current.copy(completed = current.completed.filterNot { it.id == id })
        }
        persistState()
        val target = removed ?: return
        if (deleteFiles) {
            deleteDirectory(File(target.request.installDirectory))
        }
    }

    fun removeQueued(id: String) {
        _state.update { current ->
            current.copy(queued = current.queued.filterNot { it.id == id })
        }
        persistState()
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
     * Recovers persisted transfers when the process starts fresh (after crash, kill, or reboot):
     * - Any previously `active` transfer is automatically promoted to `paused` so the user
     *   immediately sees it on DownloadsScreen with Resume/Cancel controls.
     * - Reconciles paused/failed byte progress with on-disk `.DepotDownloader/resume_*_v1.json`.
     * - Prunes completed entries whose install folder was deleted externally.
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
            snapshot.completed.isNotEmpty()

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
        private const val WAKELOCK_TIMEOUT_MS = 4L * 60L * 60L * 1000L // 4 hours safety ceiling
        private const val LOGIN_WAIT_TIMEOUT_MS = 20_000L
        const val ACTION_PROCESS = "com.steamdepot.android.action.PROCESS_DOWNLOADS"
        const val ACTION_PAUSE_ACTIVE = "com.steamdepot.android.action.PAUSE_ACTIVE"
        const val ACTION_CANCEL_ACTIVE = "com.steamdepot.android.action.CANCEL_ACTIVE"
        const val EXTRA_DELETE_FILES = "com.steamdepot.android.extra.DELETE_FILES"
    }

    private enum class StopAction {
        PAUSE,
        CANCEL_KEEP_FILES,
        CANCEL_DELETE_FILES,
    }

    private val serviceScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val activeTransferJob = AtomicReference<Job?>(null)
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

            else -> {
                startForegroundWithNotification("Preparing Steam depot transfer...", 0, true)
                processQueueIfIdle()
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        pendingStopAction.compareAndSet(null, StopAction.PAUSE)
        activeTransferJob.getAndSet(null)?.cancel()
        runCatching {
            val app = application as? SteamDepotApp
            app?.container?.downloadCoordinator?.pauseCurrentActive()
        }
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
                        serviceScope.launch {
                            DownloadCoordinator.safeDeleteDownloadDirectory(File(finished.request.installDirectory))
                        }
                    }
                }
            }
            processQueueIfIdle()
        }
    }

    private fun processQueueIfIdle() {
        if (activeTransferJob.get()?.isActive == true) return
        val app = application as SteamDepotApp
        val coordinator = app.container.downloadCoordinator
        val next = coordinator.takeNextQueued()
        if (next == null) {
            releaseWakeLock()
            if (inForeground) {
                stopForeground(STOP_FOREGROUND_REMOVE)
                inForeground = false
            }
            stopSelf()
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
                    updateNotification(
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
                AppLog.i(TAG, "Transfer cancelled (deleting partial files): ${request.gameName}")
                coordinator.finishActive(status = TransferStatus.CANCELLED)
                DownloadCoordinator.safeDeleteDownloadDirectory(File(request.installDirectory))
            }
        }
    }

    private fun startForegroundWithNotification(
        title: String,
        progressPercent: Int,
        indeterminate: Boolean,
    ) {
        val notification = buildNotification(title, progressPercent, indeterminate)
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

    private fun updateNotification(
        title: String,
        progressPercent: Int,
        indeterminate: Boolean,
    ) {
        val nm = getSystemService(NotificationManager::class.java)
        nm.notify(NOTIFICATION_ID, buildNotification(title, progressPercent, indeterminate))
    }

    private fun buildNotification(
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
}
