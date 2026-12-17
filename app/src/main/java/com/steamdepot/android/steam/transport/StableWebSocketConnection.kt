package com.steamdepot.android.steam.transport

import com.steamdepot.android.logging.AppLog
import `in`.dragonbra.javasteam.networking.steam3.Connection
import `in`.dragonbra.javasteam.networking.steam3.NetMsgEventArgs
import `in`.dragonbra.javasteam.networking.steam3.ProtocolTypes
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.client.plugins.websocket.pingInterval
import io.ktor.client.plugins.websocket.webSocketSession
import io.ktor.http.URLProtocol
import io.ktor.http.path
import io.ktor.websocket.Frame
import io.ktor.websocket.WebSocketSession
import io.ktor.websocket.close
import io.ktor.websocket.readBytes
import io.ktor.websocket.readReason
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.channels.consumeEach
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import java.net.InetAddress
import java.net.InetSocketAddress
import kotlin.time.Duration.Companion.seconds

internal class StableWebSocketConnection(
    private val onCloseReason: (String) -> Unit = {},
) : Connection() {
    companion object {
        private const val TAG = "SteamWS"
        private val PING_INTERVAL = 20.seconds
        private const val CLOSE_REASON_WAIT_MS = 250L
        private val UNSPECIFIED_ADDRESS: InetAddress = InetAddress.getByAddress(byteArrayOf(0, 0, 0, 0))
    }

    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val lifecycleLock = Any()
    private val disconnectNotifyLock = Any()
    private var lifecycleGeneration = 0L
    private var disconnecting = false
    private var disconnectedNotified = false

    @Volatile
    private var client: HttpClient? = null

    @Volatile
    private var session: WebSocketSession? = null

    @Volatile
    private var connectionJob: Job? = null

    @Volatile
    private var endpoint: InetSocketAddress? = null

    override fun connect(
        endPoint: InetSocketAddress,
        timeout: Int,
    ) {
        val generation =
            synchronized(lifecycleLock) {
                disconnecting = false
                ++lifecycleGeneration
            }
        synchronized(disconnectNotifyLock) {
            disconnectedNotified = false
        }

        val newJob =
            scope.launch(start = CoroutineStart.LAZY) {
                AppLog.d(TAG, "Connecting WebSocket to ${endPoint.hostString}:${endPoint.port}")
                endpoint = endPoint

                try {
                    val newClient =
                        HttpClient(CIO) {
                            install(WebSockets) {
                                pingInterval = PING_INTERVAL
                            }
                        }
                    if (!publishClient(generation, newClient)) {
                        newClient.close()
                        return@launch
                    }

                    val newSession =
                        withTimeout(timeout.toLong().coerceAtLeast(1_000L)) {
                            newClient.webSocketSession {
                                url {
                                    host = endPoint.hostString
                                    port = endPoint.port
                                    protocol = URLProtocol.WSS
                                    path("cmsocket/")
                                }
                            }
                        }

                    if (!publishConnectedSession(generation, newClient, newSession)) {
                        runCatching { newSession.close() }
                        newClient.close()
                        return@launch
                    }

                    var lastCloseFrameReason: String? = null
                    newSession.incoming.consumeEach { frame ->
                        if (!isCurrentGeneration(generation)) return@consumeEach
                        when (frame) {
                            is Frame.Binary -> {
                                val bytes = frame.readBytes()
                                if (bytes.isNotEmpty()) {
                                    onNetMsgReceived(NetMsgEventArgs(bytes, endPoint))
                                }
                            }

                            is Frame.Close -> {
                                val reason = runCatching { frame.readReason() }.getOrNull()
                                lastCloseFrameReason = formatCloseReason(reason?.code, reason?.message)
                                AppLog.i(TAG, "WebSocket received Close frame ($lastCloseFrameReason)")
                            }

                            else -> {
                                Unit
                            }
                        }
                    }

                    if (isCurrentGeneration(generation)) {
                        val sessionReason =
                            runCatching {
                                withTimeoutOrNull(CLOSE_REASON_WAIT_MS) { newSession.closeReason.await() }
                            }.getOrNull()
                        val reasonText =
                            lastCloseFrameReason
                                ?: sessionReason?.let { formatCloseReason(it.code, it.message) }
                                ?: "WebSocket closed by server"
                        AppLog.i(TAG, "WebSocket stream ended for ${endPoint.hostString}:${endPoint.port}: $reasonText")
                        onCloseReason(reasonText)
                        disconnectInternal(userInitiated = false)
                    }
                } catch (_: TimeoutCancellationException) {
                    val reasonText = "WebSocket connect timed out (${endPoint.hostString}:${endPoint.port})"
                    AppLog.w(TAG, reasonText)
                    if (isCurrentGeneration(generation)) {
                        onCloseReason(reasonText)
                        disconnectInternal(userInitiated = false)
                    }
                } catch (_: CancellationException) {
                    // Normal cancellation during disconnect
                } catch (e: Exception) {
                    val reasonText = "WebSocket error (${e::class.simpleName}: ${e.message ?: "unknown"})"
                    AppLog.w(TAG, "WebSocket error for ${endPoint.hostString}:${endPoint.port}", e)
                    if (isCurrentGeneration(generation)) {
                        onCloseReason(reasonText)
                        disconnectInternal(userInitiated = false)
                    }
                }
            }

        synchronized(lifecycleLock) {
            connectionJob = newJob
        }
        newJob.start()
    }

    override fun disconnect(userInitiated: Boolean) {
        disconnectInternal(userInitiated)
    }

    private fun disconnectInternal(userInitiated: Boolean) {
        val resources =
            synchronized(lifecycleLock) {
                if (disconnecting) {
                    null
                } else {
                    disconnecting = true
                    ++lifecycleGeneration
                    val snapshot = TransportResources(connectionJob, session, client)
                    connectionJob = null
                    session = null
                    client = null
                    snapshot
                }
            }

        resources?.job?.cancel()

        // Invoke onDisconnected synchronously before returning so JavaSteam's CMClient clears
        // `CMClient.connection = null` before `assert connection == null` in CMClient.connect().
        synchronized(disconnectNotifyLock) {
            if (!disconnectedNotified) {
                disconnectedNotified = true
                onDisconnected(userInitiated)
            }
        }

        if (resources != null && (resources.session != null || resources.client != null)) {
            scope.launch {
                runCatching { resources.session?.close() }
                runCatching { resources.client?.close() }
            }
        }
    }

    override fun send(data: ByteArray) {
        val activeSession = session ?: return
        scope.launch {
            try {
                activeSession.send(Frame.Binary(true, data))
            } catch (e: Exception) {
                AppLog.w(TAG, "WebSocket send failed", e)
                if (session === activeSession) {
                    onCloseReason("WebSocket send failed (${e::class.simpleName})")
                    disconnectInternal(userInitiated = false)
                }
            }
        }
    }

    override fun getLocalIP(): InetAddress = UNSPECIFIED_ADDRESS

    override fun getCurrentEndPoint(): InetSocketAddress? = endpoint

    override fun getProtocolTypes(): ProtocolTypes = ProtocolTypes.WEB_SOCKET

    private fun publishClient(
        generation: Long,
        newClient: HttpClient,
    ): Boolean =
        synchronized(lifecycleLock) {
            if (disconnecting || lifecycleGeneration != generation) {
                false
            } else {
                client = newClient
                true
            }
        }

    private fun publishConnectedSession(
        generation: Long,
        newClient: HttpClient,
        newSession: WebSocketSession,
    ): Boolean =
        synchronized(lifecycleLock) {
            if (disconnecting || lifecycleGeneration != generation || client !== newClient) {
                false
            } else {
                session = newSession
                onConnected()
                true
            }
        }

    private fun isCurrentGeneration(generation: Long): Boolean =
        synchronized(lifecycleLock) {
            !disconnecting && lifecycleGeneration == generation
        }

    private fun formatCloseReason(
        code: Short?,
        message: String?,
    ): String {
        val cleanMsg = message?.trim().orEmpty()
        return when {
            code != null && cleanMsg.isNotEmpty() -> "WebSocket closed ($code: $cleanMsg)"
            code != null -> "WebSocket closed (code $code)"
            cleanMsg.isNotEmpty() -> "WebSocket closed ($cleanMsg)"
            else -> "WebSocket closed"
        }
    }

    private data class TransportResources(
        val job: Job?,
        val session: WebSocketSession?,
        val client: HttpClient?,
    )
}
