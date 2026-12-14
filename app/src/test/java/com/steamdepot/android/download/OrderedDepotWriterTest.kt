package com.steamdepot.android.download

import `in`.dragonbra.javasteam.types.ChunkData
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.RandomAccessFile

class OrderedDepotWriterTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `coalesces out-of-order chunks sequentially and resumes from checkpoint without re-downloading`() {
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

        val writer1 = OrderedDepotWriter(installDir, depotId = 686061, manifestId = 999L)
        val initialPlan = writer1.planFileResume("data/resources.gpak", totalSize, meta)
        assertFalse(initialPlan.alreadyCompleted)
        assertEquals(0L, initialPlan.startingOffset)
        assertEquals(3, initialPlan.neededChunks.size)
        // Zero pre-allocation: target file must not exist yet
        assertFalse(File(installDir, "data/resources.gpak").exists())

        // Arrive chunk1 before chunk0, then chunk0 -> both coalesce sequentially, leaving chunk2 undownloaded (Pause!)
        writer1.openFileWriter("data/resources.gpak", 0L, totalSize, executable = false).use { seq ->
            assertEquals(0L, seq.submitChunk(meta[1].offset, chunk1))
            assertEquals(0L, seq.writtenOffset)
            val flushed = seq.submitChunk(meta[0].offset, chunk0)
            assertEquals((chunk0.size + chunk1.size).toLong(), flushed)
            assertEquals((chunk0.size + chunk1.size).toLong(), seq.writtenOffset)
        }
        assertEquals(0L, writer1.currentBufferedBytes())

        // Cold restart: fresh OrderedDepotWriter restores checkpoint and only requests chunk2!
        val writer2 = OrderedDepotWriter(installDir, depotId = 686061, manifestId = 999L)
        val resumePlan = writer2.planFileResume("data/resources.gpak", totalSize, meta)
        assertFalse(resumePlan.alreadyCompleted)
        assertEquals((chunk0.size + chunk1.size).toLong(), resumePlan.startingOffset)
        assertEquals(listOf(meta[2].offset), resumePlan.neededChunks.map { it.offset })

        writer2.openFileWriter("data/resources.gpak", resumePlan.startingOffset, totalSize, executable = false).use { seq ->
            seq.submitChunk(meta[2].offset, chunk2)
            assertTrue(seq.finishIfComplete())
        }

        val finalBytes = File(installDir, "data/resources.gpak").readBytes()
        assertArrayEquals(chunk0 + chunk1 + chunk2, finalBytes)

        // Third restart: already completed -> 0 chunks needed in 0ms
        val writer3 = OrderedDepotWriter(installDir, depotId = 686061, manifestId = 999L)
        val completedPlan = writer3.planFileResume("data/resources.gpak", totalSize, meta)
        assertTrue(completedPlan.alreadyCompleted)
        assertTrue(completedPlan.neededChunks.isEmpty())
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
        // Simulate old pre-allocated file where only chunk0 was written and chunk1 is all zeros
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
}
