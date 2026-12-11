package com.steamdepot.android.logging

import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class LogLevel {
    DEBUG,
    INFO,
    WARN,
    ERROR,
}

data class LogEntry(
    val timestampMs: Long,
    val level: LogLevel,
    val tag: String,
    val message: String,
) {
    fun formatLine(): String {
        val time = SimpleDateFormat("HH:mm:ss.SSS", Locale.US).format(Date(timestampMs))
        return "$time ${level.name.first()}/$tag: $message"
    }
}

object AppLog {
    private const val MAX_ENTRIES = 400
    private val lock = Any()
    private val buffer = ArrayDeque<LogEntry>(MAX_ENTRIES)
    private val _entries = MutableStateFlow<List<LogEntry>>(emptyList())
    val entries: StateFlow<List<LogEntry>> = _entries.asStateFlow()

    fun d(
        tag: String,
        message: String,
    ) = record(LogLevel.DEBUG, tag, message, null)

    fun i(
        tag: String,
        message: String,
    ) = record(LogLevel.INFO, tag, message, null)

    fun w(
        tag: String,
        message: String,
        throwable: Throwable? = null,
    ) = record(LogLevel.WARN, tag, message, throwable)

    fun e(
        tag: String,
        message: String,
        throwable: Throwable? = null,
    ) = record(LogLevel.ERROR, tag, message, throwable)

    fun clear() {
        synchronized(lock) {
            buffer.clear()
            _entries.value = emptyList()
        }
    }

    fun exportText(): String =
        synchronized(lock) {
            buffer.joinToString(separator = "\n") { it.formatLine() }
        }

    private fun record(
        level: LogLevel,
        tag: String,
        message: String,
        throwable: Throwable?,
    ) {
        val fullMessage =
            if (throwable != null) {
                "$message (${throwable::class.simpleName}: ${throwable.message})"
            } else {
                message
            }
        runCatching {
            when (level) {
                LogLevel.DEBUG -> Log.d("SteamDepot-$tag", fullMessage, throwable)
                LogLevel.INFO -> Log.i("SteamDepot-$tag", fullMessage, throwable)
                LogLevel.WARN -> Log.w("SteamDepot-$tag", fullMessage, throwable)
                LogLevel.ERROR -> Log.e("SteamDepot-$tag", fullMessage, throwable)
            }
        }
        synchronized(lock) {
            if (buffer.size >= MAX_ENTRIES) {
                buffer.removeFirst()
            }
            buffer.addLast(LogEntry(System.currentTimeMillis(), level, tag, fullMessage))
            _entries.value = buffer.toList()
        }
    }
}
