package com.steamdepot.android.cloud

import com.steamdepot.android.storage.LocalSaveFile
import com.steamdepot.android.util.Formatters
import com.steamdepot.android.util.Formatters.toHexString
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.zip.GZIPOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class SteamCloudPayloadDecoderTest {
    @Test
    fun `unwraps Steam Cloud single-entry z ZIP and matches SYNCED state`() {
        // Real SQLite header prefix followed by deterministic bytes (mimics Mewgenics .sav)
        val rawSqlite = ("SQLite format 3\u0000" + "A".repeat(4096)).toByteArray(Charsets.UTF_8)
        val rawSha1 = Formatters.sha1Bytes(rawSqlite).toHexString()

        val wireZip =
            ByteArrayOutputStream().use { baos ->
                ZipOutputStream(baos).use { zos ->
                    zos.putNextEntry(ZipEntry("z"))
                    zos.write(rawSqlite)
                    zos.closeEntry()
                }
                baos.toByteArray()
            }

        val decoded =
            SteamCloudPayloadDecoder.decode(
                wireBytes = wireZip,
                transferSize = wireZip.size,
                expectedRawSize = rawSqlite.size,
                expectedSha1Hex = rawSha1,
            )

        assertArrayEquals(rawSqlite, decoded)

        // Verify CloudDiffCalculator marks the pulled file SYNCED immediately
        val cloudFile =
            CloudFileEntry(
                filename = "steamcampaign01.sav",
                pathPrefix = "%WinAppDataRoaming%Glaiel Games/Mewgenics/saves/",
                sizeBytes = rawSqlite.size.toLong(),
                sha1Hex = rawSha1,
                timestampMs = 1_750_000_000_000L,
            )
        val localFile =
            LocalSaveFile(
                relativePath = "steamcampaign01.sav",
                sizeBytes = decoded.size.toLong(),
                lastModifiedMs = 1_750_000_999_000L,
                sha1Hex = Formatters.sha1Bytes(decoded).toHexString(),
                bytesProvider = { decoded },
            )
        val entries = CloudDiffCalculator.computeSyncEntries(listOf(cloudFile), mapOf("steamcampaign01.sav" to localFile))
        assertEquals(1, entries.size)
        assertEquals(SaveSyncState.SYNCED, entries.first().syncState)
    }

    @Test
    fun `returns uncompressed zip save untouched when SHA-1 matches wire bytes`() {
        val rawZipSave =
            ByteArrayOutputStream().use { baos ->
                ZipOutputStream(baos).use { zos ->
                    zos.putNextEntry(ZipEntry("slot1.json"))
                    zos.write("""{"gold":999}""".toByteArray())
                    zos.closeEntry()
                }
                baos.toByteArray()
            }
        val rawZipSha1 = Formatters.sha1Bytes(rawZipSave).toHexString()

        val decoded =
            SteamCloudPayloadDecoder.decode(
                wireBytes = rawZipSave,
                transferSize = rawZipSave.size,
                expectedRawSize = rawZipSave.size,
                expectedSha1Hex = rawZipSha1,
            )

        assertArrayEquals(rawZipSave, decoded)
    }

    @Test
    fun `unwraps GZIP payload fallback when compressed`() {
        val raw = "profile=slot_01\nhp=80\n".repeat(64).toByteArray()
        val rawSha1 = Formatters.sha1Bytes(raw).toHexString()
        val wireGzip =
            ByteArrayOutputStream().use { baos ->
                GZIPOutputStream(baos).use { it.write(raw) }
                baos.toByteArray()
            }

        val decoded =
            SteamCloudPayloadDecoder.decode(
                wireBytes = wireGzip,
                transferSize = wireGzip.size,
                expectedRawSize = raw.size,
                expectedSha1Hex = rawSha1,
            )

        assertArrayEquals(raw, decoded)
    }

    @Test(expected = IllegalStateException::class)
    fun `throws when checksum does not match after decode`() {
        val raw = "corrupted payload".toByteArray()
        SteamCloudPayloadDecoder.decode(
            wireBytes = raw,
            transferSize = raw.size,
            expectedRawSize = raw.size,
            expectedSha1Hex = "0000000000000000000000000000000000000000",
        )
    }
}
