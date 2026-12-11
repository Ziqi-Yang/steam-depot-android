package com.steamdepot.android.cloud

import com.steamdepot.android.util.Formatters
import com.steamdepot.android.util.Formatters.toHexString
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.GZIPInputStream
import java.util.zip.ZipInputStream

/**
 * Decodes Steam Cloud HTTP download payloads.
 *
 * Steam Cloud transfers compressed saves wrapped inside a single-entry ZIP archive (usually named
 * `"z"`), while `FileDownloadInfo.rawFileSize` and `FileDownloadInfo.shaFile` describe the raw
 * uncompressed save file. Uncompressed saves (including games whose actual save file is itself a
 * `.zip`) match `expectedSha1Hex` directly on the wire and are returned untouched.
 */
object SteamCloudPayloadDecoder {
    fun decode(
        wireBytes: ByteArray,
        transferSize: Int,
        expectedRawSize: Int,
        expectedSha1Hex: String = "",
    ): ByteArray {
        val wireSha = computeSha1Hex(wireBytes)
        if (expectedSha1Hex.isNotBlank() && wireSha.equals(expectedSha1Hex, ignoreCase = true)) {
            return wireBytes
        }

        val sizeDiffers = expectedRawSize > 0 && transferSize > 0 && expectedRawSize != transferSize
        val shaDiffers = expectedSha1Hex.isNotBlank() && !wireSha.equals(expectedSha1Hex, ignoreCase = true)
        val shouldAttemptDecompress = sizeDiffers || shaDiffers

        if (shouldAttemptDecompress) {
            val decoded =
                when {
                    isZipHeader(wireBytes) -> unwrapSingleZipEntry(wireBytes)
                    isGzipHeader(wireBytes) -> unwrapGzip(wireBytes)
                    else -> null
                }
            if (decoded != null) {
                if (expectedSha1Hex.isNotBlank()) {
                    val decodedSha = computeSha1Hex(decoded)
                    if (!decodedSha.equals(expectedSha1Hex, ignoreCase = true)) {
                        error(
                            "Steam Cloud checksum mismatch after decompression " +
                                "(expected $expectedSha1Hex, got $decodedSha)",
                        )
                    }
                }
                return decoded
            }
        }

        if (expectedSha1Hex.isNotBlank() && !wireSha.equals(expectedSha1Hex, ignoreCase = true)) {
            error("Steam Cloud checksum mismatch (expected $expectedSha1Hex, got $wireSha)")
        }
        return wireBytes
    }

    private fun isZipHeader(bytes: ByteArray): Boolean =
        bytes.size >= 4 &&
            bytes[0] == 0x50.toByte() &&
            bytes[1] == 0x4B.toByte() &&
            bytes[2] == 0x03.toByte() &&
            bytes[3] == 0x04.toByte()

    private fun isGzipHeader(bytes: ByteArray): Boolean =
        bytes.size >= 2 &&
            bytes[0] == 0x1F.toByte() &&
            bytes[1] == 0x8B.toByte()

    private fun unwrapSingleZipEntry(wireBytes: ByteArray): ByteArray? =
        ZipInputStream(ByteArrayInputStream(wireBytes)).use { zis ->
            val entry = zis.nextEntry ?: return@use null
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            while (true) {
                val read = zis.read(buffer)
                if (read <= 0) break
                out.write(buffer, 0, read)
            }
            zis.closeEntry()
            if (entry.isDirectory) null else out.toByteArray()
        }

    private fun unwrapGzip(wireBytes: ByteArray): ByteArray =
        GZIPInputStream(ByteArrayInputStream(wireBytes)).use { gis ->
            gis.readBytes()
        }

    private fun computeSha1Hex(bytes: ByteArray): String = Formatters.sha1Bytes(bytes).toHexString()
}
