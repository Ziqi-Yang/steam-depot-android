package com.steamdepot.android.steam

import `in`.dragonbra.javasteam.networking.steam3.ProtocolTypes
import `in`.dragonbra.javasteam.steam.discovery.ServerRecord
import `in`.dragonbra.javasteam.steam.discovery.SmartCMServerList
import java.util.ArrayDeque

private const val MAX_WEBSOCKET_CANDIDATES = 5

internal fun buildSteamConnectionCandidates(
    servers: List<ServerRecord>,
    defaultTcp: ServerRecord? = ServerRecord.tryCreateSocketServer(SmartCMServerList.defaultServerNetFilter),
    defaultWebSocket: ServerRecord = ServerRecord.createWebSocketServer(SmartCMServerList.defaultServerWebSocket),
): List<ServerRecord> {
    val uniqueServers = servers.distinct()
    val webSocketServers =
        uniqueServers
            .filter { it.protocolTypes.contains(ProtocolTypes.WEB_SOCKET) }
            .take(MAX_WEBSOCKET_CANDIDATES)
    val fallbackTcp =
        uniqueServers.firstOrNull {
            !it.protocolTypes.contains(ProtocolTypes.WEB_SOCKET) && it.protocolTypes.contains(ProtocolTypes.TCP)
        } ?: defaultTcp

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

    fun begin(servers: List<ServerRecord>): ServerRecord? =
        synchronized(lock) {
            remaining.clear()
            remaining.addAll(buildSteamConnectionCandidates(servers))
            takeNextLocked()
        }

    fun retry(): ServerRecord? = synchronized(lock) { takeNextLocked() }

    fun hasRetry(): Boolean = synchronized(lock) { remaining.isNotEmpty() }

    fun clear() = synchronized(lock) { remaining.clear() }

    private fun takeNextLocked(): ServerRecord? = if (remaining.isEmpty()) null else remaining.removeFirst()
}
