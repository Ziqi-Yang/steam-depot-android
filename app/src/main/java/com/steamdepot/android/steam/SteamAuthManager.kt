package com.steamdepot.android.steam

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.steamdepot.android.R
import com.steamdepot.android.logging.AppLog
import `in`.dragonbra.javasteam.enums.EResult
import `in`.dragonbra.javasteam.protobufs.steamclient.SteammessagesAuthSteamclient.EAuthSessionGuardType
import `in`.dragonbra.javasteam.steam.authentication.AuthPollResult
import `in`.dragonbra.javasteam.steam.authentication.AuthSession
import `in`.dragonbra.javasteam.steam.authentication.AuthSessionDetails
import `in`.dragonbra.javasteam.steam.authentication.AuthenticationException
import `in`.dragonbra.javasteam.steam.authentication.CredentialsAuthSession
import `in`.dragonbra.javasteam.steam.authentication.IChallengeUrlChanged
import `in`.dragonbra.javasteam.steam.authentication.QrAuthSession
import `in`.dragonbra.javasteam.steam.authentication.SteamAuthentication
import `in`.dragonbra.javasteam.steam.handlers.steamapps.callback.LicenseListCallback
import `in`.dragonbra.javasteam.steam.handlers.steamuser.LogOnDetails
import `in`.dragonbra.javasteam.steam.handlers.steamuser.callback.LoggedOffCallback
import `in`.dragonbra.javasteam.steam.handlers.steamuser.callback.LoggedOnCallback
import `in`.dragonbra.javasteam.steam.steamclient.callbacks.ConnectedCallback
import `in`.dragonbra.javasteam.steam.steamclient.callbacks.DisconnectedCallback
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.future.await
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.roundToLong

sealed class AuthState {
    data object Idle : AuthState()

    data object Connecting : AuthState()

    data class WaitingForQrScan(
        val challengeUrl: String,
        val startedAtMs: Long = System.currentTimeMillis(),
        val expiresAtMs: Long = startedAtMs + 180_000L,
    ) : AuthState()

    data class WaitingForDeviceConfirmation(
        val canUseCode: Boolean,
        val statusHint: String = "Approve the sign-in request in your Steam Mobile app.",
    ) : AuthState()

    data class WaitingForGuardCode(
        val isEmailCode: Boolean,
        val previousCodeWasIncorrect: Boolean = false,
    ) : AuthState()

    data object Authenticating : AuthState()

    data class LoggedIn(
        val username: String,
        val steamId: Long,
    ) : AuthState()

    data class Error(
        val message: String,
    ) : AuthState()
}

class SteamAuthManager(
    private val context: Context,
    private val clientManager: SteamClientManager,
    private val sessionStore: SteamSessionStore,
) {
    companion object {
        private const val TAG = "SteamAuth"
        private const val CONNECT_TIMEOUT_MS = 30_000L
        private const val SINGLE_POLL_TIMEOUT_MS = 10_000L
        private const val OVERALL_POLL_DEADLINE_MS = 180_000L
        private const val MAX_SILENT_RECONNECT_ATTEMPTS = 8
    }

    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val _authState = MutableStateFlow<AuthState>(AuthState.Idle)
    val authState: StateFlow<AuthState> = _authState.asStateFlow()

    private val _isReconnecting = MutableStateFlow(false)
    val isReconnecting: StateFlow<Boolean> = _isReconnecting.asStateFlow()

    private val _reconnectAttempt = MutableStateFlow(0)
    val reconnectAttempt: StateFlow<Int> = _reconnectAttempt.asStateFlow()

    private val _lastConnectionError = MutableStateFlow<String?>(null)
    val lastConnectionError: StateFlow<String?> = _lastConnectionError.asStateFlow()

    private val pendingLogOn = AtomicReference<CompletableDeferred<LoggedOnCallback>?>(null)
    private val pendingGuardCode = AtomicReference<CompletableDeferred<String>?>(null)
    private val pendingSwitchToCode = AtomicReference<CompletableDeferred<Unit>?>(null)
    private val wakePollSignal = Channel<Unit>(Channel.CONFLATED)
    private val suppressAutoReconnect = AtomicBoolean(false)
    private val logOnInFlight = AtomicBoolean(false)

    @Volatile
    private var activeAuthJob: Job? = null

    @Volatile
    private var silentReconnectJob: Job? = null

    init {
        registerCallbacks()
    }

    private fun registerCallbacks() {
        val cb = clientManager.callbackManager
        cb.subscribe(ConnectedCallback::class.java) {
            AppLog.i(TAG, "Steam CM connected")
            clientManager.onConnected()
        }
        cb.subscribe(DisconnectedCallback::class.java) { callback ->
            val classification = clientManager.onDisconnected(callback.isUserInitiated)
            logOnInFlight.set(false)
            AppLog.i(TAG, "Steam CM disconnected (userInitiated=${callback.isUserInitiated}, class=$classification)")
            pendingLogOn.getAndSet(null)?.cancel()
            // Wake active poll loop so it immediately detects the drop and reconnects
            wakePollSignal.trySend(Unit)
            if (_authState.value is AuthState.LoggedIn &&
                clientManager.connectionState.value == ConnectionState.DISCONNECTED
            ) {
                when (classification) {
                    DisconnectClassification.LOCAL_REQUEST -> {
                        Unit
                    }

                    DisconnectClassification.INTERNAL_CLIENT_ERROR -> {
                        val reason = clientManager.lastInternalError ?: clientManager.lastDisconnectReason
                        val msg =
                            if (!reason.isNullOrBlank()) {
                                "Steam client disconnected unexpectedly: $reason"
                            } else {
                                "Steam client disconnected unexpectedly."
                            }
                        _lastConnectionError.value = msg
                        AppLog.e(TAG, "$msg (auto-reconnect paused)")
                    }

                    DisconnectClassification.NETWORK_OR_SERVER -> {
                        if (!suppressAutoReconnect.get()) {
                            clientManager.lastDisconnectReason?.let { _lastConnectionError.value = it }
                            AppLog.w(TAG, "Lost Steam CM session; scheduling silent background reconnect")
                            scheduleSilentReconnect()
                        }
                    }
                }
            }
        }
        cb.subscribe(LoggedOnCallback::class.java) { callback ->
            logOnInFlight.set(false)
            val waiter = pendingLogOn.getAndSet(null)
            if (waiter != null) {
                waiter.complete(callback)
            } else if (callback.result == EResult.OK) {
                val current = _authState.value
                val steamId =
                    callback.clientSteamID?.convertToUInt64()
                        ?: (current as? AuthState.LoggedIn)?.steamId
                        ?: 0L
                if (current is AuthState.LoggedIn && clientManager.onLoggedIn(steamId)) {
                    AppLog.i(TAG, "Reconciled in-flight Steam LogOn (steamId=$steamId)")
                    _lastConnectionError.value = null
                    suppressAutoReconnect.set(false)
                }
            }
        }
        cb.subscribe(LoggedOffCallback::class.java) { callback ->
            logOnInFlight.set(false)
            pendingLogOn.getAndSet(null)?.cancel()
            val label = formatLogOnResult(callback.result)
            AppLog.w(TAG, "Logged off by Steam: $label")
            clientManager.onLoggedOff("Logged off by Steam ($label)")
            when (classifyLogOnResult(callback.result)) {
                LogOnFailureKind.SESSION_REPLACED -> {
                    suppressAutoReconnect.set(true)
                    cancelSilentReconnect()
                    _lastConnectionError.value =
                        "Disconnected because this account signed in elsewhere ($label)."
                }

                LogOnFailureKind.TERMINAL_AUTH -> {
                    suppressAutoReconnect.set(true)
                    cancelSilentReconnect()
                    sessionStore.clearSessionHintSync()
                    _lastConnectionError.value = null
                    _authState.value = AuthState.Error("Steam session expired ($label). Please sign in again.")
                    scope.launch { sessionStore.clearSession() }
                }

                LogOnFailureKind.INVALID_PARAM,
                LogOnFailureKind.RETRYABLE,
                -> {
                    if (_authState.value is AuthState.LoggedIn && !suppressAutoReconnect.get()) {
                        _lastConnectionError.value = "Disconnected by Steam ($label)."
                        clientManager.markCurrentEndpointBad()
                        scheduleSilentReconnect()
                    }
                }
            }
        }
        cb.subscribe(LicenseListCallback::class.java) { callback ->
            AppLog.i(TAG, "Received ${callback.licenseList.size} Steam licenses")
            clientManager.updateLicenses(callback.licenseList)
        }
    }

    fun prewarmConnection() {
        if (clientManager.isConnected || clientManager.connectionState.value == ConnectionState.CONNECTING) {
            return
        }
        scope.launch {
            if (hasInternetConnection() && !clientManager.isConnected) {
                AppLog.d(TAG, "Pre-warming Steam CM connection for faster sign-in")
                runCatching { clientManager.connect() }
            }
        }
    }

    fun startQrLogin() {
        suppressAutoReconnect.set(false)
        _lastConnectionError.value = null
        cancelActiveAttempt()
        activeAuthJob =
            scope.launch {
                runQrLoginFlow()
            }
    }

    fun startCredentialsLogin(
        username: String,
        password: String,
    ) {
        val trimmedUser = username.trim()
        if (trimmedUser.isBlank() || password.isBlank()) {
            _authState.value = AuthState.Error("Enter both your Steam account name and password.")
            return
        }
        suppressAutoReconnect.set(false)
        _lastConnectionError.value = null
        cancelActiveAttempt()
        activeAuthJob =
            scope.launch {
                runCredentialsLoginFlow(trimmedUser, password)
            }
    }

    fun resumeSavedSession(silent: Boolean = false) {
        if (clientManager.isLoggedIn) return
        if (!silent) {
            suppressAutoReconnect.set(false)
        }
        if (silent &&
            (activeAuthJob?.isActive == true || silentReconnectJob?.isActive == true || suppressAutoReconnect.get())
        ) {
            AppLog.d(TAG, "Silent session resume skipped: auth/reconnect active or paused")
            return
        }
        // Preserve AuthState.LoggedIn when simply reconnecting a dropped CM transport so the UI
        // never flashes back to '?' or 'Not signed in' on transient disconnects.
        if (_authState.value is AuthState.LoggedIn) {
            if (!silent) {
                cancelSilentReconnect()
            }
            scheduleSilentReconnect(immediateFirstAttempt = !silent)
            return
        }
        cancelActiveAttempt()
        activeAuthJob =
            scope.launch {
                try {
                    val saved = sessionStore.loadSession()
                    if (saved == null) {
                        sessionStore.clearSession()
                        _lastConnectionError.value = null
                        _authState.value =
                            if (silent) {
                                AuthState.Idle
                            } else {
                                AuthState.Error("Saved Steam session could not be restored. Please sign in again.")
                            }
                        return@launch
                    }
                    _lastConnectionError.value = null
                    _authState.value = AuthState.Connecting
                    if (!ensureFreshUnauthenticatedConnection(setErrorState = false)) {
                        if (_authState.value !is AuthState.LoggedIn) {
                            _authState.value = AuthState.Idle
                        }
                        return@launch
                    }
                    completeLogOn(
                        username = saved.username,
                        refreshToken = saved.refreshToken,
                        guardData = saved.guardData,
                        clearSavedOnInvalidParam = true,
                        transientErrorResetsToIdle = true,
                    )
                } catch (e: Exception) {
                    if (shouldAbortOnCancellation(e, kotlin.coroutines.coroutineContext.isActive)) throw e
                    val msg = formatTransientError(e)
                    AppLog.w(TAG, "Saved session resume failed: $msg", e)
                    _lastConnectionError.value = msg
                    if (_authState.value !is AuthState.LoggedIn) {
                        _authState.value = AuthState.Idle
                    }
                }
            }
    }

    fun submitGuardCode(code: String) {
        val clean = code.trim()
        if (clean.isEmpty()) return
        pendingGuardCode.getAndSet(null)?.complete(clean)
    }

    fun switchToGuardCode() {
        pendingSwitchToCode.getAndSet(null)?.complete(Unit)
    }

    fun notifyAppResumed() {
        val current = _authState.value
        if (current is AuthState.WaitingForDeviceConfirmation ||
            current is AuthState.WaitingForQrScan ||
            current is AuthState.Authenticating
        ) {
            AppLog.d(TAG, "App resumed during ${current::class.simpleName}; waking auth poll")
            wakePollSignal.trySend(Unit)
            return
        }
        if (current is AuthState.LoggedIn &&
            !clientManager.isLoggedIn &&
            !suppressAutoReconnect.get() &&
            clientManager.lastInternalError == null
        ) {
            AppLog.i(TAG, "App resumed while Steam CM disconnected; triggering silent reconnect")
            scheduleSilentReconnect()
        } else if (
            (current is AuthState.Idle || current is AuthState.Error) &&
            !clientManager.isLoggedIn &&
            !suppressAutoReconnect.get() &&
            sessionStore.hasSavedSessionSync()
        ) {
            AppLog.i(TAG, "App resumed with saved session while ${current::class.simpleName}; resuming Steam session")
            resumeSavedSession(silent = true)
        }
    }

    fun triggerPollNow() {
        AppLog.d(TAG, "User triggered immediate approval check")
        wakePollSignal.trySend(Unit)
    }

    private fun cancelSilentReconnect() {
        silentReconnectJob?.cancel()
        silentReconnectJob = null
        _isReconnecting.value = false
        _reconnectAttempt.value = 0
    }

    fun cancelActiveAttempt() {
        cancelSilentReconnect()
        activeAuthJob?.cancel()
        activeAuthJob = null
        pendingGuardCode.getAndSet(null)?.cancel()
        pendingSwitchToCode.getAndSet(null)?.cancel()
        pendingLogOn.getAndSet(null)?.cancel()
        if (_authState.value !is AuthState.LoggedIn) {
            _authState.value = AuthState.Idle
        }
    }

    private fun scheduleSilentReconnect(immediateFirstAttempt: Boolean = false) {
        if (silentReconnectJob?.isActive == true) return
        _isReconnecting.value = true
        lateinit var launchedJob: Job
        launchedJob =
            scope.launch(start = CoroutineStart.LAZY) {
                try {
                    val saved = sessionStore.loadSession()
                    if (saved == null) {
                        sessionStore.clearSession()
                        _lastConnectionError.value = null
                        _authState.value =
                            AuthState.Error("Saved Steam session could not be restored. Please sign in again.")
                        return@launch
                    }
                    var lastFailureMessage: String? = null
                    var invalidParamCount = 0
                    for (attempt in 1..MAX_SILENT_RECONNECT_ATTEMPTS) {
                        if (_authState.value !is AuthState.LoggedIn || clientManager.isLoggedIn) {
                            return@launch
                        }
                        _reconnectAttempt.value = attempt
                        if (!(attempt == 1 && immediateFirstAttempt)) {
                            val backoffMs = minOf(10_000L, 1_500L + attempt * 1_250L)
                            delay(backoffMs)
                        }
                        if (_authState.value !is AuthState.LoggedIn || clientManager.isLoggedIn) {
                            return@launch
                        }
                        if (!hasInternetConnection()) {
                            lastFailureMessage = "No active internet connection detected."
                            AppLog.d(TAG, "Silent CM reconnect attempt $attempt deferred (no network)")
                            continue
                        }
                        try {
                            AppLog.i(TAG, "Silent CM reconnect attempt $attempt/$MAX_SILENT_RECONNECT_ATTEMPTS")
                            clientManager.forceReconnect(
                                timeoutMs = CONNECT_TIMEOUT_MS,
                                markCurrentBad = attempt > 1 || lastFailureMessage != null,
                            )
                            val callback = sendLogOnAndAwait(saved.username, saved.refreshToken)
                            if (callback.result == EResult.OK) {
                                val steamId = callback.clientSteamID?.convertToUInt64() ?: saved.steamId
                                if (clientManager.onLoggedIn(steamId)) {
                                    _lastConnectionError.value = null
                                    suppressAutoReconnect.set(false)
                                    AppLog.i(TAG, "Silent CM reconnect succeeded (steamId=$steamId)")
                                    return@launch
                                }
                                val internalError = clientManager.lastInternalError
                                if (!internalError.isNullOrBlank()) {
                                    _lastConnectionError.value =
                                        "Steam client disconnected unexpectedly: $internalError"
                                    return@launch
                                }
                                lastFailureMessage =
                                    clientManager.lastDisconnectReason
                                        ?: "Steam connection dropped right after sign-in."
                                continue
                            }
                            val label = formatLogOnResult(callback.result, callback.extendedResult)
                            AppLog.w(TAG, "Silent CM LogOn returned $label")
                            when (classifyLogOnResult(callback.result)) {
                                LogOnFailureKind.TERMINAL_AUTH -> {
                                    sessionStore.clearSession()
                                    _lastConnectionError.value = null
                                    _authState.value =
                                        AuthState.Error("Steam session expired ($label). Please sign in again.")
                                    return@launch
                                }

                                LogOnFailureKind.SESSION_REPLACED -> {
                                    suppressAutoReconnect.set(true)
                                    _lastConnectionError.value =
                                        "Disconnected because this account signed in elsewhere ($label)."
                                    return@launch
                                }

                                LogOnFailureKind.INVALID_PARAM -> {
                                    invalidParamCount += 1
                                    lastFailureMessage = "Steam rejected sign-in ($label)."
                                    clientManager.markCurrentEndpointBad()
                                    if (invalidParamCount >= 2) {
                                        sessionStore.clearSession()
                                        _lastConnectionError.value = null
                                        _authState.value =
                                            AuthState.Error("Steam rejected sign-in ($label). Please sign in again.")
                                        return@launch
                                    }
                                }

                                LogOnFailureKind.RETRYABLE -> {
                                    lastFailureMessage = "Steam sign-in failed ($label)."
                                    clientManager.markCurrentEndpointBad()
                                }
                            }
                        } catch (e: Exception) {
                            if (shouldAbortOnCancellation(e, kotlin.coroutines.coroutineContext.isActive)) throw e
                            lastFailureMessage = formatTransientError(e)
                            AppLog.w(TAG, "Silent CM reconnect attempt $attempt failed: $lastFailureMessage", e)
                            clientManager.markCurrentEndpointBad()
                            val internalError = clientManager.lastInternalError
                            if (!internalError.isNullOrBlank()) {
                                _lastConnectionError.value =
                                    "Steam client disconnected unexpectedly: $internalError"
                                return@launch
                            }
                        }
                    }
                    if (!clientManager.isLoggedIn && _authState.value is AuthState.LoggedIn) {
                        _lastConnectionError.value =
                            lastFailureMessage
                                ?: clientManager.lastDisconnectReason
                                ?: "Could not reconnect to Steam after $MAX_SILENT_RECONNECT_ATTEMPTS attempts."
                    }
                    AppLog.w(TAG, "Exhausted $MAX_SILENT_RECONNECT_ATTEMPTS silent CM reconnect attempts")
                } finally {
                    if (silentReconnectJob === launchedJob) {
                        silentReconnectJob = null
                        _isReconnecting.value = false
                        _reconnectAttempt.value = 0
                    }
                }
            }
        silentReconnectJob = launchedJob
        launchedJob.start()
    }

    fun signOut() {
        suppressAutoReconnect.set(false)
        logOnInFlight.set(false)
        _lastConnectionError.value = null
        cancelActiveAttempt()
        clientManager.disconnect()
        clientManager.updateLicenses(emptyList())
        _authState.value = AuthState.Idle
        sessionStore.clearSessionHintSync()
        scope.launch {
            sessionStore.clearSession()
        }
    }

    private suspend fun runQrLoginFlow() {
        _authState.value = AuthState.Connecting
        if (!ensureFreshUnauthenticatedConnection()) return

        var qrSession: QrAuthSession? = null
        try {
            val details =
                AuthSessionDetails().apply {
                    deviceFriendlyName = context.getString(R.string.steam_device_name)
                    persistentSession = true
                }
            val initScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            qrSession =
                try {
                    withTimeout(CONNECT_TIMEOUT_MS) {
                        SteamAuthentication(clientManager.client)
                            .beginAuthSessionViaQR(details, initScope)
                            .await()
                    }
                } finally {
                    initScope.cancel()
                }

            val sessionDeadlineMs = System.currentTimeMillis() + OVERALL_POLL_DEADLINE_MS
            qrSession.challengeUrlChanged =
                IChallengeUrlChanged { session ->
                    if (session != null && _authState.value is AuthState.WaitingForQrScan) {
                        _authState.value =
                            AuthState.WaitingForQrScan(
                                challengeUrl = session.challengeUrl,
                                startedAtMs = System.currentTimeMillis(),
                                expiresAtMs = sessionDeadlineMs,
                            )
                    }
                }
            _authState.value =
                AuthState.WaitingForQrScan(
                    challengeUrl = qrSession.challengeUrl,
                    startedAtMs = System.currentTimeMillis(),
                    expiresAtMs = sessionDeadlineMs,
                )

            val pollResult = pollUntilComplete(qrSession, delayFirst = false)
            completeLogOn(
                username = pollResult.accountName,
                refreshToken = pollResult.refreshToken,
                guardData = pollResult.newGuardData,
            )
        } catch (e: TimeoutCancellationException) {
            AppLog.w(TAG, "QR login timed out", e)
            _authState.value = AuthState.Error("QR login timed out contacting Steam. Please try again.")
        } catch (_: CancellationException) {
            // Cancelled cleanly
        } catch (e: AuthenticationException) {
            AppLog.w(TAG, "QR session expired or rejected", e)
            _authState.value = AuthState.Error("QR login expired or was declined (${e.result}).")
        } catch (e: Exception) {
            AppLog.e(TAG, "QR login failed", e)
            _authState.value = AuthState.Error(e.message ?: "QR login failed.")
        } finally {
            qrSession?.challengeUrlChanged = null
        }
    }

    private suspend fun runCredentialsLoginFlow(
        username: String,
        password: String,
    ) {
        _authState.value = AuthState.Connecting
        if (!ensureFreshUnauthenticatedConnection()) return

        try {
            _authState.value = AuthState.Authenticating
            val savedGuard = sessionStore.loadSession()?.takeIf { it.username == username }?.guardData
            val details =
                AuthSessionDetails().apply {
                    this.username = username
                    this.password = password
                    this.deviceFriendlyName = context.getString(R.string.steam_device_name)
                    this.persistentSession = true
                    this.guardData = savedGuard
                }
            val initScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            val session =
                try {
                    withTimeout(CONNECT_TIMEOUT_MS) {
                        SteamAuthentication(clientManager.client)
                            .beginAuthSessionViaCredentials(details, initScope)
                            .await()
                    }
                } finally {
                    initScope.cancel()
                }

            AppLog.i(
                TAG,
                "Credentials session started (confirmations=${session.allowedConfirmations.map { it.confirmationType.name }})",
            )
            val pollResult = handleConfirmations(session)
            AppLog.i(TAG, "Steam Guard confirmation succeeded for ${pollResult.accountName.take(2)}***")
            completeLogOn(
                username = pollResult.accountName,
                refreshToken = pollResult.refreshToken,
                guardData = pollResult.newGuardData ?: savedGuard,
            )
        } catch (e: TimeoutCancellationException) {
            AppLog.w(TAG, "Credentials login timed out", e)
            _authState.value = AuthState.Error("Sign-in timed out contacting Steam. Please try again.")
        } catch (_: CancellationException) {
            // Cancelled cleanly
        } catch (e: AuthenticationException) {
            AppLog.w(TAG, "Credentials authentication failed", e)
            val msg =
                when (e.result) {
                    EResult.InvalidPassword -> "Invalid Steam account name or password."
                    EResult.RateLimitExceeded -> "Too many login attempts. Please wait a few minutes."
                    EResult.Expired -> "Steam sign-in approval expired. Please try again."
                    else -> "Steam authentication failed (${e.result})."
                }
            _authState.value = AuthState.Error(msg)
        } catch (e: Exception) {
            AppLog.e(TAG, "Credentials login failed", e)
            _authState.value = AuthState.Error(e.message ?: "Sign-in failed.")
        }
    }

    private suspend fun handleConfirmations(session: CredentialsAuthSession): AuthPollResult {
        var confirmation = session.allowedConfirmations.firstOrNull()
        if (confirmation == null) {
            return pollUntilComplete(session, delayFirst = false)
        }

        if (confirmation.confirmationType == EAuthSessionGuardType.k_EAuthSessionGuardType_DeviceConfirmation) {
            val codeFallback =
                session.allowedConfirmations.firstOrNull {
                    it.confirmationType == EAuthSessionGuardType.k_EAuthSessionGuardType_DeviceCode ||
                        it.confirmationType == EAuthSessionGuardType.k_EAuthSessionGuardType_EmailCode
                }
            val switchToCode = CompletableDeferred<Unit>()
            pendingSwitchToCode.set(switchToCode)
            _authState.value =
                AuthState.WaitingForDeviceConfirmation(
                    canUseCode = codeFallback != null,
                    statusHint = "Approve the sign-in request in your Steam Mobile app. Polling automatically...",
                )

            // Start polling Steam immediately while allowing instant switch to a 5-char code
            val pollOutcome =
                coroutineScope {
                    val pollDeferred =
                        async {
                            pollUntilComplete(
                                session = session,
                                delayFirst = true,
                                onReconnecting = {
                                    if (_authState.value is AuthState.WaitingForDeviceConfirmation) {
                                        _authState.value =
                                            AuthState.WaitingForDeviceConfirmation(
                                                canUseCode = codeFallback != null,
                                                statusHint = "Reconnecting to Steam after app switch...",
                                            )
                                    }
                                },
                                onPolling = {
                                    if (_authState.value is AuthState.WaitingForDeviceConfirmation) {
                                        _authState.value =
                                            AuthState.WaitingForDeviceConfirmation(
                                                canUseCode = codeFallback != null,
                                                statusHint = "Checking Steam Mobile approval...",
                                            )
                                    }
                                },
                            )
                        }
                    val chosen =
                        select<AuthPollResult?> {
                            pollDeferred.onAwait { result -> result }
                            switchToCode.onAwait { null }
                        }
                    if (chosen == null) {
                        pollDeferred.cancel()
                    }
                    chosen
                }
            pendingSwitchToCode.compareAndSet(switchToCode, null)

            if (pollOutcome != null) {
                return pollOutcome
            }
            confirmation = codeFallback ?: throw AuthenticationException("No Steam Guard code option available")
        }

        return when (val type = confirmation.confirmationType) {
            EAuthSessionGuardType.k_EAuthSessionGuardType_None -> {
                pollUntilComplete(session, delayFirst = false)
            }

            EAuthSessionGuardType.k_EAuthSessionGuardType_DeviceCode,
            EAuthSessionGuardType.k_EAuthSessionGuardType_EmailCode,
            -> {
                promptAndSubmitGuardCode(session, type)
                pollUntilComplete(session, delayFirst = false)
            }

            else -> {
                pollUntilComplete(session, delayFirst = true)
            }
        }
    }

    private suspend fun promptAndSubmitGuardCode(
        session: CredentialsAuthSession,
        guardType: EAuthSessionGuardType,
    ) {
        val isEmail = guardType == EAuthSessionGuardType.k_EAuthSessionGuardType_EmailCode
        var previousIncorrect = false
        while (true) {
            val deferredCode = CompletableDeferred<String>()
            pendingGuardCode.set(deferredCode)
            _authState.value =
                AuthState.WaitingForGuardCode(
                    isEmailCode = isEmail,
                    previousCodeWasIncorrect = previousIncorrect,
                )
            val code = deferredCode.await()
            _authState.value = AuthState.Authenticating

            if (!clientManager.isConnected) {
                clientManager.forceReconnect(CONNECT_TIMEOUT_MS)
            }
            val codeScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            try {
                withTimeout(SINGLE_POLL_TIMEOUT_MS) {
                    session.sendSteamGuardCode(code, guardType, codeScope).await()
                }
                return
            } catch (e: AuthenticationException) {
                val mismatch =
                    e.result == EResult.TwoFactorCodeMismatch || e.result == EResult.InvalidLoginAuthCode
                if (!mismatch) throw e
                previousIncorrect = true
            } finally {
                codeScope.cancel()
            }
        }
    }

    private suspend fun pollUntilComplete(
        session: AuthSession,
        delayFirst: Boolean,
        onReconnecting: () -> Unit = {},
        onPolling: () -> Unit = {},
    ): AuthPollResult {
        var shouldDelay = delayFirst
        val intervalMs = (session.pollingInterval * 1000f).roundToLong().coerceIn(2_000L, 6_000L)
        val deadlineMs = System.currentTimeMillis() + OVERALL_POLL_DEADLINE_MS

        // Drain any stale wake signal before starting
        while (wakePollSignal.tryReceive().isSuccess) {
            // drain
        }

        while (kotlin.coroutines.coroutineContext.isActive) {
            if (System.currentTimeMillis() >= deadlineMs) {
                throw AuthenticationException("Timed out waiting for Steam confirmation", EResult.Expired)
            }

            if (shouldDelay) {
                withTimeoutOrNull(intervalMs) {
                    wakePollSignal.receive()
                }
            }
            shouldDelay = true

            if (!clientManager.isConnected) {
                AppLog.w(TAG, "CM disconnected before auth poll; reconnecting...")
                onReconnecting()
                try {
                    clientManager.forceReconnect(CONNECT_TIMEOUT_MS)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    AppLog.w(TAG, "CM reconnect attempt failed during auth poll", e)
                    delay(1_500L)
                    continue
                }
            }

            onPolling()
            val pollScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            try {
                val result =
                    withTimeout(SINGLE_POLL_TIMEOUT_MS) {
                        session.pollAuthSessionStatus(pollScope).await()
                    }
                if (result != null) {
                    return result
                }
            } catch (_: TimeoutCancellationException) {
                // Socket likely frozen/dropped while app was backgrounded on mobile — rebuild CM socket!
                AppLog.w(TAG, "Auth poll timed out after ${SINGLE_POLL_TIMEOUT_MS}ms; rebuilding CM connection")
                onReconnecting()
                runCatching { clientManager.forceReconnect(CONNECT_TIMEOUT_MS, markCurrentBad = true) }
                shouldDelay = false
            } catch (e: AuthenticationException) {
                throw e
            } catch (e: CancellationException) {
                // Distinguish outer job cancellation from inner future cancellation due to CM disconnect
                if (!kotlin.coroutines.coroutineContext.isActive) throw e
                AppLog.w(TAG, "Auth poll future cancelled by disconnect; reconnecting CM")
                onReconnecting()
                runCatching { clientManager.forceReconnect(CONNECT_TIMEOUT_MS, markCurrentBad = true) }
                shouldDelay = false
            } catch (e: Exception) {
                AppLog.w(TAG, "Transient auth poll error; will reconnect CM and retry", e)
                onReconnecting()
                runCatching { clientManager.forceReconnect(CONNECT_TIMEOUT_MS, markCurrentBad = true) }
                shouldDelay = false
            } finally {
                pollScope.cancel()
            }
        }
        throw CancellationException("Auth polling cancelled")
    }

    private fun buildLogOnDetails(
        username: String,
        refreshToken: String,
    ): LogOnDetails =
        LogOnDetails().apply {
            this.username = username
            this.accessToken = refreshToken
            this.shouldRememberPassword = true
            this.loginID = sessionStore.getOrCreateLoginId()
            this.machineName = context.getString(R.string.steam_device_name)
        }

    private suspend fun sendLogOnAndAwait(
        username: String,
        refreshToken: String,
    ): LoggedOnCallback {
        val deferred = CompletableDeferred<LoggedOnCallback>()
        pendingLogOn.set(deferred)
        val details = buildLogOnDetails(username, refreshToken)
        logOnInFlight.set(true)
        AppLog.i(TAG, "Sending Steam LogOn for ${username.take(2)}*** (loginID=${details.loginID})")
        try {
            clientManager.user.logOn(details)
        } catch (e: Exception) {
            logOnInFlight.set(false)
            pendingLogOn.compareAndSet(deferred, null)
            throw e
        }
        return try {
            withTimeout(CONNECT_TIMEOUT_MS) { deferred.await() }
        } finally {
            pendingLogOn.compareAndSet(deferred, null)
        }
    }

    private suspend fun completeLogOn(
        username: String,
        refreshToken: String,
        guardData: String?,
        clearSavedOnInvalidParam: Boolean = false,
        transientErrorResetsToIdle: Boolean = false,
    ) {
        _authState.value = AuthState.Authenticating

        for (attempt in 1..2) {
            if (!clientManager.isConnected || clientManager.hasActiveSession || logOnInFlight.get()) {
                AppLog.w(TAG, "Rebuilding fresh unauthenticated CM socket before logOn (attempt $attempt)")
                clientManager.forceReconnect(CONNECT_TIMEOUT_MS, markCurrentBad = attempt > 1)
            }

            val callback =
                try {
                    sendLogOnAndAwait(username, refreshToken)
                } catch (e: Exception) {
                    if (shouldAbortOnCancellation(e, kotlin.coroutines.coroutineContext.isActive) || attempt == 2) {
                        throw e
                    }
                    AppLog.w(TAG, "LogOn interrupted (attempt $attempt); reconnecting to a fresh CM and retrying", e)
                    clientManager.forceReconnect(CONNECT_TIMEOUT_MS, markCurrentBad = true)
                    continue
                }

            if (callback.result == EResult.OK) {
                val steamId = callback.clientSteamID?.convertToUInt64() ?: 0L
                val stillConnected = clientManager.onLoggedIn(steamId)
                sessionStore.saveSession(
                    SavedSteamSession(
                        username = username,
                        refreshToken = refreshToken,
                        steamId = steamId,
                        guardData = guardData,
                    ),
                )
                suppressAutoReconnect.set(false)
                AppLog.i(TAG, "Logged into Steam as ${username.take(2)}*** (steamId=$steamId, connected=$stillConnected)")
                _authState.value = AuthState.LoggedIn(username = username, steamId = steamId)
                if (stillConnected) {
                    _lastConnectionError.value = null
                } else {
                    val internalError = clientManager.lastInternalError
                    _lastConnectionError.value =
                        if (!internalError.isNullOrBlank()) {
                            "Steam client disconnected unexpectedly: $internalError"
                        } else {
                            clientManager.lastDisconnectReason
                                ?: "Steam connection dropped right after sign-in."
                        }
                    if (internalError.isNullOrBlank() && !suppressAutoReconnect.get()) {
                        scheduleSilentReconnect()
                    }
                }
                return
            }

            val label = formatLogOnResult(callback.result, callback.extendedResult)
            AppLog.w(TAG, "Steam LogOn rejected (attempt $attempt): $label")
            when (classifyLogOnResult(callback.result)) {
                LogOnFailureKind.TERMINAL_AUTH -> {
                    sessionStore.clearSession()
                    _lastConnectionError.value = null
                    _authState.value = AuthState.Error("Steam rejected sign-in ($label). Please sign in again.")
                    return
                }

                LogOnFailureKind.SESSION_REPLACED -> {
                    suppressAutoReconnect.set(true)
                    val msg = "Disconnected because this account signed in elsewhere ($label)."
                    _lastConnectionError.value = msg
                    _authState.value = if (transientErrorResetsToIdle) AuthState.Idle else AuthState.Error(msg)
                    return
                }

                LogOnFailureKind.INVALID_PARAM -> {
                    if (attempt == 1) {
                        clientManager.forceReconnect(CONNECT_TIMEOUT_MS, markCurrentBad = true)
                        continue
                    }
                    if (clearSavedOnInvalidParam) {
                        sessionStore.clearSession()
                    }
                    _lastConnectionError.value = null
                    _authState.value = AuthState.Error("Steam rejected sign-in ($label). Please sign in again.")
                    return
                }

                LogOnFailureKind.RETRYABLE -> {
                    if (attempt == 1) {
                        clientManager.forceReconnect(CONNECT_TIMEOUT_MS, markCurrentBad = true)
                        continue
                    }
                    if (transientErrorResetsToIdle) {
                        _lastConnectionError.value = "Steam is temporarily unavailable ($label)."
                        _authState.value = AuthState.Idle
                    } else {
                        _authState.value = AuthState.Error("Steam rejected sign-in ($label). Please try again.")
                    }
                    return
                }
            }
        }
    }

    private suspend fun ensureFreshUnauthenticatedConnection(setErrorState: Boolean = true): Boolean {
        if (!clientManager.hasActiveSession && !logOnInFlight.get()) {
            return ensureConnected(setErrorState)
        }
        if (!hasInternetConnection()) {
            val msg = "No active internet connection detected."
            _lastConnectionError.value = msg
            if (setErrorState) _authState.value = AuthState.Error(msg)
            return false
        }
        return try {
            clientManager.forceReconnect(CONNECT_TIMEOUT_MS)
            true
        } catch (_: TimeoutCancellationException) {
            val msg = "Could not reach Steam servers. Check your network and retry."
            AppLog.e(TAG, "Timed out rebuilding fresh Steam CM connection")
            clientManager.disconnect()
            _lastConnectionError.value = msg
            if (setErrorState) _authState.value = AuthState.Error(msg)
            false
        } catch (e: Exception) {
            if (shouldAbortOnCancellation(e, kotlin.coroutines.coroutineContext.isActive)) throw e
            val msg = formatTransientError(e)
            AppLog.e(TAG, "Error rebuilding fresh Steam CM connection: $msg", e)
            clientManager.disconnect()
            _lastConnectionError.value = msg
            if (setErrorState) _authState.value = AuthState.Error(msg)
            false
        }
    }

    private suspend fun ensureConnected(setErrorState: Boolean = true): Boolean {
        if (clientManager.isConnected) {
            return true
        }
        if (!hasInternetConnection()) {
            val msg = "No active internet connection detected."
            _lastConnectionError.value = msg
            if (setErrorState) _authState.value = AuthState.Error(msg)
            return false
        }
        return try {
            if (clientManager.connectionState.value != ConnectionState.CONNECTING) {
                clientManager.connect()
            }
            val state =
                withTimeout(CONNECT_TIMEOUT_MS) {
                    clientManager.connectionState.first { current ->
                        current == ConnectionState.CONNECTED ||
                            current == ConnectionState.LOGGED_IN ||
                            current == ConnectionState.DISCONNECTED
                    }
                }
            if (state == ConnectionState.DISCONNECTED) {
                val msg = clientManager.lastDisconnectReason ?: "Could not reach any Steam server."
                _lastConnectionError.value = msg
                if (setErrorState) _authState.value = AuthState.Error(msg)
                false
            } else {
                true
            }
        } catch (_: TimeoutCancellationException) {
            val msg = "Could not reach Steam servers. Check your network and retry."
            AppLog.e(TAG, "Timed out connecting to Steam CM")
            clientManager.disconnect()
            _lastConnectionError.value = msg
            if (setErrorState) _authState.value = AuthState.Error(msg)
            false
        } catch (e: Exception) {
            if (shouldAbortOnCancellation(e, kotlin.coroutines.coroutineContext.isActive)) throw e
            val msg = formatTransientError(e)
            AppLog.e(TAG, "Error connecting to Steam CM: $msg", e)
            clientManager.disconnect()
            _lastConnectionError.value = msg
            if (setErrorState) _authState.value = AuthState.Error(msg)
            false
        }
    }

    private fun formatTransientError(error: Exception): String =
        when (error) {
            is TimeoutCancellationException -> "Timed out waiting for Steam to respond."
            is CancellationException -> clientManager.lastDisconnectReason ?: "Steam connection dropped during sign-in."
            else -> error.message?.takeIf { it.isNotBlank() } ?: "Failed to connect to Steam (${error::class.simpleName})."
        }

    private fun hasInternetConnection(): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }
}
