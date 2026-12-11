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
    fun prioritizesTcpThenWebSocketFallback() {
        val ws = ServerRecord.createWebSocketServer("cm1-ord1.cm.steampowered.com:443")
        val tcp = ServerRecord.tryCreateSocketServer("162.254.197.40:27017")!!

        val candidates = buildSteamConnectionCandidates(listOf(ws, tcp))
        assertEquals(2, candidates.size)
        assertTrue(candidates[0].protocolTypes.contains(ProtocolTypes.TCP))
        assertTrue(candidates[1].protocolTypes.contains(ProtocolTypes.WEB_SOCKET))
    }

    @Test
    fun connectionPlanExhaustsRetriesCleanly() {
        val ws = ServerRecord.createWebSocketServer("cm1-ord1.cm.steampowered.com:443")
        val tcp = ServerRecord.tryCreateSocketServer("162.254.197.40:27017")!!

        val plan = SteamConnectionPlan()
        val first = plan.begin(listOf(ws, tcp))
        assertNotNull(first)
        assertTrue(plan.hasRetry())

        val second = plan.retry()
        assertNotNull(second)
        assertFalse(plan.hasRetry())
        assertNull(plan.retry())
    }
}
