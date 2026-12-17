package com.steamdepot.android.steam

import `in`.dragonbra.javasteam.enums.EResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SteamAuthPolicyTest {
    @Test
    fun `classifies terminal, session-replaced, invalid-param, and retryable results`() {
        assertEquals(LogOnFailureKind.TERMINAL_AUTH, classifyLogOnResult(EResult.InvalidPassword))
        assertEquals(LogOnFailureKind.TERMINAL_AUTH, classifyLogOnResult(EResult.Expired))
        assertEquals(LogOnFailureKind.TERMINAL_AUTH, classifyLogOnResult(EResult.Revoked))
        assertEquals(LogOnFailureKind.TERMINAL_AUTH, classifyLogOnResult(EResult.AccountLogonDenied))
        assertEquals(LogOnFailureKind.TERMINAL_AUTH, classifyLogOnResult(EResult.AccountLoginDeniedNeedTwoFactor))
        assertEquals(LogOnFailureKind.TERMINAL_AUTH, classifyLogOnResult(EResult.AccessDenied))

        assertEquals(LogOnFailureKind.SESSION_REPLACED, classifyLogOnResult(EResult.LogonSessionReplaced))
        assertEquals(LogOnFailureKind.SESSION_REPLACED, classifyLogOnResult(EResult.LoggedInElsewhere))
        assertEquals(LogOnFailureKind.SESSION_REPLACED, classifyLogOnResult(EResult.AlreadyLoggedInElsewhere))

        assertEquals(LogOnFailureKind.INVALID_PARAM, classifyLogOnResult(EResult.InvalidParam))

        assertEquals(LogOnFailureKind.RETRYABLE, classifyLogOnResult(EResult.TryAnotherCM))
        assertEquals(LogOnFailureKind.RETRYABLE, classifyLogOnResult(EResult.ServiceUnavailable))
        assertEquals(LogOnFailureKind.RETRYABLE, classifyLogOnResult(EResult.NoConnection))
        assertEquals(LogOnFailureKind.RETRYABLE, classifyLogOnResult(EResult.Timeout))
        assertEquals(LogOnFailureKind.RETRYABLE, classifyLogOnResult(EResult.Busy))
    }

    @Test
    fun `classifies internal JavaSteam disconnect(true) separately from local disconnect`() {
        assertEquals(
            DisconnectClassification.LOCAL_REQUEST,
            classifyDisconnect(reportedUserInitiated = true, wasLocallyRequested = true),
        )
        assertEquals(
            DisconnectClassification.LOCAL_REQUEST,
            classifyDisconnect(reportedUserInitiated = false, wasLocallyRequested = true),
        )
        assertEquals(
            DisconnectClassification.INTERNAL_CLIENT_ERROR,
            classifyDisconnect(reportedUserInitiated = true, wasLocallyRequested = false),
        )
        assertEquals(
            DisconnectClassification.NETWORK_OR_SERVER,
            classifyDisconnect(reportedUserInitiated = false, wasLocallyRequested = false),
        )
    }

    @Test
    fun `formats logon result with extended result only when informative`() {
        assertEquals("InvalidParam", formatLogOnResult(EResult.InvalidParam, null))
        assertEquals("InvalidParam", formatLogOnResult(EResult.InvalidParam, EResult.Invalid))
        assertEquals("InvalidParam", formatLogOnResult(EResult.InvalidParam, EResult.InvalidParam))
        assertEquals(
            "InvalidParam / Expired",
            formatLogOnResult(EResult.InvalidParam, EResult.Expired),
        )
    }

    @Test
    fun `does not abort retry loop on inner timeout or cancellation while coroutine is active`() =
        runBlocking {
            val timeoutError =
                runCatching {
                    withTimeout(1L) { CompletableDeferred<Unit>().await() }
                }.exceptionOrNull()!!
            val innerCancel = CancellationException("pendingLogOn cancelled by disconnect")

            assertFalse(shouldAbortOnCancellation(timeoutError, isCoroutineActive = true))
            assertFalse(shouldAbortOnCancellation(innerCancel, isCoroutineActive = true))
            assertTrue(shouldAbortOnCancellation(innerCancel, isCoroutineActive = false))
            assertFalse(shouldAbortOnCancellation(IllegalStateException("boom"), isCoroutineActive = false))
        }
}
