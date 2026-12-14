package com.steamdepot.android.logging

import android.util.Log

/**
 * Lightweight logging wrapper forwarding directly to Android Logcat with zero in-memory
 * ring-buffer or Compose StateFlow allocation overhead.
 */
object AppLog {
    fun d(
        tag: String,
        message: String,
    ) = log(Log.DEBUG, tag, message, null)

    fun i(
        tag: String,
        message: String,
    ) = log(Log.INFO, tag, message, null)

    fun w(
        tag: String,
        message: String,
        throwable: Throwable? = null,
    ) = log(Log.WARN, tag, message, throwable)

    fun e(
        tag: String,
        message: String,
        throwable: Throwable? = null,
    ) = log(Log.ERROR, tag, message, throwable)

    private fun log(
        priority: Int,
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
            when (priority) {
                Log.DEBUG -> Log.d("SteamDepot-$tag", fullMessage, throwable)
                Log.INFO -> Log.i("SteamDepot-$tag", fullMessage, throwable)
                Log.WARN -> Log.w("SteamDepot-$tag", fullMessage, throwable)
                else -> Log.e("SteamDepot-$tag", fullMessage, throwable)
            }
        }
    }
}
