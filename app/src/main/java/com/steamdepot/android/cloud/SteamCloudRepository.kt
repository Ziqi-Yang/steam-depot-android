package com.steamdepot.android.cloud

import com.steamdepot.android.logging.AppLog
import com.steamdepot.android.steam.SteamClientManager
import com.steamdepot.android.storage.StorageManager
import com.steamdepot.android.util.Formatters
import com.steamdepot.android.util.Formatters.toHexString
import `in`.dragonbra.javasteam.enums.EResult
import `in`.dragonbra.javasteam.protobufs.steamclient.Enums.ECloudStoragePersistState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.future.await
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.Date

data class CloudInspectResult(
    val entries: List<CloudSyncEntry>,
    val snapshots: List<SaveSnapshot>,
    val localTargetLabel: String,
)

class SteamCloudRepository(
    private val clientManager: SteamClientManager,
    private val storageManager: StorageManager,
    private val backupManager: SaveBackupManager,
) {
    companion object {
        private const val TAG = "SteamCloud"
        private const val MACHINE_NAME = "SteamDepot-Android"
    }

    suspend fun inspectAppCloud(appId: Int): CloudInspectResult =
        withContext(Dispatchers.IO) {
            val binding = storageManager.saveBindingFor(appId)
            val fallbackDir = storageManager.defaultSaveDir(appId)
            val localFiles = storageManager.readLocalFiles(appId, binding, fallbackDir)
            val cloudFiles =
                if (clientManager.isLoggedIn) {
                    listCloudFiles(appId)
                } else {
                    emptyList()
                }
            val syncEntries = CloudDiffCalculator.computeSyncEntries(cloudFiles, localFiles)
            val snapshots = backupManager.listSnapshots(appId, storageManager.backupRootDir(appId))
            val label =
                binding?.displayLabel?.takeIf { it.isNotBlank() }
                    ?: binding?.directoryPath
                    ?: fallbackDir.absolutePath

            CloudInspectResult(
                entries = syncEntries,
                snapshots = snapshots,
                localTargetLabel = label,
            )
        }

    suspend fun listCloudFiles(appId: Int): List<CloudFileEntry> =
        withContext(Dispatchers.IO) {
            AppLog.i(TAG, "Fetching Steam Cloud file list for AppID $appId")
            val changeList = clientManager.cloud.getAppFileListChange(appId, 0).await()
            val prefixes = changeList.pathPrefixes
            changeList.files
                .filter { file ->
                    file.persistState == ECloudStoragePersistState.k_ECloudStoragePersistStatePersisted
                }.map { file ->
                    val prefix =
                        if (file.pathPrefixIndex in prefixes.indices) {
                            prefixes[file.pathPrefixIndex]
                        } else {
                            ""
                        }
                    CloudFileEntry(
                        filename = file.filename,
                        pathPrefix = prefix,
                        sizeBytes = file.rawFileSize.toLong(),
                        sha1Hex = file.shaFile.toHexString(),
                        timestampMs = file.timestamp.time,
                    )
                }
        }

    suspend fun pullCloudSaves(
        appId: Int,
        filesToPull: List<CloudFileEntry>,
        onProgress: (completed: Int, total: Int, currentFile: String) -> Unit = { _, _, _ -> },
    ): SaveSnapshot? =
        withContext(Dispatchers.IO) {
            if (filesToPull.isEmpty()) return@withContext null
            val settings = storageManager.settings.first()
            val binding = storageManager.saveBindingFor(appId)
            val fallbackDir = storageManager.defaultSaveDir(appId)

            var snapshot: SaveSnapshot? = null
            if (settings.autoSnapshotBeforeSync) {
                val existingLocal = storageManager.readLocalFiles(appId, binding, fallbackDir)
                snapshot =
                    backupManager.createSnapshot(
                        appId = appId,
                        backupDir = storageManager.backupRootDir(appId),
                        localFiles = existingLocal,
                        reason = "pre_pull",
                        retentionCount = settings.snapshotRetentionCount,
                    )
            }

            filesToPull.forEachIndexed { index, cloudFile ->
                onProgress(index, filesToPull.size, cloudFile.normalizedRelativePath)
                val bytes = downloadCloudFile(appId, cloudFile)
                storageManager.writeLocalFile(
                    relativePath = cloudFile.normalizedRelativePath,
                    data = bytes,
                    binding = binding,
                    fallbackDir = fallbackDir,
                    lastModifiedMs = cloudFile.timestampMs,
                )
            }
            onProgress(filesToPull.size, filesToPull.size, "")
            AppLog.i(TAG, "Pulled ${filesToPull.size} Steam Cloud file(s) for AppID $appId")
            snapshot
        }

    suspend fun pushLocalSaves(
        appId: Int,
        candidates: List<CloudUploadCandidate>,
        onProgress: (completed: Int, total: Int, currentFile: String) -> Unit = { _, _, _ -> },
    ): SaveSnapshot? =
        withContext(Dispatchers.IO) {
            if (candidates.isEmpty()) return@withContext null
            val settings = storageManager.settings.first()
            val binding = storageManager.saveBindingFor(appId)
            val fallbackDir = storageManager.defaultSaveDir(appId)
            val localFiles = storageManager.readLocalFiles(appId, binding, fallbackDir)

            var snapshot: SaveSnapshot? = null
            if (settings.autoSnapshotBeforeSync) {
                snapshot =
                    backupManager.createSnapshot(
                        appId = appId,
                        backupDir = storageManager.backupRootDir(appId),
                        localFiles = localFiles,
                        reason = "pre_push",
                        retentionCount = settings.snapshotRetentionCount,
                    )
            }

            val cloud = clientManager.cloud
            val batch =
                cloud
                    .beginAppUploadBatch(
                        appId = appId,
                        machineName = MACHINE_NAME,
                        filesToUpload = candidates.map { it.fullCloudPath },
                        filesToDelete = emptyList(),
                        clientId = 0L,
                        appBuildId = 0L,
                    ).await()
            val batchId = batch.batchID
            AppLog.i(TAG, "Started Steam Cloud upload batch $batchId (${candidates.size} files)")

            try {
                candidates.forEachIndexed { index, candidate ->
                    onProgress(index, candidates.size, candidate.relativePath)
                    val localFile =
                        localFiles[candidate.relativePath]
                            ?: error("Local save file missing: ${candidate.relativePath}")
                    val data = localFile.bytesProvider()
                    val sha = Formatters.sha1Bytes(data)

                    val uploadInfo =
                        cloud
                            .beginFileUpload(
                                appId = appId,
                                fileSize = data.size,
                                rawFileSize = data.size,
                                fileSha = sha,
                                timestamp = Date(),
                                filename = candidate.fullCloudPath,
                                uploadBatchId = batchId,
                            ).await()

                    for (block in uploadInfo.blockRequests) {
                        val protocol = if (block.useHttps) "https" else "http"
                        val url = "$protocol://${block.urlHost}${block.urlPath}"
                        val start = block.blockOffset.toInt()
                        val end = (block.blockOffset + block.blockLength).toInt().coerceAtMost(data.size)
                        val slice = if (start == 0 && end == data.size) data else data.copyOfRange(start, end)
                        val body = slice.toRequestBody("application/octet-stream".toMediaType())
                        val reqBuilder = Request.Builder().url(url).put(body)
                        for (header in block.requestHeaders) {
                            reqBuilder.addHeader(header.name, header.value)
                        }
                        clientManager.httpClient.newCall(reqBuilder.build()).execute().use { response ->
                            if (!response.isSuccessful) {
                                error("Cloud upload HTTP ${response.code} for ${candidate.relativePath}")
                            }
                        }
                    }

                    val committed =
                        cloud
                            .commitFileUpload(
                                transferSucceeded = true,
                                appId = appId,
                                fileSha = sha,
                                filename = candidate.fullCloudPath,
                            ).await()
                    if (!committed) {
                        error("Steam rejected commit for ${candidate.relativePath}")
                    }
                }
                onProgress(candidates.size, candidates.size, "")
                cloud
                    .completeAppUploadBatch(
                        appId = appId,
                        batchId = batchId,
                        batchEResult = EResult.OK,
                    ).await()
                AppLog.i(TAG, "Completed Steam Cloud upload batch $batchId")
                snapshot
            } catch (e: Exception) {
                runCatching {
                    cloud
                        .completeAppUploadBatch(
                            appId = appId,
                            batchId = batchId,
                            batchEResult = EResult.Fail,
                        ).await()
                }
                throw e
            }
        }

    suspend fun restoreSnapshot(
        appId: Int,
        snapshot: SaveSnapshot,
    ): Int =
        withContext(Dispatchers.IO) {
            val binding = storageManager.saveBindingFor(appId)
            val fallbackDir = storageManager.defaultSaveDir(appId)
            val entries = backupManager.readSnapshotEntries(snapshot.file)
            for ((relativePath, bytes) in entries) {
                storageManager.writeLocalFile(
                    relativePath = relativePath,
                    data = bytes,
                    binding = binding,
                    fallbackDir = fallbackDir,
                )
            }
            AppLog.i(TAG, "Restored ${entries.size} file(s) from snapshot ${snapshot.id}")
            entries.size
        }

    suspend fun deleteLocalSaves(
        appId: Int,
        relativePaths: List<String>,
        createSnapshotFirst: Boolean,
    ): Pair<Int, SaveSnapshot?> =
        withContext(Dispatchers.IO) {
            if (relativePaths.isEmpty()) return@withContext 0 to null
            val settings = storageManager.settings.first()
            val binding = storageManager.saveBindingFor(appId)
            val fallbackDir = storageManager.defaultSaveDir(appId)

            var snapshot: SaveSnapshot? = null
            if (createSnapshotFirst) {
                val existingLocal = storageManager.readLocalFiles(appId, binding, fallbackDir)
                val subset = existingLocal.filterKeys { it in relativePaths }
                if (subset.isNotEmpty()) {
                    snapshot =
                        backupManager.createSnapshot(
                            appId = appId,
                            backupDir = storageManager.backupRootDir(appId),
                            localFiles = subset,
                            reason = "pre_delete",
                            retentionCount = settings.snapshotRetentionCount,
                        )
                }
            }

            var deletedCount = 0
            for (path in relativePaths) {
                if (storageManager.deleteLocalFile(path, binding, fallbackDir)) {
                    deletedCount += 1
                }
            }
            AppLog.i(TAG, "Deleted $deletedCount local save file(s) for AppID $appId")
            deletedCount to snapshot
        }

    private suspend fun downloadCloudFile(
        appId: Int,
        cloudFile: CloudFileEntry,
    ): ByteArray {
        val fullCloudPath = cloudFile.fullCloudPath
        val downloadInfo = clientManager.cloud.clientFileDownload(appId, fullCloudPath).await()
        if (downloadInfo.isExplicitDelete) {
            error("Cloud file $fullCloudPath is marked as deleted on Steam Cloud.")
        }
        val protocol = if (downloadInfo.useHttps) "https" else "http"
        val url = "$protocol://${downloadInfo.urlHost}${downloadInfo.urlPath}"
        val reqBuilder = Request.Builder().url(url).get()
        for (header in downloadInfo.requestHeaders) {
            reqBuilder.addHeader(header.name, header.value)
        }
        val wireBytes =
            clientManager.httpClient.newCall(reqBuilder.build()).execute().use { response ->
                if (!response.isSuccessful) {
                    error("Cloud download failed for $fullCloudPath (HTTP ${response.code})")
                }
                response.body.bytes()
            }
        val expectedSha = downloadInfo.shaFile.toHexString().ifBlank { cloudFile.sha1Hex }
        val decoded =
            SteamCloudPayloadDecoder.decode(
                wireBytes = wireBytes,
                transferSize = downloadInfo.fileSize,
                expectedRawSize = downloadInfo.rawFileSize.takeIf { it > 0 } ?: cloudFile.sizeBytes.toInt(),
                expectedSha1Hex = expectedSha,
            )
        AppLog.d(
            TAG,
            "Decoded cloud file ${cloudFile.normalizedRelativePath}: " +
                "wire=${wireBytes.size}B -> raw=${decoded.size}B (expected=${downloadInfo.rawFileSize}B)",
        )
        return decoded
    }
}
