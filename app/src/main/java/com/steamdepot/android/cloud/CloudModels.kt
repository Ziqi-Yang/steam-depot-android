package com.steamdepot.android.cloud

import java.io.File

data class CloudFileEntry(
    val filename: String,
    val pathPrefix: String,
    val sizeBytes: Long,
    val sha1Hex: String,
    val timestampMs: Long,
) {
    /** Full Steam Cloud path sent to SteamCloud RPCs. */
    val fullCloudPath: String
        get() =
            when {
                pathPrefix.isEmpty() -> filename
                pathPrefix.endsWith("/") -> "$pathPrefix$filename"
                else -> "$pathPrefix/$filename"
            }

    /** Relative path safe for writing under a local game saves directory. */
    val normalizedRelativePath: String
        get() = filename.replace('\\', '/').trimStart('/')
}

enum class SaveSyncState {
    SYNCED,
    CLOUD_ONLY,
    LOCAL_ONLY,
    LOCAL_NEWER,
    CLOUD_NEWER,
}

data class CloudSyncEntry(
    val relativePath: String,
    val pathPrefix: String,
    val cloudFile: CloudFileEntry?,
    val localSizeBytes: Long?,
    val localModifiedMs: Long?,
    val localSha1Hex: String?,
    val syncState: SaveSyncState,
)

data class CloudUploadCandidate(
    val relativePath: String,
    val fullCloudPath: String,
    val sizeBytes: Long,
    val sha1Hex: String,
    val isOverwrite: Boolean,
)

data class SaveSnapshot(
    val id: String,
    val appId: Int,
    val file: File,
    val createdAtMs: Long,
    val reason: String,
    val fileCount: Int,
    val sizeBytes: Long,
)
