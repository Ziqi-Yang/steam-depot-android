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
import java.net.InetAddress
import java.net.InetSocketAddress
import kotlin.time.Duration.Companion.seconds

internal class StableWebSocketConnection : Connection() {
    companion object {
        private const val TAG = "SteamWS"
        private val PING_INTERVAL = 5.seconds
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
                                AppLog.d(TAG, "WebSocket received Close frame")
                            }

                            else -> {
                                Unit
                            }
                        }
                    }

                    if (isCurrentGeneration(generation)) {
                        disconnectInternal(userInitiated = false)
                    }
                } catch (_: TimeoutCancellationException) {
                    AppLog.w(TAG, "WebSocket connect timed out for ${endPoint.hostString}:${endPoint.port}")
                    if (isCurrentGeneration(generation)) {
                        disconnectInternal(userInitiated = false)
                    }
                } catch (_: CancellationException) {
                    // Normal cancellation during disconnect
                } catch (e: Exception) {
                    AppLog.w(TAG, "WebSocket error for ${endPoint.hostString}:${endPoint.port}", e)
                    if (isCurrentGeneration(generation)) {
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
                disconnectInternal(userInitiated = false)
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

    private data class TransportResources(
        val job: Job?,
        val session: WebSocketSession?,
        val client: HttpClient?,
    )
}
