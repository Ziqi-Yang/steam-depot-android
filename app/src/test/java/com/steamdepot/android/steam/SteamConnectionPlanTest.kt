package com.steamdepot.android.steam

import `in`.dragonbra.javasteam.networking.steam3.ProtocolTypes
import `in`.dragonbra.javasteam.steam.discovery.ServerRecord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SteamConnectionPlanTest {
    @Test
    fun prioritizesMultipleWebSocketsBeforeTcpFallback() {
        val ws1 = ServerRecord.createWebSocketServer("cm1-ord1.cm.steampowered.com:443")
        val ws2 = ServerRecord.createWebSocketServer("cm2-ord1.cm.steampowered.com:443")
        val tcp = ServerRecord.tryCreateSocketServer("162.254.197.40:27017")!!

        val candidates = buildSteamConnectionCandidates(listOf(tcp, ws1, ws2))
        assertTrue(candidates.size >= 3)
        assertEquals(ws1, candidates[0])
        assertEquals(ws2, candidates[1])
        assertTrue(candidates[0].protocolTypes.contains(ProtocolTypes.WEB_SOCKET))
        assertTrue(candidates[1].protocolTypes.contains(ProtocolTypes.WEB_SOCKET))
        assertTrue(candidates.last().protocolTypes.contains(ProtocolTypes.TCP))
    }

    @Test
    fun connectionPlanExhaustsRetriesCleanly() {
        val ws = ServerRecord.createWebSocketServer("cm1-ord1.cm.steampowered.com:443")
        val tcp = ServerRecord.tryCreateSocketServer("162.254.197.40:27017")!!

        val plan = SteamConnectionPlan()
        val first = plan.begin(listOf(ws, tcp))
        assertNotNull(first)
        assertTrue(first!!.protocolTypes.contains(ProtocolTypes.WEB_SOCKET))

        var count = 1
        while (plan.hasRetry()) {
            assertNotNull(plan.retry())
            count += 1
        }
        assertTrue(count >= 2)
        assertFalse(plan.hasRetry())
        assertNull(plan.retry())
    }

    @Test
    fun prioritizesPreferredAndDeprioritizesRecentlyFailedServers() {
        val ws1 = ServerRecord.createWebSocketServer("cm1-ord1.cm.steampowered.com:443")
        val ws2 = ServerRecord.createWebSocketServer("cm2-ord1.cm.steampowered.com:443")
        val ws3 = ServerRecord.createWebSocketServer("cm3-ord1.cm.steampowered.com:443")
        val tcpBad = ServerRecord.tryCreateSocketServer("162.254.197.40:27017")!!
        val tcpGood = ServerRecord.tryCreateSocketServer("162.254.197.41:27017")!!

        val candidates =
            buildSteamConnectionCandidates(
                servers = listOf(ws1, ws2, ws3, tcpBad, tcpGood),
                preferredWebSocket = ws3,
                recentlyFailed = setOf(ws1, tcpBad),
            )

        assertEquals(ws3, candidates[0])
        assertEquals(ws2, candidates[1])
        assertEquals(ws1, candidates[2])
        assertEquals(tcpGood, candidates.last())
    }
}
