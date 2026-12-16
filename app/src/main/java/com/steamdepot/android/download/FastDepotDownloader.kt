package com.steamdepot.android.download

import com.steamdepot.android.library.DepotInfo
import com.steamdepot.android.library.GameDetails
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
import okhttp3.Call
import okhttp3.Request
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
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

data class VerifyResult(
    val totalFiles: Int,
    val intactFiles: Int,
    val damagedOrMissingFiles: Int,
    val bytesToRepair: Long,
)

/**
 * High-speed, memory-bounded Steam depot downloader engine modeled on GameNative's Android pipeline:
 * - Resolves depots & manifests directly via PICS + SteamContent (no 993-package scan).
 * - Probes up to 24 CDN hosts with 256 KiB Range-GETs, enforces `PER_HOST_CAP = 8`, and routes
 *   chunks strictly across the fast healthy tier (with cross-cell widening fallback).
 * - Enforces a single unified global [DownloadByteBudget] (24–36 MiB) across HTTP fetch + decrypt
 *   + reorder buffer with head-of-line deadlock immunity, eliminating OOM crashes on mobile heaps.
 * - Rescues stalled head-of-line frontier chunks via a 3-second hedged duplicate fetch on an
 *   alternate fast host, keeping sustained throughput flat without periodic stalls.
 * - Uses hardware ARMv8 AES-CE + zero-copy native Zstd + zero-copy gathering writes (`writev`)
 *   and instant contiguous EOF checkpointing.
 */
class FastDepotDownloader(
    private val clientManager: SteamClientManager,
    private val libraryRepository: SteamLibraryRepository,
    private val probeCacheFile: File,
) {
    companion object {
        private const val TAG = "FastDepotDl"
        private const val MAX_CHUNK_RETRIES = 6
        private const val MAX_MANIFEST_ATTEMPTS = 8
        private const val FETCHED_CHANNEL_CAPACITY = 4
        private const val MAX_DECRYPT_WORKERS = 4
        private const val FRONTIER_HEDGE_DELAY_MS = 3_000L
        private const val FRONTIER_WATCHDOG_TICK_MS = 500L
        private const val PROGRESS_EMIT_INTERVAL_MS = 300L
        private const val HOST_STATS_LOG_INTERVAL_MS = 15_000L
        private const val SMALL_FILE_DISK_WRITERS = 4
        private val depotKeyCache = ConcurrentHashMap<Pair<Int, Int>, ByteArray>()

        internal fun selectDepotsForRequest(
            details: GameDetails,
            request: AppDownloadRequest,
        ): List<DepotInfo> {
            val requestedSet = request.depotIds.toSet()
            if (requestedSet.isNotEmpty()) {
                return details.depots.filter { it.depotId in requestedSet }
            }
            val available = details.availablePlatforms
            val targetOs = request.os.trim().lowercase()
            if (available.isNotEmpty() && targetOs !in available) {
                throw IOException(
                    "${details.name} does not support $targetOs (available: ${available.joinToString(", ")}).",
                )
            }
            return details.depots.filter { it.matchesOs(targetOs) }
        }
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
        val lease: DownloadByteBudget.Lease,
    )

    private data class FetchedChunkItem(
        val work: ChunkWorkItem,
        val encryptedBytes: ByteArray,
    )

    private data class ReadySmallFile(
        val relativePath: String,
        val data: ByteArray,
        val executable: Boolean,
        val lease: DownloadByteBudget.Lease,
    )

    private class InFlightChunkTracker(
        val work: ChunkWorkItem,
        val startedAtMs: Long = System.currentTimeMillis(),
    ) {
        val activeHost = AtomicReference<String?>(null)
        val activeCall = AtomicReference<Call?>(null)
        val hedged = AtomicBoolean(false)
    }

    suspend fun verifyInstalledFiles(
        request: AppDownloadRequest,
        overrideCellId: Int = 0,
        onProgress: (fraction: Float, currentFile: String) -> Unit,
    ): VerifyResult =
        kotlinx.coroutines.withContext(Dispatchers.IO) {
            val installDir = File(request.installDirectory)
            if (!installDir.isDirectory) {
                throw IOException("Install folder does not exist: ${request.installDirectory}")
            }
            val configDir = File(installDir, OrderedDepotWriter.CONFIG_DIR_NAME)
            val branch = request.branch.ifBlank { "public" }
            val branchPassword = request.branchPassword?.takeIf { it.isNotBlank() }

            onProgress(0f, "Loading depot manifest...")

            val resolvedManifests = mutableListOf<Triple<Int, Long, DepotManifest>>()
            val requestedDepotIds = request.depotIds.distinct()
            val cachedByDepot = loadLocallyCachedManifests(configDir)

            if (requestedDepotIds.isNotEmpty() && requestedDepotIds.all { it in cachedByDepot }) {
                for (depotId in requestedDepotIds) {
                    val (manifestId, manifest) = cachedByDepot[depotId]!!
                    resolvedManifests += Triple(depotId, manifestId, manifest)
                }
            } else if (requestedDepotIds.isEmpty() && cachedByDepot.isNotEmpty()) {
                for ((depotId, pair) in cachedByDepot) {
                    resolvedManifests += Triple(depotId, pair.first, pair.second)
                }
            } else {
                if (!clientManager.isLoggedIn) {
                    throw IOException("Sign in to Steam to fetch missing manifest for verification.")
                }
                val depotPairs = resolveDepotManifestIds(request, branch)
                if (depotPairs.isEmpty()) {
                    throw IOException("No downloadable depots found for AppID ${request.appId}.")
                }
                val cdnPool =
                    SteamCdnPool(
                        httpClient = clientManager.downloadHttpClient,
                        probeCacheFile = probeCacheFile,
                        authTokenProvider = { appId, depotId, host ->
                            clientManager.content.fetchCdnAuthTokenOrNull(appId, depotId, host)
                        },
                    )
                val effectiveCellId = if (overrideCellId > 0) overrideCellId else (clientManager.client.cellID ?: 0)
                cdnPool.loadFromSteam(
                    steamContent = clientManager.content,
                    cellId = effectiveCellId,
                    appId = request.appId,
                )
                configDir.mkdirs()
                for ((depotId, manifestId) in depotPairs) {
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
                    resolvedManifests += Triple(depotId, manifestId, manifest)
                }
            }

            // Deduplicate files across depots in Steam's last-depot-wins order
            val claimedPaths = HashSet<String>()
            val depotFiles = ArrayList<Triple<Int, Long, List<FileData>>>(resolvedManifests.size)
            for (idx in resolvedManifests.indices.reversed()) {
                val (depotId, manifestId, manifest) = resolvedManifests[idx]
                val regular =
                    manifest.files.filter { file ->
                        if (file.flags.contains(EDepotFileFlag.Directory) || file.flags.contains(EDepotFileFlag.Symlink)) {
                            false
                        } else {
                            val norm = file.fileName.replace('\\', '/').trimStart('/')
                            claimedPaths.add(norm)
                        }
                    }
                depotFiles.add(0, Triple(depotId, manifestId, regular))
            }

            val totalFiles = depotFiles.sumOf { it.third.size }
            val totalBytes = depotFiles.sumOf { triple -> triple.third.sumOf { it.totalSize.coerceAtLeast(1L) } }
            var checkedFiles = 0
            var checkedBytes = 0L
            var intactFiles = 0
            var damagedOrMissingFiles = 0
            var bytesToRepair = 0L
            var lastEmitMs = 0L

            for ((depotId, manifestId, files) in depotFiles) {
                val writer =
                    OrderedDepotWriter(
                        installDir = installDir,
                        depotId = depotId,
                        manifestId = manifestId,
                    )
                try {
                    for (file in files) {
                        ensureActive()
                        val rel = file.fileName.replace('\\', '/').trimStart('/')
                        val now = System.currentTimeMillis()
                        if (now - lastEmitMs >= 140L || checkedFiles == 0) {
                            lastEmitMs = now
                            val frac =
                                if (totalBytes > 0L) {
                                    (checkedBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 0.99f)
                                } else {
                                    0f
                                }
                            onProgress(frac, rel)
                        }
                        val plan =
                            writer.planFileResume(
                                relativePath = rel,
                                expectedTotalSize = file.totalSize,
                                chunks = file.chunks,
                                forceVerifyExisting = true,
                            )
                        checkedFiles += 1
                        checkedBytes += file.totalSize.coerceAtLeast(1L)
                        if (plan.alreadyCompleted) {
                            intactFiles += 1
                        } else {
                            damagedOrMissingFiles += 1
                            bytesToRepair += (file.totalSize - plan.startingOffset).coerceAtLeast(0L)
                        }
                    }
                } finally {
                    writer.flushCheckpoint()
                }
            }
            onProgress(1f, "")
            VerifyResult(
                totalFiles = totalFiles,
                intactFiles = intactFiles,
                damagedOrMissingFiles = damagedOrMissingFiles,
                bytesToRepair = bytesToRepair,
            )
        }

    private fun loadLocallyCachedManifests(configDir: File): Map<Int, Pair<Long, DepotManifest>> {
        if (!configDir.isDirectory) return emptyMap()
        val files =
            configDir
                .listFiles { f -> f.isFile && f.name.endsWith(".manifest") && f.length() > 0L }
                ?.sortedByDescending { it.lastModified() }
                .orEmpty()
        val out = LinkedHashMap<Int, Pair<Long, DepotManifest>>()
        for (file in files) {
            val base = file.name.removeSuffix(".manifest")
            val parts = base.split('_')
            if (parts.size != 2) continue
            val depotId = parts[0].toIntOrNull() ?: continue
            val manifestId = parts[1].toLongOrNull() ?: continue
            if (depotId in out) continue
            val parsed =
                runCatching {
                    BufferedInputStream(FileInputStream(file), 65_536).use { bis ->
                        DepotManifest.deserialize(bis)
                    }
                }.getOrNull() ?: continue
            // Only accept cached manifests whose filenames are already decrypted (not encrypted base64)
            if (!parsed.filenamesEncrypted) {
                out[depotId] = manifestId to parsed
            }
        }
        return out
    }

    suspend fun download(
        request: AppDownloadRequest,
        maxConcurrentDownloads: Int,
        overrideCellId: Int = 0,
        onProgress: (DownloadProgressSnapshot) -> Unit,
    ) {
        val installDir = File(request.installDirectory)
        if (!installDir.exists() && !installDir.mkdirs()) {
            throw IOException("Cannot create destination directory: ${request.installDirectory}")
        }
        // Prevent Android MediaScanner from indexing game textures/audio into MediaStore SQLite,
        // avoiding Gallery clutter and MediaStore unlink overhead during future game deletions.
        runCatching {
            val nomedia = File(installDir, ".nomedia")
            if (!nomedia.exists()) nomedia.createNewFile()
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
        val effectiveCellId = if (overrideCellId > 0) overrideCellId else (clientManager.client.cellID ?: 0)
        cdnPool.loadFromSteam(
            steamContent = clientManager.content,
            cellId = effectiveCellId,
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

        // 6. Probe CDN servers with a full-sized (>=256 KiB) chunk URL so tiny 500-byte files
        // don't artificially measure ~0.1 MB/s and trigger false overseas cell widening!
        val sampleChunk =
            run {
                var best: Pair<Int, ChunkData>? = null
                outer@ for ((rd, files) in depotFileLists) {
                    for (file in files) {
                        if (file.flags.contains(EDepotFileFlag.Directory) || file.flags.contains(EDepotFileFlag.Symlink)) {
                            continue
                        }
                        for (chunk in file.chunks) {
                            if (chunk.chunkID == null) continue
                            if (chunk.compressedLength >= 256 * 1024) {
                                best = rd.depotId to chunk
                                break@outer
                            }
                            if (best == null || chunk.compressedLength > best.second.compressedLength) {
                                best = rd.depotId to chunk
                            }
                        }
                    }
                }
                best
            }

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
                allowSmallPoolBenchmark = overrideCellId == 0,
            )
        }
        activeHostLabel = cdnPool.currentFastestHostName()

        val fetchConcurrency = maxConcurrentDownloads.coerceIn(2, 32)
        val decryptConcurrency = (Runtime.getRuntime().availableProcessors() - 1).coerceIn(2, MAX_DECRYPT_WORKERS)
        val byteBudget = DownloadByteBudget(DownloadByteBudget.budgetForConcurrency(fetchConcurrency))

        AppLog.i(
            TAG,
            "Starting FastDepotDownloader: app=${request.appId}, depots=${resolvedDepots.size}, " +
                "fetch=$fetchConcurrency, decrypt=$decryptConcurrency, " +
                "budget=${byteBudget.maxBytes / (1024 * 1024)}MiB, " +
                "aes=${FastChunkCrypto.activeAesProviderName}, topHost=$activeHostLabel",
        )

        // 7. Compute total size & fast contiguous resume plan across all depots
        val totalUncompressedBytes =
            depotFileLists.sumOf { (_, files) ->
                files
                    .filter { !it.flags.contains(EDepotFileFlag.Directory) && !it.flags.contains(EDepotFileFlag.Symlink) }
                    .sumOf { it.totalSize }
            }

        val totalCompletedBytes = AtomicLong(0L)
        val sessionDownloadedBytes = AtomicLong(0L)
        val currentFileName = AtomicReference("")
        val currentDepotId = AtomicInteger(resolvedDepots.first().depotId)
        val lastHostRef = AtomicReference(activeHostLabel)

        val writersByDepot =
            depotFileLists.map { (rd, files) ->
                val writer =
                    OrderedDepotWriter(
                        installDir = installDir,
                        depotId = rd.depotId,
                        manifestId = rd.manifestId,
                        maxReorderBufferBytes = byteBudget.maxBytes,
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
                    if (initialDone > 0L) {
                        "Resuming from ${com.steamdepot.android.util.Formatters.formatBytes(initialDone)}..."
                    } else {
                        "Downloading chunks..."
                    },
                activeHost = lastHostRef.get(),
            ),
        )

        // 8. Execute memory-bounded 3-stage pipeline with live EMA speed reporter
        val openFileWriters = mutableListOf<OrderedDepotWriter.SequentialFileWriter>()
        try {
            coroutineScope {
                val progressJob =
                    launch(Dispatchers.Default) {
                        var lastSampleNs = System.nanoTime()
                        var lastSampleBytes = 0L
                        var lastHostStatsLogMs = System.currentTimeMillis()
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

                            val nowMs = System.currentTimeMillis()
                            if (nowMs - lastHostStatsLogMs >= HOST_STATS_LOG_INTERVAL_MS) {
                                lastHostStatsLogMs = nowMs
                                AppLog.i(TAG, "Live CDN stats: ${cdnPool.formatHostStatsSummary()}")
                            }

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
                        val sortedLargeFiles = largeFiles.sortedByDescending { (fileData, _) -> fileData.totalSize }
                        val sortedSmallFiles = smallFiles.sortedByDescending { (fileData, _) -> fileData.totalSize }

                        // Download large files first (and larger small files before tiny <4 KB XML/script files)
                        // so TCP keep-alive connections and >=64 KiB CDN EWMA rankings warm up immediately.
                        for ((fileData, plan) in sortedLargeFiles) {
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
                                    byteBudget = byteBudget,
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

                        if (sortedSmallFiles.isNotEmpty()) {
                            downloadSmallFilesBatch(
                                appId = request.appId,
                                depotId = resolvedDepot.depotId,
                                depotKey = resolvedDepot.depotKey,
                                orderedWriter = orderedWriter,
                                files = sortedSmallFiles,
                                cdnPool = cdnPool,
                                byteBudget = byteBudget,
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

                        orderedWriter.flushCheckpoint()
                    }
                } finally {
                    progressJob.cancel()
                }
            }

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
            FastChunkCrypto.trimScratchPool()
        }
    }

    private suspend fun downloadSmallFilesBatch(
        appId: Int,
        depotId: Int,
        depotKey: ByteArray,
        orderedWriter: OrderedDepotWriter,
        files: List<Pair<FileData, FileResumePlan>>,
        cdnPool: SteamCdnPool,
        byteBudget: DownloadByteBudget,
        fetchConcurrency: Int,
        decryptConcurrency: Int,
        openFileWriters: MutableList<OrderedDepotWriter.SequentialFileWriter>,
        onFileStarted: (String) -> Unit,
        onChunkWritten: (flushedBytes: Long, receivedBytes: Long) -> Unit,
        onHostUsed: (String) -> Unit,
    ) = coroutineScope {
        val fileChannel = Channel<Pair<FileData, FileResumePlan>>(capacity = fetchConcurrency * 2)
        val writeChannel =
            Channel<ReadySmallFile>(
                capacity = fetchConcurrency * 2,
                onUndeliveredElement = { it.lease.release() },
            )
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

        val diskWriterCount = minOf(SMALL_FILE_DISK_WRITERS, files.size.coerceAtLeast(1))
        val diskWriters =
            List(diskWriterCount) {
                async(Dispatchers.IO) {
                    for (ready in writeChannel) {
                        try {
                            ensureActive()
                            orderedWriter.writeSingleChunkFile(
                                relativePath = ready.relativePath,
                                data = ready.data,
                                executable = ready.executable,
                            )
                            onChunkWritten(ready.data.size.toLong(), ready.data.size.toLong())
                        } finally {
                            ready.lease.release()
                        }
                    }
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
                        val executable = fileData.flags.contains(EDepotFileFlag.Executable)
                        val isSingleNewChunk =
                            plan.startingOffset == 0L &&
                                plan.neededChunks.size == 1 &&
                                plan.neededChunks[0].offset == 0L &&
                                plan.neededChunks[0].uncompressedLength.toLong() == fileData.totalSize

                        if (isSingleNewChunk) {
                            val chunk = plan.neededChunks[0]
                            val lease = byteBudget.acquire(reserveBytesFor(chunk)) { false }
                            var leaseTransferred = false
                            try {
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
                                writeChannel.send(
                                    ReadySmallFile(
                                        relativePath = plan.relativePath,
                                        data = decrypted,
                                        executable = executable,
                                        lease = lease,
                                    ),
                                )
                                leaseTransferred = true
                            } finally {
                                if (!leaseTransferred) {
                                    lease.release()
                                }
                            }
                            continue
                        }

                        val seqWriter =
                            orderedWriter.openFileWriter(
                                relativePath = plan.relativePath,
                                startingOffset = plan.startingOffset,
                                expectedTotalSize = fileData.totalSize,
                                executable = executable,
                            )
                        synchronized(openFileWriters) { openFileWriters += seqWriter }
                        try {
                            for (chunk in plan.neededChunks) {
                                ensureActive()
                                val reserveBytes = reserveBytesFor(chunk)
                                val lease =
                                    byteBudget.acquire(reserveBytes) {
                                        chunk.offset == seqWriter.writtenOffset
                                    }
                                var leaseTransferred = false
                                try {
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
                                    leaseTransferred = true
                                    val flushed = seqWriter.submitChunk(chunk.offset, decrypted, lease)
                                    onChunkWritten(flushed, decrypted.size.toLong())
                                } finally {
                                    if (!leaseTransferred) {
                                        lease.release()
                                    }
                                }
                            }
                            seqWriter.finishIfComplete()
                        } finally {
                            seqWriter.close()
                            synchronized(openFileWriters) { openFileWriters.remove(seqWriter) }
                        }
                    }
                }
            }

        try {
            producer.join()
            workers.awaitAll()
            writeChannel.close()
            diskWriters.awaitAll()
        } finally {
            writeChannel.close()
            while (true) {
                val leftover = writeChannel.tryReceive().getOrNull() ?: break
                leftover.lease.release()
            }
        }
    }

    private suspend fun downloadSingleFilePipeline(
        appId: Int,
        depotId: Int,
        depotKey: ByteArray,
        fileName: String,
        chunks: List<ChunkData>,
        seqWriter: OrderedDepotWriter.SequentialFileWriter,
        cdnPool: SteamCdnPool,
        byteBudget: DownloadByteBudget,
        fetchConcurrency: Int,
        decryptConcurrency: Int,
        onChunkWritten: (flushedBytes: Long, receivedBytes: Long) -> Unit,
        onHostUsed: (String) -> Unit,
    ) = coroutineScope {
        val workChannel = Channel<ChunkWorkItem>(capacity = fetchConcurrency)
        val fetchedChannel = Channel<FetchedChunkItem>(capacity = FETCHED_CHANNEL_CAPACITY)
        val inFlightChunks = ConcurrentHashMap<Long, InFlightChunkTracker>()
        val hedgeScope = CoroutineScope(coroutineContext + SupervisorJob(coroutineContext[kotlinx.coroutines.Job]))

        // Frontier stall-rescue watchdog: if the chunk blocking writtenOffset stalls >3s while
        // out-of-order chunks are queued behind it, fire 1 hedged duplicate on a different fast host.
        val frontierWatchdog =
            launch(Dispatchers.Default) {
                while (isActive) {
                    delay(FRONTIER_WATCHDOG_TICK_MS)
                    if (seqWriter.pendingChunkCount() < 2) continue
                    val frontierOffset = seqWriter.writtenOffset
                    val tracker = inFlightChunks[frontierOffset] ?: continue
                    val elapsedMs = System.currentTimeMillis() - tracker.startedAtMs
                    if (elapsedMs < FRONTIER_HEDGE_DELAY_MS) continue
                    if (!tracker.hedged.compareAndSet(false, true)) continue

                    val slowHost = tracker.activeHost.get()
                    hedgeScope.launch(Dispatchers.IO) {
                        val exclude = if (slowHost != null) setOf(slowHost) else emptySet()
                        val outcome =
                            runCatching {
                                downloadSingleChunkAttempt(
                                    appId = appId,
                                    depotId = tracker.work.depotId,
                                    chunk = tracker.work.chunk,
                                    cdnPool = cdnPool,
                                    excludeHostKeys = exclude,
                                )
                            }.getOrNull() ?: return@launch

                        if (seqWriter.writtenOffset > frontierOffset) {
                            return@launch
                        }
                        val (encrypted, hedgeHost) = outcome
                        val decrypted =
                            runCatching {
                                FastChunkCrypto.decryptAndDecompress(
                                    chunk = tracker.work.chunk,
                                    encryptedData = encrypted,
                                    depotKey = tracker.work.depotKey,
                                )
                            }.getOrNull() ?: return@launch

                        val flushed = seqWriter.submitChunk(frontierOffset, decrypted, lease = null)
                        if (flushed > 0L) {
                            onHostUsed(hedgeHost)
                            onChunkWritten(flushed, decrypted.size.toLong())
                            tracker.activeCall.get()?.cancel()
                            if (slowHost != null) {
                                cdnPool.recordSlowHost(slowHost)
                            }
                            AppLog.i(
                                TAG,
                                "Frontier hedge rescued offset=$frontierOffset via $hedgeHost (slow=$slowHost)",
                            )
                        }
                    }
                }
            }

        // Producer: feeds chunks in strict offset order while honoring the unified global byte budget
        val producer =
            launch(Dispatchers.IO) {
                try {
                    for (chunk in chunks) {
                        ensureActive()
                        val lease =
                            byteBudget.acquire(reserveBytesFor(chunk)) {
                                chunk.offset == seqWriter.writtenOffset
                            }
                        try {
                            workChannel.send(
                                ChunkWorkItem(
                                    depotId = depotId,
                                    depotKey = depotKey,
                                    fileName = fileName,
                                    chunk = chunk,
                                    writer = seqWriter,
                                    lease = lease,
                                ),
                            )
                        } catch (t: Throwable) {
                            lease.release()
                            throw t
                        }
                    }
                } finally {
                    workChannel.close()
                }
            }

        // Stage 1: Concurrency-bounded HTTP fetchers
        val fetchers =
            List(minOf(fetchConcurrency, chunks.size.coerceAtLeast(1))) {
                async(Dispatchers.IO) {
                    for (work in workChannel) {
                        ensureActive()
                        if (work.chunk.offset < seqWriter.writtenOffset) {
                            work.lease.release()
                            continue
                        }
                        val tracker = InFlightChunkTracker(work)
                        inFlightChunks[work.chunk.offset] = tracker
                        var handedToProcessor = false
                        try {
                            val fetched =
                                downloadChunkWithRetriesOrNullIfSuperseded(
                                    appId = appId,
                                    depotId = work.depotId,
                                    chunk = work.chunk,
                                    cdnPool = cdnPool,
                                    seqWriter = seqWriter,
                                    tracker = tracker,
                                )
                            if (fetched != null) {
                                val (encrypted, host) = fetched
                                onHostUsed(host)
                                fetchedChannel.send(FetchedChunkItem(work, encrypted))
                                handedToProcessor = true
                            }
                        } finally {
                            inFlightChunks.remove(work.chunk.offset, tracker)
                            if (!handedToProcessor) {
                                work.lease.release()
                            }
                        }
                    }
                }
            }

        launch(Dispatchers.IO) {
            try {
                fetchers.awaitAll()
            } finally {
                fetchedChannel.close()
            }
        }

        // Stage 2 + 3: Hardware AES-CE + zero-copy native Zstd + zero-copy gathering writer
        val processors =
            List(minOf(decryptConcurrency, chunks.size.coerceAtLeast(1))) {
                async(Dispatchers.Default) {
                    for (item in fetchedChannel) {
                        ensureActive()
                        var leaseTransferred = false
                        try {
                            if (item.work.chunk.offset < item.work.writer.writtenOffset) {
                                continue
                            }
                            val decrypted =
                                FastChunkCrypto.decryptAndDecompress(
                                    chunk = item.work.chunk,
                                    encryptedData = item.encryptedBytes,
                                    depotKey = item.work.depotKey,
                                )
                            leaseTransferred = true
                            val flushed =
                                item.work.writer.submitChunk(
                                    chunkOffset = item.work.chunk.offset,
                                    data = decrypted,
                                    lease = item.work.lease,
                                )
                            onChunkWritten(flushed, decrypted.size.toLong())
                        } finally {
                            if (!leaseTransferred) {
                                item.work.lease.release()
                            }
                        }
                    }
                }
            }

        try {
            producer.join()
            fetchers.awaitAll()
            processors.awaitAll()
        } finally {
            frontierWatchdog.cancel()
            hedgeScope.coroutineContext[kotlinx.coroutines.Job]?.cancel()
            // Drain any unread channel entries so their budget leases are guaranteed released on cancel/error
            while (true) {
                val leftoverWork = workChannel.tryReceive().getOrNull() ?: break
                leftoverWork.lease.release()
            }
            while (true) {
                val leftoverFetched = fetchedChannel.tryReceive().getOrNull() ?: break
                leftoverFetched.work.lease.release()
            }
        }
    }

    private fun reserveBytesFor(chunk: ChunkData): Long = maxOf(chunk.compressedLength, chunk.uncompressedLength).toLong().coerceAtLeast(1L)

    private suspend fun downloadSingleChunkAttempt(
        appId: Int,
        depotId: Int,
        chunk: ChunkData,
        cdnPool: SteamCdnPool,
        excludeHostKeys: Set<String>,
    ): Pair<ByteArray, String>? {
        val chunkIdHex = Strings.toHex(chunk.chunkID ?: return null)
        val command = "depot/$depotId/chunk/$chunkIdHex"
        val serverLease = cdnPool.acquireServer(excludeHostKeys = excludeHostKeys)
        try {
            val startNs = System.nanoTime()
            val response =
                executeAuthorizedCdnGet(
                    appId = appId,
                    depotId = depotId,
                    server = serverLease.server,
                    hostKey = serverLease.hostKey,
                    command = command,
                    cdnPool = cdnPool,
                )
            val elapsedMs = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(1L)
            if (response.code in 200..299 && response.bytes.size == chunk.compressedLength) {
                cdnPool.recordSuccess(serverLease.hostKey, response.bytes.size, elapsedMs)
                return response.bytes to serverLease.hostKey
            }
            cdnPool.recordFailure(serverLease.hostKey, immediateCooldown = response.code == 401 || response.code == 403)
            return null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val hardErr = e is java.net.UnknownHostException || e is javax.net.ssl.SSLException
            cdnPool.recordFailure(serverLease.hostKey, immediateCooldown = hardErr)
            return null
        } finally {
            serverLease.release()
        }
    }

    private suspend fun downloadChunkWithRetriesOrNullIfSuperseded(
        appId: Int,
        depotId: Int,
        chunk: ChunkData,
        cdnPool: SteamCdnPool,
        seqWriter: OrderedDepotWriter.SequentialFileWriter,
        tracker: InFlightChunkTracker,
    ): Pair<ByteArray, String>? {
        val chunkIdHex = Strings.toHex(chunk.chunkID ?: throw IOException("Missing ChunkID"))
        val command = "depot/$depotId/chunk/$chunkIdHex"
        val triedHosts = LinkedHashSet<String>()
        var lastError: Throwable? = null

        for (attempt in 1..MAX_CHUNK_RETRIES) {
            if (chunk.offset < seqWriter.writtenOffset) {
                return null
            }
            if (attempt == 4) {
                cdnPool.widenFromOtherCells()
            }
            val serverLease = cdnPool.acquireServer(excludeHostKeys = if (attempt <= 3) triedHosts else emptySet())
            triedHosts += serverLease.hostKey
            tracker.activeHost.set(serverLease.hostKey)
            val startNs = System.nanoTime()

            try {
                val response =
                    executeAuthorizedCdnGet(
                        appId = appId,
                        depotId = depotId,
                        server = serverLease.server,
                        hostKey = serverLease.hostKey,
                        command = command,
                        cdnPool = cdnPool,
                    ) { call ->
                        tracker.activeCall.set(call)
                    }
                val elapsedMs = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(1L)

                if (response.code in 200..299 && response.bytes.size == chunk.compressedLength) {
                    cdnPool.recordSuccess(serverLease.hostKey, response.bytes.size, elapsedMs)
                    return response.bytes to serverLease.hostKey
                }

                lastError =
                    IOException(
                        "CDN ${serverLease.hostKey} returned HTTP ${response.code} " +
                            "(bytes=${response.bytes.size}, expected=${chunk.compressedLength})",
                    )
                cdnPool.recordFailure(
                    serverLease.hostKey,
                    immediateCooldown = response.code == 401 || response.code == 403,
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // If the frontier hedge already wrote this chunk and cancelled our stuck socket, exit cleanly!
                if (chunk.offset < seqWriter.writtenOffset) {
                    return null
                }
                lastError = e
                val hardErr = e is java.net.UnknownHostException || e is javax.net.ssl.SSLException
                cdnPool.recordFailure(serverLease.hostKey, immediateCooldown = hardErr)
            } finally {
                tracker.activeCall.set(null)
                serverLease.release()
            }

            if (chunk.offset < seqWriter.writtenOffset) {
                return null
            }
            if (attempt < MAX_CHUNK_RETRIES) {
                delay(150L * attempt)
            }
        }
        if (chunk.offset < seqWriter.writtenOffset) {
            return null
        }
        throw IOException("Failed to download chunk $chunkIdHex after $MAX_CHUNK_RETRIES attempts", lastError)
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
            if (attempt == 4) {
                cdnPool.widenFromOtherCells()
            }
            val serverLease = cdnPool.acquireServer(excludeHostKeys = if (attempt <= 3) triedHosts else emptySet())
            triedHosts += serverLease.hostKey
            val startNs = System.nanoTime()

            try {
                val response =
                    executeAuthorizedCdnGet(
                        appId = appId,
                        depotId = depotId,
                        server = serverLease.server,
                        hostKey = serverLease.hostKey,
                        command = command,
                        cdnPool = cdnPool,
                    )
                val elapsedMs = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(1L)

                if (response.code in 200..299 && response.bytes.size == chunk.compressedLength) {
                    cdnPool.recordSuccess(serverLease.hostKey, response.bytes.size, elapsedMs)
                    return response.bytes to serverLease.hostKey
                }

                lastError =
                    IOException(
                        "CDN ${serverLease.hostKey} returned HTTP ${response.code} " +
                            "(bytes=${response.bytes.size}, expected=${chunk.compressedLength})",
                    )
                cdnPool.recordFailure(
                    serverLease.hostKey,
                    immediateCooldown = response.code == 401 || response.code == 403,
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                lastError = e
                val hardErr = e is java.net.UnknownHostException || e is javax.net.ssl.SSLException
                cdnPool.recordFailure(serverLease.hostKey, immediateCooldown = hardErr)
            } finally {
                serverLease.release()
            }

            if (attempt < MAX_CHUNK_RETRIES) {
                delay(150L * attempt)
            }
        }
        throw IOException("Failed to download chunk $chunkIdHex after $MAX_CHUNK_RETRIES attempts", lastError)
    }

    private suspend fun executeAuthorizedCdnGet(
        appId: Int,
        depotId: Int,
        server: `in`.dragonbra.javasteam.steam.cdn.Server,
        hostKey: String,
        command: String,
        cdnPool: SteamCdnPool,
        onCallCreated: ((Call) -> Unit)? = null,
    ): HttpBytesResponse {
        val cachedToken = cdnPool.getCachedAuthToken(depotId, hostKey)
        var response = executeChunkGet(server, command, cachedToken, cdnPool, onCallCreated)
        if (response.code == 401 || response.code == 403) {
            val refreshed = cdnPool.refreshAuthToken(appId, depotId, server, forceRefresh = cachedToken != null)
            if (!refreshed.isNullOrBlank() && refreshed != cachedToken) {
                response = executeChunkGet(server, command, refreshed, cdnPool, onCallCreated)
            }
        }
        return response
    }

    private suspend fun executeChunkGet(
        server: `in`.dragonbra.javasteam.steam.cdn.Server,
        command: String,
        token: String?,
        cdnPool: SteamCdnPool,
        onCallCreated: ((Call) -> Unit)? = null,
    ): HttpBytesResponse {
        val url = SteamCdnPool.buildCommandUrl(server, command, token, cdnPool.proxyServer)
        val req =
            SteamCdnPool
                .applyCdnHeaders(
                    Request
                        .Builder()
                        .url(url)
                        .get(),
                ).build()
        return cdnPool.fetchBytes(req, onCallCreated = onCallCreated)
    }

    private suspend fun resolveDepotManifestIds(
        request: AppDownloadRequest,
        branch: String,
    ): List<Pair<Int, Long>> {
        if (request.depotIds.isNotEmpty() && request.manifestIds.size == request.depotIds.size) {
            return request.depotIds.zip(request.manifestIds)
        }
        val details = libraryRepository.fetchGameDetails(request.appId, forceRefresh = false)
        val matching = selectDepotsForRequest(details, request)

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
            val cached =
                runCatching {
                    BufferedInputStream(FileInputStream(cacheFile), 65_536).use { bis ->
                        DepotManifest.deserialize(bis)
                    }
                }.getOrNull()
            if (cached != null) {
                FastChunkCrypto.decryptManifestFilenames(cached, depotKey)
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
        for (attempt in 1..MAX_MANIFEST_ATTEMPTS) {
            if (attempt == 4) {
                cdnPool.widenFromOtherCells()
            }
            val serverEntry = cdnPool.pickServer(excludeHostKeys = triedHosts)
            triedHosts += serverEntry.hostKey
            val scheme =
                if (serverEntry.server.protocol == `in`.dragonbra.javasteam.steam.cdn.Server.ConnectionProtocol.HTTP) {
                    "http"
                } else {
                    "https"
                }
            try {
                val resp =
                    executeAuthorizedCdnGet(
                        appId = appId,
                        depotId = depotId,
                        server = serverEntry.server,
                        hostKey = serverEntry.hostKey,
                        command = command,
                        cdnPool = cdnPool,
                    )
                if (resp.code in 200..299 && resp.bytes.isNotEmpty()) {
                    val manifestBytes =
                        ZipInputStream(ByteArrayInputStream(resp.bytes)).use { zis ->
                            zis.nextEntry ?: throw IOException("Empty manifest zip for depot $depotId")
                            zis.readBytes()
                        }
                    val manifest = DepotManifest.deserialize(ByteArrayInputStream(manifestBytes))
                    FastChunkCrypto.decryptManifestFilenames(manifest, depotKey)
                    runCatching {
                        BufferedOutputStream(FileOutputStream(cacheFile), 65_536).use { bos ->
                            manifest.serialize(bos)
                        }
                    }
                    AppLog.i(
                        TAG,
                        "Downloaded manifest ${depotId}_$manifestId via $scheme://${serverEntry.hostKey} " +
                            "(${manifest.files.size} entries)",
                    )
                    return manifest
                }
                lastError = IOException("Manifest HTTP ${resp.code} from $scheme://${serverEntry.hostKey}")
                AppLog.w(
                    TAG,
                    "Manifest attempt $attempt/$MAX_MANIFEST_ATTEMPTS failed: ${lastError.message}",
                )
                cdnPool.recordFailure(serverEntry.hostKey, immediateCooldown = resp.code == 401 || resp.code == 403)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                lastError = e
                AppLog.w(
                    TAG,
                    "Manifest attempt $attempt/$MAX_MANIFEST_ATTEMPTS failed on $scheme://${serverEntry.hostKey}",
                    e,
                )
                val hardErr =
                    e is java.net.UnknownHostException ||
                        e is javax.net.ssl.SSLException ||
                        e is java.net.UnknownServiceException
                cdnPool.recordFailure(serverEntry.hostKey, immediateCooldown = hardErr)
            }
            delay(150L * attempt)
        }
        val causeSummary =
            lastError
                ?.message
                ?.takeIf { it.isNotBlank() }
                ?.let { " ($it)" }
                .orEmpty()
        throw IOException("Failed to download manifest $manifestId for depot $depotId$causeSummary", lastError)
    }
}
