package com.steamdepot.android.steam

import `in`.dragonbra.javasteam.networking.steam3.ProtocolTypes
import `in`.dragonbra.javasteam.steam.discovery.ServerRecord
import `in`.dragonbra.javasteam.steam.discovery.SmartCMServerList
import java.util.ArrayDeque

internal fun buildSteamConnectionCandidates(
    servers: List<ServerRecord>,
    defaultTcp: ServerRecord? = ServerRecord.tryCreateSocketServer(SmartCMServerList.defaultServerNetFilter),
    defaultWebSocket: ServerRecord = ServerRecord.createWebSocketServer(SmartCMServerList.defaultServerWebSocket),
): List<ServerRecord> {
    val uniqueServers = servers.distinct()
    val preferredTcp =
        uniqueServers.firstOrNull { it.protocolTypes.contains(ProtocolTypes.TCP) }
            ?: defaultTcp
    val preferredWebSocket =
        uniqueServers.firstOrNull { it != preferredTcp && it.protocolTypes.contains(ProtocolTypes.WEB_SOCKET) }
            ?: defaultWebSocket

    return buildList(2) {
        preferredTcp?.let(::add)
        add(preferredWebSocket)
    }.distinct()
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
