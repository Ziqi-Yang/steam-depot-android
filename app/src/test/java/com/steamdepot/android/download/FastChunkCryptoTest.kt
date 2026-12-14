package com.steamdepot.android.download

import `in`.dragonbra.javasteam.types.ChunkData
import `in`.dragonbra.javasteam.util.Adler32
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.security.SecureRandom
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlin.random.Random

class FastChunkCryptoTest {
    @Test
    fun `steamAdler32 matches JavaSteam Adler32 exactly across edge and 1 MiB sizes`() {
        val rng = Random(42)
        val sizes = listOf(0, 1, 2, 15, 16, 17, 5551, 5552, 5553, 65520, 65521, 65522, 1024 * 1024)
        for (size in sizes) {
            val data = ByteArray(size).also { rng.nextBytes(it) }
            val expected = Adler32.calculate(data)
            val actual = FastChunkCrypto.steamAdler32(data)
            assertEquals("Mismatch for size=$size", expected, actual)
        }
    }

    @Test
    fun `decryptAndDecompress handles AES-256 ECB+CBC and PKZip chunk round trip`() {
        val plaintext = ("SteamDepot hardware AES test payload! ".repeat(512)).toByteArray(Charsets.UTF_8)
        val expectedChecksum = FastChunkCrypto.steamAdler32(plaintext)

        // Wrap plaintext inside single-entry PKZip (Steam PK chunk format)
        val zipped =
            ByteArrayOutputStream().use { baos ->
                ZipOutputStream(baos).use { zos ->
                    zos.putNextEntry(ZipEntry("z"))
                    zos.write(plaintext)
                    zos.closeEntry()
                }
                baos.toByteArray()
            }

        val rng = SecureRandom()
        val depotKey = ByteArray(32).also { rng.nextBytes(it) }
        val iv = ByteArray(16).also { rng.nextBytes(it) }
        val keySpec = SecretKeySpec(depotKey, "AES")

        val ecb = Cipher.getInstance("AES/ECB/NoPadding")
        ecb.init(Cipher.ENCRYPT_MODE, keySpec)
        val encryptedIv = ecb.doFinal(iv)

        val cbc = Cipher.getInstance("AES/CBC/PKCS5Padding")
        cbc.init(Cipher.ENCRYPT_MODE, keySpec, IvParameterSpec(iv))
        val encryptedBody = cbc.doFinal(zipped)

        val wireChunk = encryptedIv + encryptedBody
        val chunkInfo =
            ChunkData(
                chunkID = ByteArray(20) { it.toByte() },
                checksum = expectedChecksum,
                offset = 0L,
                compressedLength = wireChunk.size,
                uncompressedLength = plaintext.size,
            )

        val decoded = FastChunkCrypto.decryptAndDecompress(chunkInfo, wireChunk, depotKey)
        assertArrayEquals(plaintext, decoded)
    }
}
