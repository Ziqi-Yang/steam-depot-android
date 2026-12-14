package com.steamdepot.android.download

import `in`.dragonbra.javasteam.types.ChunkData
import `in`.dragonbra.javasteam.util.Strings
import `in`.dragonbra.javasteam.util.VZipUtil
import `in`.dragonbra.javasteam.util.VZstdUtil
import `in`.dragonbra.javasteam.util.stream.MemoryStream
import java.io.ByteArrayInputStream
import java.io.IOException
import java.security.Provider
import java.security.Security
import java.util.zip.ZipInputStream
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec
import java.util.zip.Adler32 as NativeAdler32

/**
 * Hardware-accelerated Steam depot chunk decryption, decompression, and checksum verification.
 *
 * Unlike `in.dragonbra.javasteam.steam.cdn.DepotChunk` (which forces BouncyCastle's pure-Java AES
 * and pure-Kotlin Adler32), this class explicitly targets Android's `AndroidOpenSSL` (Conscrypt /
 * BoringSSL ARMv8 AES-CE) provider — falling back to `SunJCE` on JVM unit tests — and uses the
 * native C `java.util.zip.Adler32` with an exact O(1) conversion to Steam's 0-seeded Adler32.
 */
object FastChunkCrypto {
    private const val ADLER_BASE = 65521L

    private val fastAesProvider: Provider? by lazy {
        Security.getProvider("AndroidOpenSSL")
            ?: Security.getProvider("Conscrypt")
            ?: Security.getProvider("SunJCE")
    }

    private val threadLocalEcbCipher =
        ThreadLocal.withInitial {
            val provider = fastAesProvider
            if (provider != null) {
                Cipher.getInstance("AES/ECB/NoPadding", provider)
            } else {
                Cipher.getInstance("AES/ECB/NoPadding")
            }
        }

    private val threadLocalCbcCipher =
        ThreadLocal.withInitial {
            val provider = fastAesProvider
            if (provider != null) {
                runCatching { Cipher.getInstance("AES/CBC/PKCS7Padding", provider) }
                    .getOrElse { Cipher.getInstance("AES/CBC/PKCS5Padding", provider) }
            } else {
                runCatching { Cipher.getInstance("AES/CBC/PKCS7Padding") }
                    .getOrElse { Cipher.getInstance("AES/CBC/PKCS5Padding") }
            }
        }

    val activeAesProviderName: String
        get() = fastAesProvider?.name ?: "default"

    /**
     * Computes Steam's 0-seeded Adler32 checksum using native C `java.util.zip.Adler32`
     * with an exact O(1) modular adjustment from RFC 1950's seed `1` to Steam's seed `0`.
     */
    fun steamAdler32(
        bytes: ByteArray,
        offset: Int = 0,
        length: Int = bytes.size - offset,
    ): Int {
        if (length <= 0) return 0
        val adler = NativeAdler32()
        adler.update(bytes, offset, length)
        val rfc = adler.value
        val s1Rfc = rfc and 0xFFFFL
        val s2Rfc = (rfc ushr 16) and 0xFFFFL
        val s1 = (s1Rfc - 1L + ADLER_BASE) % ADLER_BASE
        val lenMod = length.toLong() % ADLER_BASE
        val s2 = (s2Rfc - lenMod + ADLER_BASE) % ADLER_BASE
        return ((s2 shl 16) or s1).toInt()
    }

    /**
     * Decrypts a Steam depot chunk with hardware AES-256, decompresses (Zstd / LZMA VZip / PKZip),
     * and validates both uncompressed length and Steam Adler32 checksum.
     */
    fun decryptAndDecompress(
        chunk: ChunkData,
        encryptedData: ByteArray,
        depotKey: ByteArray,
    ): ByteArray {
        require(depotKey.size == 32) { "Expected 32-byte depot key, got ${depotKey.size}" }
        if (encryptedData.size <= 16) {
            throw IOException("Encrypted depot chunk too short (${encryptedData.size} bytes)")
        }

        val keySpec = SecretKeySpec(depotKey, "AES")
        val ecb = threadLocalEcbCipher.get()!!
        ecb.init(Cipher.DECRYPT_MODE, keySpec)
        val iv = ByteArray(16)
        val ivLen = ecb.doFinal(encryptedData, 0, 16, iv)
        if (ivLen != 16) {
            throw IOException("Failed to decrypt chunk IV (got $ivLen bytes)")
        }

        val cbc = threadLocalCbcCipher.get()!!
        cbc.init(Cipher.DECRYPT_MODE, keySpec, IvParameterSpec(iv))
        val decrypted = ByteArray(encryptedData.size - 16)
        val decryptedLen = cbc.doFinal(encryptedData, 16, encryptedData.size - 16, decrypted)
        if (decryptedLen < 4) {
            throw IOException("Decrypted chunk payload too small ($decryptedLen bytes)")
        }

        val destination = ByteArray(chunk.uncompressedLength)
        val written =
            when {
                decrypted[0] == 'V'.code.toByte() &&
                    decrypted[1] == 'S'.code.toByte() &&
                    decrypted[2] == 'Z'.code.toByte() &&
                    decrypted[3] == 'a'.code.toByte() -> {
                    val payload =
                        if (decryptedLen == decrypted.size) decrypted else decrypted.copyOfRange(0, decryptedLen)
                    VZstdUtil.decompress(
                        buffer = payload,
                        destination = destination,
                        verifyChecksum = false,
                    )
                }

                decrypted[0] == 'V'.code.toByte() &&
                    decrypted[1] == 'Z'.code.toByte() &&
                    decrypted[2] == 'a'.code.toByte() -> {
                    MemoryStream(decrypted, 0, decryptedLen).use { ms ->
                        VZipUtil.decompress(
                            ms = ms,
                            destination = destination,
                            verifyChecksum = false,
                        )
                    }
                }

                decrypted[0] == 'P'.code.toByte() &&
                    decrypted[1] == 'K'.code.toByte() &&
                    decrypted[2] == 0x03.toByte() &&
                    decrypted[3] == 0x04.toByte() -> {
                    ZipInputStream(ByteArrayInputStream(decrypted, 0, decryptedLen)).use { zis ->
                        zis.nextEntry ?: throw IOException("Empty PKZip depot chunk")
                        var total = 0
                        while (total < destination.size) {
                            val n = zis.read(destination, total, destination.size - total)
                            if (n <= 0) break
                            total += n
                        }
                        total
                    }
                }

                else -> {
                    val magic = Strings.toHex(decrypted.copyOfRange(0, minOf(4, decryptedLen)))
                    throw IOException("Unsupported depot chunk compression header: $magic")
                }
            }

        if (written != chunk.uncompressedLength) {
            throw IOException(
                "Decompressed chunk size mismatch (expected ${chunk.uncompressedLength}, got $written)",
            )
        }

        val checksum = steamAdler32(destination, 0, written)
        if (checksum != chunk.checksum) {
            throw IOException(
                "Chunk Adler32 mismatch for ${Strings.toHex(chunk.chunkID ?: ByteArray(0))} " +
                    "(expected ${chunk.checksum}, got $checksum)",
            )
        }
        return destination
    }
}
