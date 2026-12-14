package com.steamdepot.android.download

import `in`.dragonbra.javasteam.types.ChunkData
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.RandomAccessFile
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class OrderedDepotWriterTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `coalesces out-of-order chunks with zero-copy gathering writes, releases leases, and resumes`() {
        val installDir = File(tempFolder.root, "game").apply { mkdirs() }
        val chunk0 = "CHUNK_0_".repeat(128).toByteArray()
        val chunk1 = "CHUNK_1_".repeat(128).toByteArray()
        val chunk2 = "CHUNK_2_".repeat(128).toByteArray()
        val totalSize = (chunk0.size + chunk1.size + chunk2.size).toLong()

        val meta =
            listOf(
                ChunkData(ByteArray(20) { 0 }, FastChunkCrypto.steamAdler32(chunk0), 0L, 100, chunk0.size),
                ChunkData(
                    ByteArray(20) { 1 },
                    FastChunkCrypto.steamAdler32(chunk1),
                    chunk0.size.toLong(),
                    100,
                    chunk1.size,
                ),
                ChunkData(
                    ByteArray(20) { 2 },
                    FastChunkCrypto.steamAdler32(chunk2),
                    (chunk0.size + chunk1.size).toLong(),
                    100,
                    chunk2.size,
                ),
            )

        val budget = DownloadByteBudget(maxBytes = 1024L * 1024L)
        val writer1 = OrderedDepotWriter(installDir, depotId = 686061, manifestId = 999L)
        val initialPlan = writer1.planFileResume("data/resources.gpak", totalSize, meta)
        assertFalse(initialPlan.alreadyCompleted)
        assertEquals(0L, initialPlan.startingOffset)
        assertEquals(3, initialPlan.neededChunks.size)
        assertFalse(File(installDir, "data/resources.gpak").exists())

        // Arrive chunk1 before chunk0, then chunk0 -> gathering write flushes both and releases both leases
        writer1.openFileWriter("data/resources.gpak", 0L, totalSize, executable = false).use { seq ->
            val lease1 = budget.tryAcquire(chunk1.size.toLong())!!
            assertEquals(0L, seq.submitChunk(meta[1].offset, chunk1, lease1))
            assertEquals(0L, seq.writtenOffset)
            assertEquals(1, seq.pendingChunkCount())
            assertEquals(chunk1.size.toLong(), budget.reservedBytes)

            val lease0 = budget.tryAcquire(chunk0.size.toLong())!!
            val flushed = seq.submitChunk(meta[0].offset, chunk0, lease0)
            assertEquals((chunk0.size + chunk1.size).toLong(), flushed)
            assertEquals((chunk0.size + chunk1.size).toLong(), seq.writtenOffset)
            assertEquals(0, seq.pendingChunkCount())
            assertEquals(0L, budget.reservedBytes)

            // Late hedged duplicate of chunk0 is ignored cleanly and releases its lease immediately
            val dupLease = budget.tryAcquire(chunk0.size.toLong())!!
            assertEquals(0L, seq.submitChunk(meta[0].offset, chunk0, dupLease))
            assertEquals(0L, budget.reservedBytes)
        }
        assertEquals(0L, writer1.currentBufferedBytes())
        assertEquals(
            (chunk0.size + chunk1.size).toLong(),
            OrderedDepotWriter.readCheckpointProgressBytes(installDir),
        )

        // Cold restart: fresh OrderedDepotWriter restores checkpoint and only requests chunk2!
        val writer2 = OrderedDepotWriter(installDir, depotId = 686061, manifestId = 999L)
        val resumePlan = writer2.planFileResume("data/resources.gpak", totalSize, meta)
        assertFalse(resumePlan.alreadyCompleted)
        assertEquals((chunk0.size + chunk1.size).toLong(), resumePlan.startingOffset)
        assertEquals(listOf(meta[2].offset), resumePlan.neededChunks.map { it.offset })

        writer2.openFileWriter("data/resources.gpak", resumePlan.startingOffset, totalSize, executable = false).use { seq ->
            val lease2 = budget.tryAcquire(chunk2.size.toLong())!!
            seq.submitChunk(meta[2].offset, chunk2, lease2)
            assertTrue(seq.finishIfComplete())
        }
        assertEquals(0L, budget.reservedBytes)

        val finalBytes = File(installDir, "data/resources.gpak").readBytes()
        assertArrayEquals(chunk0 + chunk1 + chunk2, finalBytes)
        writer2.flushCheckpoint()
        assertEquals(totalSize, OrderedDepotWriter.readCheckpointProgressBytes(installDir))

        // Third restart: already completed -> 0 chunks needed in 0ms
        val writer3 = OrderedDepotWriter(installDir, depotId = 686061, manifestId = 999L)
        val completedPlan = writer3.planFileResume("data/resources.gpak", totalSize, meta)
        assertTrue(completedPlan.alreadyCompleted)
        assertTrue(completedPlan.neededChunks.isEmpty())
    }

    @Test
    fun `closing writer releases un-drained out-of-order chunk budget leases`() {
        val installDir = File(tempFolder.root, "close_release").apply { mkdirs() }
        val chunk1 = ByteArray(2048) { 3 }
        val budget = DownloadByteBudget(maxBytes = 1024L * 1024L)
        val writer = OrderedDepotWriter(installDir, depotId = 7, manifestId = 8L)

        writer.openFileWriter("partial.bin", 0L, 4096L, executable = false).use { seq ->
            val lease = budget.tryAcquire(chunk1.size.toLong())!!
            assertEquals(0L, seq.submitChunk(2048L, chunk1, lease))
            assertEquals(2048L, budget.reservedBytes)
        }
        assertEquals(0L, budget.reservedBytes)
        assertEquals(0L, writer.currentBufferedBytes())
    }

    @Test
    fun `stops prefix validation at first zero chunk on legacy pre-allocated file`() {
        val installDir = File(tempFolder.root, "legacy").apply { mkdirs() }
        val chunk0 = ByteArray(1024) { 7 }
        val chunk1 = ByteArray(1024) { 9 }
        val meta =
            listOf(
                ChunkData(ByteArray(20) { 0 }, FastChunkCrypto.steamAdler32(chunk0), 0L, 100, chunk0.size),
                ChunkData(ByteArray(20) { 1 }, FastChunkCrypto.steamAdler32(chunk1), 1024L, 100, chunk1.size),
            )
        val target = File(installDir, "big.pak")
        RandomAccessFile(target, "rw").use { raf ->
            raf.setLength(2048L)
            raf.seek(0L)
            raf.write(chunk0)
        }

        val writer = OrderedDepotWriter(installDir, depotId = 1, manifestId = 2L)
        val plan = writer.planFileResume("big.pak", 2048L, meta)
        assertEquals(1024L, plan.startingOffset)
        assertEquals(1, plan.neededChunks.size)
        assertEquals(1024L, target.length())
    }

    @Test
    fun `writeSingleChunkFile writes bytes, marks executable, blocks traversal, and checkpoints`() {
        val installDir = File(tempFolder.root, "single_chunk").apply { mkdirs() }
        val payload = "#!/bin/sh\necho hello\n".toByteArray()
        val writer = OrderedDepotWriter(installDir, depotId = 108603, manifestId = 555L)

        writer.writeSingleChunkFile("bin/start.sh", payload, executable = true)
        writer.flushCheckpoint()

        val writtenFile = File(installDir, "bin/start.sh")
        assertTrue(writtenFile.isFile)
        assertArrayEquals(payload, writtenFile.readBytes())
        assertTrue(writtenFile.canExecute())
        assertEquals(payload.size.toLong(), OrderedDepotWriter.readCheckpointProgressBytes(installDir))

        val chunk = ChunkData(ByteArray(20) { 4 }, FastChunkCrypto.steamAdler32(payload), 0L, payload.size, payload.size)
        val resumedWriter = OrderedDepotWriter(installDir, depotId = 108603, manifestId = 555L)
        val plan = resumedWriter.planFileResume("bin/start.sh", payload.size.toLong(), listOf(chunk))
        assertTrue(plan.alreadyCompleted)
        assertTrue(plan.neededChunks.isEmpty())

        assertThrows(SecurityException::class.java) {
            writer.writeSingleChunkFile("../escape.txt", payload, executable = false)
        }
    }

    @Test
    fun `concurrent markFileCompleted calls coalesce into bounded checkpoint writes`() {
        val installDir = File(tempFolder.root, "coalesce_cp").apply { mkdirs() }
        val writer = OrderedDepotWriter(installDir, depotId = 99, manifestId = 100L)
        val threadCount = 16
        val filesPerThread = 10
        val startGate = CountDownLatch(1)
        val doneGate = CountDownLatch(threadCount)
        val pool = Executors.newFixedThreadPool(threadCount)

        try {
            repeat(threadCount) { t ->
                pool.execute {
                    try {
                        startGate.await(5, TimeUnit.SECONDS)
                        repeat(filesPerThread) { i ->
                            writer.markFileCompleted("media/xml/file_${t}_$i.xml")
                        }
                    } finally {
                        doneGate.countDown()
                    }
                }
            }
            startGate.countDown()
            assertTrue(doneGate.await(10, TimeUnit.SECONDS))
        } finally {
            pool.shutdownNow()
        }

        // Wait briefly for the single scheduled async checkpoint write to finish
        Thread.sleep(150L)
        val asyncSaves = writer.checkpointSaveCount.get()
        assertTrue(
            "160 concurrent completions must coalesce into <=2 async checkpoint saves (got $asyncSaves)",
            asyncSaves in 1..2,
        )

        writer.flushCheckpoint()
        val cpText = File(installDir, "${OrderedDepotWriter.CONFIG_DIR_NAME}/resume_99_v1.json").readText()
        assertTrue(cpText.contains("media/xml/file_0_0.xml"))
        assertTrue(cpText.contains("media/xml/file_15_9.xml"))
    }
}
