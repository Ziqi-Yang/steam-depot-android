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

    fun formatEta(
        remainingBytes: Long,
        bytesPerSecond: Long,
    ): String {
        if (remainingBytes <= 0L || bytesPerSecond <= 0L) return ""
        val totalSeconds = (remainingBytes / bytesPerSecond).coerceAtLeast(1L)
        val hours = totalSeconds / 3600L
        val minutes = (totalSeconds % 3600L) / 60L
        val seconds = totalSeconds % 60L
        return when {
            hours > 0L -> "~${hours}h ${minutes}m"
            minutes > 0L -> "~${minutes}m ${seconds}s"
            else -> "~${seconds}s"
        }
    }

    fun formatPlaytime(minutes: Int): String {
        if (minutes <= 0) return ""
        if (minutes < 60) return "${minutes}m played"
        val hours = minutes / 60.0
        return if (hours >= 100.0) {
            String.format(Locale.US, "%.0fh played", hours)
        } else {
            String.format(Locale.US, "%.1fh played", hours)
        }
    }

    fun formatCountdown(remainingSeconds: Int): String {
        val clamped = remainingSeconds.coerceAtLeast(0)
        val mins = clamped / 60
        val secs = clamped % 60
        return String.format(Locale.US, "%02d:%02d", mins, secs)
    }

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
