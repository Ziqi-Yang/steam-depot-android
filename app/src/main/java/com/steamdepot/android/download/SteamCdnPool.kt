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
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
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
import java.util.concurrent.atomic.AtomicBoolean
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
    val version: Int = SteamCdnPool.CACHE_VERSION,
    val serverSetKey: String,
    val createdAtMs: Long,
    val hosts: List<CdnProbeHostEntry>,
    val badHosts: Set<String> = emptySet(),
)

data class CdnServerScore(
    val server: Server,
    val hostKey: String,
    @Volatile var ewmaBytesPerSec: Double = 0.0,
    @Volatile var ttfbMs: Long = Long.MAX_VALUE,
    @Volatile var consecutiveErrors: Int = 0,
    @Volatile var consecutiveSlowChunks: Int = 0,
    @Volatile var cooldownUntilMs: Long = 0L,
    @Volatile var probed: Boolean = false,
) {
    val inFlight: AtomicInteger = AtomicInteger(0)
}

/**
 * Per-request permit lease returned by [SteamCdnPool.acquireServer] so live per-host concurrency
 * stays strictly bounded at [SteamCdnPool.PER_HOST_CAP].
 */
class CdnServerLease internal constructor(
    val entry: CdnServerScore,
) {
    private val released = AtomicBoolean(false)

    val hostKey: String
        get() = entry.hostKey

    val server: Server
        get() = entry.server

    fun release() {
        if (released.compareAndSet(false, true)) {
            entry.inFlight.decrementAndGet()
        }
    }
}

/**
 * Throughput-ranked Steam CDN server pool modeled on GameNative's `cdn_probe.rs` + `depot_writer.rs`
 * and Zomdroid's `CdnServers.widen()`:
 *
 * - Probes up to 24 assigned CDN hosts with 256 KiB Range-GETs (cached 30 min per assigned set,
 *   discarded on congestion or bad-host invalidation).
 * - Routes traffic ONLY to fast healthy hosts (`>= 25%` of top host speed, up to 6 hosts) — zero
 *   blind routing to slow/unprobed runner-up servers that causes head-of-line stalls.
 * - Enforces `PER_HOST_CAP = 8` concurrent requests per host with speed-proportional load balancing
 *   (`ewmaBytesPerSec / (inFlight + 1)`).
 * - Demotes slow/stalling hosts automatically and can widen once to neighbouring Steam cells if the
 *   assigned cell degrades.
 */
class SteamCdnPool(
    private val httpClient: OkHttpClient,
    private val probeCacheFile: File? = null,
    private val authTokenProvider: (suspend (appId: Int, depotId: Int, host: String) -> CdnAuthToken?)? = null,
) {
    companion object {
        private const val TAG = "SteamCdnPool"
        internal const val CACHE_VERSION = 2
        const val PER_HOST_CAP = 8
        const val PER_HOST_CAP_SMALL_POOL = 16
        const val CDN_USER_AGENT = "Valve/Steam HTTP Client 1.0"
        private const val PROBE_CACHE_TTL_MS = 30L * 60L * 1000L
        private const val PROBE_RANGE_BYTES = 262_144 // 256 KiB
        private const val PROBE_CANDIDATE_COUNT = 24
        private const val PROBE_CONCURRENCY = 16
        private const val PROBE_PER_HOST_TIMEOUT_MS = 2_500L
        private const val PROBE_TOTAL_DEADLINE_MS = 6_000L
        private const val PROBE_CONGESTED_FLOOR_BPS = 1024.0 * 1024.0 // 1 MiB/s
        private const val HOST_COOLDOWN_MS = 60_000L
        private const val AUTH_TOKEN_EXPIRY_SKEW_MS = 60_000L
        internal const val DEFAULT_AUTH_TOKEN_TTL_MS = 10L * 60L * 1000L
        private const val MIN_BANDWIDTH_SAMPLE_BYTES = 64 * 1024
        private const val SMALL_POOL_HOST_THRESHOLD = 4
        private const val SMALL_POOL_WIDEN_TOP_BPS = 3.0 * 1024.0 * 1024.0
        private const val MAX_CONSECUTIVE_ERRORS = 2
        private const val MAX_CONSECUTIVE_SLOW_CHUNKS = 2
        private const val SLOW_CHUNK_ELAPSED_MS = 5_000L
        private const val SLOW_CHUNK_MIN_BPS = 200.0 * 1024.0
        private const val SLOW_CHUNK_POOL_TOP_FLOOR_BPS = 2.0 * 1024.0 * 1024.0
        private const val MAX_FAST_TIER_HOSTS = 6
        private const val FAST_TIER_MIN_RATIO = 0.25
        private const val FAST_TIER_MIN_BPS = 512.0 * 1024.0
        private val OTHER_CELLS = intArrayOf(33, 32, 108, 52, 31, 1, 4, 5, 14, 15, 25, 38, 50, 63, 64, 66, 92, 116)
        private const val WIDEN_TARGET_NEW_HOSTS = 12
        private const val WIDEN_MAX_PER_CELL = 4

        fun applyCdnHeaders(builder: Request.Builder): Request.Builder =
            builder
                .header("User-Agent", CDN_USER_AGENT)
                .header("Accept-Encoding", "identity")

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
            var scheme = if (server.protocol == Server.ConnectionProtocol.HTTP) "http" else "https"
            var host = server.vHost ?: server.host ?: ""
            var port = server.port
            var path = command

            if (proxyServer != null && proxyServer.useAsProxy && proxyServer.proxyRequestPathTemplate != null) {
                val template =
                    proxyServer.proxyRequestPathTemplate!!
                        .replace("%host%", host)
                        .replace("%path%", "/$command")
                scheme = if (proxyServer.protocol == Server.ConnectionProtocol.HTTP) "http" else "https"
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

            // Steam GetCDNAuthToken returns a pre-formatted query string (often starting with '?');
            // strip any leading '?' and use encodedQuery to avoid turning '?' into '%3F' or double-encoding '%'.
            val cleanQuery = query?.trim()?.trimStart('?')
            if (!cleanQuery.isNullOrEmpty()) {
                builder.encodedQuery(cleanQuery)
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

    private var steamContentRef: SteamContent? = null
    private var loadedAppId: Int = 0
    private var loadedCellId: Int = 0
    private val widenMutex = Mutex()

    @Volatile
    private var widened: Boolean = false

    private val pickLock = Any()
    private val pickCounter = AtomicInteger(0)
    private val authTokens = ConcurrentHashMap<Pair<Int, String>, CdnAuthToken>()
    private val authTokenLocks = ConcurrentHashMap<Pair<Int, String>, Mutex>()
    private val badHostsMarked = ConcurrentHashMap.newKeySet<String>()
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
        steamContentRef = steamContent
        loadedAppId = appId
        loadedCellId = cellId
        widened = false

        val rawServers = fetchSteamPipeServers(steamContent, cellId, maxServers)
        proxyServer = rawServers.firstOrNull { it.useAsProxy }
        val eligible = filterEligibleServers(rawServers, appId)

        if (eligible.isEmpty()) {
            throw IOException("Steam returned no eligible CDN servers for AppID $appId (cellId=$cellId)")
        }

        initializeServers(eligible)
        val preview =
            pool
                .take(4)
                .joinToString(", ") { entry ->
                    val scheme = if (entry.server.protocol == Server.ConnectionProtocol.HTTP) "http" else "https"
                    "$scheme://${entry.hostKey}"
                }
        AppLog.i(TAG, "Loaded ${pool.size} Steam CDN servers (cellId=$cellId, sample=[$preview])")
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

    fun currentFastestHostName(): String {
        val now = System.currentTimeMillis()
        return pool
            .filter { now >= it.cooldownUntilMs }
            .maxByOrNull { it.ewmaBytesPerSec }
            ?.hostKey
            ?: pool.firstOrNull()?.hostKey.orEmpty()
    }

    /**
     * Probes up to 24 candidate servers concurrently using a 256 KiB Range-GET of an actual
     * depot chunk URL, ranking hosts by real measured throughput for this network.
     * Widens once to other Steam cells if fewer than 2 fast hosts respond.
     */
    suspend fun probeServersIfNeeded(
        appId: Int,
        depotId: Int,
        sampleChunkIdHex: String,
        allowSmallPoolBenchmark: Boolean = true,
    ) {
        val snapshot = pool
        if (snapshot.isEmpty()) return
        val fastCached =
            snapshot.count { it.probed && it.ewmaBytesPerSec >= FAST_TIER_MIN_BPS && System.currentTimeMillis() >= it.cooldownUntilMs }
        if (fastCached >= minOf(3, snapshot.size) && badHostsMarked.isEmpty() && snapshot.size > SMALL_POOL_HOST_THRESHOLD) {
            return
        }

        val candidates = snapshot.take(PROBE_CANDIDATE_COUNT)
        AppLog.i(TAG, "Probing ${candidates.size} Steam CDN hosts for fastest throughput...")
        probeHostBatch(candidates, appId, depotId, sampleChunkIdHex)

        // If the assigned cell yielded fewer than 2 fast hosts — OR returned a tiny pool (e.g.
        // Mainland China's 3-host HTTP pool) whose initial probe is below 3 MiB/s — widen once to
        // nearby East Asia / global cells and benchmark them too so whichever is truly fastest wins.
        val now = System.currentTimeMillis()
        val fastCount = pool.count { it.probed && it.ewmaBytesPerSec >= FAST_TIER_MIN_BPS && now >= it.cooldownUntilMs }
        val topBps = pool.filter { now >= it.cooldownUntilMs }.maxOfOrNull { it.ewmaBytesPerSec } ?: 0.0
        val shouldBenchmarkNearby =
            allowSmallPoolBenchmark && snapshot.size <= SMALL_POOL_HOST_THRESHOLD && topBps < SMALL_POOL_WIDEN_TOP_BPS
        if (fastCount < 2 || shouldBenchmarkNearby) {
            val added = widenFromOtherCells()
            if (added.isNotEmpty()) {
                probeHostBatch(added, appId, depotId, sampleChunkIdHex)
            }
        }

        resortPoolByThroughput()
        persistProbeCache()

        AppLog.i(TAG, "Top probed CDN hosts: ${formatHostStatsSummary(limit = 5)}")
    }

    fun formatHostStatsSummary(limit: Int = 4): String {
        val now = System.currentTimeMillis()
        return pool
            .sortedByDescending { if (now >= it.cooldownUntilMs) it.ewmaBytesPerSec else -1.0 }
            .take(limit)
            .joinToString(", ") { entry ->
                val mbps = entry.ewmaBytesPerSec / (1024.0 * 1024.0)
                val coolTag = if (now < entry.cooldownUntilMs) ",cd" else ""
                "${entry.hostKey}=%.1fMB/s(in=${entry.inFlight.get()}$coolTag)".format(mbps)
            }
    }

    /**
     * Widens the pool once using servers from other Steam cells when the assigned cell degrades.
     */
    suspend fun widenFromOtherCells(): List<CdnServerScore> =
        widenMutex.withLock {
            if (widened) return@withLock emptyList()
            widened = true
            val steamContent = steamContentRef ?: return@withLock emptyList()
            val known = pool.mapTo(HashSet()) { it.hostKey }
            val newlyAdded = mutableListOf<CdnServerScore>()

            for (cell in OTHER_CELLS) {
                if (cell == loadedCellId) continue
                val raw =
                    runCatching { fetchSteamPipeServers(steamContent, cell, 10) }
                        .getOrDefault(emptyList())
                val eligible = filterEligibleServers(raw, loadedAppId)
                var addedFromCell = 0
                for (server in eligible) {
                    val key = hostKeyFor(server)
                    if (known.add(key)) {
                        newlyAdded += CdnServerScore(server = server, hostKey = key)
                        addedFromCell += 1
                        if (addedFromCell >= WIDEN_MAX_PER_CELL || newlyAdded.size >= WIDEN_TARGET_NEW_HOSTS) break
                    }
                }
                if (newlyAdded.size >= WIDEN_TARGET_NEW_HOSTS) break
            }
            if (newlyAdded.isNotEmpty()) {
                pool = pool + newlyAdded
                AppLog.i(TAG, "Widened CDN pool by ${newlyAdded.size} host(s) from neighbouring Steam cells")
            }
            newlyAdded
        }

    /**
     * Acquires a concurrency-bounded server lease from the fast healthy tier.
     * Never sends traffic to slow/unprobed runner-up hosts while fast hosts are healthy.
     */
    fun acquireServer(excludeHostKeys: Set<String> = emptySet()): CdnServerLease {
        synchronized(pickLock) {
            val chosen = selectBestServerLocked(excludeHostKeys)
            chosen.inFlight.incrementAndGet()
            return CdnServerLease(chosen)
        }
    }

    /**
     * Stateless host selection helper (used for manifest fetches and tests).
     */
    fun pickServer(excludeHostKeys: Set<String> = emptySet()): CdnServerScore =
        synchronized(pickLock) {
            selectBestServerLocked(excludeHostKeys)
        }

    private fun selectBestServerLocked(excludeHostKeys: Set<String>): CdnServerScore {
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
        val topBps = ranked.first().ewmaBytesPerSec

        val fastTier =
            if (topBps > 0.0) {
                val threshold = maxOf(FAST_TIER_MIN_BPS, topBps * FAST_TIER_MIN_RATIO)
                val qualified = ranked.filter { it.ewmaBytesPerSec >= threshold }.take(MAX_FAST_TIER_HOSTS)
                qualified.ifEmpty { ranked.take(minOf(2, ranked.size)) }
            } else {
                ranked.take(minOf(MAX_FAST_TIER_HOSTS, ranked.size))
            }

        // Scale per-host concurrency cap up to 16 when operating on a tiny (<=4 host) HTTP/1.1
        // pool (such as Mainland China's 3-host pool) or when only 1-2 fast hosts remain.
        val perHostCap =
            if (snapshot.size <= SMALL_POOL_HOST_THRESHOLD || fastTier.size <= 2) {
                PER_HOST_CAP_SMALL_POOL
            } else {
                PER_HOST_CAP
            }

        val underCap = fastTier.filter { it.inFlight.get() < perHostCap }
        if (underCap.isNotEmpty()) {
            if (topBps > 0.0) {
                return underCap.maxBy { it.ewmaBytesPerSec / (it.inFlight.get() + 1).toDouble() }
            }
            val step = pickCounter.getAndIncrement()
            val minLoad = underCap.minOf { it.inFlight.get() }
            val leastLoaded = underCap.filter { it.inFlight.get() == minLoad }
            return leastLoaded[Math.floorMod(step, leastLoaded.size)]
        }

        // All fast-tier hosts are at perHostCap: check if another decent healthy host has spare room
        if (topBps > 0.0) {
            val overflow =
                ranked
                    .filter { it.inFlight.get() < perHostCap && it.ewmaBytesPerSec >= topBps * 0.15 }
                    .maxByOrNull { it.ewmaBytesPerSec / (it.inFlight.get() + 1).toDouble() }
            if (overflow != null) {
                return overflow
            }
        }

        // Otherwise pick the least loaded host in the fast tier
        return fastTier.minBy { it.inFlight.get() }
    }

    fun recordSuccess(
        hostKey: String,
        bytes: Int,
        elapsedMs: Long,
    ) {
        val entry = pool.firstOrNull { it.hostKey == hostKey } ?: return
        entry.consecutiveErrors = 0
        entry.cooldownUntilMs = 0L
        entry.probed = true

        // Chunks < 64 KiB are RTT-bound rather than bandwidth-bound; updating bandwidth EWMA on
        // 200-byte XML/script files artificially crushes host scores and evicts healthy China CDNs.
        if (bytes < MIN_BANDWIDTH_SAMPLE_BYTES && entry.ewmaBytesPerSec > 0.0) {
            return
        }

        val instantBps = (bytes.toDouble() * 1000.0) / elapsedMs.coerceAtLeast(1L).toDouble()
        val topPoolBps = pool.maxOfOrNull { it.ewmaBytesPerSec } ?: 0.0
        val isSlowChunk =
            bytes >= MIN_BANDWIDTH_SAMPLE_BYTES &&
                (
                    elapsedMs >= SLOW_CHUNK_ELAPSED_MS ||
                        (topPoolBps >= SLOW_CHUNK_POOL_TOP_FLOOR_BPS && instantBps < SLOW_CHUNK_MIN_BPS)
                )

        if (isSlowChunk) {
            entry.ewmaBytesPerSec =
                if (entry.ewmaBytesPerSec <= 0.0) {
                    instantBps
                } else {
                    entry.ewmaBytesPerSec * 0.40 + instantBps * 0.60
                }
            demoteSlowHost(entry)
        } else {
            entry.consecutiveSlowChunks = 0
            entry.ewmaBytesPerSec =
                if (entry.ewmaBytesPerSec <= 0.0) {
                    instantBps
                } else {
                    entry.ewmaBytesPerSec * 0.72 + instantBps * 0.28
                }
        }
    }

    /**
     * Called when a frontier hedged retry beats a straggling host so the slow edge is quickly
     * deprioritized and cooled down without waiting for an HTTP timeout.
     */
    fun recordSlowHost(hostKey: String) {
        val entry = pool.firstOrNull { it.hostKey == hostKey } ?: return
        entry.ewmaBytesPerSec *= 0.45
        demoteSlowHost(entry)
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
            markHostBadInCache(hostKey)
        }
    }

    fun getCachedAuthToken(
        depotId: Int,
        hostKey: String,
    ): String? {
        val entry = authTokens[depotId to hostKey] ?: return null
        if (System.currentTimeMillis() + AUTH_TOKEN_EXPIRY_SKEW_MS >= entry.expiresAtMs) {
            return null
        }
        return entry.token
    }

    suspend fun refreshAuthToken(
        appId: Int,
        depotId: Int,
        server: Server,
        forceRefresh: Boolean = false,
    ): String? {
        val host = server.host ?: server.vHost ?: return null
        val hostKey = hostKeyFor(server)
        val provider = authTokenProvider ?: return null
        val key = depotId to hostKey
        val previousToken = authTokens[key]?.token
        val lock = authTokenLocks.computeIfAbsent(key) { Mutex() }
        return lock.withLock {
            val current = authTokens[key]
            val now = System.currentTimeMillis()
            val currentValid = current != null && now + AUTH_TOKEN_EXPIRY_SKEW_MS < current.expiresAtMs
            if (currentValid && (!forceRefresh || current.token != previousToken)) {
                return@withLock current.token
            }
            if (forceRefresh) {
                authTokens.remove(key)
            }
            val fetched = runCatching { provider(appId, depotId, host) }.getOrNull()
            if (fetched != null && fetched.token.isNotBlank()) {
                authTokens[key] = fetched
                fetched.token
            } else {
                null
            }
        }
    }

    suspend fun fetchBytes(
        request: Request,
        client: OkHttpClient = httpClient,
        onCallCreated: ((Call) -> Unit)? = null,
    ): HttpBytesResponse =
        suspendCancellableCoroutine { cont ->
            val startNs = System.nanoTime()
            val call = client.newCall(request)
            onCallCreated?.invoke(call)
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
                                val headersNs = System.nanoTime()
                                val bytes = resp.body.bytes()
                                val doneNs = System.nanoTime()
                                val ttfbMs = ((headersNs - startNs) / 1_000_000L).coerceAtLeast(1L)
                                val bodyMs = ((doneNs - headersNs) / 1_000_000L).coerceAtLeast(1L)
                                if (cont.isActive) {
                                    cont.resume(
                                        HttpBytesResponse(
                                            code = resp.code,
                                            message = resp.message,
                                            bytes = bytes,
                                            ttfbMs = ttfbMs,
                                            bodyElapsedMs = bodyMs,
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

    private fun demoteSlowHost(entry: CdnServerScore) {
        entry.consecutiveSlowChunks += 1
        val now = System.currentTimeMillis()
        val otherHealthyExists = pool.any { it.hostKey != entry.hostKey && now >= it.cooldownUntilMs }
        if (otherHealthyExists && entry.consecutiveSlowChunks >= MAX_CONSECUTIVE_SLOW_CHUNKS) {
            entry.cooldownUntilMs = now + HOST_COOLDOWN_MS
            entry.consecutiveSlowChunks = 0
            markHostBadInCache(entry.hostKey)
            AppLog.w(TAG, "Cooling down slow CDN host ${entry.hostKey} for ${HOST_COOLDOWN_MS / 1000}s")
        }
    }

    private fun markHostBadInCache(hostKey: String) {
        if (badHostsMarked.add(hostKey)) {
            persistProbeCache()
        }
    }

    private suspend fun fetchSteamPipeServers(
        steamContent: SteamContent,
        cellId: Int,
        maxServers: Int,
    ): List<Server> {
        val rpcScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        return try {
            steamContent
                .getServersForSteamPipe(
                    cellId = cellId,
                    maxNumServers = maxServers,
                    parentScope = rpcScope,
                ).await()
        } finally {
            rpcScope.coroutineContext[kotlinx.coroutines.Job]?.cancel()
        }
    }

    internal fun filterEligibleServers(
        rawServers: List<Server>,
        appId: Int,
    ): List<Server> {
        val base =
            rawServers.filter { server ->
                val hostOk = !(server.vHost ?: server.host).isNullOrBlank()
                val appOk = server.allowedAppIds.isEmpty() || appId in server.allowedAppIds
                hostOk && appOk && (server.type == "SteamCache" || server.type == "CDN")
            }
        val preferred = base.filterNot { it.steamChinaOnly }.ifEmpty { base }
        return preferred
            .sortedBy { it.weightedLoad }
            .distinctBy { hostKeyFor(it) }
    }

    private suspend fun probeHostBatch(
        candidates: List<CdnServerScore>,
        appId: Int,
        depotId: Int,
        sampleChunkIdHex: String,
    ) {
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
    }

    private suspend fun probeSingleHost(
        entry: CdnServerScore,
        appId: Int,
        depotId: Int,
        sampleChunkIdHex: String,
    ) {
        val command = "depot/$depotId/chunk/$sampleChunkIdHex"
        var token = getCachedAuthToken(depotId, entry.hostKey)
        try {
            var response = executeProbeRequest(entry.server, command, token)
            if (response.code == 401 || response.code == 403) {
                val refreshed = refreshAuthToken(appId, depotId, entry.server, forceRefresh = token != null)
                if (!refreshed.isNullOrBlank() && refreshed != token) {
                    token = refreshed
                    response = executeProbeRequest(entry.server, command, token)
                }
            }
            if (response.code in 200..299 && response.bytes.isNotEmpty()) {
                // Measure body transfer bandwidth (excluding cold TLS handshake latency on VPN/mobile links)
                val effectiveMs = response.bodyElapsedMs.coerceAtLeast(5L)
                val bps = (response.bytes.size.toDouble() * 1000.0) / effectiveMs.toDouble()
                entry.ewmaBytesPerSec = bps
                entry.ttfbMs = response.ttfbMs
                entry.probed = true
                entry.consecutiveErrors = 0
                entry.consecutiveSlowChunks = 0
                entry.cooldownUntilMs = 0L
            } else {
                AppLog.d(TAG, "Probe failed for ${entry.hostKey}: HTTP ${response.code}")
                entry.cooldownUntilMs = System.currentTimeMillis() + HOST_COOLDOWN_MS
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLog.d(TAG, "Probe failed for ${entry.hostKey}: ${e::class.simpleName}: ${e.message}")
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
            applyCdnHeaders(
                Request
                    .Builder()
                    .url(url)
                    .header("Range", "bytes=0-${PROBE_RANGE_BYTES - 1}")
                    .get(),
            ).build()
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
            if (
                cached.version != CACHE_VERSION ||
                ageMs > PROBE_CACHE_TTL_MS ||
                cached.serverSetKey != serverSetKey() ||
                cached.badHosts.isNotEmpty()
            ) {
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
        val topBps = probedHosts.maxOfOrNull { it.bytesPerSec } ?: 0.0
        if (probedHosts.isEmpty() || (badHostsMarked.isEmpty() && topBps < PROBE_CONGESTED_FLOOR_BPS)) {
            return
        }
        runCatching {
            file.parentFile?.mkdirs()
            val payload =
                CdnProbeCachePayload(
                    version = CACHE_VERSION,
                    serverSetKey = serverSetKey(),
                    createdAtMs = System.currentTimeMillis(),
                    hosts = probedHosts,
                    badHosts = badHostsMarked.toSet(),
                )
            file.writeText(json.encodeToString(payload))
        }
    }
}

data class CdnAuthToken(
    val token: String,
    val expiresAtMs: Long,
)

data class HttpBytesResponse(
    val code: Int,
    val message: String,
    val bytes: ByteArray,
    val ttfbMs: Long = 1L,
    val bodyElapsedMs: Long = 1L,
)

suspend fun SteamContent.fetchCdnAuthTokenOrNull(
    appId: Int,
    depotId: Int,
    host: String,
): CdnAuthToken? {
    val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    return try {
        val result = getCDNAuthToken(appId, depotId, host, scope).await()
        if (result.result == EResult.OK && result.token.isNotBlank()) {
            val now = System.currentTimeMillis()
            val rawExpiry = result.expiration.time
            val expiresAtMs = if (rawExpiry > now) rawExpiry else now + SteamCdnPool.DEFAULT_AUTH_TOKEN_TTL_MS
            CdnAuthToken(token = result.token, expiresAtMs = expiresAtMs)
        } else {
            null
        }
    } finally {
        scope.coroutineContext[kotlinx.coroutines.Job]?.cancel()
    }
}
