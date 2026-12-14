package com.steamdepot.android.download

import `in`.dragonbra.javasteam.steam.cdn.Server
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

class SteamCdnPoolTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun fakeServer(
        host: String,
        protocol: Server.ConnectionProtocol = Server.ConnectionProtocol.HTTPS,
        port: Int = if (protocol == Server.ConnectionProtocol.HTTP) 80 else 443,
        type: String = "SteamCache",
        weightedLoad: Float = 50f,
        steamChinaOnly: Boolean = false,
        useAsProxy: Boolean = false,
        proxyTemplate: String? = null,
    ): Server =
        Server().also { server ->
            val cls = Server::class.java
            cls.getDeclaredField("host").apply { isAccessible = true }.set(server, host)
            cls.getDeclaredField("vHost").apply { isAccessible = true }.set(server, host)
            cls.getDeclaredField("port").apply { isAccessible = true }.setInt(server, port)
            cls.getDeclaredField("protocol").apply { isAccessible = true }.set(server, protocol)
            cls.getDeclaredField("type").apply { isAccessible = true }.set(server, type)
            cls.getDeclaredField("weightedLoad").apply { isAccessible = true }.setFloat(server, weightedLoad)
            cls.getDeclaredField("steamChinaOnly").apply { isAccessible = true }.setBoolean(server, steamChinaOnly)
            cls.getDeclaredField("useAsProxy").apply { isAccessible = true }.setBoolean(server, useAsProxy)
            cls.getDeclaredField("proxyRequestPathTemplate").apply { isAccessible = true }.set(server, proxyTemplate)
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

    @Test
    fun `builds Mainland China HTTP CDN URL stripping leading question mark and preserving encoded token`() {
        val server =
            fakeServer(
                host = "xz.pphimalayanrt.com",
                protocol = Server.ConnectionProtocol.HTTP,
                port = 80,
                type = "CDN",
            )
        val url =
            SteamCdnPool.buildCommandUrl(
                server = server,
                command = "depot/108603/manifest/7642676132386718371/5/987654321",
                query = "?auth_key=1734150000-0-0-abc%2Bdef%3D&extra=1",
            )
        assertEquals(
            "http://xz.pphimalayanrt.com/depot/108603/manifest/7642676132386718371/5/987654321?auth_key=1734150000-0-0-abc%2Bdef%3D&extra=1",
            url.toString(),
        )

        val emptyTokenUrl =
            SteamCdnPool.buildCommandUrl(
                server = server,
                command = "depot/108603/chunk/abcd",
                query = "?",
            )
        assertEquals("http://xz.pphimalayanrt.com/depot/108603/chunk/abcd", emptyTokenUrl.toString())
    }

    @Test
    fun `builds proxy URL adopting proxy server protocol`() {
        val target = fakeServer("xz.pphimalayanrt.com", protocol = Server.ConnectionProtocol.HTTP, port = 80, type = "CDN")
        val proxy =
            fakeServer(
                host = "proxy.steamcontent.com",
                protocol = Server.ConnectionProtocol.HTTPS,
                port = 443,
                useAsProxy = true,
                proxyTemplate = "/proxy/%host%%path%",
            )
        val url =
            SteamCdnPool.buildCommandUrl(
                server = target,
                command = "depot/108603/chunk/beef",
                query = "?auth_key=ok",
                proxyServer = proxy,
            )
        assertEquals("https://proxy.steamcontent.com/proxy/xz.pphimalayanrt.com/depot/108603/chunk/beef?auth_key=ok", url.toString())
    }

    @Test
    fun `deduplicates concurrent CDN auth token refreshes, evicts expiring tokens, and supports forceRefresh`() =
        runTest {
            val providerCalls = AtomicInteger(0)
            var nextExpiryMs = System.currentTimeMillis() + 300_000L
            val pool =
                SteamCdnPool(
                    httpClient = OkHttpClient(),
                    authTokenProvider = { _, _, _ ->
                        val callNum = providerCalls.incrementAndGet()
                        delay(20L)
                        CdnAuthToken(token = "?auth_key=tok_$callNum", expiresAtMs = nextExpiryMs)
                    },
                )
            val server = fakeServer("xz.pphimalayanrt.com", protocol = Server.ConnectionProtocol.HTTP, port = 80, type = "CDN")

            // 6 concurrent workers hitting 403 share a single GetCDNAuthToken RPC
            val concurrentResults =
                List(6) {
                    async { pool.refreshAuthToken(appId = 108600, depotId = 108603, server = server) }
                }.awaitAll()
            assertEquals(1, providerCalls.get())
            assertTrue(concurrentResults.all { it == "?auth_key=tok_1" })
            assertEquals("?auth_key=tok_1", pool.getCachedAuthToken(108603, "xz.pphimalayanrt.com"))

            // forceRefresh fetches a new token when CDN rejects a cached token
            val refreshed = pool.refreshAuthToken(appId = 108600, depotId = 108603, server = server, forceRefresh = true)
            assertEquals(2, providerCalls.get())
            assertEquals("?auth_key=tok_2", refreshed)

            // Expiring token (<60s remaining) is treated as uncached
            nextExpiryMs = System.currentTimeMillis() + 10_000L
            val shortLived = pool.refreshAuthToken(appId = 108600, depotId = 108603, server = server, forceRefresh = true)
            assertEquals("?auth_key=tok_3", shortLived)
            assertNull(pool.getCachedAuthToken(108603, "xz.pphimalayanrt.com"))
        }

    @Test
    fun `filterEligibleServers retains Mainland China global HTTP CDNs while skipping steamChinaOnly when global exists`() {
        val pool = SteamCdnPool(httpClient = OkHttpClient())
        val raw =
            listOf(
                fakeServer("cdn-ali.content.steamchina.com", Server.ConnectionProtocol.HTTP, 80, type = "CDN", steamChinaOnly = true),
                fakeServer("xz.pphimalayanrt.com", Server.ConnectionProtocol.HTTP, 80, type = "CDN", steamChinaOnly = false),
                fakeServer("st.dl.eccdnx.com", Server.ConnectionProtocol.HTTP, 80, type = "CDN", steamChinaOnly = false),
                fakeServer("dl.steam.clngaa.com", Server.ConnectionProtocol.HTTP, 80, type = "CDN", steamChinaOnly = false),
            )
        val filtered = pool.filterEligibleServers(raw, appId = 108600)
        assertEquals(
            listOf("xz.pphimalayanrt.com", "st.dl.eccdnx.com", "dl.steam.clngaa.com"),
            filtered.map { it.host },
        )
    }
}
