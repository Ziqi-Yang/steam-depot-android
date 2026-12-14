package com.steamdepot.android.download

import com.steamdepot.android.logging.AppLog
import `in`.dragonbra.javasteam.enums.EResult
import `in`.dragonbra.javasteam.steam.cdn.Server
import `in`.dragonbra.javasteam.steam.handlers.steamcontent.SteamContent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

@Serializable
internal data class CdnProbeHostEntry(
    val hostKey: String,
    val bytesPerSec: Double,
    val ttfbMs: Long,
)

@Serializable
internal data class CdnProbeCachePayload(
    val serverSetKey: String,
    val createdAtMs: Long,
    val hosts: List<CdnProbeHostEntry>,
)

data class CdnServerScore(
    val server: Server,
    val hostKey: String,
    @Volatile var ewmaBytesPerSec: Double = 0.0,
    @Volatile var ttfbMs: Long = Long.MAX_VALUE,
    @Volatile var consecutiveErrors: Int = 0,
    @Volatile var cooldownUntilMs: Long = 0L,
    @Volatile var probed: Boolean = false,
)

/**
 * Throughput-ranked Steam CDN server pool inspired by GameNative's `cdn_probe.rs`.
 *
 * Fetches up to 40 eligible SteamCache/CDN servers, probes candidate hosts with lightweight
 * 256 KiB Range-GETs (cached 30 minutes per assigned server set), routes ~90% of chunk traffic
 * to the top 4 fastest healthy hosts, and places slow/failing hosts into automatic cooldown.
 */
class SteamCdnPool(
    private val httpClient: OkHttpClient,
    private val probeCacheFile: File? = null,
    private val authTokenProvider: (suspend (appId: Int, depotId: Int, host: String) -> String?)? = null,
) {
    companion object {
        private const val TAG = "SteamCdnPool"
        private const val PROBE_CACHE_TTL_MS = 30L * 60L * 1000L
        private const val PROBE_RANGE_BYTES = 262_144 // 256 KiB
        private const val PROBE_CONCURRENCY = 12
        private const val PROBE_PER_HOST_TIMEOUT_MS = 3_000L
        private const val PROBE_TOTAL_DEADLINE_MS = 4_500L
        private const val HOST_COOLDOWN_MS = 60_000L
        private const val MAX_CONSECUTIVE_ERRORS = 2
        private const val TOP_FAST_HOST_COUNT = 4

        private val json =
            Json {
                ignoreUnknownKeys = true
                encodeDefaults = true
            }

        fun hostKeyFor(server: Server): String = (server.vHost ?: server.host ?: "unknown").lowercase()

        fun buildCommandUrl(
            server: Server,
            command: String,
            query: String? = null,
            proxyServer: Server? = null,
        ): HttpUrl {
            val scheme = if (server.protocol == Server.ConnectionProtocol.HTTP) "http" else "https"
            var host = server.vHost ?: server.host ?: ""
            var port = server.port
            var path = command

            if (proxyServer != null && proxyServer.useAsProxy && proxyServer.proxyRequestPathTemplate != null) {
                val template =
                    proxyServer.proxyRequestPathTemplate!!
                        .replace("%host%", host)
                        .replace("%path%", "/$command")
                host = proxyServer.vHost ?: proxyServer.host ?: ""
                port = proxyServer.port
                path = template
            }

            val builder =
                HttpUrl
                    .Builder()
                    .scheme(scheme)
                    .host(host)
                    .port(
                        if (port > 0) {
                            port
                        } else if (scheme == "http") {
                            80
                        } else {
                            443
                        },
                    ).addPathSegments(path.trimStart('/'))

            if (!query.isNullOrBlank()) {
                for (param in query.split("&")) {
                    val kv = param.split("=", limit = 2)
                    if (kv.size == 2) {
                        builder.addQueryParameter(kv[0], kv[1])
                    } else if (kv.size == 1 && kv[0].isNotEmpty()) {
                        builder.addQueryParameter(kv[0], "")
                    }
                }
            }
            return builder.build()
        }

        fun clearProbeCache(cacheFile: File) {
            runCatching {
                if (cacheFile.exists()) cacheFile.delete()
            }
        }
    }

    @Volatile
    private var pool: List<CdnServerScore> = emptyList()

    @Volatile
    var proxyServer: Server? = null
        private set

    private val pickCounter = AtomicInteger(0)
    private val authTokens = ConcurrentHashMap<Pair<Int, String>, String>()
    private val probeClient: OkHttpClient by lazy {
        httpClient
            .newBuilder()
            .connectTimeout(PROBE_PER_HOST_TIMEOUT_MS, TimeUnit.MILLISECONDS)
            .readTimeout(PROBE_PER_HOST_TIMEOUT_MS, TimeUnit.MILLISECONDS)
            .build()
    }

    suspend fun loadFromSteam(
        steamContent: SteamContent,
        cellId: Int,
        appId: Int,
        maxServers: Int = 40,
    ) {
        val rpcScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        val rawServers =
            try {
                steamContent
                    .getServersForSteamPipe(
                        cellId = cellId,
                        maxNumServers = maxServers,
                        parentScope = rpcScope,
                    ).await()
            } finally {
                rpcScope.coroutineContext[kotlinx.coroutines.Job]?.cancel()
            }

        proxyServer = rawServers.firstOrNull { it.useAsProxy }
        val eligible =
            rawServers
                .filter { server ->
                    val hostOk = !(server.vHost ?: server.host).isNullOrBlank()
                    val appOk = server.allowedAppIds.isEmpty() || appId in server.allowedAppIds
                    hostOk && appOk && (server.type == "SteamCache" || server.type == "CDN")
                }.sortedBy { it.weightedLoad }
                .distinctBy { hostKeyFor(it) }

        if (eligible.isEmpty()) {
            throw IOException("Steam returned no eligible CDN servers for AppID $appId (cellId=$cellId)")
        }

        initializeServers(eligible)
        AppLog.i(TAG, "Loaded ${pool.size} Steam CDN servers (cellId=$cellId)")
    }

    internal fun initializeServers(servers: List<Server>) {
        val scored =
            servers.map { server ->
                CdnServerScore(
                    server = server,
                    hostKey = hostKeyFor(server),
                )
            }
        pool = scored
        applyCachedProbeResults()
    }

    fun isEmpty(): Boolean = pool.isEmpty()

    fun currentFastestHostName(): String =
        pool
            .filter { System.currentTimeMillis() >= it.cooldownUntilMs }
            .maxByOrNull { it.ewmaBytesPerSec }
            ?.hostKey
            ?: pool.firstOrNull()?.hostKey.orEmpty()

    /**
     * Probes up to 16 candidate servers concurrently using a 256 KiB Range-GET of an actual
     * depot chunk URL, ranking hosts by real measured throughput for this network.
     */
    suspend fun probeServersIfNeeded(
        appId: Int,
        depotId: Int,
        sampleChunkIdHex: String,
    ) {
        val snapshot = pool
        if (snapshot.size <= 1) return
        if (snapshot.count { it.probed && it.ewmaBytesPerSec > 0.0 } >= minOf(TOP_FAST_HOST_COUNT, snapshot.size)) {
            return
        }

        val candidates = snapshot.take(16)
        AppLog.i(TAG, "Probing ${candidates.size} Steam CDN hosts for fastest throughput...")
        val semaphore = Semaphore(PROBE_CONCURRENCY)

        withTimeoutOrNull(PROBE_TOTAL_DEADLINE_MS) {
            coroutineScope {
                candidates
                    .map { entry ->
                        async(Dispatchers.IO) {
                            semaphore.withPermit {
                                probeSingleHost(entry, appId, depotId, sampleChunkIdHex)
                            }
                        }
                    }.awaitAll()
            }
        }

        resortPoolByThroughput()
        persistProbeCache()

        val summary =
            pool
                .take(4)
                .joinToString(", ") {
                    val mbps = it.ewmaBytesPerSec / (1024.0 * 1024.0)
                    "${it.hostKey}=%.1fMB/s".format(mbps)
                }
        AppLog.i(TAG, "Top probed CDN hosts: $summary")
    }

    fun pickServer(excludeHostKeys: Set<String> = emptySet()): CdnServerScore {
        val snapshot = pool
        if (snapshot.isEmpty()) {
            throw IOException("No Steam CDN servers available")
        }
        val now = System.currentTimeMillis()
        val healthy =
            snapshot
                .filter { it.hostKey !in excludeHostKeys && now >= it.cooldownUntilMs }
                .ifEmpty { snapshot.filter { it.hostKey !in excludeHostKeys } }
                .ifEmpty { snapshot }

        val ranked = healthy.sortedByDescending { it.ewmaBytesPerSec }
        val step = pickCounter.getAndIncrement()
        // Route 90% of requests across top 4 fastest hosts, 10% across runner-ups for discovery
        val chosen =
            if (ranked.size <= TOP_FAST_HOST_COUNT || step % 10 != 9) {
                val topCount = minOf(TOP_FAST_HOST_COUNT, ranked.size)
                ranked[step % topCount]
            } else {
                val rest = ranked.drop(TOP_FAST_HOST_COUNT)
                rest[(step / 10) % rest.size]
            }
        return chosen
    }

    fun recordSuccess(
        hostKey: String,
        bytes: Int,
        elapsedMs: Long,
    ) {
        val entry = pool.firstOrNull { it.hostKey == hostKey } ?: return
        val instantBps = (bytes.toDouble() * 1000.0) / elapsedMs.coerceAtLeast(1L).toDouble()
        entry.consecutiveErrors = 0
        entry.cooldownUntilMs = 0L
        entry.probed = true
        entry.ewmaBytesPerSec =
            if (entry.ewmaBytesPerSec <= 0.0) {
                instantBps
            } else {
                entry.ewmaBytesPerSec * 0.72 + instantBps * 0.28
            }
    }

    fun recordFailure(
        hostKey: String,
        immediateCooldown: Boolean = false,
    ) {
        val entry = pool.firstOrNull { it.hostKey == hostKey } ?: return
        entry.consecutiveErrors += 1
        if (immediateCooldown || entry.consecutiveErrors >= MAX_CONSECUTIVE_ERRORS) {
            entry.cooldownUntilMs = System.currentTimeMillis() + HOST_COOLDOWN_MS
            entry.ewmaBytesPerSec *= 0.25
        }
    }

    fun getCachedAuthToken(
        depotId: Int,
        hostKey: String,
    ): String? = authTokens[depotId to hostKey]

    suspend fun refreshAuthToken(
        appId: Int,
        depotId: Int,
        server: Server,
    ): String? {
        val host = server.host ?: server.vHost ?: return null
        val hostKey = hostKeyFor(server)
        val provider = authTokenProvider ?: return null
        val token = runCatching { provider(appId, depotId, host) }.getOrNull()
        if (!token.isNullOrBlank()) {
            authTokens[depotId to hostKey] = token
        }
        return token
    }

    suspend fun fetchBytes(
        request: Request,
        client: OkHttpClient = httpClient,
    ): HttpBytesResponse =
        suspendCancellableCoroutine { cont ->
            val call = client.newCall(request)
            cont.invokeOnCancellation { call.cancel() }
            call.enqueue(
                object : Callback {
                    override fun onFailure(
                        call: Call,
                        e: IOException,
                    ) {
                        if (cont.isActive) {
                            cont.resumeWithException(e)
                        }
                    }

                    override fun onResponse(
                        call: Call,
                        response: Response,
                    ) {
                        response.use { resp ->
                            try {
                                val bytes = resp.body.bytes()
                                if (cont.isActive) {
                                    cont.resume(
                                        HttpBytesResponse(
                                            code = resp.code,
                                            message = resp.message,
                                            bytes = bytes,
                                        ),
                                    )
                                }
                            } catch (e: IOException) {
                                if (cont.isActive) {
                                    cont.resumeWithException(e)
                                }
                            }
                        }
                    }
                },
            )
        }

    private suspend fun probeSingleHost(
        entry: CdnServerScore,
        appId: Int,
        depotId: Int,
        sampleChunkIdHex: String,
    ) {
        val command = "depot/$depotId/chunk/$sampleChunkIdHex"
        var token = getCachedAuthToken(depotId, entry.hostKey)
        val startNs = System.nanoTime()
        try {
            var response =
                executeProbeRequest(entry.server, command, token)
            if (response.code == 403 && token == null) {
                token = refreshAuthToken(appId, depotId, entry.server)
                if (token != null) {
                    response = executeProbeRequest(entry.server, command, token)
                }
            }
            val elapsedMs = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(1L)
            if (response.code in 200..299 && response.bytes.isNotEmpty()) {
                val bps = (response.bytes.size.toDouble() * 1000.0) / elapsedMs.toDouble()
                entry.ewmaBytesPerSec = bps
                entry.ttfbMs = elapsedMs
                entry.probed = true
                entry.consecutiveErrors = 0
                entry.cooldownUntilMs = 0L
            } else {
                entry.cooldownUntilMs = System.currentTimeMillis() + HOST_COOLDOWN_MS
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            entry.cooldownUntilMs = System.currentTimeMillis() + HOST_COOLDOWN_MS
        }
    }

    private suspend fun executeProbeRequest(
        server: Server,
        command: String,
        token: String?,
    ): HttpBytesResponse {
        val url = buildCommandUrl(server, command, token, proxyServer)
        val req =
            Request
                .Builder()
                .url(url)
                .header("Range", "bytes=0-${PROBE_RANGE_BYTES - 1}")
                .get()
                .build()
        return fetchBytes(req, client = probeClient)
    }

    private fun resortPoolByThroughput() {
        pool =
            pool.sortedWith(
                compareByDescending<CdnServerScore> { it.ewmaBytesPerSec }
                    .thenBy { it.ttfbMs },
            )
    }

    private fun serverSetKey(): String =
        pool
            .map { it.hostKey }
            .sorted()
            .joinToString(",")
            .hashCode()
            .toString()

    private fun applyCachedProbeResults() {
        val file = probeCacheFile ?: return
        if (!file.exists()) return
        runCatching {
            val cached = json.decodeFromString<CdnProbeCachePayload>(file.readText())
            val ageMs = System.currentTimeMillis() - cached.createdAtMs
            if (ageMs > PROBE_CACHE_TTL_MS || cached.serverSetKey != serverSetKey()) {
                return
            }
            val byHost = cached.hosts.associateBy { it.hostKey }
            var applied = 0
            for (entry in pool) {
                val hit = byHost[entry.hostKey] ?: continue
                entry.ewmaBytesPerSec = hit.bytesPerSec
                entry.ttfbMs = hit.ttfbMs
                entry.probed = true
                applied += 1
            }
            if (applied > 0) {
                resortPoolByThroughput()
                AppLog.i(TAG, "Restored cached CDN speed rankings for $applied hosts")
            }
        }
    }

    private fun persistProbeCache() {
        val file = probeCacheFile ?: return
        val probedHosts =
            pool
                .filter { it.probed && it.ewmaBytesPerSec > 0.0 }
                .map {
                    CdnProbeHostEntry(
                        hostKey = it.hostKey,
                        bytesPerSec = it.ewmaBytesPerSec,
                        ttfbMs = it.ttfbMs,
                    )
                }
        if (probedHosts.isEmpty()) return
        runCatching {
            file.parentFile?.mkdirs()
            val payload =
                CdnProbeCachePayload(
                    serverSetKey = serverSetKey(),
                    createdAtMs = System.currentTimeMillis(),
                    hosts = probedHosts,
                )
            file.writeText(json.encodeToString(payload))
        }
    }
}

data class HttpBytesResponse(
    val code: Int,
    val message: String,
    val bytes: ByteArray,
)

suspend fun SteamContent.fetchCdnAuthTokenOrNull(
    appId: Int,
    depotId: Int,
    host: String,
): String? {
    val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    return try {
        val result = getCDNAuthToken(appId, depotId, host, scope).await()
        if (result.result == EResult.OK) result.token else null
    } finally {
        scope.coroutineContext[kotlinx.coroutines.Job]?.cancel()
    }
}
