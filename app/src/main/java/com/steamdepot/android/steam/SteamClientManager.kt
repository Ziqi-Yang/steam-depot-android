package com.steamdepot.android.steam

import android.content.Context
import com.steamdepot.android.SteamDepotApp
import com.steamdepot.android.logging.AppLog
import com.steamdepot.android.steam.transport.StableWebSocketConnection
import `in`.dragonbra.javasteam.networking.steam3.IConnectionFactory
import `in`.dragonbra.javasteam.networking.steam3.ProtocolTypes
import `in`.dragonbra.javasteam.rpc.service.Cloud
import `in`.dragonbra.javasteam.rpc.service.Player
import `in`.dragonbra.javasteam.steam.discovery.FileServerListProvider
import `in`.dragonbra.javasteam.steam.discovery.ServerQuality
import `in`.dragonbra.javasteam.steam.discovery.ServerRecord
import `in`.dragonbra.javasteam.steam.handlers.steamapps.License
import `in`.dragonbra.javasteam.steam.handlers.steamapps.SteamApps
import `in`.dragonbra.javasteam.steam.handlers.steamauthticket.SteamAuthTicket
import `in`.dragonbra.javasteam.steam.handlers.steamcloud.SteamCloud
import `in`.dragonbra.javasteam.steam.handlers.steamcontent.SteamContent
import `in`.dragonbra.javasteam.steam.handlers.steamfriends.SteamFriends
import `in`.dragonbra.javasteam.steam.handlers.steamgamecoordinator.SteamGameCoordinator
import `in`.dragonbra.javasteam.steam.handlers.steamgameserver.SteamGameServer
import `in`.dragonbra.javasteam.steam.handlers.steammasterserver.SteamMasterServer
import `in`.dragonbra.javasteam.steam.handlers.steammatchmaking.SteamMatchmaking
import `in`.dragonbra.javasteam.steam.handlers.steamnetworking.SteamNetworking
import `in`.dragonbra.javasteam.steam.handlers.steamnotifications.SteamNotifications
import `in`.dragonbra.javasteam.steam.handlers.steamscreenshots.SteamScreenshots
import `in`.dragonbra.javasteam.steam.handlers.steamunifiedmessages.SteamUnifiedMessages
import `in`.dragonbra.javasteam.steam.handlers.steamuser.SteamUser
import `in`.dragonbra.javasteam.steam.handlers.steamuserstats.SteamUserStats
import `in`.dragonbra.javasteam.steam.handlers.steamworkshop.SteamWorkshop
import `in`.dragonbra.javasteam.steam.steamclient.SteamClient
import `in`.dragonbra.javasteam.steam.steamclient.callbackmgr.CallbackManager
import `in`.dragonbra.javasteam.steam.steamclient.configuration.SteamConfiguration
import `in`.dragonbra.javasteam.util.log.LogListener
import `in`.dragonbra.javasteam.util.log.LogManager
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import okhttp3.OkHttpClient
import java.io.File
import java.io.IOException
import java.util.EnumSet
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

enum class ConnectionState {
    DISCONNECTED,
    CONNECTING,
    CONNECTED,
    LOGGED_IN,
}

class SteamClientManager(
    context: Context,
) {
    companion object {
        private const val TAG = "SteamClient"
        private const val FAILED_SERVER_TTL_MS = 5 * 60_000L
        private val PROTOCOL_TYPES: EnumSet<ProtocolTypes> =
            EnumSet.of(ProtocolTypes.WEB_SOCKET, ProtocolTypes.TCP)
        private val javaSteamLogRegistered = AtomicBoolean(false)

        @Volatile
        private var activeJavaSteamLogSink: ((String, Throwable?, Boolean) -> Unit)? = null

        private fun ensureJavaSteamLogListener() {
            if (!javaSteamLogRegistered.compareAndSet(false, true)) return
            LogManager.addListener(
                object : LogListener {
                    override fun onLog(
                        clazz: Class<*>,
                        message: String?,
                        throwable: Throwable?,
                    ) {
                        val msg = message.orEmpty()
                        val important =
                            throwable != null ||
                                msg.contains("Unhandled exception", ignoreCase = true) ||
                                msg.contains("error in handleMulti", ignoreCase = true) ||
                                msg.contains("failed to parse", ignoreCase = true) ||
                                msg.contains("No CM servers available", ignoreCase = true)
                        if (important) {
                            activeJavaSteamLogSink?.invoke(msg, throwable, false)
                        }
                    }

                    override fun onError(
                        clazz: Class<*>,
                        message: String?,
                        throwable: Throwable?,
                    ) {
                        activeJavaSteamLogSink?.invoke(message.orEmpty(), throwable, true)
                    }
                },
            )
        }
    }

    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val connectionPlan = SteamConnectionPlan()
    private val reconnectMutex = Mutex()
    private val connectLock = Any()
    private val cmConnectionActive = AtomicBoolean(false)
    private val localDisconnectRequested = AtomicBoolean(false)
    private val disconnectAck = AtomicReference<CompletableDeferred<Unit>?>(null)
    private val recentlyFailedServers = ConcurrentHashMap<ServerRecord, Long>()

    @Volatile
    private var activeServerRecord: ServerRecord? = null

    @Volatile
    var lastDisconnectReason: String? = null
        private set

    @Volatile
    var lastInternalError: String? = null
        private set

    val httpClient: OkHttpClient =
        OkHttpClient
            .Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .writeTimeout(60, TimeUnit.SECONDS)
            .build()

    /**
     * High-throughput OkHttpClient dedicated to Steam CDN depot downloads:
     * raises per-host limit from OkHttp's default 5 -> 32 (critical for Mainland China's 3-host
     * HTTP/1.1 pools), expands keep-alive connection pool to 64 sockets, and uses tight stall
     * timeouts so slow CDN edges fail over fast.
     */
    val downloadHttpClient: OkHttpClient =
        OkHttpClient
            .Builder()
            .dispatcher(
                Dispatcher().apply {
                    maxRequests = 128
                    maxRequestsPerHost = 32
                },
            ).connectionPool(ConnectionPool(64, 5, TimeUnit.MINUTES))
            .connectTimeout(6, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.SECONDS)
            .writeTimeout(10, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()

    private val connectionFactory =
        IConnectionFactory { configuration, protocolTypes ->
            when {
                protocolTypes.contains(ProtocolTypes.WEB_SOCKET) -> {
                    StableWebSocketConnection(
                        onCloseReason = { reason ->
                            if (lastInternalError == null) {
                                lastDisconnectReason = reason
                            }
                        },
                    )
                }

                protocolTypes.contains(ProtocolTypes.TCP) -> {
                    IConnectionFactory.DEFAULT.createConnection(configuration, EnumSet.of(ProtocolTypes.TCP))
                }

                else -> {
                    IConnectionFactory.DEFAULT.createConnection(configuration, protocolTypes)
                }
            }
        }

    val client: SteamClient =
        SteamClient(
            SteamConfiguration.create { builder ->
                val cmCacheFile = File(context.cacheDir, "steam_cm_servers.bin")
                builder
                    .withServerListProvider(FileServerListProvider(cmCacheFile))
                    .withProtocolTypes(PROTOCOL_TYPES)
                    .withConnectionFactory(connectionFactory)
                    .withHttpClient(httpClient)
            },
        ).apply {
            // Remove unused default handlers so they cannot trigger extra post-login traffic
            // (e.g. SteamFriends requesting all friends/clans) or silently force disconnect(true)
            // if a handler throws inside SteamClient.onClientMsgReceived.
            removeHandler(SteamFriends::class.java)
            removeHandler(SteamGameCoordinator::class.java)
            removeHandler(SteamGameServer::class.java)
            removeHandler(SteamUserStats::class.java)
            removeHandler(SteamMasterServer::class.java)
            removeHandler(SteamWorkshop::class.java)
            removeHandler(SteamScreenshots::class.java)
            removeHandler(SteamMatchmaking::class.java)
            removeHandler(SteamNetworking::class.java)
            removeHandler(SteamAuthTicket::class.java)
            removeHandler(SteamNotifications::class.java)
        }

    val callbackManager: CallbackManager = CallbackManager(client)
    val user: SteamUser = client.getHandler(SteamUser::class.java)!!
    val apps: SteamApps = client.getHandler(SteamApps::class.java)!!
    val cloud: SteamCloud = client.getHandler(SteamCloud::class.java)!!
    val content: SteamContent = client.getHandler(SteamContent::class.java)!!
    val unifiedMessages: SteamUnifiedMessages = client.getHandler(SteamUnifiedMessages::class.java)!!
    val cloudService: Cloud = unifiedMessages.createService(Cloud::class.java)
    val playerService: Player = unifiedMessages.createService(Player::class.java)

    private val _connectionState = MutableStateFlow(ConnectionState.DISCONNECTED)
    val connectionState: StateFlow<ConnectionState> = _connectionState.asStateFlow()

    private val _licenses = MutableStateFlow<List<License>>(emptyList())
    val licenses: StateFlow<List<License>> = _licenses.asStateFlow()

    private val _steamId = MutableStateFlow(0L)
    val steamId: StateFlow<Long> = _steamId.asStateFlow()

    val currentSteamId: Long
        get() = _steamId.value.takeIf { it != 0L } ?: client.steamID?.convertToUInt64() ?: 0L

    @Volatile
    private var callbackLoopJob: Job? = null

    val isConnected: Boolean
        get() =
            client.isConnected &&
                (_connectionState.value == ConnectionState.CONNECTED || _connectionState.value == ConnectionState.LOGGED_IN)

    val isLoggedIn: Boolean
        get() = client.isConnected && _connectionState.value == ConnectionState.LOGGED_IN

    val hasActiveSession: Boolean
        get() =
            client.sessionID != null ||
                client.steamID != null ||
                _connectionState.value == ConnectionState.LOGGED_IN

    init {
        activeJavaSteamLogSink = { message, throwable, isError ->
            val summary = formatJavaSteamError(message, throwable)
            if (isError) {
                AppLog.e(TAG, "JavaSteam: $summary", throwable)
            } else {
                AppLog.w(TAG, "JavaSteam: $summary", throwable)
            }
            if (throwable != null || message.contains("Unhandled exception", ignoreCase = true)) {
                lastInternalError = summary
                lastDisconnectReason = summary
            } else if (lastDisconnectReason == null) {
                lastDisconnectReason = summary
            }
        }
        ensureJavaSteamLogListener()
    }

    fun startCallbackLoop() {
        if (callbackLoopJob?.isActive == true) return
        callbackLoopJob =
            scope.launch {
                AppLog.d(TAG, "CallbackManager loop started")
                while (isActive) {
                    try {
                        callbackManager.runWaitCallbacks(250L)
                    } catch (e: Exception) {
                        AppLog.w(TAG, "CallbackManager iteration error", e)
                    }
                }
            }
    }

    fun connect() {
        SteamDepotApp.ensureBouncyCastleInstalled()
        startCallbackLoop()
        val firstServer =
            synchronized(connectLock) {
                if (isConnected || _connectionState.value == ConnectionState.CONNECTING) {
                    return
                }
                _connectionState.value = ConnectionState.CONNECTING
                localDisconnectRequested.set(false)
                val now = System.currentTimeMillis()
                recentlyFailedServers.entries.removeIf { (_, failedAt) -> now - failedAt >= FAILED_SERVER_TTL_MS }
                val serverList = client.configuration.serverList
                val candidates =
                    runCatching {
                        serverList.getAllEndPoints().toList()
                    }.getOrDefault(emptyList())
                val preferredWs =
                    runCatching {
                        serverList.getNextServerCandidate(ProtocolTypes.WEB_SOCKET)
                    }.getOrNull()
                val preferredTcp =
                    runCatching {
                        serverList.getNextServerCandidate(ProtocolTypes.TCP)
                    }.getOrNull()
                connectionPlan.begin(
                    servers = candidates,
                    preferredWebSocket = preferredWs,
                    preferredTcp = preferredTcp,
                    recentlyFailed = recentlyFailedServers.keys.toSet(),
                )
            }
        connectTo(firstServer)
    }

    fun markCurrentEndpointBad() {
        val record = activeServerRecord ?: return
        recentlyFailedServers[record] = System.currentTimeMillis()
        runCatching {
            client.configuration.serverList.tryMark(record.endpoint, record.protocolTypes, ServerQuality.BAD)
        }
    }

    suspend fun forceReconnect(
        timeoutMs: Long = 20_000L,
        markCurrentBad: Boolean = false,
    ) {
        reconnectMutex.withLock {
            startCallbackLoop()
            AppLog.i(TAG, "Rebuilding Steam CM connection cleanly (markCurrentBad=$markCurrentBad)")
            if (markCurrentBad) {
                markCurrentEndpointBad()
            }
            if (client.isConnected || cmConnectionActive.get() || _connectionState.value != ConnectionState.DISCONNECTED) {
                val ack = CompletableDeferred<Unit>()
                disconnectAck.set(ack)
                connectionPlan.clear()
                _connectionState.value = ConnectionState.DISCONNECTED
                localDisconnectRequested.set(true)
                runCatching { client.disconnect() }
                withTimeoutOrNull(3_000L) { ack.await() }
                disconnectAck.compareAndSet(ack, null)
                delay(150L)
            }
            lastInternalError = null
            connect()
            val finalState =
                withTimeout(timeoutMs) {
                    connectionState.first { state ->
                        state == ConnectionState.CONNECTED ||
                            state == ConnectionState.LOGGED_IN ||
                            state == ConnectionState.DISCONNECTED
                    }
                }
            if (finalState == ConnectionState.DISCONNECTED) {
                throw IOException(lastDisconnectReason ?: "Unable to connect to any Steam CM server.")
            }
        }
    }

    fun tryFallbackConnect(): Boolean {
        val next = connectionPlan.retry() ?: return false
        AppLog.i(TAG, "Retrying Steam CM via fallback ${next.endpoint} (${next.protocolTypes})")
        _connectionState.value = ConnectionState.CONNECTING
        connectTo(next)
        return true
    }

    fun onConnected() {
        localDisconnectRequested.set(false)
        connectionPlan.clear()
        if (_connectionState.value != ConnectionState.LOGGED_IN) {
            _connectionState.value = ConnectionState.CONNECTED
        }
    }

    fun onLoggedIn(steamId: Long = 0L): Boolean {
        if (!client.isConnected || client.sessionID == null) {
            AppLog.w(TAG, "Ignoring stale onLoggedIn because CM socket is already disconnected")
            return false
        }
        activeServerRecord?.let { recentlyFailedServers.remove(it) }
        lastDisconnectReason = null
        lastInternalError = null
        connectionPlan.clear()
        if (steamId != 0L) {
            _steamId.value = steamId
        }
        _connectionState.value = ConnectionState.LOGGED_IN
        return true
    }

    fun onLoggedOff(reason: String? = null) {
        if (!reason.isNullOrBlank()) {
            lastDisconnectReason = reason
        }
        _connectionState.value =
            if (client.isConnected) ConnectionState.CONNECTED else ConnectionState.DISCONNECTED
    }

    fun onDisconnected(userInitiated: Boolean): DisconnectClassification {
        cmConnectionActive.set(false)
        val wasLocallyRequested = localDisconnectRequested.getAndSet(false)
        val pendingAck = disconnectAck.getAndSet(null)
        if (pendingAck != null) {
            pendingAck.complete(Unit)
            if (_connectionState.value != ConnectionState.CONNECTING) {
                connectionPlan.clear()
                _connectionState.value = ConnectionState.DISCONNECTED
            }
            return DisconnectClassification.LOCAL_REQUEST
        }
        val classification =
            classifyDisconnect(
                reportedUserInitiated = userInitiated,
                wasLocallyRequested = wasLocallyRequested,
            )
        if (classification == DisconnectClassification.NETWORK_OR_SERVER) {
            markCurrentEndpointBad()
            if (_connectionState.value == ConnectionState.CONNECTING && connectionPlan.hasRetry()) {
                if (tryFallbackConnect()) return classification
            }
        }
        connectionPlan.clear()
        _connectionState.value = ConnectionState.DISCONNECTED
        return classification
    }

    fun updateLicenses(licenseList: List<License>) {
        _licenses.value = licenseList.toList()
    }

    fun disconnect() {
        connectionPlan.clear()
        _steamId.value = 0L
        _connectionState.value = ConnectionState.DISCONNECTED
        if (client.isConnected || cmConnectionActive.get()) {
            localDisconnectRequested.set(true)
        }
        runCatching { client.disconnect() }
    }

    private fun connectTo(server: ServerRecord?) {
        try {
            performClientConnect(server)
        } catch (e: AssertionError) {
            AppLog.w(TAG, "CMClient.connect saw a stale connection; detaching and retrying cleanly", e)
            scope.launch {
                retryConnectAfterStaleDisconnect(server)
            }
        }
    }

    private fun performClientConnect(server: ServerRecord?) {
        synchronized(connectLock) {
            activeServerRecord = server
            cmConnectionActive.set(true)
            if (client.isConnected) {
                localDisconnectRequested.set(true)
            }
            if (server != null) {
                AppLog.i(TAG, "Connecting to Steam CM ${server.endpoint} (${server.protocolTypes})")
                client.connect(server)
            } else {
                AppLog.i(TAG, "Connecting to default Steam CM")
                client.connect()
            }
        }
    }

    private suspend fun retryConnectAfterStaleDisconnect(server: ServerRecord?) {
        val ack = CompletableDeferred<Unit>()
        disconnectAck.set(ack)
        localDisconnectRequested.set(true)
        runCatching { client.disconnect() }
        withTimeoutOrNull(2_000L) { ack.await() }
        disconnectAck.compareAndSet(ack, null)
        delay(200L)
        if (_connectionState.value != ConnectionState.CONNECTING) return
        try {
            performClientConnect(server)
        } catch (e: AssertionError) {
            AppLog.e(TAG, "CMClient.connect still saw a stale connection after disconnect retry", e)
            cmConnectionActive.set(false)
            _connectionState.value = ConnectionState.DISCONNECTED
        }
    }

    private fun formatJavaSteamError(
        message: String,
        throwable: Throwable?,
    ): String {
        val cleanMessage = message.trim()
        if (throwable == null) return cleanMessage.ifBlank { "Steam client error" }
        val type = throwable::class.simpleName ?: "Exception"
        val detail = throwable.message?.trim().orEmpty()
        val frame =
            throwable.stackTrace
                .firstOrNull()
                ?.let { " (${it.fileName}:${it.lineNumber})" }
                .orEmpty()
        return buildString {
            if (cleanMessage.isNotEmpty()) {
                append(cleanMessage)
                append(": ")
            }
            append(type)
            if (detail.isNotEmpty()) {
                append(": ")
                append(detail)
            }
            append(frame)
        }
    }
}
