package com.steamdepot.android.util

import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs

object Formatters {
    fun formatBytes(bytes: Long): String {
        val safe = bytes.coerceAtLeast(0L)
        if (safe < 1024L) return "$safe B"
        val kb = safe / 1024.0
        if (kb < 1024.0) return String.format(Locale.US, "%.1f KB", kb)
        val mb = kb / 1024.0
        if (mb < 1024.0) return String.format(Locale.US, "%.1f MB", mb)
        val gb = mb / 1024.0
        return String.format(Locale.US, "%.2f GB", gb)
    }

    fun formatSpeed(bytesPerSecond: Long): String = "${formatBytes(bytesPerSecond)}/s"

    fun formatTimestamp(epochMillis: Long): String {
        if (epochMillis <= 0L) return "Unknown"
        val now = System.currentTimeMillis()
        val diffMs = abs(now - epochMillis)
        val minutes = diffMs / 60_000L
        if (minutes < 1L) return "Just now"
        if (minutes < 60L) return "${minutes}m ago"
        val hours = minutes / 60L
        if (hours < 24L) return "${hours}h ago"
        return SimpleDateFormat("MMM d, HH:mm", Locale.US).format(Date(epochMillis))
    }

    fun sha1Bytes(data: ByteArray): ByteArray = MessageDigest.getInstance("SHA-1").digest(data)

    fun ByteArray.toHexString(): String = joinToString(separator = "") { byte -> "%02x".format(byte) }

    fun shortSha(shaHex: String): String = if (shaHex.length <= 8) shaHex else shaHex.take(8)

    fun sanitizeDirectoryName(
        name: String,
        fallback: String,
    ): String {
        val cleaned =
            name
                .replace(Regex("[^A-Za-z0-9._ -]"), "")
                .trim()
                .replace(Regex("\\s+"), "_")
                .take(48)
        return cleaned.ifBlank { fallback }
    }
}
