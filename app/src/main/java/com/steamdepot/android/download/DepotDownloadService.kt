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
import androidx.core.app.NotificationCompat
import com.steamdepot.android.MainActivity
import com.steamdepot.android.R
import com.steamdepot.android.SteamDepotApp
import com.steamdepot.android.logging.AppLog
import com.steamdepot.android.util.Formatters
import `in`.dragonbra.javasteam.depotdownloader.DepotDownloader
import `in`.dragonbra.javasteam.depotdownloader.IDownloadListener
import `in`.dragonbra.javasteam.depotdownloader.data.AppItem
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
import kotlinx.coroutines.future.await
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import java.io.File
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.coroutineContext

class DownloadCoordinator internal constructor(
    private val serviceLauncher: (action: String, deleteFiles: Boolean) -> Unit,
    private val pausedStorageFile: File? = null,
    private val deleteDirectory: (File) -> Unit = { dir -> safeDeleteDownloadDirectory(dir) },
) {
    constructor(context: Context) : this(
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
        pausedStorageFile = File(context.filesDir, "paused_downloads_v1.json"),
    )

    companion object {
        private const val TAG = "DownloadCoord"
        private val json =
            Json {
                ignoreUnknownKeys = true
                encodeDefaults = true
            }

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

    private val _state = MutableStateFlow(DownloadQueueState(paused = loadPersistedPaused()))
    val state: StateFlow<DownloadQueueState> = _state.asStateFlow()

    fun enqueue(request: AppDownloadRequest): TransferRecord {
        val record =
            TransferRecord(
                id = UUID.randomUUID().toString(),
                request = request,
                status = TransferStatus.QUEUED,
            )
        _state.update { current ->
            // If the same app was previously paused, remove the stale paused entry
            val filteredPaused =
                current.paused.filterNot {
                    it.request.appId == request.appId && it.request.installDirectory == request.installDirectory
                }
            current.copy(
                queued = current.queued + record,
                paused = filteredPaused,
            )
        }
        persistPaused()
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
                    currentFile = "Resuming & verifying existing chunks...",
                )
            resumedRecord = queuedItem
            current.copy(
                paused = current.paused.filterNot { it.id == id },
                queued = current.queued + queuedItem,
            )
        }
        if (resumedRecord != null) {
            persistPaused()
            serviceLauncher(DepotDownloadService.ACTION_PROCESS, false)
        }
        return resumedRecord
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
            val cancelledRecord =
                target.copy(
                    status = TransferStatus.CANCELLED,
                    bytesPerSecond = 0L,
                    currentFile = "",
                    completedAtMs = System.currentTimeMillis(),
                )
            current.copy(
                paused = current.paused.filterNot { it.id == id },
                history = listOf(cancelledRecord) + current.history.take(30),
            )
        }
        persistPaused()
        val cancelled = removed ?: return
        if (deleteFiles) {
            deleteDirectory(File(cancelled.request.installDirectory))
        }
    }

    fun retryFailed(id: String): TransferRecord? {
        val target = _state.value.history.firstOrNull { it.id == id } ?: return null
        _state.update { current ->
            current.copy(history = current.history.filterNot { it.id == id })
        }
        return enqueue(target.request.copy(verify = true))
    }

    fun removeQueued(id: String) {
        _state.update { current ->
            current.copy(queued = current.queued.filterNot { it.id == id })
        }
    }

    fun clearHistory() {
        _state.update { current -> current.copy(history = emptyList()) }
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
        return next
    }

    internal fun updateActive(transform: (TransferRecord) -> TransferRecord) {
        _state.update { current ->
            val act = current.active ?: return@update current
            current.copy(active = transform(act))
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
            current.copy(
                active = null,
                paused = listOf(paused) + current.paused.filterNot { it.id == paused.id },
            )
        }
        if (pausedRecord != null) {
            persistPaused()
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
                    bytesPerSecond = 0L,
                    errorMessage = errorMessage,
                    completedAtMs = System.currentTimeMillis(),
                )
            finishedRecord = finished
            current.copy(
                active = null,
                history = listOf(finished) + current.history.take(30),
            )
        }
        return finishedRecord
    }

    private fun loadPersistedPaused(): List<TransferRecord> {
        val file = pausedStorageFile ?: return emptyList()
        if (!file.exists()) return emptyList()
        return runCatching {
            json.decodeFromString<List<TransferRecord>>(file.readText()).map {
                it.copy(status = TransferStatus.PAUSED, bytesPerSecond = 0L)
            }
        }.getOrDefault(emptyList())
    }

    private fun persistPaused() {
        val file = pausedStorageFile ?: return
        val snapshot = _state.value.paused
        runCatching {
            if (snapshot.isEmpty()) {
                if (file.exists()) file.delete()
            } else {
                file.parentFile?.mkdirs()
                file.writeText(json.encodeToString(snapshot))
            }
        }
    }
}

class DepotDownloadService : Service() {
    companion object {
        private const val TAG = "DepotDownloadSvc"
        private const val NOTIFICATION_ID = 4101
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
    private val activeCompletionFuture = AtomicReference<CompletableFuture<Void>?>(null)
    private val activeDownloader = AtomicReference<DepotDownloader?>(null)
    private val pendingStopAction = AtomicReference<StopAction?>(null)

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
        runCatching { activeCompletionFuture.getAndSet(null)?.cancel(true) }
        runCatching { activeDownloader.getAndSet(null)?.close() }
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun handleStopRequest(action: StopAction) {
        val currentJob = activeTransferJob.get()
        if (currentJob != null && currentJob.isActive) {
            pendingStopAction.set(action)
            runCatching { activeCompletionFuture.get()?.cancel(true) }
            runCatching { activeDownloader.get()?.close() }
            currentJob.cancel(CancellationException("Transfer stopped by user: $action"))
        } else {
            // Fallback in case the coordinator still holds a stale active record with no live job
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
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return
        }

        val job =
            serviceScope.launch {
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

        if (!clientManager.isLoggedIn) {
            coordinator.finishActive(
                status = TransferStatus.FAILED,
                errorMessage = "Not signed into Steam. Sign in and retry.",
            )
            return
        }

        val licenses = clientManager.licenses.value
        val settings = container.storageManager.settings.first()
        val installDir = File(request.installDirectory)
        if (!installDir.exists() && !installDir.mkdirs()) {
            coordinator.finishActive(
                status = TransferStatus.FAILED,
                errorMessage = "Cannot create destination folder: ${request.installDirectory}",
            )
            return
        }

        val downloadParentJob = Job(coroutineContext[Job])
        var lastSpeedSampleMs = System.currentTimeMillis()
        var lastSampledBytes = 0L
        var lastNotifMs = 0L

        val downloader =
            DepotDownloader(
                steamClient = clientManager.client,
                licenses = licenses,
                debug = false,
                useLanCache = false,
                maxDownloads = settings.maxConcurrentDownloads,
                maxFileWrites = 1,
                androidEmulation = request.os.equals("windows", ignoreCase = true),
                parentJob = downloadParentJob,
            )
        activeDownloader.set(downloader)
        val completionFuture = downloader.getCompletion()
        activeCompletionFuture.set(completionFuture)

        val listener =
            object : IDownloadListener {
                override fun onDownloadStarted(item: `in`.dragonbra.javasteam.depotdownloader.data.DownloadItem) {
                    if (pendingStopAction.get() != null) return
                    AppLog.i(TAG, "Download started: ${request.gameName} (AppID ${item.appId})")
                    coordinator.updateActive {
                        it.copy(status = TransferStatus.DOWNLOADING)
                    }
                    updateNotification(
                        title = "Downloading ${request.gameName}",
                        progressPercent = (record.progressFraction * 100).toInt().coerceIn(0, 100),
                        indeterminate = record.progressFraction <= 0f,
                    )
                }

                override fun onStatusUpdate(message: String) {
                    if (pendingStopAction.get() != null) return
                    AppLog.d(TAG, "Depot status: $message")
                    coordinator.updateActive { it.copy(currentFile = message) }
                }

                override fun onChunkCompleted(
                    depotId: Int,
                    depotPercentComplete: Float,
                    compressedBytes: Long,
                    uncompressedBytes: Long,
                ) {
                    if (pendingStopAction.get() != null) return
                    val now = System.currentTimeMillis()
                    val elapsedMs = (now - lastSpeedSampleMs).coerceAtLeast(1L)
                    var speed =
                        coordinator.state.value.active
                            ?.bytesPerSecond ?: 0L
                    if (elapsedMs >= 1_000L) {
                        val delta = (uncompressedBytes - lastSampledBytes).coerceAtLeast(0L)
                        speed = (delta * 1_000L) / elapsedMs
                        lastSpeedSampleMs = now
                        lastSampledBytes = uncompressedBytes
                    }

                    val normalized =
                        if (depotPercentComplete > 1f) {
                            (depotPercentComplete / 100f).coerceIn(0f, 1f)
                        } else {
                            depotPercentComplete.coerceIn(0f, 1f)
                        }

                    coordinator.updateActive {
                        val estimatedTotal =
                            if (it.totalBytes > 0L && uncompressedBytes <= it.totalBytes) {
                                it.totalBytes
                            } else if (normalized > 0.01f) {
                                (uncompressedBytes / normalized).toLong()
                            } else {
                                it.totalBytes
                            }
                        it.copy(
                            status = TransferStatus.DOWNLOADING,
                            activeDepotId = depotId,
                            progressFraction = normalized,
                            downloadedBytes = uncompressedBytes,
                            totalBytes = estimatedTotal,
                            bytesPerSecond = speed,
                        )
                    }

                    if (now - lastNotifMs >= 1_000L) {
                        lastNotifMs = now
                        val pct = (normalized * 100).toInt().coerceIn(0, 100)
                        updateNotification(
                            title = "${request.gameName} · $pct% (${Formatters.formatSpeed(speed)})",
                            progressPercent = pct,
                            indeterminate = false,
                        )
                    }
                }

                override fun onFileCompleted(
                    depotId: Int,
                    fileName: String,
                    depotPercentComplete: Float,
                ) {
                    if (pendingStopAction.get() != null) return
                    coordinator.updateActive {
                        it.copy(
                            activeDepotId = depotId,
                            currentFile = fileName,
                        )
                    }
                }

                override fun onDepotCompleted(
                    depotId: Int,
                    compressedBytes: Long,
                    uncompressedBytes: Long,
                ) {
                    AppLog.i(TAG, "Depot $depotId completed (${Formatters.formatBytes(uncompressedBytes)})")
                }

                override fun onDownloadCompleted(item: `in`.dragonbra.javasteam.depotdownloader.data.DownloadItem) {
                    AppLog.i(TAG, "Completed download for ${request.gameName}")
                }

                override fun onDownloadFailed(
                    item: `in`.dragonbra.javasteam.depotdownloader.data.DownloadItem,
                    error: Throwable,
                ) {
                    if (pendingStopAction.get() != null) return
                    AppLog.e(TAG, "DepotDownloader reported failure for ${request.gameName}", error)
                }
            }

        try {
            downloader.addListener(listener)
            val appItem =
                AppItem(
                    appId = request.appId,
                    installToGameNameDirectory = false,
                    installDirectory = request.installDirectory,
                    branch = request.branch.ifBlank { "public" },
                    branchPassword = request.branchPassword?.takeIf { it.isNotBlank() },
                    os = request.os.lowercase(),
                    osArch = "64",
                    depot = request.depotIds,
                    manifest = request.manifestIds,
                    verify = request.verify,
                )
            downloader.add(appItem)
            downloader.finishAdding()
            // Cancellable await: wakes immediately on Pause/Cancel unlike blocking awaitCompletion()
            completionFuture.await()

            val stopAction = pendingStopAction.getAndSet(null)
            if (stopAction != null) {
                finalizeStopAction(stopAction, coordinator, request)
            } else {
                coordinator.finishActive(status = TransferStatus.COMPLETED)
                container.libraryRepository.refreshLocalStatusBadges()
            }
        } catch (_: CancellationException) {
            downloadParentJob.cancel()
            val stopAction = pendingStopAction.getAndSet(null) ?: StopAction.CANCEL_KEEP_FILES
            withContext(NonCancellable) {
                finalizeStopAction(stopAction, coordinator, request)
            }
        } catch (e: Exception) {
            downloadParentJob.cancel()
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
        } finally {
            activeCompletionFuture.compareAndSet(completionFuture, null)
            activeDownloader.compareAndSet(downloader, null)
            runCatching { downloader.close() }
        }
    }

    private fun finalizeStopAction(
        stopAction: StopAction,
        coordinator: DownloadCoordinator,
        request: AppDownloadRequest,
    ) {
        when (stopAction) {
            StopAction.PAUSE -> {
                AppLog.i(TAG, "Transfer paused: ${request.gameName}")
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
