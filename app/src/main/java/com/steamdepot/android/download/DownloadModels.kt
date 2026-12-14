package com.steamdepot.android.download

import kotlinx.serialization.Serializable

@Serializable
enum class TransferStatus {
    QUEUED,
    PREPARING,
    VALIDATING,
    DOWNLOADING,
    PAUSED,
    COMPLETED,
    FAILED,
    CANCELLED,
}

@Serializable
data class AppDownloadRequest(
    val appId: Int,
    val gameName: String,
    val installDirectory: String,
    val os: String = "windows",
    val branch: String = "public",
    val branchPassword: String? = null,
    val depotIds: List<Int> = emptyList(),
    val manifestIds: List<Long> = emptyList(),
    val verify: Boolean = true,
)

@Serializable
data class TransferRecord(
    val id: String,
    val request: AppDownloadRequest,
    val status: TransferStatus,
    val progressFraction: Float = 0f,
    val downloadedBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val bytesPerSecond: Long = 0L,
    val currentFile: String = "",
    val activeDepotId: Int? = null,
    val activeHost: String = "",
    val errorMessage: String? = null,
    val completedAtMs: Long = 0L,
)

@Serializable
data class PersistedDownloadState(
    val version: Int = 1,
    val active: TransferRecord? = null,
    val queued: List<TransferRecord> = emptyList(),
    val paused: List<TransferRecord> = emptyList(),
    val failed: List<TransferRecord> = emptyList(),
    val completed: List<TransferRecord> = emptyList(),
)

data class DownloadQueueState(
    val active: TransferRecord? = null,
    val queued: List<TransferRecord> = emptyList(),
    val paused: List<TransferRecord> = emptyList(),
    val failed: List<TransferRecord> = emptyList(),
    val completed: List<TransferRecord> = emptyList(),
) {
    val activeCount: Int
        get() = (if (active != null) 1 else 0) + queued.size

    val pausedCount: Int
        get() = paused.size

    val badgeCount: Int
        get() = activeCount + pausedCount + failed.size
}
