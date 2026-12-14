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
    fun `prefers fastest hosts and puts failing hosts into cooldown`() {
        val pool = SteamCdnPool(httpClient = OkHttpClient(), probeCacheFile = File(tempFolder.root, "cdn.json"))
        val servers =
            listOf(
                fakeServer("slow1.steamcontent.com"),
                fakeServer("fast1.steamcontent.com"),
                fakeServer("fast2.steamcontent.com"),
                fakeServer("med1.steamcontent.com"),
                fakeServer("slow2.steamcontent.com"),
            )
        pool.initializeServers(servers)

        pool.recordSuccess("slow1.steamcontent.com", bytes = 200_000, elapsedMs = 1000)
        pool.recordSuccess("fast1.steamcontent.com", bytes = 35_000_000, elapsedMs = 1000)
        pool.recordSuccess("fast2.steamcontent.com", bytes = 28_000_000, elapsedMs = 1000)
        pool.recordSuccess("med1.steamcontent.com", bytes = 8_000_000, elapsedMs = 1000)
        pool.recordSuccess("slow2.steamcontent.com", bytes = 150_000, elapsedMs = 1000)

        assertEquals("fast1.steamcontent.com", pool.currentFastestHostName())

        // 2 consecutive failures put fast1 into cooldown -> fast2 becomes top choice
        pool.recordFailure("fast1.steamcontent.com")
        pool.recordFailure("fast1.steamcontent.com")
        assertEquals("fast2.steamcontent.com", pool.currentFastestHostName())

        val picked = List(20) { pool.pickServer().hostKey }
        assertTrue(picked.none { it == "fast1.steamcontent.com" })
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
