package com.steamdepot.android.download

import com.steamdepot.android.logging.AppLog
import `in`.dragonbra.javasteam.types.ChunkData
import kotlinx.coroutines.delay
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.Closeable
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.util.TreeMap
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
        private const val COALESCE_WRITE_BYTES = 4 * 1024 * 1024 // 4 MiB per append write
        private const val CHECKPOINT_FLUSH_INTERVAL_BYTES = 16L * 1024L * 1024L

        private val json =
            Json {
                ignoreUnknownKeys = true
                encodeDefaults = true
            }
    }

    private val configDir = File(installDir, CONFIG_DIR_NAME).apply { mkdirs() }
    private val checkpointFile = File(configDir, "resume_${depotId}_v1.json")

    private val checkpointLock = Any()
    private val completedFiles = LinkedHashSet<String>()
    private val partialOffsets = LinkedHashMap<String, Long>()
    private val bufferedBytes = AtomicLong(0L)
    private val bytesSinceLastCheckpoint = AtomicLong(0L)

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
        targetFile.parentFile?.mkdirs()
        return SequentialFileWriter(
            relativePath = relativePath,
            targetFile = targetFile,
            initialOffset = startingOffset,
            expectedTotalSize = expectedTotalSize,
            executable = executable,
        )
    }

    fun createEmptyFile(
        relativePath: String,
        executable: Boolean,
    ) {
        val targetFile = resolveTargetFile(relativePath)
        targetFile.parentFile?.mkdirs()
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

    fun markFileCompleted(relativePath: String) {
        synchronized(checkpointLock) {
            completedFiles.add(relativePath)
            partialOffsets.remove(relativePath)
        }
        saveCheckpoint()
    }

    fun flushCheckpoint() {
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
        val candidate = File(installDir, sanitized)
        val canonicalRoot = installDir.canonicalFile
        val canonicalCandidate = candidate.canonicalFile
        if (
            canonicalCandidate.path != canonicalRoot.path &&
            !canonicalCandidate.path.startsWith(canonicalRoot.path + File.separator)
        ) {
            throw SecurityException("Manifest file escapes install directory: $relativePath")
        }
        return candidate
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
        val snapshot =
            synchronized(checkpointLock) {
                DepotResumeCheckpoint(
                    depotId = depotId,
                    manifestId = manifestId,
                    completedFiles = completedFiles.toSet(),
                    partialFileOffsets = partialOffsets.toMap(),
                )
            }
        runCatching {
            val tmp = File(configDir, "${checkpointFile.name}.tmp")
            tmp.writeText(json.encodeToString(snapshot))
            if (!tmp.renameTo(checkpointFile)) {
                checkpointFile.writeText(json.encodeToString(snapshot))
                tmp.delete()
            }
        }.onFailure { error ->
            AppLog.w(TAG, "Failed to persist resume checkpoint", error)
        }
    }

    inner class SequentialFileWriter(
        private val relativePath: String,
        private val targetFile: File,
        initialOffset: Long,
        private val expectedTotalSize: Long,
        private val executable: Boolean,
    ) : Closeable {
        private val lock = Any()
        private val pending = TreeMap<Long, ByteArray>()
        private var raf: RandomAccessFile? = null
        private var channel: FileChannel? = null

        @Volatile
        var writtenOffset: Long = initialOffset
            private set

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
         * any newly contiguous prefix sequentially to disk. Returns bytes flushed to disk.
         */
        fun submitChunk(
            chunkOffset: Long,
            data: ByteArray,
        ): Long {
            var flushedBytes = 0L
            synchronized(lock) {
                if (chunkOffset < writtenOffset) {
                    return 0L
                }
                val prev = pending.put(chunkOffset, data)
                if (prev == null) {
                    bufferedBytes.addAndGet(data.size.toLong())
                } else {
                    bufferedBytes.addAndGet((data.size - prev.size).toLong())
                }
                flushedBytes = drainContiguousLocked()
            }
            if (flushedBytes > 0L) {
                updatePartialOffset(relativePath, writtenOffset)
                val accumulated = bytesSinceLastCheckpoint.addAndGet(flushedBytes)
                if (accumulated >= CHECKPOINT_FLUSH_INTERVAL_BYTES) {
                    bytesSinceLastCheckpoint.set(0L)
                    saveCheckpoint()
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
            synchronized(lock) {
                runCatching { drainContiguousLocked() }
                // Release any remaining un-drained out-of-order chunks from buffer accounting
                var released = 0L
                for (buf in pending.values) {
                    released += buf.size.toLong()
                }
                pending.clear()
                if (released > 0L) {
                    bufferedBytes.addAndGet(-released)
                }
                closeChannelLocked()
                updatePartialOffset(relativePath, writtenOffset)
            }
            saveCheckpoint()
        }

        private fun drainContiguousLocked(): Long {
            var totalFlushed = 0L
            while (pending.isNotEmpty() && pending.firstKey() == writtenOffset) {
                val batch = ArrayList<ByteArray>(8)
                var batchSize = 0
                var cursor = writtenOffset

                while (pending.isNotEmpty() && pending.firstKey() == cursor) {
                    val nextData = pending[cursor] ?: break
                    if (batch.isNotEmpty() && batchSize + nextData.size > COALESCE_WRITE_BYTES) {
                        break
                    }
                    pending.remove(cursor)
                    batch.add(nextData)
                    batchSize += nextData.size
                    cursor += nextData.size.toLong()
                }

                if (batch.isEmpty()) break
                val ch = ensureChannelOpenLocked()
                if (batch.size == 1) {
                    writeFully(ch, ByteBuffer.wrap(batch[0]), writtenOffset)
                } else {
                    val combined = ByteArray(batchSize)
                    var pos = 0
                    for (part in batch) {
                        System.arraycopy(part, 0, combined, pos, part.size)
                        pos += part.size
                    }
                    writeFully(ch, ByteBuffer.wrap(combined), writtenOffset)
                }

                writtenOffset = cursor
                totalFlushed += batchSize.toLong()
                bufferedBytes.addAndGet(-batchSize.toLong())
            }
            return totalFlushed
        }

        private fun ensureChannelOpenLocked(): FileChannel {
            channel?.let { return it }
            val opened = RandomAccessFile(targetFile, "rw")
            if (opened.length() != writtenOffset) {
                opened.setLength(writtenOffset)
            }
            val ch = opened.channel
            ch.position(writtenOffset)
            raf = opened
            channel = ch
            return ch
        }

        private fun closeChannelLocked() {
            runCatching { channel?.close() }
            runCatching { raf?.close() }
            channel = null
            raf = null
        }

        private fun writeFully(
            ch: FileChannel,
            buf: ByteBuffer,
            offset: Long,
        ) {
            var pos = offset
            while (buf.hasRemaining()) {
                val written = ch.write(buf, pos)
                if (written <= 0) break
                pos += written.toLong()
            }
        }
    }
}
