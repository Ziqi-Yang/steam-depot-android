package com.steamdepot.android.download

import com.steamdepot.android.library.SteamLibraryRepository
import com.steamdepot.android.logging.AppLog
import com.steamdepot.android.steam.SteamClientManager
import `in`.dragonbra.javasteam.enums.EDepotFileFlag
import `in`.dragonbra.javasteam.enums.EResult
import `in`.dragonbra.javasteam.types.ChunkData
import `in`.dragonbra.javasteam.types.DepotManifest
import `in`.dragonbra.javasteam.types.FileData
import `in`.dragonbra.javasteam.util.Strings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.future.await
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.Request
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import java.util.zip.ZipInputStream

data class DownloadProgressSnapshot(
    val status: TransferStatus,
    val activeDepotId: Int?,
    val progressFraction: Float,
    val downloadedBytes: Long,
    val totalBytes: Long,
    val bytesPerSecond: Long,
    val currentFile: String,
    val activeHost: String,
)

/**
 * High-speed Steam depot downloader engine modeled on GameNative's Android pipeline:
 * - Resolves depots & manifests directly via PICS + SteamContent (no 993-package scan).
 * - Probes CDN servers with 256 KiB Range-GETs and routes chunks to the top fastest hosts.
 * - Runs high-concurrency OkHttp fetch workers (16–32) -> parallel hardware AES-CE + native Zstd
 *   workers -> coalesced sequential append-only file writes (`OrderedDepotWriter`).
 * - Instant pause (<10ms) and instant resume (<50ms even after app restart) via contiguous EOF checkpoints.
 */
class FastDepotDownloader(
    private val clientManager: SteamClientManager,
    private val libraryRepository: SteamLibraryRepository,
    private val probeCacheFile: File,
) {
    companion object {
        private const val TAG = "FastDepotDl"
        private const val MAX_CHUNK_RETRIES = 6
        private const val PROGRESS_EMIT_INTERVAL_MS = 300L
        private val depotKeyCache = ConcurrentHashMap<Pair<Int, Int>, ByteArray>()
    }

    private data class ResolvedDepot(
        val depotId: Int,
        val manifestId: Long,
        val depotKey: ByteArray,
        val manifest: DepotManifest,
    )

    private data class ChunkWorkItem(
        val depotId: Int,
        val depotKey: ByteArray,
        val fileName: String,
        val chunk: ChunkData,
        val writer: OrderedDepotWriter.SequentialFileWriter,
    )

    private data class FetchedChunkItem(
        val work: ChunkWorkItem,
        val encryptedBytes: ByteArray,
    )

    suspend fun download(
        request: AppDownloadRequest,
        maxConcurrentDownloads: Int,
        onProgress: (DownloadProgressSnapshot) -> Unit,
    ) {
        val installDir = File(request.installDirectory)
        if (!installDir.exists() && !installDir.mkdirs()) {
            throw IOException("Cannot create destination directory: ${request.installDirectory}")
        }
        val configDir = File(installDir, OrderedDepotWriter.CONFIG_DIR_NAME).apply { mkdirs() }

        var activeHostLabel = ""
        onProgress(
            DownloadProgressSnapshot(
                status = TransferStatus.PREPARING,
                activeDepotId = request.depotIds.firstOrNull(),
                progressFraction = 0f,
                downloadedBytes = 0L,
                totalBytes = 0L,
                bytesPerSecond = 0L,
                currentFile = "Resolving Steam depot metadata...",
                activeHost = "",
            ),
        )

        // 1. Unlock beta branch password if supplied
        val branch = request.branch.ifBlank { "public" }
        val branchPassword = request.branchPassword?.takeIf { it.isNotBlank() }
        if (branchPassword != null && branch != "public") {
            runCatching {
                val betaResult =
                    clientManager.apps
                        .checkAppBetaPassword(request.appId, branchPassword)
                        .toFuture()
                        .await()
                if (betaResult.result != EResult.OK) {
                    AppLog.w(TAG, "checkAppBetaPassword returned ${betaResult.result}")
                }
            }
        }

        // 2. Resolve target depots & manifest IDs directly from PICS
        val depotPairs = resolveDepotManifestIds(request, branch)
        if (depotPairs.isEmpty()) {
            throw IOException("No downloadable depots found for AppID ${request.appId} (${request.os} / $branch).")
        }

        // 3. Load Steam CDN server pool
        val cdnPool =
            SteamCdnPool(
                httpClient = clientManager.downloadHttpClient,
                probeCacheFile = probeCacheFile,
                authTokenProvider = { appId, depotId, host ->
                    clientManager.content.fetchCdnAuthTokenOrNull(appId, depotId, host)
                },
            )
        cdnPool.loadFromSteam(
            steamContent = clientManager.content,
            cellId = clientManager.client.cellID ?: 0,
            appId = request.appId,
        )

        // 4. Fetch depot decryption keys & manifests (cached in .DepotDownloader/)
        val resolvedDepots = mutableListOf<ResolvedDepot>()
        for ((depotId, manifestId) in depotPairs) {
            onProgress(
                DownloadProgressSnapshot(
                    status = TransferStatus.PREPARING,
                    activeDepotId = depotId,
                    progressFraction = 0f,
                    downloadedBytes = 0L,
                    totalBytes = 0L,
                    bytesPerSecond = 0L,
                    currentFile = "Loading manifest for depot $depotId...",
                    activeHost = cdnPool.currentFastestHostName(),
                ),
            )
            val depotKey = fetchDepotKey(request.appId, depotId)
            val manifest =
                loadOrDownloadManifest(
                    appId = request.appId,
                    depotId = depotId,
                    manifestId = manifestId,
                    branch = branch,
                    branchPassword = branchPassword,
                    depotKey = depotKey,
                    configDir = configDir,
                    cdnPool = cdnPool,
                )
            resolvedDepots += ResolvedDepot(depotId, manifestId, depotKey, manifest)
        }

        // 5. Deduplicate files across depots in last-depot-wins order (matches Steam)
        val claimedPaths = HashSet<String>()
        val depotFileLists = ArrayList<Pair<ResolvedDepot, List<FileData>>>(resolvedDepots.size)
        for (idx in resolvedDepots.indices.reversed()) {
            val rd = resolvedDepots[idx]
            val filtered =
                rd.manifest.files.filter { file ->
                    val normalized = file.fileName.replace('\\', '/').trimStart('/')
                    if (file.flags.contains(EDepotFileFlag.Directory)) {
                        true
                    } else {
                        normalized !in claimedPaths
                    }
                }
            for (file in filtered) {
                if (!file.flags.contains(EDepotFileFlag.Directory)) {
                    claimedPaths += file.fileName.replace('\\', '/').trimStart('/')
                }
            }
            depotFileLists.add(0, rd to filtered)
        }

        // 6. Probe CDN servers with a real chunk URL (max 4.5s once per 30 min per network)
        val sampleChunk =
            depotFileLists
                .asSequence()
                .flatMap { (rd, files) ->
                    files
                        .asSequence()
                        .filter { !it.flags.contains(EDepotFileFlag.Directory) && it.chunks.isNotEmpty() }
                        .map { rd.depotId to it.chunks.first() }
                }.firstOrNull()

        if (sampleChunk != null && sampleChunk.second.chunkID != null) {
            onProgress(
                DownloadProgressSnapshot(
                    status = TransferStatus.PREPARING,
                    activeDepotId = sampleChunk.first,
                    progressFraction = 0f,
                    downloadedBytes = 0L,
                    totalBytes = 0L,
                    bytesPerSecond = 0L,
                    currentFile = "Selecting fastest Steam CDN servers...",
                    activeHost = "",
                ),
            )
            cdnPool.probeServersIfNeeded(
                appId = request.appId,
                depotId = sampleChunk.first,
                sampleChunkIdHex = Strings.toHex(sampleChunk.second.chunkID!!),
            )
        }
        activeHostLabel = cdnPool.currentFastestHostName()
        AppLog.i(
            TAG,
            "Starting FastDepotDownloader: app=${request.appId}, depots=${resolvedDepots.size}, " +
                "threads=$maxConcurrentDownloads, aes=${FastChunkCrypto.activeAesProviderName}, " +
                "topHost=$activeHostLabel",
        )

        // 7. Compute total size & fast contiguous resume plan across all depots
        val totalUncompressedBytes =
            depotFileLists.sumOf { (_, files) ->
                files.filter { !it.flags.contains(EDepotFileFlag.Directory) }.sumOf { it.totalSize }
            }

        val totalCompletedBytes = AtomicLong(0L)
        val sessionDownloadedBytes = AtomicLong(0L)
        val currentFileName =
            java.util.concurrent.atomic
                .AtomicReference("")
        val currentDepotId =
            java.util.concurrent.atomic
                .AtomicInteger(resolvedDepots.first().depotId)
        val lastHostRef =
            java.util.concurrent.atomic
                .AtomicReference(activeHostLabel)

        val writersByDepot =
            depotFileLists.map { (rd, files) ->
                val writer =
                    OrderedDepotWriter(
                        installDir = installDir,
                        depotId = rd.depotId,
                        manifestId = rd.manifestId,
                    )
                val regularFiles = mutableListOf<Pair<FileData, FileResumePlan>>()
                for (file in files) {
                    val rel = file.fileName.replace('\\', '/').trimStart('/')
                    if (file.flags.contains(EDepotFileFlag.Directory)) {
                        File(installDir, rel).mkdirs()
                        continue
                    }
                    if (file.flags.contains(EDepotFileFlag.Symlink)) {
                        continue
                    }
                    val plan =
                        writer.planFileResume(
                            relativePath = rel,
                            expectedTotalSize = file.totalSize,
                            chunks = file.chunks,
                            forceVerifyExisting = false,
                        )
                    totalCompletedBytes.addAndGet(plan.startingOffset)
                    if (!plan.alreadyCompleted) {
                        if (file.totalSize == 0L || file.chunks.isEmpty()) {
                            writer.createEmptyFile(rel, executable = file.flags.contains(EDepotFileFlag.Executable))
                        } else {
                            regularFiles += file to plan
                        }
                    }
                }
                Triple(rd, writer, regularFiles)
            }

        val initialDone = totalCompletedBytes.get()
        val initialFraction =
            if (totalUncompressedBytes > 0L) {
                (initialDone.toFloat() / totalUncompressedBytes.toFloat()).coerceIn(0f, 1f)
            } else {
                1f
            }
        onProgress(
            DownloadProgressSnapshot(
                status = TransferStatus.DOWNLOADING,
                activeDepotId = currentDepotId.get(),
                progressFraction = initialFraction,
                downloadedBytes = initialDone,
                totalBytes = totalUncompressedBytes,
                bytesPerSecond = 0L,
                currentFile =
                    if (initialDone >
                        0L
                    ) {
                        "Resuming from ${com.steamdepot.android.util.Formatters.formatBytes(initialDone)}..."
                    } else {
                        "Downloading chunks..."
                    },
                activeHost = lastHostRef.get(),
            ),
        )

        // 8. Execute decoupled 3-stage pipeline with live EMA speed reporter
        val fetchConcurrency = maxConcurrentDownloads.coerceIn(2, 32)
        val decryptConcurrency = (Runtime.getRuntime().availableProcessors() - 1).coerceIn(2, 8)

        val openFileWriters = mutableListOf<OrderedDepotWriter.SequentialFileWriter>()
        try {
            coroutineScope {
                val progressJob =
                    launch(Dispatchers.Default) {
                        var lastSampleNs = System.nanoTime()
                        var lastSampleBytes = 0L
                        var emaSpeed = 0.0
                        while (isActive) {
                            delay(PROGRESS_EMIT_INTERVAL_MS)
                            val nowNs = System.nanoTime()
                            val elapsedSec = ((nowNs - lastSampleNs) / 1_000_000_000.0).coerceAtLeast(0.05)
                            val nowSessionBytes = sessionDownloadedBytes.get()
                            val deltaBytes = (nowSessionBytes - lastSampleBytes).coerceAtLeast(0L)
                            val instantBps = deltaBytes / elapsedSec
                            emaSpeed = if (emaSpeed <= 0.0) instantBps else emaSpeed * 0.65 + instantBps * 0.35
                            lastSampleNs = nowNs
                            lastSampleBytes = nowSessionBytes

                            val done = totalCompletedBytes.get().coerceAtMost(totalUncompressedBytes)
                            val frac =
                                if (totalUncompressedBytes > 0L) {
                                    (done.toFloat() / totalUncompressedBytes.toFloat()).coerceIn(0f, 1f)
                                } else {
                                    1f
                                }
                            onProgress(
                                DownloadProgressSnapshot(
                                    status = TransferStatus.DOWNLOADING,
                                    activeDepotId = currentDepotId.get(),
                                    progressFraction = frac,
                                    downloadedBytes = done,
                                    totalBytes = totalUncompressedBytes,
                                    bytesPerSecond = emaSpeed.toLong().coerceAtLeast(0L),
                                    currentFile = currentFileName.get(),
                                    activeHost = lastHostRef.get(),
                                ),
                            )
                        }
                    }

                try {
                    for ((resolvedDepot, orderedWriter, filePlans) in writersByDepot) {
                        if (filePlans.isEmpty()) continue
                        currentDepotId.set(resolvedDepot.depotId)

                        val (smallFiles, largeFiles) = filePlans.partition { (_, plan) -> plan.neededChunks.size <= 3 }

                        // Download small files in parallel across all fetch workers (avoids 1-thread stall on 1,000+ small files)
                        if (smallFiles.isNotEmpty()) {
                            downloadSmallFilesBatch(
                                appId = request.appId,
                                depotId = resolvedDepot.depotId,
                                depotKey = resolvedDepot.depotKey,
                                orderedWriter = orderedWriter,
                                files = smallFiles,
                                cdnPool = cdnPool,
                                fetchConcurrency = fetchConcurrency,
                                decryptConcurrency = decryptConcurrency,
                                openFileWriters = openFileWriters,
                                onFileStarted = { currentFileName.set(it) },
                                onChunkWritten = { flushed, received ->
                                    if (flushed > 0L) totalCompletedBytes.addAndGet(flushed)
                                    sessionDownloadedBytes.addAndGet(received)
                                },
                                onHostUsed = { host -> lastHostRef.set(host) },
                            )
                        }

                        // Download larger files with full pipeline concurrency + sequential coalescing
                        for ((fileData, plan) in largeFiles) {
                            ensureActive()
                            val rel = plan.relativePath
                            currentFileName.set(rel)
                            val seqWriter =
                                orderedWriter.openFileWriter(
                                    relativePath = rel,
                                    startingOffset = plan.startingOffset,
                                    expectedTotalSize = fileData.totalSize,
                                    executable = fileData.flags.contains(EDepotFileFlag.Executable),
                                )
                            synchronized(openFileWriters) {
                                openFileWriters += seqWriter
                            }

                            try {
                                downloadSingleFilePipeline(
                                    appId = request.appId,
                                    depotId = resolvedDepot.depotId,
                                    depotKey = resolvedDepot.depotKey,
                                    fileName = rel,
                                    chunks = plan.neededChunks,
                                    seqWriter = seqWriter,
                                    cdnPool = cdnPool,
                                    fetchConcurrency = fetchConcurrency,
                                    decryptConcurrency = decryptConcurrency,
                                    onChunkWritten = { flushed, received ->
                                        if (flushed > 0L) totalCompletedBytes.addAndGet(flushed)
                                        sessionDownloadedBytes.addAndGet(received)
                                    },
                                    onHostUsed = { host -> lastHostRef.set(host) },
                                )
                                seqWriter.finishIfComplete()
                            } finally {
                                seqWriter.close()
                                synchronized(openFileWriters) {
                                    openFileWriters.remove(seqWriter)
                                }
                            }
                        }

                        orderedWriter.flushCheckpoint()
                    }
                } finally {
                    progressJob.cancel()
                }
            }

            // Final 100% progress emit
            onProgress(
                DownloadProgressSnapshot(
                    status = TransferStatus.COMPLETED,
                    activeDepotId = currentDepotId.get(),
                    progressFraction = 1f,
                    downloadedBytes = totalUncompressedBytes,
                    totalBytes = totalUncompressedBytes,
                    bytesPerSecond = 0L,
                    currentFile = "",
                    activeHost = lastHostRef.get(),
                ),
            )
        } finally {
            synchronized(openFileWriters) {
                for (w in openFileWriters) {
                    runCatching { w.close() }
                }
                openFileWriters.clear()
            }
            for ((_, writer, _) in writersByDepot) {
                runCatching { writer.flushCheckpoint() }
            }
        }
    }

    private suspend fun downloadSmallFilesBatch(
        appId: Int,
        depotId: Int,
        depotKey: ByteArray,
        orderedWriter: OrderedDepotWriter,
        files: List<Pair<FileData, FileResumePlan>>,
        cdnPool: SteamCdnPool,
        fetchConcurrency: Int,
        decryptConcurrency: Int,
        openFileWriters: MutableList<OrderedDepotWriter.SequentialFileWriter>,
        onFileStarted: (String) -> Unit,
        onChunkWritten: (flushedBytes: Long, receivedBytes: Long) -> Unit,
        onHostUsed: (String) -> Unit,
    ) = coroutineScope {
        val fileChannel = Channel<Pair<FileData, FileResumePlan>>(capacity = fetchConcurrency * 2)
        val producer =
            launch(Dispatchers.IO) {
                try {
                    for (entry in files) {
                        ensureActive()
                        fileChannel.send(entry)
                    }
                } finally {
                    fileChannel.close()
                }
            }

        val workerCount = minOf(fetchConcurrency, files.size.coerceAtLeast(1))
        val decryptSem = kotlinx.coroutines.sync.Semaphore(decryptConcurrency)
        val workers =
            List(workerCount) {
                async(Dispatchers.IO) {
                    for ((fileData, plan) in fileChannel) {
                        ensureActive()
                        onFileStarted(plan.relativePath)
                        val seqWriter =
                            orderedWriter.openFileWriter(
                                relativePath = plan.relativePath,
                                startingOffset = plan.startingOffset,
                                expectedTotalSize = fileData.totalSize,
                                executable = fileData.flags.contains(EDepotFileFlag.Executable),
                            )
                        synchronized(openFileWriters) { openFileWriters += seqWriter }
                        try {
                            for (chunk in plan.neededChunks) {
                                ensureActive()
                                val (encrypted, host) = downloadChunkWithRetries(appId, depotId, chunk, cdnPool)
                                onHostUsed(host)
                                val decrypted =
                                    decryptSem.acquire().let {
                                        try {
                                            FastChunkCrypto.decryptAndDecompress(chunk, encrypted, depotKey)
                                        } finally {
                                            decryptSem.release()
                                        }
                                    }
                                val flushed = seqWriter.submitChunk(chunk.offset, decrypted)
                                onChunkWritten(flushed, decrypted.size.toLong())
                            }
                            seqWriter.finishIfComplete()
                        } finally {
                            seqWriter.close()
                            synchronized(openFileWriters) { openFileWriters.remove(seqWriter) }
                        }
                    }
                }
            }
        producer.join()
        workers.awaitAll()
    }

    private suspend fun downloadSingleFilePipeline(
        appId: Int,
        depotId: Int,
        depotKey: ByteArray,
        fileName: String,
        chunks: List<ChunkData>,
        seqWriter: OrderedDepotWriter.SequentialFileWriter,
        cdnPool: SteamCdnPool,
        fetchConcurrency: Int,
        decryptConcurrency: Int,
        onChunkWritten: (flushedBytes: Long, receivedBytes: Long) -> Unit,
        onHostUsed: (String) -> Unit,
    ) = coroutineScope {
        val workChannel = Channel<ChunkWorkItem>(capacity = fetchConcurrency * 2)
        val fetchedChannel = Channel<FetchedChunkItem>(capacity = fetchConcurrency * 2)

        // Producer: feeds chunks in strict offset order while honoring reorder memory budget
        val producer =
            launch(Dispatchers.IO) {
                try {
                    for (chunk in chunks) {
                        ensureActive()
                        seqWriter.awaitReorderCapacity(chunk.offset)
                        workChannel.send(
                            ChunkWorkItem(
                                depotId = depotId,
                                depotKey = depotKey,
                                fileName = fileName,
                                chunk = chunk,
                                writer = seqWriter,
                            ),
                        )
                    }
                } finally {
                    workChannel.close()
                }
            }

        // Stage 1: High-concurrency network fetchers
        val fetchers =
            List(minOf(fetchConcurrency, chunks.size.coerceAtLeast(1))) {
                async(Dispatchers.IO) {
                    for (work in workChannel) {
                        ensureActive()
                        val (encrypted, host) = downloadChunkWithRetries(appId, work.depotId, work.chunk, cdnPool)
                        onHostUsed(host)
                        fetchedChannel.send(FetchedChunkItem(work, encrypted))
                    }
                }
            }

        // Close fetchedChannel once all fetchers finish
        launch(Dispatchers.IO) {
            try {
                fetchers.awaitAll()
            } finally {
                fetchedChannel.close()
            }
        }

        // Stage 2 + 3: Parallel hardware AES-CE + native Zstd + sequential coalescing writer
        val processors =
            List(minOf(decryptConcurrency, chunks.size.coerceAtLeast(1))) {
                async(Dispatchers.Default) {
                    for (item in fetchedChannel) {
                        ensureActive()
                        val decrypted =
                            FastChunkCrypto.decryptAndDecompress(
                                chunk = item.work.chunk,
                                encryptedData = item.encryptedBytes,
                                depotKey = item.work.depotKey,
                            )
                        val flushed = item.work.writer.submitChunk(item.work.chunk.offset, decrypted)
                        onChunkWritten(flushed, decrypted.size.toLong())
                    }
                }
            }

        producer.join()
        fetchers.awaitAll()
        processors.awaitAll()
    }

    private suspend fun downloadChunkWithRetries(
        appId: Int,
        depotId: Int,
        chunk: ChunkData,
        cdnPool: SteamCdnPool,
    ): Pair<ByteArray, String> {
        val chunkIdHex = Strings.toHex(chunk.chunkID ?: throw IOException("Missing ChunkID"))
        val command = "depot/$depotId/chunk/$chunkIdHex"
        val triedHosts = LinkedHashSet<String>()
        var lastError: Throwable? = null

        for (attempt in 1..MAX_CHUNK_RETRIES) {
            val serverEntry = cdnPool.pickServer(excludeHostKeys = if (attempt <= 3) triedHosts else emptySet())
            triedHosts += serverEntry.hostKey
            var token = cdnPool.getCachedAuthToken(depotId, serverEntry.hostKey)
            val startNs = System.nanoTime()

            try {
                var response = executeChunkGet(serverEntry.server, command, token, cdnPool)
                if (response.code == 403 && token == null) {
                    token = cdnPool.refreshAuthToken(appId, depotId, serverEntry.server)
                    if (token != null) {
                        response = executeChunkGet(serverEntry.server, command, token, cdnPool)
                    }
                }
                val elapsedMs = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(1L)

                if (response.code in 200..299 && response.bytes.size == chunk.compressedLength) {
                    cdnPool.recordSuccess(serverEntry.hostKey, response.bytes.size, elapsedMs)
                    return response.bytes to serverEntry.hostKey
                }

                lastError =
                    IOException(
                        "CDN ${serverEntry.hostKey} returned HTTP ${response.code} " +
                            "(bytes=${response.bytes.size}, expected=${chunk.compressedLength})",
                    )
                cdnPool.recordFailure(serverEntry.hostKey, immediateCooldown = response.code == 401 || response.code == 403)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                lastError = e
                val hardErr = e is java.net.UnknownHostException || e is javax.net.ssl.SSLException
                cdnPool.recordFailure(serverEntry.hostKey, immediateCooldown = hardErr)
            }

            if (attempt < MAX_CHUNK_RETRIES) {
                delay(150L * attempt)
            }
        }
        throw IOException("Failed to download chunk $chunkIdHex after $MAX_CHUNK_RETRIES attempts", lastError)
    }

    private suspend fun executeChunkGet(
        server: `in`.dragonbra.javasteam.steam.cdn.Server,
        command: String,
        token: String?,
        cdnPool: SteamCdnPool,
    ): HttpBytesResponse {
        val url = SteamCdnPool.buildCommandUrl(server, command, token, cdnPool.proxyServer)
        val req =
            Request
                .Builder()
                .url(url)
                .get()
                .build()
        return cdnPool.fetchBytes(req)
    }

    private suspend fun resolveDepotManifestIds(
        request: AppDownloadRequest,
        branch: String,
    ): List<Pair<Int, Long>> {
        if (request.depotIds.isNotEmpty() && request.manifestIds.size == request.depotIds.size) {
            return request.depotIds.zip(request.manifestIds)
        }
        val details = libraryRepository.fetchGameDetails(request.appId, forceRefresh = false)
        val requestedSet = request.depotIds.toSet()
        val matching =
            if (requestedSet.isNotEmpty()) {
                details.depots.filter { it.depotId in requestedSet }
            } else {
                details.depots.filter { it.matchesOs(request.os) }
            }

        return matching.mapNotNull { depot ->
            val gid = depot.manifestForBranch(branch) ?: return@mapNotNull null
            depot.depotId to gid
        }
    }

    private suspend fun fetchDepotKey(
        appId: Int,
        depotId: Int,
    ): ByteArray {
        depotKeyCache[appId to depotId]?.let { return it }
        val callback =
            clientManager.apps
                .getDepotDecryptionKey(depotId, appId)
                .toFuture()
                .await()
        if (callback.result != EResult.OK || callback.depotKey.size != 32) {
            throw IOException("Steam refused depot decryption key for depot $depotId (${callback.result}).")
        }
        depotKeyCache[appId to depotId] = callback.depotKey
        return callback.depotKey
    }

    private suspend fun loadOrDownloadManifest(
        appId: Int,
        depotId: Int,
        manifestId: Long,
        branch: String,
        branchPassword: String?,
        depotKey: ByteArray,
        configDir: File,
        cdnPool: SteamCdnPool,
    ): DepotManifest {
        val cacheFile = File(configDir, "${depotId}_$manifestId.manifest")
        if (cacheFile.isFile && cacheFile.length() > 0L) {
            val cached = runCatching { DepotManifest.loadFromFile(cacheFile.absolutePath) }.getOrNull()
            if (cached != null) {
                cached.decryptFilenames(depotKey)
                AppLog.i(TAG, "Loaded cached manifest ${depotId}_$manifestId (${cached.files.size} entries)")
                return cached
            }
        }

        val rpcScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        val requestCode =
            try {
                clientManager.content
                    .getManifestRequestCode(
                        depotId = depotId,
                        appId = appId,
                        manifestId = manifestId,
                        branch = branch,
                        branchPasswordHash = branchPassword,
                        parentScope = rpcScope,
                    ).await()
            } finally {
                rpcScope.coroutineContext[kotlinx.coroutines.Job]?.cancel()
            }

        val command =
            if (requestCode != 0L) {
                val unsignedCode = requestCode.toULong()
                "depot/$depotId/manifest/$manifestId/5/$unsignedCode"
            } else {
                "depot/$depotId/manifest/$manifestId/5"
            }

        val triedHosts = LinkedHashSet<String>()
        var lastError: Throwable? = null
        for (attempt in 1..6) {
            val serverEntry = cdnPool.pickServer(excludeHostKeys = triedHosts)
            triedHosts += serverEntry.hostKey
            var token = cdnPool.getCachedAuthToken(depotId, serverEntry.hostKey)
            try {
                var resp = executeChunkGet(serverEntry.server, command, token, cdnPool)
                if (resp.code == 403 && token == null) {
                    token = cdnPool.refreshAuthToken(appId, depotId, serverEntry.server)
                    if (token != null) {
                        resp = executeChunkGet(serverEntry.server, command, token, cdnPool)
                    }
                }
                if (resp.code in 200..299 && resp.bytes.isNotEmpty()) {
                    val manifestBytes =
                        ZipInputStream(ByteArrayInputStream(resp.bytes)).use { zis ->
                            zis.nextEntry ?: throw IOException("Empty manifest zip for depot $depotId")
                            zis.readBytes()
                        }
                    val manifest = DepotManifest.deserialize(ByteArrayInputStream(manifestBytes))
                    manifest.decryptFilenames(depotKey)
                    runCatching { manifest.saveToFile(cacheFile.absolutePath) }
                    AppLog.i(TAG, "Downloaded manifest ${depotId}_$manifestId (${manifest.files.size} entries)")
                    return manifest
                }
                lastError = IOException("Manifest HTTP ${resp.code} from ${serverEntry.hostKey}")
                cdnPool.recordFailure(serverEntry.hostKey, immediateCooldown = resp.code == 401 || resp.code == 403)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                lastError = e
                cdnPool.recordFailure(serverEntry.hostKey)
            }
        }
        throw IOException("Unable to download manifest $manifestId for depot $depotId", lastError)
    }
}
