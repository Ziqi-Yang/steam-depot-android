package com.steamdepot.android.steam

import `in`.dragonbra.javasteam.enums.EResult
import kotlinx.coroutines.CancellationException

internal enum class LogOnFailureKind {
    TERMINAL_AUTH,
    SESSION_REPLACED,
    INVALID_PARAM,
    RETRYABLE,
}

enum class DisconnectClassification {
    LOCAL_REQUEST,
    NETWORK_OR_SERVER,
    INTERNAL_CLIENT_ERROR,
}

internal fun classifyLogOnResult(result: EResult): LogOnFailureKind =
    when (result) {
        EResult.InvalidPassword,
        EResult.Expired,
        EResult.Revoked,
        EResult.AccountLogonDenied,
        EResult.AccountLoginDeniedNeedTwoFactor,
        EResult.InvalidLoginAuthCode,
        EResult.AccountDisabled,
        EResult.AccountLockedDown,
        EResult.AccessDenied,
        -> LogOnFailureKind.TERMINAL_AUTH

        EResult.LogonSessionReplaced,
        EResult.LoggedInElsewhere,
        EResult.AlreadyLoggedInElsewhere,
        -> LogOnFailureKind.SESSION_REPLACED

        EResult.InvalidParam -> LogOnFailureKind.INVALID_PARAM

        else -> LogOnFailureKind.RETRYABLE
    }

internal fun classifyDisconnect(
    reportedUserInitiated: Boolean,
    wasLocallyRequested: Boolean,
): DisconnectClassification =
    when {
        wasLocallyRequested -> DisconnectClassification.LOCAL_REQUEST
        reportedUserInitiated -> DisconnectClassification.INTERNAL_CLIENT_ERROR
        else -> DisconnectClassification.NETWORK_OR_SERVER
    }

internal fun formatLogOnResult(
    result: EResult,
    extendedResult: EResult? = null,
): String {
    if (extendedResult != null && extendedResult != EResult.Invalid && extendedResult != result) {
        return "$result / $extendedResult"
    }
    return result.toString()
}

internal fun shouldAbortOnCancellation(
    error: Throwable,
    isCoroutineActive: Boolean,
): Boolean = error is CancellationException && !isCoroutineActive
