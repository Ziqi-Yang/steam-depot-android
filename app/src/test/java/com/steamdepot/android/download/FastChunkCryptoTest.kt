package com.steamdepot.android.download

import `in`.dragonbra.javasteam.enums.EDepotFileFlag
import `in`.dragonbra.javasteam.types.ChunkData
import `in`.dragonbra.javasteam.types.DepotManifest
import `in`.dragonbra.javasteam.types.FileData
import `in`.dragonbra.javasteam.util.Adler32
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.SecureRandom
import java.util.Base64
import java.util.EnumSet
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

    @Test
    fun `decryptAndDecompress handles AES-256 ECB+CBC and VZip LZMA chunk without VZipUtil ThreadLocal`() {
        val plaintext = ("SteamDepot VZip LZMA chunk verification payload! ".repeat(1024)).toByteArray(Charsets.UTF_8)
        val expectedChecksum = FastChunkCrypto.steamAdler32(plaintext)

        // Build Steam VZa header + raw LZMA stream + zv footer using tukaani XZ directly
        val options = org.tukaani.xz.LZMA2Options(1)
        val lzmaBody =
            ByteArrayOutputStream().use { raw ->
                org.tukaani.xz.LZMAOutputStream(raw, options, plaintext.size.toLong()).use { out ->
                    out.write(plaintext)
                }
                raw.toByteArray()
            }
        // LZMAOutputStream emits 13-byte standard LZMA header (1 byte props + 4 bytes dict + 8 bytes size)
        val propsByte = lzmaBody[0]
        val dictSize =
            java.nio.ByteBuffer
                .wrap(lzmaBody, 1, 4)
                .order(java.nio.ByteOrder.LITTLE_ENDIAN)
                .int
        val rawLzmaPayload = lzmaBody.copyOfRange(13, lzmaBody.size)
        val vzip =
            ByteArrayOutputStream().use { out ->
                out.write('V'.code)
                out.write('Z'.code)
                out.write('a'.code)
                out.write(ByteArray(4)) // timestamp
                out.write(propsByte.toInt())
                out.write(
                    java.nio.ByteBuffer
                        .allocate(4)
                        .order(java.nio.ByteOrder.LITTLE_ENDIAN)
                        .putInt(dictSize)
                        .array(),
                )
                out.write(rawLzmaPayload)
                out.write(ByteArray(4)) // crc32 (checked via Adler32 in FastChunkCrypto)
                out.write(
                    java.nio.ByteBuffer
                        .allocate(4)
                        .order(java.nio.ByteOrder.LITTLE_ENDIAN)
                        .putInt(plaintext.size)
                        .array(),
                )
                out.write('z'.code)
                out.write('v'.code)
                out.toByteArray()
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
        val encryptedBody = cbc.doFinal(vzip)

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

    @Test
    fun `decryptManifestFilenames decrypts fileName and linkTarget identically to Steam format and sorts case-insensitively`() {
        val rng = SecureRandom()
        val depotKey = ByteArray(32).also { rng.nextBytes(it) }
        val keySpec = SecretKeySpec(depotKey, "AES")
        val ecb = Cipher.getInstance("AES/ECB/NoPadding")
        val cbc = Cipher.getInstance("AES/CBC/PKCS5Padding")

        fun encryptName(plain: String): String {
            val iv = ByteArray(16).also { rng.nextBytes(it) }
            ecb.init(Cipher.ENCRYPT_MODE, keySpec)
            val encIv = ecb.doFinal(iv)
            cbc.init(Cipher.ENCRYPT_MODE, keySpec, IvParameterSpec(iv))
            val encPayload = cbc.doFinal(plain.toByteArray(Charsets.UTF_8) + byteArrayOf(0))
            return Base64.getEncoder().encodeToString(encIv + encPayload)
        }

        val manifest =
            DepotManifest().apply {
                filenamesEncrypted = true
                files.add(
                    FileData(
                        fileName = encryptName("projectzomboid\\lib\\libfmod.so"),
                        fileNameHash = ByteArray(0),
                        chunks = mutableListOf(),
                        flags = EnumSet.of(EDepotFileFlag.Symlink),
                        totalSize = 0L,
                        fileHash = ByteArray(0),
                        linkTarget = encryptName("libfmod.so.13"),
                    ),
                )
                files.add(
                    FileData(
                        fileName = encryptName("A_First\\readme.txt"),
                        fileNameHash = ByteArray(0),
                        chunks = mutableListOf(),
                        flags = EnumSet.noneOf(EDepotFileFlag::class.java),
                        totalSize = 12L,
                        fileHash = ByteArray(0),
                        linkTarget = "",
                    ),
                )
            }

        assertTrue(FastChunkCrypto.decryptManifestFilenames(manifest, depotKey))
        assertFalse(manifest.filenamesEncrypted)
        assertEquals(
            listOf("A_First${File.separator}readme.txt", "projectzomboid${File.separator}lib${File.separator}libfmod.so"),
            manifest.files.map { it.fileName },
        )
        assertEquals("libfmod.so.13", manifest.files[1].linkTarget)
    }
}
