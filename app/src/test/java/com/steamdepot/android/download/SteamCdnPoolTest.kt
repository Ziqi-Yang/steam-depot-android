package com.steamdepot.android.download

import `in`.dragonbra.javasteam.steam.cdn.Server
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class SteamCdnPoolTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun fakeServer(
        host: String,
        protocol: Server.ConnectionProtocol = Server.ConnectionProtocol.HTTPS,
        port: Int = 443,
    ): Server =
        Server().also { server ->
            val cls = Server::class.java
            cls.getDeclaredField("host").apply { isAccessible = true }.set(server, host)
            cls.getDeclaredField("vHost").apply { isAccessible = true }.set(server, host)
            cls.getDeclaredField("port").apply { isAccessible = true }.setInt(server, port)
            cls.getDeclaredField("protocol").apply { isAccessible = true }.set(server, protocol)
            cls.getDeclaredField("type").apply { isAccessible = true }.set(server, "SteamCache")
        }

    @Test
    fun `never routes to slow hosts, enforces PER_HOST_CAP, and cools down failing or slow hosts`() {
        val pool = SteamCdnPool(httpClient = OkHttpClient(), probeCacheFile = File(tempFolder.root, "cdn.json"))
        val servers =
            listOf(
                fakeServer("slow1.steamcontent.com"),
                fakeServer("fast1.steamcontent.com"),
                fakeServer("fast2.steamcontent.com"),
                fakeServer("med1.steamcontent.com"),
                fakeServer("slow2.steamcontent.com"),
                fakeServer("unprobed.steamcontent.com"),
            )
        pool.initializeServers(servers)

        pool.recordSuccess("slow1.steamcontent.com", bytes = 200_000, elapsedMs = 1000)
        pool.recordSuccess("fast1.steamcontent.com", bytes = 32_000_000, elapsedMs = 1000)
        pool.recordSuccess("fast2.steamcontent.com", bytes = 24_000_000, elapsedMs = 1000)
        pool.recordSuccess("med1.steamcontent.com", bytes = 10_000_000, elapsedMs = 1000)
        pool.recordSuccess("slow2.steamcontent.com", bytes = 150_000, elapsedMs = 1000)

        assertEquals("fast1.steamcontent.com", pool.currentFastestHostName())

        // Acquire 20 simultaneous leases: traffic spreads across fast tier with PER_HOST_CAP=8,
        // and NEVER touches slow1/slow2/unprobed!
        val leases = List(20) { pool.acquireServer() }
        val countsByHost = leases.groupingBy { it.hostKey }.eachCount()
        assertTrue("Slow host slow1 must never be picked", countsByHost["slow1.steamcontent.com"] == null)
        assertTrue("Slow host slow2 must never be picked", countsByHost["slow2.steamcontent.com"] == null)
        assertTrue("Unprobed host must never be picked", countsByHost["unprobed.steamcontent.com"] == null)
        assertTrue((countsByHost["fast1.steamcontent.com"] ?: 0) <= SteamCdnPool.PER_HOST_CAP)
        assertTrue((countsByHost["fast2.steamcontent.com"] ?: 0) <= SteamCdnPool.PER_HOST_CAP)
        leases.forEach { it.release() }

        // 2 consecutive slow-host strikes put fast1 into cooldown -> fast2 becomes top choice
        pool.recordSlowHost("fast1.steamcontent.com")
        pool.recordSlowHost("fast1.steamcontent.com")
        assertEquals("fast2.steamcontent.com", pool.currentFastestHostName())

        val pickedAfterSlow = List(20) { pool.pickServer().hostKey }
        assertTrue(pickedAfterSlow.none { it == "fast1.steamcontent.com" })
    }

    @Test
    fun `builds Steam CDN chunk URL with auth token query cleanly`() {
        val server = fakeServer("cache1-hkg1.steamcontent.com")
        val url =
            SteamCdnPool.buildCommandUrl(
                server = server,
                command = "depot/686061/chunk/abcd1234",
                query = "token=xyz&exp=999",
            )
        assertEquals("https://cache1-hkg1.steamcontent.com/depot/686061/chunk/abcd1234?token=xyz&exp=999", url.toString())
    }
}
