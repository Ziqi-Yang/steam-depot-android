package com.steamdepot.android.steam

import `in`.dragonbra.javasteam.networking.steam3.ProtocolTypes
import `in`.dragonbra.javasteam.steam.discovery.ServerRecord
import `in`.dragonbra.javasteam.steam.discovery.SmartCMServerList
import java.util.ArrayDeque

private const val MAX_WEBSOCKET_CANDIDATES = 5

internal fun buildSteamConnectionCandidates(
    servers: List<ServerRecord>,
    preferredWebSocket: ServerRecord? = null,
    preferredTcp: ServerRecord? = null,
    recentlyFailed: Set<ServerRecord> = emptySet(),
    defaultTcp: ServerRecord? = ServerRecord.tryCreateSocketServer(SmartCMServerList.defaultServerNetFilter),
    defaultWebSocket: ServerRecord = ServerRecord.createWebSocketServer(SmartCMServerList.defaultServerWebSocket),
): List<ServerRecord> {
    val uniqueServers = servers.distinct()
    val allWebSocket =
        uniqueServers.filter { it.protocolTypes.contains(ProtocolTypes.WEB_SOCKET) }
    val healthyWebSocket =
        buildList {
            if (preferredWebSocket != null &&
                preferredWebSocket.protocolTypes.contains(ProtocolTypes.WEB_SOCKET) &&
                preferredWebSocket !in recentlyFailed
            ) {
                add(preferredWebSocket)
            }
            for (server in allWebSocket) {
                if (server !in recentlyFailed && server !in this) {
                    add(server)
                }
            }
        }
    val failedWebSocket =
        buildList {
            if (preferredWebSocket != null &&
                preferredWebSocket.protocolTypes.contains(ProtocolTypes.WEB_SOCKET) &&
                preferredWebSocket in recentlyFailed
            ) {
                add(preferredWebSocket)
            }
            for (server in allWebSocket) {
                if (server in recentlyFailed && server !in this) {
                    add(server)
                }
            }
        }
    val webSocketServers = (healthyWebSocket + failedWebSocket).take(MAX_WEBSOCKET_CANDIDATES)

    val allTcp =
        uniqueServers.filter {
            !it.protocolTypes.contains(ProtocolTypes.WEB_SOCKET) && it.protocolTypes.contains(ProtocolTypes.TCP)
        }
    val fallbackTcp =
        preferredTcp?.takeIf { it !in recentlyFailed && it.protocolTypes.contains(ProtocolTypes.TCP) }
            ?: allTcp.firstOrNull { it !in recentlyFailed }
            ?: defaultTcp?.takeIf { it !in recentlyFailed }
            ?: preferredTcp?.takeIf { it.protocolTypes.contains(ProtocolTypes.TCP) }
            ?: allTcp.firstOrNull()
            ?: defaultTcp

    return buildList(MAX_WEBSOCKET_CANDIDATES + 2) {
        addAll(webSocketServers)
        if (defaultWebSocket !in this) {
            add(defaultWebSocket)
        }
        fallbackTcp?.let { tcp ->
            if (tcp !in this) add(tcp)
        }
    }
}

internal class SteamConnectionPlan {
    private val lock = Any()
    private val remaining = ArrayDeque<ServerRecord>()

    fun begin(
        servers: List<ServerRecord>,
        preferredWebSocket: ServerRecord? = null,
        preferredTcp: ServerRecord? = null,
        recentlyFailed: Set<ServerRecord> = emptySet(),
    ): ServerRecord? =
        synchronized(lock) {
            remaining.clear()
            remaining.addAll(
                buildSteamConnectionCandidates(
                    servers = servers,
                    preferredWebSocket = preferredWebSocket,
                    preferredTcp = preferredTcp,
                    recentlyFailed = recentlyFailed,
                ),
            )
            takeNextLocked()
        }

    fun retry(): ServerRecord? = synchronized(lock) { takeNextLocked() }

    fun hasRetry(): Boolean = synchronized(lock) { remaining.isNotEmpty() }

    fun clear() = synchronized(lock) { remaining.clear() }

    private fun takeNextLocked(): ServerRecord? = if (remaining.isEmpty()) null else remaining.removeFirst()
}
