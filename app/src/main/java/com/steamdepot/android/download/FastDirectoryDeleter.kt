package com.steamdepot.android.download

import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import com.steamdepot.android.logging.AppLog
import `in`.dragonbra.javasteam.enums.EDepotFileFlag
import `in`.dragonbra.javasteam.types.DepotManifest
import kotlinx.serialization.json.Json
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.NoSuchFileException
import java.nio.file.Paths
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

enum class UnlinkOutcome {
    DELETED_FILE,
    IS_DIRECTORY,
    NOT_FOUND,
    FAILED,
}

interface FastDeleteFsOps {
    fun listNames(dirPath: String): Array<String>?

    fun unlinkFileOrDetectDir(path: String): UnlinkOutcome

    fun rmdir(dirPath: String): Boolean
}

data class FastDeleteProgress(
    val deletedFiles: Int,
    val totalFiles: Int,
    val currentPath: String,
)

data class FastDeleteResult(
    val completed: Boolean,
    val cancelled: Boolean,
    val deletedFilesInRun: Int,
    val totalDeletedFiles: Int,
    val totalFiles: Int,
    val directoryStillExists: Boolean,
)

/**
 * High-throughput, cancellable, two-stage parallel directory deleter tuned for Android MediaProvider FUSE.
 *
 * Key properties:
 * - **1 FUSE syscall per file**: Uses optimistic `Os.unlink(path)` on Android without calling `stat()`
 *   first; directories return `EISDIR`/`EPERM` and are queued for parallel traversal + bottom-up `Os.rmdir`.
 * - **Full parallelism on both deep and flat trees**: Directory listings are sliced into 64-entry unlink
 *   batches shared across [DEFAULT_WORKER_THREADS] workers, saturating MediaProvider's FUSE worker pool.
 * - **Zero upfront scan stall**: Reads initial file count from `.DepotDownloader/resume_*_v1.json` or
 *   cached `.manifest` files in milliseconds, dynamically refining as directories are discovered.
 * - **Crash & cancel-safe two-stage order**: Stage 1 deletes game files while leaving `.DepotDownloader/`
 *   untouched; Stage 2 deletes `.DepotDownloader/` and the root directory ONLY after Stage 1 finishes
 *   without cancellation. If interrupted or force-killed midway, `.DepotDownloader/` remains intact so the
 *   user can either continue deleting or re-download only the deleted parts.
 */
object FastDirectoryDeleter {
    private const val TAG = "FastDeleter"
    const val DEFAULT_WORKER_THREADS = 8
    private const val UNLINK_BATCH_SIZE = 64
    private const val PROGRESS_EMIT_INTERVAL_MS = 120L

    private val json =
        Json {
            ignoreUnknownKeys = true
        }

    internal val androidPosixFsOps: FastDeleteFsOps =
        object : FastDeleteFsOps {
            override fun listNames(dirPath: String): Array<String>? = File(dirPath).list()

            override fun unlinkFileOrDetectDir(path: String): UnlinkOutcome =
                try {
                    Os.remove(path)
                    UnlinkOutcome.DELETED_FILE
                } catch (e: ErrnoException) {
                    when (e.errno) {
                        OsConstants.ENOENT -> UnlinkOutcome.NOT_FOUND

                        OsConstants.ENOTEMPTY,
                        OsConstants.EEXIST,
                        OsConstants.EISDIR,
                        OsConstants.EPERM,
                        -> UnlinkOutcome.IS_DIRECTORY

                        else -> fallbackUnlink(path)
                    }
                } catch (_: Throwable) {
                    fallbackUnlink(path)
                }

            override fun rmdir(dirPath: String): Boolean =
                try {
                    Os.remove(dirPath)
                    true
                } catch (e: ErrnoException) {
                    if (e.errno == OsConstants.ENOENT) true else File(dirPath).delete()
                } catch (_: Throwable) {
                    File(dirPath).delete()
                }

            private fun fallbackUnlink(path: String): UnlinkOutcome {
                val file = File(path)
                return when {
                    !file.exists() -> UnlinkOutcome.NOT_FOUND
                    file.isDirectory -> UnlinkOutcome.IS_DIRECTORY
                    file.delete() -> UnlinkOutcome.DELETED_FILE
                    else -> UnlinkOutcome.FAILED
                }
            }
        }

    internal val jvmNioFsOps: FastDeleteFsOps =
        object : FastDeleteFsOps {
            override fun listNames(dirPath: String): Array<String>? = File(dirPath).list()

            override fun unlinkFileOrDetectDir(path: String): UnlinkOutcome {
                val nioPath = Paths.get(path)
                if (Files.isDirectory(nioPath, LinkOption.NOFOLLOW_LINKS)) {
                    return UnlinkOutcome.IS_DIRECTORY
                }
                return try {
                    if (Files.deleteIfExists(nioPath)) {
                        UnlinkOutcome.DELETED_FILE
                    } else {
                        UnlinkOutcome.NOT_FOUND
                    }
                } catch (_: NoSuchFileException) {
                    UnlinkOutcome.NOT_FOUND
                } catch (_: Throwable) {
                    if (Files.isDirectory(nioPath, LinkOption.NOFOLLOW_LINKS)) {
                        UnlinkOutcome.IS_DIRECTORY
                    } else {
                        UnlinkOutcome.FAILED
                    }
                }
            }

            override fun rmdir(dirPath: String): Boolean {
                val nioPath = Paths.get(dirPath)
                return runCatching {
                    Files.deleteIfExists(nioPath)
                    true
                }.getOrElse { File(dirPath).delete() }
            }
        }

    fun defaultFsOps(): FastDeleteFsOps {
        val posixAvailable =
            runCatching {
                OsConstants.EISDIR != 0 && OsConstants.ENOENT != 0
            }.getOrDefault(false)
        return if (posixAvailable) androidPosixFsOps else jvmNioFsOps
    }

    fun isProtectedDirectory(dir: File): Boolean {
        val normalized = runCatching { dir.canonicalFile }.getOrElse { dir.absoluteFile }
        val path = normalized.path.trimEnd('/')
        if (path.isEmpty()) return true
        return path == "/" ||
            path == "/sdcard" ||
            path == "/storage" ||
            path == "/storage/emulated" ||
            path == "/storage/emulated/0" ||
            path.endsWith("/Download") ||
            path.endsWith("/Downloads") ||
            path.endsWith("/SteamDepot") ||
            path.endsWith("/SteamDepot/games")
    }

    /**
     * Reads an instant initial file count estimate from `.DepotDownloader/resume_*_v1.json` or
     * cached `.manifest` files without performing an expensive FUSE directory walk.
     */
    fun estimateFileCountFromMetadata(installDir: File): Int {
        val configDir = File(installDir, OrderedDepotWriter.CONFIG_DIR_NAME)
        if (!configDir.isDirectory) return 0

        val checkpointFiles =
            runCatching {
                configDir
                    .listFiles { f -> f.isFile && f.name.startsWith("resume_") && f.name.endsWith("_v1.json") }
                    .orEmpty()
            }.getOrDefault(emptyArray())

        if (checkpointFiles.isNotEmpty()) {
            val uniquePaths = HashSet<String>()
            for (cpFile in checkpointFiles) {
                val cp =
                    runCatching {
                        json.decodeFromString<DepotResumeCheckpoint>(cpFile.readText())
                    }.getOrNull() ?: continue
                uniquePaths.addAll(cp.completedFiles)
                uniquePaths.addAll(cp.partialFileOffsets.keys)
            }
            if (uniquePaths.isNotEmpty()) {
                return uniquePaths.size
            }
        }

        val manifestFiles =
            runCatching {
                configDir
                    .listFiles { f -> f.isFile && f.name.endsWith(".manifest") && f.length() > 0L }
                    .orEmpty()
            }.getOrDefault(emptyArray())

        if (manifestFiles.isNotEmpty()) {
            val uniquePaths = HashSet<String>()
            for (mf in manifestFiles) {
                val parsed =
                    runCatching {
                        BufferedInputStream(FileInputStream(mf), 65_536).use { bis ->
                            DepotManifest.deserialize(bis)
                        }
                    }.getOrNull() ?: continue
                if (parsed.filenamesEncrypted) continue
                for (file in parsed.files) {
                    if (!file.flags.contains(EDepotFileFlag.Directory) && !file.flags.contains(EDepotFileFlag.Symlink)) {
                        uniquePaths += file.fileName.replace('\\', '/').trimStart('/')
                    }
                }
            }
            if (uniquePaths.isNotEmpty()) {
                return uniquePaths.size
            }
        }

        return 0
    }

    private class DirNode(
        val path: String,
        val parent: DirNode?,
        val removeWhenEmpty: Boolean,
    ) {
        val pendingCount = AtomicInteger(1)
    }

    private sealed class DeleteTask {
        data class ScanDir(
            val node: DirNode,
        ) : DeleteTask()

        data class UnlinkBatch(
            val parent: DirNode,
            val names: List<String>,
        ) : DeleteTask()

        data object PoisonPill : DeleteTask()
    }

    fun deleteGameDirectory(
        dir: File,
        priorDeletedFiles: Int = 0,
        priorTotalFiles: Int = 0,
        workerThreads: Int = DEFAULT_WORKER_THREADS,
        fsOps: FastDeleteFsOps = defaultFsOps(),
        isCancelled: () -> Boolean = { false },
        onProgress: (FastDeleteProgress) -> Unit = {},
    ): FastDeleteResult {
        val normalized = runCatching { dir.canonicalFile }.getOrElse { dir.absoluteFile }
        if (isProtectedDirectory(normalized)) {
            AppLog.w(TAG, "Refusing to recursively delete protected directory: ${normalized.path}")
            return FastDeleteResult(
                completed = false,
                cancelled = false,
                deletedFilesInRun = 0,
                totalDeletedFiles = priorDeletedFiles,
                totalFiles = priorTotalFiles,
                directoryStillExists = normalized.exists(),
            )
        }
        if (!normalized.exists()) {
            return FastDeleteResult(
                completed = true,
                cancelled = false,
                deletedFilesInRun = 0,
                totalDeletedFiles = priorDeletedFiles,
                totalFiles = maxOf(priorTotalFiles, priorDeletedFiles),
                directoryStillExists = false,
            )
        }
        if (!normalized.isDirectory) {
            val removed = fsOps.unlinkFileOrDetectDir(normalized.path) != UnlinkOutcome.FAILED
            return FastDeleteResult(
                completed = removed,
                cancelled = false,
                deletedFilesInRun = if (removed) 1 else 0,
                totalDeletedFiles = priorDeletedFiles + if (removed) 1 else 0,
                totalFiles = maxOf(priorTotalFiles, priorDeletedFiles + 1),
                directoryStillExists = normalized.exists(),
            )
        }

        val metadataEstimate =
            if (priorTotalFiles > 0) {
                priorTotalFiles
            } else {
                estimateFileCountFromMetadata(normalized)
            }
        val effectiveBaseTotal = maxOf(priorTotalFiles, metadataEstimate)
        val discoveredEntries = AtomicInteger(0)
        val deletedInRun = AtomicInteger(0)
        val cancelledFlag = AtomicBoolean(false)
        val lastEmitMs = AtomicLong(0L)
        val rootPath = normalized.path
        val rootPrefixWithSep = "$rootPath${File.separator}"

        fun currentTotalEstimate(): Int {
            val done = priorDeletedFiles + deletedInRun.get()
            val discoveredTotal = priorDeletedFiles + discoveredEntries.get().coerceAtLeast(0)
            return maxOf(effectiveBaseTotal, discoveredTotal, done)
        }

        fun maybeEmitProgress(
            fullPath: String,
            force: Boolean = false,
        ) {
            val now = System.currentTimeMillis()
            val prev = lastEmitMs.get()
            if (!force && now - prev < PROGRESS_EMIT_INTERVAL_MS) return
            if (!force && !lastEmitMs.compareAndSet(prev, now)) return
            if (force) lastEmitMs.set(now)
            val rel =
                if (fullPath.startsWith(rootPrefixWithSep)) {
                    fullPath.substring(rootPrefixWithSep.length)
                } else {
                    fullPath
                }
            onProgress(
                FastDeleteProgress(
                    deletedFiles = priorDeletedFiles + deletedInRun.get(),
                    totalFiles = currentTotalEstimate(),
                    currentPath = rel,
                ),
            )
        }

        if (isCancelled()) {
            return FastDeleteResult(
                completed = false,
                cancelled = true,
                deletedFilesInRun = 0,
                totalDeletedFiles = priorDeletedFiles,
                totalFiles = currentTotalEstimate(),
                directoryStillExists = normalized.exists(),
            )
        }

        maybeEmitProgress(fullPath = "", force = true)

        // Stage 1: Delete all game files and subdirectories in parallel, leaving `.DepotDownloader/` intact.
        val workers = workerThreads.coerceIn(1, 16)
        val queue = LinkedBlockingQueue<DeleteTask>()
        val outstandingTasks = AtomicInteger(0)
        val rootNode = DirNode(path = rootPath, parent = null, removeWhenEmpty = false)

        fun enqueueTask(task: DeleteTask) {
            outstandingTasks.incrementAndGet()
            queue.put(task)
        }

        fun finishTask() {
            if (outstandingTasks.decrementAndGet() == 0) {
                repeat(workers) { queue.put(DeleteTask.PoisonPill) }
            }
        }

        fun finishNodeUnit(startNode: DirNode) {
            var cur: DirNode? = startNode
            while (cur != null) {
                if (cur.pendingCount.decrementAndGet() != 0) break
                if (cur.removeWhenEmpty && !cancelledFlag.get() && !isCancelled()) {
                    fsOps.rmdir(cur.path)
                }
                cur = cur.parent
            }
        }

        enqueueTask(DeleteTask.ScanDir(rootNode))

        val executor =
            Executors.newFixedThreadPool(workers) { runnable ->
                Thread(runnable, "FastDeleterWorker").apply { isDaemon = true }
            }
        val doneLatch = CountDownLatch(workers)

        try {
            repeat(workers) {
                executor.execute {
                    try {
                        while (true) {
                            val task = queue.take()
                            if (task === DeleteTask.PoisonPill) break
                            try {
                                if (cancelledFlag.get() || isCancelled()) {
                                    cancelledFlag.set(true)
                                    when (task) {
                                        is DeleteTask.ScanDir -> finishNodeUnit(task.node)
                                        is DeleteTask.UnlinkBatch -> finishNodeUnit(task.parent)
                                        DeleteTask.PoisonPill -> Unit
                                    }
                                    continue
                                }
                                when (task) {
                                    is DeleteTask.ScanDir -> {
                                        val node = task.node
                                        val rawNames = fsOps.listNames(node.path)
                                        if (rawNames != null && rawNames.isNotEmpty()) {
                                            val filtered =
                                                if (node === rootNode) {
                                                    rawNames.filterNot { it == OrderedDepotWriter.CONFIG_DIR_NAME }
                                                } else {
                                                    rawNames.asList()
                                                }
                                            if (filtered.isNotEmpty()) {
                                                discoveredEntries.addAndGet(filtered.size)
                                                val batchCount =
                                                    (filtered.size + UNLINK_BATCH_SIZE - 1) / UNLINK_BATCH_SIZE
                                                node.pendingCount.addAndGet(batchCount)
                                                var offset = 0
                                                while (offset < filtered.size) {
                                                    val end = minOf(offset + UNLINK_BATCH_SIZE, filtered.size)
                                                    enqueueTask(
                                                        DeleteTask.UnlinkBatch(
                                                            parent = node,
                                                            names = filtered.subList(offset, end),
                                                        ),
                                                    )
                                                    offset = end
                                                }
                                            }
                                        }
                                        finishNodeUnit(node)
                                    }

                                    is DeleteTask.UnlinkBatch -> {
                                        val parentNode = task.parent
                                        val prefix = "${parentNode.path}${File.separator}"
                                        for (name in task.names) {
                                            if (cancelledFlag.get() || isCancelled()) {
                                                cancelledFlag.set(true)
                                                break
                                            }
                                            val childPath = "$prefix$name"
                                            when (fsOps.unlinkFileOrDetectDir(childPath)) {
                                                UnlinkOutcome.DELETED_FILE -> {
                                                    deletedInRun.incrementAndGet()
                                                    maybeEmitProgress(childPath)
                                                }

                                                UnlinkOutcome.IS_DIRECTORY -> {
                                                    discoveredEntries.decrementAndGet()
                                                    val childNode =
                                                        DirNode(
                                                            path = childPath,
                                                            parent = parentNode,
                                                            removeWhenEmpty = true,
                                                        )
                                                    parentNode.pendingCount.incrementAndGet()
                                                    enqueueTask(DeleteTask.ScanDir(childNode))
                                                }

                                                UnlinkOutcome.NOT_FOUND, UnlinkOutcome.FAILED -> {
                                                    discoveredEntries.decrementAndGet()
                                                }
                                            }
                                        }
                                        finishNodeUnit(parentNode)
                                    }

                                    DeleteTask.PoisonPill -> {
                                        Unit
                                    }
                                }
                            } finally {
                                finishTask()
                            }
                        }
                    } catch (_: InterruptedException) {
                        cancelledFlag.set(true)
                        Thread.currentThread().interrupt()
                    } finally {
                        doneLatch.countDown()
                    }
                }
            }
            doneLatch.await()
        } catch (_: InterruptedException) {
            cancelledFlag.set(true)
            Thread.currentThread().interrupt()
        } finally {
            executor.shutdownNow()
        }

        val wasCancelled = cancelledFlag.get() || isCancelled()
        if (wasCancelled) {
            maybeEmitProgress(fullPath = "", force = true)
            val totalDone = priorDeletedFiles + deletedInRun.get()
            AppLog.i(
                TAG,
                "Deletion cancelled midway for $rootPath (deletedInRun=${deletedInRun.get()}, totalDone=$totalDone)",
            )
            return FastDeleteResult(
                completed = false,
                cancelled = true,
                deletedFilesInRun = deletedInRun.get(),
                totalDeletedFiles = totalDone,
                totalFiles = currentTotalEstimate(),
                directoryStillExists = normalized.exists(),
            )
        }

        // Stage 2: Only after Stage 1 succeeded without cancellation, remove `.DepotDownloader/` and root folder.
        val configDir = File(normalized, OrderedDepotWriter.CONFIG_DIR_NAME)
        if (configDir.exists()) {
            deleteSubtreeSerial(configDir, fsOps)
        }
        if (!fsOps.rmdir(rootPath) && normalized.exists()) {
            runCatching { normalized.deleteRecursively() }
        }

        val finalDeleted = priorDeletedFiles + deletedInRun.get()
        val finalTotal = maxOf(currentTotalEstimate(), finalDeleted)
        onProgress(
            FastDeleteProgress(
                deletedFiles = finalDeleted,
                totalFiles = finalTotal,
                currentPath = "",
            ),
        )
        AppLog.i(TAG, "Deleted game directory $rootPath (${deletedInRun.get()} game files removed)")
        return FastDeleteResult(
            completed = !normalized.exists(),
            cancelled = false,
            deletedFilesInRun = deletedInRun.get(),
            totalDeletedFiles = finalDeleted,
            totalFiles = finalTotal,
            directoryStillExists = normalized.exists(),
        )
    }

    private fun deleteSubtreeSerial(
        target: File,
        fsOps: FastDeleteFsOps,
    ) {
        val path = target.path
        val names = fsOps.listNames(path)
        if (names != null) {
            val prefix = "$path${File.separator}"
            for (name in names) {
                val childPath = "$prefix$name"
                if (fsOps.unlinkFileOrDetectDir(childPath) == UnlinkOutcome.IS_DIRECTORY) {
                    deleteSubtreeSerial(File(childPath), fsOps)
                }
            }
            fsOps.rmdir(path)
        } else {
            fsOps.unlinkFileOrDetectDir(path)
        }
    }
}
