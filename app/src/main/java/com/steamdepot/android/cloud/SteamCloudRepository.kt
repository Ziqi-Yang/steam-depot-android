package com.steamdepot.android.cloud

import com.steamdepot.android.logging.AppLog
import com.steamdepot.android.steam.SteamClientManager
import com.steamdepot.android.storage.StorageManager
import com.steamdepot.android.util.Formatters
import com.steamdepot.android.util.Formatters.toHexString
import `in`.dragonbra.javasteam.enums.EResult
import `in`.dragonbra.javasteam.enums.ESteamRealm
import `in`.dragonbra.javasteam.protobufs.steamclient.Enums.ECloudStoragePersistState
import `in`.dragonbra.javasteam.protobufs.steamclient.SteammessagesCloudSteamclient.CCloud_AppFileInfo
import `in`.dragonbra.javasteam.protobufs.steamclient.SteammessagesCloudSteamclient.CCloud_ClientFileDownload_Request
import `in`.dragonbra.javasteam.protobufs.steamclient.SteammessagesCloudSteamclient.CCloud_ClientFileDownload_Response
import `in`.dragonbra.javasteam.protobufs.steamclient.SteammessagesCloudSteamclient.CCloud_GetAppFileChangelist_Request
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.future.await
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.Date
import java.util.concurrent.atomic.AtomicInteger

data class CloudInspectResult(
    val entries: List<CloudSyncEntry>,
    val snapshots: List<SaveSnapshot>,
    val localTargetLabel: String,
)

data class CloudPullResult(
    val pulledCount: Int,
    val requestedCount: Int,
    val failedFiles: List<Pair<String, String>> = emptyList(),
    val snapshot: SaveSnapshot? = null,
)

internal sealed class CloudDownloadTarget {
    data object EmptyFile : CloudDownloadTarget()

    data class HttpUrl(
        val url: String,
        val headers: List<Pair<String, String>>,
        val transferSize: Int,
        val rawFileSize: Int,
        val expectedShaHex: String,
    ) : CloudDownloadTarget()
}

class SteamCloudRepository(
    private val clientManager: SteamClientManager,
    private val storageManager: StorageManager,
    private val backupManager: SaveBackupManager,
) {
    companion object {
        private const val TAG = "SteamCloud"
        private const val MACHINE_NAME = "SteamDepot-Android"
        internal const val MAX_CONCURRENT_CLOUD_DOWNLOADS = 6

        /**
         * Maps raw protobuf [CCloud_AppFileInfo] entries to [CloudFileEntry].
         *
         * Crucially checks [CCloud_AppFileInfo.hasPathPrefixIndex] before indexing [pathPrefixes]:
         * JavaSteam's higher-level `AppFileInfo` calls `getPathPrefixIndex()` unconditionally,
         * which returns protobuf's default `0` for root-level files (e.g. Slay the Spire 2's
         * `profile.save`) and falsely prepends `pathPrefixes[0]`, causing `ClientFileDownload` to
         * fail with an empty `url_host`.
         */
        internal fun mapChangelistFiles(
            files: List<CCloud_AppFileInfo>,
            pathPrefixes: List<String>,
        ): List<CloudFileEntry> =
            files
                .filter { file ->
                    file.persistState == ECloudStoragePersistState.k_ECloudStoragePersistStatePersisted
                }.map { file ->
                    val prefix =
                        if (file.hasPathPrefixIndex() && file.pathPrefixIndex in pathPrefixes.indices) {
                            pathPrefixes[file.pathPrefixIndex]
                        } else {
                            ""
                        }
                    CloudFileEntry(
                        filename = file.fileName,
                        pathPrefix = prefix,
                        sizeBytes = file.rawFileSize.toLong(),
                        sha1Hex = file.shaFile.toByteArray().toHexString(),
                        timestampMs = file.timeStamp * 1000L,
                    )
                }

        internal fun resolveDownloadTarget(
            result: EResult,
            body: CCloud_ClientFileDownload_Response.Builder,
            cloudFile: CloudFileEntry,
        ): CloudDownloadTarget {
            val fullCloudPath = cloudFile.fullCloudPath
            if (result != EResult.OK) {
                error("Steam Cloud refused download for $fullCloudPath (EResult.$result)")
            }
            if (body.isExplicitDelete) {
                error("Cloud file $fullCloudPath is marked as deleted on Steam Cloud.")
            }
            if (body.encrypted) {
                error("Cloud file $fullCloudPath is end-to-end encrypted and unsupported.")
            }
            val host = body.urlHost.trim()
            val expectedRawSize = body.rawFileSize.takeIf { it > 0 } ?: cloudFile.sizeBytes.toInt()
            if (host.isEmpty()) {
                if (expectedRawSize == 0 && body.fileSize == 0) {
                    return CloudDownloadTarget.EmptyFile
                }
                error(
                    "Steam Cloud returned an empty download host for $fullCloudPath " +
                        "(EResult.$result, size=${body.rawFileSize}B)",
                )
            }
            val protocol = if (body.useHttps) "https" else "http"
            val rawPath = body.urlPath
            val normalizedPath = if (rawPath.isEmpty() || rawPath.startsWith("/")) rawPath else "/$rawPath"
            val headers = body.requestHeadersList.map { it.name to it.value }
            val expectedSha =
                body.shaFile
                    .toByteArray()
                    .toHexString()
                    .ifBlank { cloudFile.sha1Hex }
            return CloudDownloadTarget.HttpUrl(
                url = "$protocol://$host$normalizedPath",
                headers = headers,
                transferSize = body.fileSize,
                rawFileSize = expectedRawSize,
                expectedShaHex = expectedSha,
            )
        }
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
            val request =
                CCloud_GetAppFileChangelist_Request
                    .newBuilder()
                    .setAppid(appId)
                    .setSyncedChangeNumber(0L)
                    .build()
            val response =
                clientManager.cloudService
                    .getAppFileChangelist(request)
                    .toFuture()
                    .await()
            if (response.result != EResult.OK) {
                error("Failed to list Steam Cloud files for AppID $appId (EResult.${response.result})")
            }
            val body = response.body
            mapChangelistFiles(
                files = body.filesList,
                pathPrefixes = body.pathPrefixesList,
            )
        }

    suspend fun pullCloudSaves(
        appId: Int,
        filesToPull: List<CloudFileEntry>,
        onProgress: (completed: Int, total: Int, currentFile: String) -> Unit = { _, _, _ -> },
    ): CloudPullResult =
        withContext(Dispatchers.IO) {
            if (filesToPull.isEmpty()) {
                return@withContext CloudPullResult(pulledCount = 0, requestedCount = 0)
            }
            val settings = storageManager.settings.first()
            val binding = storageManager.saveBindingFor(appId)
            val fallbackDir = storageManager.defaultSaveDir(appId)

            // Only create an auto-snapshot when at least one pulled file overwrites an existing local file.
            var snapshot: SaveSnapshot? = null
            if (settings.autoSnapshotBeforeSync) {
                val existingLocal = storageManager.readLocalFiles(appId, binding, fallbackDir)
                val willOverwrite = filesToPull.any { it.normalizedRelativePath in existingLocal }
                if (willOverwrite && existingLocal.isNotEmpty()) {
                    snapshot =
                        backupManager.createSnapshot(
                            appId = appId,
                            backupDir = storageManager.backupRootDir(appId),
                            localFiles = existingLocal,
                            reason = "pre_pull",
                            retentionCount = settings.snapshotRetentionCount,
                        )
                }
            }

            val total = filesToPull.size
            val completedCount = AtomicInteger(0)
            val safWriteMutex = Mutex()
            val isSafBinding = !binding?.treeUri.isNullOrBlank()
            val semaphore = Semaphore(MAX_CONCURRENT_CLOUD_DOWNLOADS.coerceAtMost(total.coerceAtLeast(1)))

            onProgress(0, total, filesToPull.first().normalizedRelativePath)

            val outcomes: List<Pair<String, String>?> =
                coroutineScope {
                    filesToPull
                        .map { cloudFile ->
                            async {
                                semaphore.withPermit {
                                    try {
                                        val bytes = downloadCloudFile(appId, cloudFile)
                                        if (isSafBinding) {
                                            safWriteMutex.withLock {
                                                storageManager.writeLocalFile(
                                                    relativePath = cloudFile.normalizedRelativePath,
                                                    data = bytes,
                                                    binding = binding,
                                                    fallbackDir = fallbackDir,
                                                    lastModifiedMs = cloudFile.timestampMs,
                                                )
                                            }
                                        } else {
                                            storageManager.writeLocalFile(
                                                relativePath = cloudFile.normalizedRelativePath,
                                                data = bytes,
                                                binding = binding,
                                                fallbackDir = fallbackDir,
                                                lastModifiedMs = cloudFile.timestampMs,
                                            )
                                        }
                                        val done = completedCount.incrementAndGet()
                                        onProgress(done, total, cloudFile.normalizedRelativePath)
                                        null
                                    } catch (e: CancellationException) {
                                        throw e
                                    } catch (e: Exception) {
                                        AppLog.e(
                                            TAG,
                                            "Failed to pull cloud file ${cloudFile.fullCloudPath} for AppID $appId",
                                            e,
                                        )
                                        val done = completedCount.incrementAndGet()
                                        onProgress(done, total, cloudFile.normalizedRelativePath)
                                        cloudFile.normalizedRelativePath to (e.message ?: "Download failed")
                                    }
                                }
                            }
                        }.awaitAll()
                }

            val failures = outcomes.filterNotNull()
            val pulledCount = total - failures.size
            onProgress(total, total, "")
            AppLog.i(
                TAG,
                "Pulled $pulledCount/$total Steam Cloud file(s) for AppID $appId (failed=${failures.size})",
            )
            CloudPullResult(
                pulledCount = pulledCount,
                requestedCount = total,
                failedFiles = failures,
                snapshot = snapshot,
            )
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

    private suspend fun requestClientFileDownload(
        appId: Int,
        fullCloudPath: String,
        forceProxy: Boolean,
    ) = clientManager.cloudService
        .clientFileDownload(
            CCloud_ClientFileDownload_Request
                .newBuilder()
                .setAppid(appId)
                .setFilename(fullCloudPath)
                .setRealm(ESteamRealm.SteamGlobal.code())
                .setForceProxy(forceProxy)
                .build(),
        ).toFuture()
        .await()

    private suspend fun downloadCloudFile(
        appId: Int,
        cloudFile: CloudFileEntry,
    ): ByteArray {
        val fullCloudPath = cloudFile.fullCloudPath
        var response = requestClientFileDownload(appId, fullCloudPath, forceProxy = false)
        var body = response.body
        if (
            response.result == EResult.OK &&
            body.urlHost.isBlank() &&
            !body.isExplicitDelete &&
            (body.rawFileSize > 0 || cloudFile.sizeBytes > 0L)
        ) {
            AppLog.w(TAG, "Empty url_host for $fullCloudPath; retrying with forceProxy=true")
            response = requestClientFileDownload(appId, fullCloudPath, forceProxy = true)
            body = response.body
        }

        val target = resolveDownloadTarget(response.result, body, cloudFile)
        if (target is CloudDownloadTarget.EmptyFile) {
            val emptyBytes = ByteArray(0)
            val expectedSha =
                body.shaFile
                    .toByteArray()
                    .toHexString()
                    .ifBlank { cloudFile.sha1Hex }
            return SteamCloudPayloadDecoder.decode(
                wireBytes = emptyBytes,
                transferSize = 0,
                expectedRawSize = 0,
                expectedSha1Hex = expectedSha,
            )
        }

        val httpTarget = target as CloudDownloadTarget.HttpUrl
        val reqBuilder = Request.Builder().url(httpTarget.url).get()
        for ((name, value) in httpTarget.headers) {
            reqBuilder.addHeader(name, value)
        }
        val wireBytes =
            clientManager.httpClient.newCall(reqBuilder.build()).execute().use { httpResponse ->
                if (!httpResponse.isSuccessful) {
                    error("Cloud download failed for $fullCloudPath (HTTP ${httpResponse.code})")
                }
                httpResponse.body.bytes()
            }
        val decoded =
            SteamCloudPayloadDecoder.decode(
                wireBytes = wireBytes,
                transferSize = httpTarget.transferSize,
                expectedRawSize = httpTarget.rawFileSize,
                expectedSha1Hex = httpTarget.expectedShaHex,
            )
        AppLog.d(
            TAG,
            "Decoded cloud file ${cloudFile.normalizedRelativePath}: " +
                "wire=${wireBytes.size}B -> raw=${decoded.size}B (expected=${httpTarget.rawFileSize}B)",
        )
        return decoded
    }
}
