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
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File
import java.util.UUID

class DownloadCoordinator(
    private val context: Context,
) {
    private val _state = MutableStateFlow(DownloadQueueState())
    val state: StateFlow<DownloadQueueState> = _state.asStateFlow()

    fun enqueue(request: AppDownloadRequest): TransferRecord {
        val record =
            TransferRecord(
                id = UUID.randomUUID().toString(),
                request = request,
                status = TransferStatus.QUEUED,
            )
        _state.update { current ->
            current.copy(queued = current.queued + record)
        }
        val intent = Intent(context, DepotDownloadService::class.java).setAction(DepotDownloadService.ACTION_PROCESS)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.startForegroundService(intent)
        } else {
            context.startService(intent)
        }
        return record
    }

    fun cancelActive() {
        val intent = Intent(context, DepotDownloadService::class.java).setAction(DepotDownloadService.ACTION_CANCEL_ACTIVE)
        context.startService(intent)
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

    internal fun finishActive(
        status: TransferStatus,
        errorMessage: String? = null,
    ) {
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
            current.copy(
                active = null,
                history = listOf(finished) + current.history.take(30),
            )
        }
    }
}

class DepotDownloadService : Service() {
    companion object {
        private const val TAG = "DepotDownloadSvc"
        private const val NOTIFICATION_ID = 4101
        const val ACTION_PROCESS = "com.steamdepot.android.action.PROCESS_DOWNLOADS"
        const val ACTION_CANCEL_ACTIVE = "com.steamdepot.android.action.CANCEL_ACTIVE"
    }

    private val serviceScope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    @Volatile
    private var activeJob: Job? = null

    @Volatile
    private var activeDownloader: DepotDownloader? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(
        intent: Intent?,
        flags: Int,
        startId: Int,
    ): Int {
        when (intent?.action) {
            ACTION_CANCEL_ACTIVE -> {
                AppLog.i(TAG, "Cancellation requested for active depot transfer")
                runCatching { activeDownloader?.close() }
                activeJob?.cancel()
            }

            else -> {
                startForegroundWithNotification("Preparing Steam depot transfer...", 0, true)
                processQueueIfIdle()
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        runCatching { activeDownloader?.close() }
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun processQueueIfIdle() {
        if (activeJob?.isActive == true) return
        val app = application as SteamDepotApp
        val coordinator = app.container.downloadCoordinator
        val next = coordinator.takeNextQueued()
        if (next == null) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return
        }

        activeJob =
            serviceScope.launch {
                runSingleTransfer(app, next)
                processQueueIfIdle()
            }
    }

    private suspend fun runSingleTransfer(
        app: SteamDepotApp,
        record: TransferRecord,
    ) {
        val container = app.container
        val coordinator = container.downloadCoordinator
        val clientManager = container.steamClientManager
        val request = record.request

        if (!clientManager.isLoggedIn) {
            coordinator.finishActive(
                status = TransferStatus.FAILED,
                errorMessage = "Not signed into Steam. Sign in and retry.",
            )
            return
        }

        val licenses = clientManager.licenses.value
        val settings = container.storageManager.settings.first()
        File(request.installDirectory).mkdirs()

        val downloadParentJob = Job()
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
        activeDownloader = downloader

        val listener =
            object : IDownloadListener {
                override fun onDownloadStarted(item: `in`.dragonbra.javasteam.depotdownloader.data.DownloadItem) {
                    AppLog.i(TAG, "Download started: ${request.gameName} (AppID ${item.appId})")
                    coordinator.updateActive {
                        it.copy(status = TransferStatus.DOWNLOADING)
                    }
                    updateNotification(
                        title = "Downloading ${request.gameName}",
                        progressPercent = 0,
                        indeterminate = true,
                    )
                }

                override fun onStatusUpdate(message: String) {
                    AppLog.d(TAG, "Depot status: $message")
                    coordinator.updateActive { it.copy(currentFile = message) }
                }

                override fun onChunkCompleted(
                    depotId: Int,
                    depotPercentComplete: Float,
                    compressedBytes: Long,
                    uncompressedBytes: Long,
                ) {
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
                            if (it.totalBytes > 0L) {
                                it.totalBytes
                            } else if (normalized > 0.01f) {
                                (uncompressedBytes / normalized).toLong()
                            } else {
                                0L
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
            downloader.awaitCompletion()

            coordinator.finishActive(status = TransferStatus.COMPLETED)
            container.libraryRepository.refreshLocalStatusBadges()
        } catch (_: CancellationException) {
            downloadParentJob.cancel()
            coordinator.finishActive(status = TransferStatus.CANCELLED)
        } catch (e: Exception) {
            AppLog.e(TAG, "Depot transfer failed for ${request.gameName}", e)
            coordinator.finishActive(
                status = TransferStatus.FAILED,
                errorMessage = e.message ?: "Depot transfer failed.",
            )
        } finally {
            activeDownloader = null
            runCatching { downloader.close() }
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
        val cancelIntent =
            PendingIntent.getService(
                this,
                1,
                Intent(this, DepotDownloadService::class.java).setAction(ACTION_CANCEL_ACTIVE),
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
            .addAction(0, "Cancel", cancelIntent)
            .build()
    }
}
