package com.steamdepot.android.download

import com.steamdepot.android.logging.AppLog
import `in`.dragonbra.javasteam.types.ChunkData
import kotlinx.coroutines.delay
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.Closeable
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.util.TreeMap
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

@Serializable
data class DepotResumeCheckpoint(
    val depotId: Int,
    val manifestId: Long,
    val completedFiles: Set<String> = emptySet(),
    val partialFileOffsets: Map<String, Long> = emptyMap(),
)

data class FileResumePlan(
    val relativePath: String,
    val startingOffset: Long,
    val alreadyCompleted: Boolean,
    val neededChunks: List<ChunkData>,
)

/**
 * GameNative-style sequential append-only depot writer with bounded out-of-order chunk
 * coalescing and fast contiguous EOF resume checkpointing.
 *
 * Key properties:
 * - Never calls `setLength()` pre-allocation (prevents Android FUSE random-write zero-fill stalls).
 * - Reorders out-of-order arrived chunks in a bounded memory window (default 48 MiB) and coalesces
 *   contiguous chunks into 4 MiB sequential EOF writes.
 * - Persists `resume_v1.json` checkpoints so Pause -> Resume (even across phone reboots!) skips
 *   all already-written bytes in milliseconds instead of re-reading gigabytes through FUSE.
 */
class OrderedDepotWriter(
    private val installDir: File,
    private val depotId: Int,
    private val manifestId: Long,
    private val maxReorderBufferBytes: Long = DEFAULT_MAX_REORDER_BYTES,
) {
    companion object {
        private const val TAG = "OrderedWriter"
        const val CONFIG_DIR_NAME = ".DepotDownloader"
        const val DEFAULT_MAX_REORDER_BYTES = 48L * 1024L * 1024L
        private const val COALESCE_WRITE_BYTES = 4 * 1024 * 1024 // 4 MiB per sequential flush batch
        private const val CHECKPOINT_FLUSH_INTERVAL_BYTES = 16L * 1024L * 1024L
        private const val CHECKPOINT_FLUSH_INTERVAL_MS = 5_000L

        private val asyncCheckpointExecutor =
            Executors.newSingleThreadExecutor { runnable ->
                Thread(runnable, "DepotCheckpointWriter").apply { isDaemon = true }
            }

        private val json =
            Json {
                ignoreUnknownKeys = true
                encodeDefaults = true
            }

        /**
         * Reads on-disk `.DepotDownloader/resume_*_v1.json` checkpoints to compute contiguous bytes
         * already written to disk for crash/restart progress reconciliation.
         */
        fun readCheckpointProgressBytes(installDir: File): Long {
            val configDir = File(installDir, CONFIG_DIR_NAME)
            if (!configDir.isDirectory) return 0L
            val files =
                configDir.listFiles { f ->
                    f.isFile && f.name.startsWith("resume_") && f.name.endsWith("_v1.json")
                } ?: return 0L
            var total = 0L
            val countedFiles = HashSet<String>()
            for (cpFile in files) {
                val cp =
                    runCatching {
                        json.decodeFromString<DepotResumeCheckpoint>(cpFile.readText())
                    }.getOrNull() ?: continue
                for (rel in cp.completedFiles) {
                    if (countedFiles.add(rel)) {
                        val f = File(installDir, rel)
                        if (f.isFile) total += f.length()
                    }
                }
                for ((rel, offset) in cp.partialFileOffsets) {
                    if (countedFiles.add(rel)) {
                        val f = File(installDir, rel)
                        val diskLen = if (f.isFile) f.length() else 0L
                        total += minOf(offset, diskLen).coerceAtLeast(0L)
                    }
                }
            }
            return total
        }
    }

    private val canonicalInstallDir: File = runCatching { installDir.canonicalFile }.getOrElse { installDir.absoluteFile }
    private val configDir = File(installDir, CONFIG_DIR_NAME).apply { mkdirs() }
    private val checkpointFile = File(configDir, "resume_${depotId}_v1.json")

    private val checkpointLock = Any()
    private val checkpointWriteLock = Any()
    private val completedFiles = LinkedHashSet<String>()
    private val partialOffsets = LinkedHashMap<String, Long>()
    private val createdDirs = ConcurrentHashMap.newKeySet<String>()
    private val bufferedBytes = AtomicLong(0L)
    private val bytesSinceLastCheckpoint = AtomicLong(0L)
    private val checkpointDirty = AtomicBoolean(false)
    private val checkpointFlushing = AtomicBoolean(false)
    private val lastCheckpointFlushMs = AtomicLong(0L)
    internal val checkpointSaveCount = AtomicInteger(0)

    init {
        loadCheckpoint()
    }

    fun currentBufferedBytes(): Long = bufferedBytes.get()

    /**
     * Computes which chunks are needed for [relativePath] without scanning untouched bytes.
     */
    fun planFileResume(
        relativePath: String,
        expectedTotalSize: Long,
        chunks: List<ChunkData>,
        forceVerifyExisting: Boolean = false,
    ): FileResumePlan {
        val sortedChunks = chunks.sortedBy { it.offset }
        val targetFile = resolveTargetFile(relativePath)

        if (expectedTotalSize == 0L || sortedChunks.isEmpty()) {
            val alreadyDone = targetFile.exists() && targetFile.length() == 0L
            return FileResumePlan(
                relativePath = relativePath,
                startingOffset = 0L,
                alreadyCompleted = alreadyDone,
                neededChunks = emptyList(),
            )
        }

        val checkpointedComplete: Boolean
        val checkpointedOffset: Long
        synchronized(checkpointLock) {
            checkpointedComplete = relativePath in completedFiles
            checkpointedOffset = partialOffsets[relativePath] ?: 0L
        }

        // Fast path 1: Previously marked completed in checkpoint and file size matches
        if (checkpointedComplete && !forceVerifyExisting && targetFile.isFile && targetFile.length() == expectedTotalSize) {
            return FileResumePlan(
                relativePath = relativePath,
                startingOffset = expectedTotalSize,
                alreadyCompleted = true,
                neededChunks = emptyList(),
            )
        }

        // Fast path 2: Previously written sequentially up to checkpointedOffset
        if (checkpointedOffset > 0L && !forceVerifyExisting && targetFile.isFile && targetFile.length() >= checkpointedOffset) {
            val verifiedOffset = verifyTailAndTruncate(targetFile, sortedChunks, checkpointedOffset)
            if (verifiedOffset >= expectedTotalSize) {
                markFileCompleted(relativePath)
                return FileResumePlan(
                    relativePath = relativePath,
                    startingOffset = expectedTotalSize,
                    alreadyCompleted = true,
                    neededChunks = emptyList(),
                )
            }
            val remaining = sortedChunks.filter { it.offset >= verifiedOffset }
            return FileResumePlan(
                relativePath = relativePath,
                startingOffset = verifiedOffset,
                alreadyCompleted = remaining.isEmpty(),
                neededChunks = remaining,
            )
        }

        // Fallback path: Existing un-journaled file or explicit verify requested.
        // Validates contiguous prefix from offset 0 and STOPS at the first bad chunk!
        if (targetFile.isFile && targetFile.length() > 0L) {
            val validPrefix = validateContiguousPrefixAndTruncate(targetFile, sortedChunks)
            if (validPrefix >= expectedTotalSize) {
                markFileCompleted(relativePath)
                return FileResumePlan(
                    relativePath = relativePath,
                    startingOffset = expectedTotalSize,
                    alreadyCompleted = true,
                    neededChunks = emptyList(),
                )
            }
            updatePartialOffset(relativePath, validPrefix)
            val remaining = sortedChunks.filter { it.offset >= validPrefix }
            return FileResumePlan(
                relativePath = relativePath,
                startingOffset = validPrefix,
                alreadyCompleted = remaining.isEmpty(),
                neededChunks = remaining,
            )
        }

        // Brand-new file: zero pre-allocation!
        return FileResumePlan(
            relativePath = relativePath,
            startingOffset = 0L,
            alreadyCompleted = false,
            neededChunks = sortedChunks,
        )
    }

    fun openFileWriter(
        relativePath: String,
        startingOffset: Long,
        expectedTotalSize: Long,
        executable: Boolean,
    ): SequentialFileWriter {
        val targetFile = resolveTargetFile(relativePath)
        ensureParentDir(targetFile)
        return SequentialFileWriter(
            relativePath = relativePath,
            targetFile = targetFile,
            initialOffset = startingOffset,
            expectedTotalSize = expectedTotalSize,
            executable = executable,
        )
    }

    /**
     * Fast direct write path for brand-new single-chunk files (avoids RandomAccessFile length/seek,
     * TreeMap allocation, and per-file FUSE canonicalFile/mkdirs syscalls on 40k+ small-file depots).
     */
    fun writeSingleChunkFile(
        relativePath: String,
        data: ByteArray,
        executable: Boolean,
    ) {
        val targetFile = resolveTargetFile(relativePath)
        ensureParentDir(targetFile)
        FileOutputStream(targetFile).use { fos ->
            fos.write(data)
        }
        if (executable) {
            runCatching { targetFile.setExecutable(true) }
        }
        markFileCompleted(relativePath)
    }

    fun createEmptyFile(
        relativePath: String,
        executable: Boolean,
    ) {
        val targetFile = resolveTargetFile(relativePath)
        ensureParentDir(targetFile)
        if (!targetFile.exists()) {
            targetFile.createNewFile()
        } else if (targetFile.length() > 0L) {
            RandomAccessFile(targetFile, "rw").use { it.setLength(0L) }
        }
        if (executable) {
            runCatching { targetFile.setExecutable(true) }
        }
        markFileCompleted(relativePath)
    }

    fun markFileCompleted(
        relativePath: String,
        flushImmediately: Boolean = false,
    ) {
        synchronized(checkpointLock) {
            completedFiles.add(relativePath)
            partialOffsets.remove(relativePath)
        }
        checkpointDirty.set(true)
        if (flushImmediately) {
            saveCheckpoint()
        } else {
            maybeScheduleAsyncCheckpoint(forceNow = false)
        }
    }

    fun flushCheckpoint() {
        bytesSinceLastCheckpoint.set(0L)
        saveCheckpoint()
    }

    fun clearCheckpoint() {
        synchronized(checkpointLock) {
            completedFiles.clear()
            partialOffsets.clear()
        }
        runCatching {
            if (checkpointFile.exists()) checkpointFile.delete()
        }
    }

    private fun updatePartialOffset(
        relativePath: String,
        offset: Long,
    ) {
        synchronized(checkpointLock) {
            if (offset > 0L) {
                partialOffsets[relativePath] = offset
            } else {
                partialOffsets.remove(relativePath)
            }
        }
    }

    private fun resolveTargetFile(relativePath: String): File {
        val sanitized = relativePath.replace('\\', '/').trimStart('/')
        if (sanitized.isEmpty() || sanitized.indexOf('\u0000') >= 0) {
            throw SecurityException("Invalid manifest file path: $relativePath")
        }
        var needsCanonicalCheck = false
        var start = 0
        while (start <= sanitized.length) {
            val slash = sanitized.indexOf('/', start)
            val end = if (slash < 0) sanitized.length else slash
            val segLen = end - start
            if (
                (segLen == 2 && sanitized[start] == '.' && sanitized[start + 1] == '.') ||
                (segLen == 1 && sanitized[start] == '.')
            ) {
                needsCanonicalCheck = true
                break
            }
            if (slash < 0) break
            start = slash + 1
        }
        val candidate = File(installDir, sanitized)
        if (needsCanonicalCheck) {
            val canonicalCandidate = candidate.canonicalFile
            if (
                canonicalCandidate.path != canonicalInstallDir.path &&
                !canonicalCandidate.path.startsWith(canonicalInstallDir.path + File.separator)
            ) {
                throw SecurityException("Manifest file escapes install directory: $relativePath")
            }
        }
        return candidate
    }

    private fun ensureParentDir(targetFile: File) {
        val parent = targetFile.parentFile ?: return
        val path = parent.path
        if (createdDirs.add(path) && !parent.isDirectory) {
            parent.mkdirs()
        }
    }

    private fun maybeScheduleAsyncCheckpoint(forceNow: Boolean) {
        val now = System.currentTimeMillis()
        if (!forceNow && now - lastCheckpointFlushMs.get() < CHECKPOINT_FLUSH_INTERVAL_MS) {
            return
        }
        if (!checkpointFlushing.compareAndSet(false, true)) {
            return
        }
        lastCheckpointFlushMs.set(now)
        asyncCheckpointExecutor.execute {
            try {
                if (checkpointDirty.get()) {
                    saveCheckpoint()
                }
            } finally {
                checkpointFlushing.set(false)
            }
        }
    }

    /**
     * Verifies only the final chunk at [savedOffset] (< 2 ms) to ensure crash consistency,
     * truncating any uncommitted tail bytes past [savedOffset].
     */
    private fun verifyTailAndTruncate(
        file: File,
        sortedChunks: List<ChunkData>,
        savedOffset: Long,
    ): Long {
        val lastWrittenChunk =
            sortedChunks.lastOrNull { it.offset + it.uncompressedLength <= savedOffset }
                ?: return 0L
        val alignedOffset = lastWrittenChunk.offset + lastWrittenChunk.uncompressedLength

        RandomAccessFile(file, "rw").use { raf ->
            val buf = ByteArray(lastWrittenChunk.uncompressedLength)
            raf.seek(lastWrittenChunk.offset)
            val read = readFullyOrEof(raf, buf)
            val validTail =
                read == lastWrittenChunk.uncompressedLength &&
                    FastChunkCrypto.steamAdler32(buf, 0, read) == lastWrittenChunk.checksum
            if (validTail) {
                if (raf.length() != alignedOffset) {
                    raf.setLength(alignedOffset)
                }
                return alignedOffset
            }
        }
        AppLog.w(TAG, "Tail checksum mismatch for ${file.name}; falling back to prefix scan")
        return validateContiguousPrefixAndTruncate(file, sortedChunks)
    }

    private fun validateContiguousPrefixAndTruncate(
        file: File,
        sortedChunks: List<ChunkData>,
    ): Long {
        var validOffset = 0L
        RandomAccessFile(file, "rw").use { raf ->
            val fileLen = raf.length()
            for (chunk in sortedChunks) {
                if (chunk.offset != validOffset) break
                if (chunk.offset + chunk.uncompressedLength > fileLen) break
                val buf = ByteArray(chunk.uncompressedLength)
                raf.seek(chunk.offset)
                val read = readFullyOrEof(raf, buf)
                if (read != chunk.uncompressedLength) break
                if (FastChunkCrypto.steamAdler32(buf, 0, read) != chunk.checksum) break
                validOffset = chunk.offset + chunk.uncompressedLength
            }
            if (fileLen != validOffset) {
                raf.setLength(validOffset)
            }
        }
        return validOffset
    }

    private fun readFullyOrEof(
        raf: RandomAccessFile,
        buffer: ByteArray,
    ): Int {
        var total = 0
        while (total < buffer.size) {
            val n = raf.read(buffer, total, buffer.size - total)
            if (n < 0) break
            total += n
        }
        return total
    }

    private fun loadCheckpoint() {
        if (!checkpointFile.exists()) return
        runCatching {
            val loaded = json.decodeFromString<DepotResumeCheckpoint>(checkpointFile.readText())
            if (loaded.depotId == depotId && loaded.manifestId == manifestId) {
                synchronized(checkpointLock) {
                    completedFiles.addAll(loaded.completedFiles)
                    partialOffsets.putAll(loaded.partialFileOffsets)
                }
            }
        }.onFailure { error ->
            AppLog.w(TAG, "Ignoring unreadable resume checkpoint", error)
        }
    }

    private fun saveCheckpoint() {
        synchronized(checkpointWriteLock) {
            val snapshot =
                synchronized(checkpointLock) {
                    checkpointDirty.set(false)
                    DepotResumeCheckpoint(
                        depotId = depotId,
                        manifestId = manifestId,
                        completedFiles = completedFiles.toSet(),
                        partialFileOffsets = partialOffsets.toMap(),
                    )
                }
            lastCheckpointFlushMs.set(System.currentTimeMillis())
            runCatching {
                configDir.mkdirs()
                val encoded = json.encodeToString(snapshot)
                val tmp = File(configDir, "${checkpointFile.name}.tmp")
                tmp.writeText(encoded)
                if (!tmp.renameTo(checkpointFile)) {
                    checkpointFile.writeText(encoded)
                    tmp.delete()
                }
                checkpointSaveCount.incrementAndGet()
            }.onFailure { error ->
                checkpointDirty.set(true)
                AppLog.w(TAG, "Failed to persist resume checkpoint", error)
            }
        }
    }

    private class PendingChunkEntry(
        val data: ByteArray,
        val lease: DownloadByteBudget.Lease?,
    )

    inner class SequentialFileWriter(
        private val relativePath: String,
        private val targetFile: File,
        initialOffset: Long,
        private val expectedTotalSize: Long,
        private val executable: Boolean,
    ) : Closeable {
        private val lock = Any()
        private val pending = TreeMap<Long, PendingChunkEntry>()
        private var raf: RandomAccessFile? = null
        private var filePos: Long = -1L

        @Volatile
        var writtenOffset: Long = initialOffset
            private set

        fun pendingChunkCount(): Int = synchronized(lock) { pending.size }

        /**
         * Suspends if the global out-of-order reorder buffer exceeds [maxReorderBufferBytes],
         * except when the incoming chunk IS the exact next contiguous chunk needed to unblock draining!
         */
        suspend fun awaitReorderCapacity(chunkOffset: Long) {
            while (chunkOffset != writtenOffset && bufferedBytes.get() >= maxReorderBufferBytes) {
                delay(15L)
            }
        }

        /**
         * Accepts a decrypted, checksum-verified chunk at [chunkOffset] and immediately drains
         * any newly contiguous prefix sequentially to disk via zero-copy gathering writes.
         * Ownership of [lease] transfers to this writer and is guaranteed to be released once
         * written to disk, deduplicated, or closed.
         */
        fun submitChunk(
            chunkOffset: Long,
            data: ByteArray,
            lease: DownloadByteBudget.Lease? = null,
        ): Long {
            var flushedBytes = 0L
            synchronized(lock) {
                if (chunkOffset < writtenOffset) {
                    lease?.release()
                    return 0L
                }
                if (pending.containsKey(chunkOffset)) {
                    lease?.release()
                    return 0L
                }
                pending[chunkOffset] = PendingChunkEntry(data, lease)
                bufferedBytes.addAndGet(data.size.toLong())
                flushedBytes = drainContiguousLocked()
            }
            if (flushedBytes > 0L) {
                updatePartialOffset(relativePath, writtenOffset)
                checkpointDirty.set(true)
                val accumulated = bytesSinceLastCheckpoint.addAndGet(flushedBytes)
                if (accumulated >= CHECKPOINT_FLUSH_INTERVAL_BYTES) {
                    bytesSinceLastCheckpoint.set(0L)
                    maybeScheduleAsyncCheckpoint(forceNow = true)
                }
            }
            return flushedBytes
        }

        fun finishIfComplete(): Boolean {
            synchronized(lock) {
                drainContiguousLocked()
                val done = writtenOffset >= expectedTotalSize && pending.isEmpty()
                closeChannelLocked()
                if (done) {
                    if (executable) {
                        runCatching { targetFile.setExecutable(true) }
                    }
                    markFileCompleted(relativePath)
                } else {
                    updatePartialOffset(relativePath, writtenOffset)
                    saveCheckpoint()
                }
                return done
            }
        }

        override fun close() {
            var shouldFlush = false
            synchronized(lock) {
                runCatching { drainContiguousLocked() }
                // Release any remaining un-drained out-of-order chunks from buffer & budget accounting
                var released = 0L
                for (entry in pending.values) {
                    released += entry.data.size.toLong()
                    entry.lease?.release()
                }
                pending.clear()
                if (released > 0L) {
                    bufferedBytes.addAndGet(-released)
                }
                closeChannelLocked()
                if (writtenOffset < expectedTotalSize && writtenOffset > 0L) {
                    updatePartialOffset(relativePath, writtenOffset)
                    shouldFlush = true
                }
            }
            if (shouldFlush) {
                saveCheckpoint()
            }
        }

        private fun drainContiguousLocked(): Long {
            var totalFlushed = 0L
            while (pending.isNotEmpty() && pending.firstKey() == writtenOffset) {
                val batch = ArrayList<PendingChunkEntry>(8)
                var batchSize = 0
                var cursor = writtenOffset

                while (pending.isNotEmpty() && pending.firstKey() == cursor) {
                    val nextEntry = pending[cursor] ?: break
                    if (batch.isNotEmpty() && batchSize + nextEntry.data.size > COALESCE_WRITE_BYTES) {
                        break
                    }
                    pending.remove(cursor)
                    batch.add(nextEntry)
                    batchSize += nextEntry.data.size
                    cursor += nextEntry.data.size.toLong()
                }

                if (batch.isEmpty()) break
                try {
                    val file = ensureFileOpenLocked()
                    writeBatchSequentially(file, batch, writtenOffset)
                    writtenOffset = cursor
                    totalFlushed += batchSize.toLong()
                } finally {
                    bufferedBytes.addAndGet(-batchSize.toLong())
                    for (entry in batch) {
                        entry.lease?.release()
                    }
                }
            }
            return totalFlushed
        }

        private fun ensureFileOpenLocked(): RandomAccessFile {
            raf?.let { return it }
            val opened = RandomAccessFile(targetFile, "rw")
            if (opened.length() != writtenOffset) {
                opened.setLength(writtenOffset)
            }
            opened.seek(writtenOffset)
            filePos = writtenOffset
            raf = opened
            return opened
        }

        private fun closeChannelLocked() {
            runCatching { raf?.close() }
            raf = null
            filePos = -1L
        }

        /**
         * Writes contiguous chunks directly via [RandomAccessFile.write] (Android `IoBridge.write`)
         * instead of `FileChannel.write(ByteBuffer.wrap(...))`, avoiding OpenJDK/ART's
         * `sun.nio.ch.Util$BufferCache` ThreadLocal `DirectByteBuffer` leak (115+ MB in Dalvik LOS)
         * and avoiding any intermediate 4 MiB array copy.
         */
        private fun writeBatchSequentially(
            file: RandomAccessFile,
            batch: List<PendingChunkEntry>,
            offset: Long,
        ) {
            if (filePos != offset) {
                file.seek(offset)
                filePos = offset
            }
            for (entry in batch) {
                val bytes = entry.data
                file.write(bytes, 0, bytes.size)
                filePos += bytes.size.toLong()
            }
        }
    }
}
