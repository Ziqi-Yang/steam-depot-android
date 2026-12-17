package com.steamdepot.android.library

import android.content.Context
import com.steamdepot.android.logging.AppLog
import com.steamdepot.android.steam.ConnectionState
import com.steamdepot.android.steam.SteamClientManager
import com.steamdepot.android.steam.shouldAbortOnCancellation
import com.steamdepot.android.storage.StorageManager
import `in`.dragonbra.javasteam.enums.EResult
import `in`.dragonbra.javasteam.protobufs.steamclient.SteammessagesPlayerSteamclient.CPlayer_GetOwnedGames_Request
import `in`.dragonbra.javasteam.steam.handlers.steamapps.PICSProductInfo
import `in`.dragonbra.javasteam.steam.handlers.steamapps.PICSRequest
import `in`.dragonbra.javasteam.steam.handlers.steamapps.callback.PICSProductInfoCallback
import `in`.dragonbra.javasteam.types.JobID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.future.await
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Request
import java.io.File
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap

data class LibrarySyncKey(
    val steamId: Long,
    val hasLicenses: Boolean,
)

internal fun shouldAutoSyncLibrary(
    steamId: Long,
    connectionState: ConnectionState,
    hasLicenses: Boolean,
    isGamesEmpty: Boolean,
    isRefreshing: Boolean,
    lastCleanSyncKey: LibrarySyncKey?,
): Boolean {
    if (steamId == 0L || connectionState != ConnectionState.LOGGED_IN) return false
    if (!isGamesEmpty || isRefreshing) return false
    return lastCleanSyncKey != LibrarySyncKey(steamId = steamId, hasLicenses = hasLicenses)
}

class SteamLibraryRepository(
    private val context: Context,
    private val clientManager: SteamClientManager,
    private val storageManager: StorageManager,
) {
    companion object {
        private const val TAG = "SteamLibrary"
        private const val PACKAGE_BATCH_SIZE = 60
        private const val APP_STREAM_BATCH_SIZE = 40
        private const val PICS_TIMEOUT_MS = 30_000L
        private const val RPC_TIMEOUT_MS = 45_000L
        private const val LICENSE_WAIT_TIMEOUT_MS = 10_000L
        private val json =
            Json {
                ignoreUnknownKeys = true
                prettyPrint = false
            }
    }

    private val cacheFile: File
        get() = File(context.cacheDir, "steam_library_cache_v1.json")

    private val detailsCacheDir: File
        get() = File(context.cacheDir, "game_details_v2")

    private val legacyDetailsCacheDir: File
        get() = File(context.cacheDir, "game_details_v1")

    private val repoScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val pendingArtworkIds = ConcurrentHashMap.newKeySet<Int>()
    private val attemptedArtworkIds = ConcurrentHashMap.newKeySet<Int>()

    @Volatile
    private var artworkResolveJob: Job? = null

    private val syncMutex = Mutex()

    private val _games = MutableStateFlow<List<GameSummary>>(emptyList())
    val games: StateFlow<List<GameSummary>> = _games.asStateFlow()

    private val _isRefreshing = MutableStateFlow(false)
    val isRefreshing: StateFlow<Boolean> = _isRefreshing.asStateFlow()

    private val _syncProgress = MutableStateFlow<LibrarySyncProgress?>(null)
    val syncProgress: StateFlow<LibrarySyncProgress?> = _syncProgress.asStateFlow()

    private val _syncError = MutableStateFlow<String?>(null)
    val syncError: StateFlow<String?> = _syncError.asStateFlow()

    private val _lastCleanSyncKey = MutableStateFlow<LibrarySyncKey?>(null)
    val lastCleanSyncKey: StateFlow<LibrarySyncKey?> = _lastCleanSyncKey.asStateFlow()

    private val detailsCache = LinkedHashMap<Int, GameDetails>()

    fun clearSyncState() {
        _syncError.value = null
        _lastCleanSyncKey.value = null
    }

    fun triggerRefreshOwnedGames() {
        if (!clientManager.isLoggedIn) return
        repoScope.launch {
            refreshOwnedGames()
        }
    }

    fun getCachedGameSummary(appId: Int): GameSummary? = _games.value.firstOrNull { it.appId == appId }

    fun getCachedGameDetailsInMemory(appId: Int): GameDetails? =
        synchronized(detailsCache) {
            detailsCache[appId]
        }

    suspend fun getCachedGameDetails(appId: Int): GameDetails? =
        withContext(Dispatchers.IO) {
            getCachedGameDetailsInMemory(appId)?.let { return@withContext it }
            val file = File(detailsCacheDir, "$appId.json")
            if (!file.isFile) return@withContext null
            runCatching {
                val parsed = json.decodeFromString<GameDetails>(file.readText())
                synchronized(detailsCache) {
                    detailsCache[appId] = parsed
                }
                parsed
            }.onFailure { error ->
                AppLog.w(TAG, "Failed to read cached GameDetails for AppID $appId", error)
            }.getOrNull()
        }

    fun clearMemoryDetailsCache() {
        synchronized(detailsCache) {
            detailsCache.clear()
        }
    }

    suspend fun loadCachedLibrary() =
        withContext(Dispatchers.IO) {
            if (legacyDetailsCacheDir.exists()) {
                runCatching { legacyDetailsCacheDir.deleteRecursively() }
            }
            if (!cacheFile.exists()) return@withContext
            runCatching {
                val decoded = json.decodeFromString<List<GameSummary>>(cacheFile.readText())
                // Emit cached list immediately so UI paints on frame 1 without waiting for storage I/O
                if (_games.value.isEmpty()) {
                    _games.value = decoded
                }
                val customRoot = storageManager.settings.first().customRootPath
                val downloadedDirNames = storageManager.scanDownloadedDirNames(customRoot)
                _games.value =
                    decoded.map { summary ->
                        summary.copy(
                            isDownloaded =
                                storageManager.isGameDownloadedInSnapshot(
                                    summary.appId,
                                    summary.name,
                                    downloadedDirNames,
                                ),
                        )
                    }
            }.onFailure { e ->
                AppLog.w(TAG, "Failed to read cached library", e)
            }
        }

    suspend fun refreshOwnedGames(): List<GameSummary> =
        withContext(Dispatchers.IO) {
            if (!clientManager.isLoggedIn) {
                return@withContext _games.value
            }
            if (!syncMutex.tryLock()) {
                AppLog.d(TAG, "Library refresh already in progress; skipping duplicate trigger")
                return@withContext _games.value
            }

            _isRefreshing.value = true
            _syncError.value = null
            try {
                val customRoot = storageManager.settings.first().customRootPath
                val downloadedDirNames = storageManager.scanDownloadedDirNames(customRoot)
                val isDownloadedCheck: (Int, String) -> Boolean = { appId, name ->
                    storageManager.isGameDownloadedInSnapshot(appId, name, downloadedDirNames)
                }

                // Phase A: Single-RPC Player.GetOwnedGames -> immediate library display
                val rpcAppIds = LinkedHashSet<Int>()
                var rpcSucceeded = false
                var rpcFailureReason: String? = null
                val steamId = clientManager.currentSteamId
                if (steamId != 0L) {
                    _syncProgress.value = LibrarySyncProgress(stage = "Fetching owned games", loaded = 0, total = 0)
                    when (val rpcResult = fetchOwnedGamesViaPlayerRpc(steamId, isDownloadedCheck)) {
                        is OwnedGamesRpcResult.Ok -> {
                            rpcSucceeded = true
                            val ownedFromRpc = rpcResult.games
                            if (ownedFromRpc.isNotEmpty()) {
                                AppLog.i(TAG, "Player.GetOwnedGames returned ${ownedFromRpc.size} games")
                                ownedFromRpc.forEach { rpcAppIds += it.appId }
                                val merged = SteamLibraryMerger.mergeOwnedGames(_games.value, ownedFromRpc)
                                _games.value = merged
                                persistCache(merged)
                            }
                        }

                        is OwnedGamesRpcResult.Failed -> {
                            rpcFailureReason = rpcResult.reason
                        }
                    }
                }

                // Phase B: Stream PICS metadata for GetOwnedGames first (prioritizing recently played games
                // so active titles get Cloud/developer badges within the first few seconds)
                val knownAppIds = LinkedHashSet<Int>(_games.value.map { it.appId })
                val primaryIds =
                    _games.value
                        .filter { it.appId in rpcAppIds }
                        .sortedWith(
                            compareByDescending<GameSummary> { it.lastPlayedEpochSec }
                                .thenByDescending { it.playtimeMinutes }
                                .thenBy { it.name.lowercase() },
                        ).map { it.appId }

                if (primaryIds.isNotEmpty()) {
                    streamPicsEnrichment(
                        appIds = primaryIds,
                        stageLabel = "Syncing metadata",
                        isDownloadedCheck = isDownloadedCheck,
                    )
                }

                // Phase C: Discover any additional owned/shared AppIDs from Steam licenses not returned by
                // GetOwnedGames (e.g. family-shared or free sub packages), streaming batches live as they arrive
                var licenses = clientManager.licenses.value
                if (licenses.isEmpty() && rpcAppIds.isEmpty() && clientManager.isLoggedIn) {
                    _syncProgress.value = LibrarySyncProgress(stage = "Waiting for Steam licenses", loaded = 0, total = 0)
                    withTimeoutOrNull(LICENSE_WAIT_TIMEOUT_MS) {
                        combine(clientManager.licenses, clientManager.connectionState) { list, conn ->
                            list.isNotEmpty() || conn != ConnectionState.LOGGED_IN
                        }.first { it }
                    }
                    licenses = clientManager.licenses.value
                }
                val packageTokens = LinkedHashMap<Int, Long>(licenses.size)
                for (license in licenses) {
                    val existing = packageTokens[license.packageID]
                    if (existing == null || existing == 0L) {
                        packageTokens[license.packageID] = license.accessToken
                    }
                }
                val packageRequests = packageTokens.map { (pkgId, token) -> PICSRequest(pkgId, token) }
                if (packageRequests.isNotEmpty()) {
                    val licenseAppIds = LinkedHashSet<Int>()
                    val pkgChunks = packageRequests.chunked(PACKAGE_BATCH_SIZE)
                    pkgChunks.forEachIndexed { idx, chunk ->
                        if (!clientManager.isLoggedIn) return@forEachIndexed
                        _syncProgress.value =
                            LibrarySyncProgress(
                                stage = "Scanning Steam packages",
                                loaded = idx * PACKAGE_BATCH_SIZE,
                                total = packageRequests.size,
                            )
                        try {
                            val pkgInfo = fetchProductInfo(apps = emptyList(), packages = chunk)
                            for ((_, pkg) in pkgInfo.packages) {
                                licenseAppIds.addAll(PicsMetadataParser.parsePackageAppIds(pkg.keyValues))
                            }
                        } catch (error: Exception) {
                            if (shouldAbortOnCancellation(error, kotlin.coroutines.coroutineContext.isActive)) {
                                throw error
                            }
                            AppLog.w(TAG, "Package batch $idx failed; continuing", error)
                        }
                    }

                    val remainingIds =
                        licenseAppIds.filterNot { id ->
                            id in rpcAppIds || (rpcAppIds.isNotEmpty() && id in knownAppIds)
                        }
                    if (remainingIds.isNotEmpty()) {
                        AppLog.i(TAG, "Streaming ${remainingIds.size} additional AppIDs from Steam licenses")
                        streamPicsEnrichment(
                            appIds = remainingIds,
                            stageLabel = "Loading remaining library",
                            isDownloadedCheck = isDownloadedCheck,
                        )
                    }
                }

                if (_games.value.isNotEmpty()) {
                    persistCache(_games.value)
                }

                when {
                    !clientManager.isLoggedIn -> {
                        if (_games.value.isEmpty()) {
                            _syncError.value =
                                clientManager.lastInternalError
                                    ?: clientManager.lastDisconnectReason
                                    ?: "Steam connection dropped while syncing your library."
                        }
                    }

                    _games.value.isEmpty() && rpcFailureReason != null -> {
                        _syncError.value = rpcFailureReason
                    }

                    else -> {
                        _syncError.value = null
                        if (steamId != 0L && (rpcSucceeded || _games.value.isNotEmpty() || licenses.isNotEmpty())) {
                            _lastCleanSyncKey.value =
                                LibrarySyncKey(steamId = steamId, hasLicenses = licenses.isNotEmpty())
                        }
                    }
                }
                _games.value
            } finally {
                _syncProgress.value = null
                _isRefreshing.value = false
                syncMutex.unlock()
            }
        }

    private suspend fun streamPicsEnrichment(
        appIds: List<Int>,
        stageLabel: String,
        isDownloadedCheck: (appId: Int, name: String) -> Boolean,
    ) {
        val total = appIds.size
        var processed = 0
        var chunksSinceSave = 0
        for (chunk in appIds.chunked(APP_STREAM_BATCH_SIZE)) {
            if (!clientManager.isLoggedIn) break
            _syncProgress.value = LibrarySyncProgress(stage = stageLabel, loaded = processed, total = total)
            val batchDetails =
                try {
                    fetchAppDetailsBatch(chunk)
                } catch (error: Exception) {
                    if (shouldAbortOnCancellation(error, kotlin.coroutines.coroutineContext.isActive)) {
                        throw error
                    }
                    AppLog.w(TAG, "PICS app batch failed (size=${chunk.size}); continuing", error)
                    emptyList()
                }

            if (batchDetails.isNotEmpty()) {
                synchronized(detailsCache) {
                    for (details in batchDetails) {
                        if (details.type == "game" || details.type == "application") {
                            detailsCache[details.appId] = details
                        }
                    }
                }
                persistDetailsBatch(batchDetails)
                val updated = SteamLibraryMerger.mergePicsBatch(_games.value, batchDetails, isDownloadedCheck)
                _games.value = updated
                chunksSinceSave += 1
                if (chunksSinceSave >= 5) {
                    persistCache(updated)
                    chunksSinceSave = 0
                }
            }
            processed += chunk.size
            _syncProgress.value =
                LibrarySyncProgress(
                    stage = stageLabel,
                    loaded = processed.coerceAtMost(total),
                    total = total,
                )
        }
    }

    suspend fun fetchGameDetails(
        appId: Int,
        forceRefresh: Boolean = false,
    ): GameDetails =
        withContext(Dispatchers.IO) {
            if (!forceRefresh) {
                synchronized(detailsCache) {
                    detailsCache[appId]?.let { return@withContext it }
                }
            }
            AppLog.i(TAG, "Fetching PICS product info for AppID $appId")
            val accessToken =
                try {
                    withTimeout(PICS_TIMEOUT_MS) {
                        clientManager.apps
                            .picsGetAccessTokens(appId)
                            .apply { timeout = PICS_TIMEOUT_MS }
                            .await()
                            .appTokens[appId] ?: 0L
                    }
                } catch (error: Exception) {
                    if (shouldAbortOnCancellation(error, kotlin.coroutines.coroutineContext.isActive)) {
                        throw error
                    }
                    0L
                }
            val callback =
                fetchProductInfo(
                    apps = listOf(PICSRequest(appId, accessToken)),
                    packages = emptyList(),
                )
            val app =
                callback.apps[appId]
                    ?: throw IllegalStateException("Steam returned no product metadata for AppID $appId.")
            val parsed = PicsMetadataParser.parseGameDetails(appId, app.keyValues)
            synchronized(detailsCache) {
                detailsCache[appId] = parsed
            }
            persistDetails(parsed)
            updateSummaryArtworkFromDetails(parsed)
            parsed
        }

    /**
     * Queues an AppID whose legacy unhashed cover URL returned 404 (modern 2025/2026 Steam titles
     * like Probably Stolen). Batches visible misses into a single PICS or StoreBrowse lookup.
     */
    fun requestMissingArtworkResolution(appId: Int) {
        if (appId <= 0 || !attemptedArtworkIds.add(appId)) return
        pendingArtworkIds.add(appId)
        synchronized(this) {
            if (artworkResolveJob?.isActive == true) return
            artworkResolveJob =
                repoScope.launch {
                    delay(250L)
                    flushPendingArtworkResolutions()
                }
        }
    }

    private suspend fun flushPendingArtworkResolutions() {
        while (pendingArtworkIds.isNotEmpty()) {
            val batch = pendingArtworkIds.take(40)
            batch.forEach { pendingArtworkIds.remove(it) }
            if (batch.isEmpty()) break

            val resolved = LinkedHashMap<Int, Triple<String, String, String>>()
            if (clientManager.isLoggedIn) {
                val picsBatch = runCatching { fetchAppDetailsBatch(batch) }.getOrDefault(emptyList())
                for (details in picsBatch) {
                    if (details.headerAssetPath.isNotBlank() ||
                        details.portraitAssetPath.isNotBlank() ||
                        details.heroAssetPath.isNotBlank()
                    ) {
                        resolved[details.appId] =
                            Triple(details.headerAssetPath, details.portraitAssetPath, details.heroAssetPath)
                    }
                    synchronized(detailsCache) { detailsCache[details.appId] = details }
                    persistDetails(details)
                }
            }

            val unresolved = batch.filterNot { it in resolved }
            if (unresolved.isNotEmpty()) {
                resolved.putAll(fetchArtworkAssetsViaStoreBrowse(unresolved))
            }

            if (resolved.isNotEmpty()) {
                var changed = false
                val updated =
                    _games.value.map { summary ->
                        val assets = resolved[summary.appId] ?: return@map summary
                        val nextHeader = assets.first.ifBlank { summary.headerAssetPath }
                        val nextPortrait = assets.second.ifBlank { summary.portraitAssetPath }
                        val nextHero = assets.third.ifBlank { summary.heroAssetPath }
                        if (nextHeader != summary.headerAssetPath ||
                            nextPortrait != summary.portraitAssetPath ||
                            nextHero != summary.heroAssetPath
                        ) {
                            changed = true
                            summary.copy(
                                headerAssetPath = nextHeader,
                                portraitAssetPath = nextPortrait,
                                heroAssetPath = nextHero,
                            )
                        } else {
                            summary
                        }
                    }
                if (changed) {
                    _games.value = updated
                    persistCache(updated)
                }
            }
        }
    }

    private fun fetchArtworkAssetsViaStoreBrowse(appIds: List<Int>): Map<Int, Triple<String, String, String>> =
        runCatching {
            val idsJson = appIds.joinToString(",") { """{"appid":$it}""" }
            val inputJson =
                """{"ids":[$idsJson],"context":{"language":"english","country_code":"US"},"data_request":{"include_assets":true}}"""
            val encoded = URLEncoder.encode(inputJson, "UTF-8")
            val url = "https://api.steampowered.com/IStoreBrowseService/GetItems/v1/?input_json=$encoded"
            val req =
                Request
                    .Builder()
                    .url(url)
                    .get()
                    .build()
            val body =
                clientManager.httpClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return emptyMap()
                    resp.body.string()
                }
            val root = json.parseToJsonElement(body).jsonObject
            val items = root["response"]?.jsonObject?.get("store_items")?.jsonArray ?: return emptyMap()
            val out = LinkedHashMap<Int, Triple<String, String, String>>()
            for (elem in items) {
                val item = elem.jsonObject
                val id = item["appid"]?.jsonPrimitive?.content?.toIntOrNull() ?: continue
                val assets = item["assets"]?.jsonObject ?: continue
                val header = assets["header"]?.jsonPrimitive?.content.orEmpty()
                val portrait =
                    assets["library_capsule"]
                        ?.jsonPrimitive
                        ?.content
                        .orEmpty()
                        .ifBlank { assets["library_capsule_2x"]?.jsonPrimitive?.content.orEmpty() }
                val hero =
                    assets["library_hero"]
                        ?.jsonPrimitive
                        ?.content
                        .orEmpty()
                        .ifBlank { assets["library_hero_2x"]?.jsonPrimitive?.content.orEmpty() }
                if (header.isNotBlank() || portrait.isNotBlank() || hero.isNotBlank()) {
                    out[id] = Triple(header, portrait, hero)
                }
            }
            AppLog.i(TAG, "Resolved hashed Steam artwork for ${out.size}/${appIds.size} apps via StoreBrowse")
            out
        }.onFailure { error ->
            AppLog.w(TAG, "StoreBrowse artwork fallback failed", error)
        }.getOrDefault(emptyMap())

    private fun updateSummaryArtworkFromDetails(details: GameDetails) {
        if (details.headerAssetPath.isBlank() &&
            details.portraitAssetPath.isBlank() &&
            details.heroAssetPath.isBlank()
        ) {
            return
        }
        var changed = false
        val updated =
            _games.value.map { summary ->
                if (summary.appId != details.appId) return@map summary
                val nextHeader = details.headerAssetPath.ifBlank { summary.headerAssetPath }
                val nextPortrait = details.portraitAssetPath.ifBlank { summary.portraitAssetPath }
                val nextHero = details.heroAssetPath.ifBlank { summary.heroAssetPath }
                if (nextHeader != summary.headerAssetPath ||
                    nextPortrait != summary.portraitAssetPath ||
                    nextHero != summary.heroAssetPath
                ) {
                    changed = true
                    summary.copy(
                        headerAssetPath = nextHeader,
                        portraitAssetPath = nextPortrait,
                        heroAssetPath = nextHero,
                    )
                } else {
                    summary
                }
            }
        if (changed) {
            _games.value = updated
            persistCache(updated)
        }
    }

    suspend fun refreshLocalStatusBadges() =
        withContext(Dispatchers.IO) {
            val customRoot = storageManager.settings.first().customRootPath
            val downloadedDirNames = storageManager.scanDownloadedDirNames(customRoot)
            _games.value =
                _games.value.map { summary ->
                    summary.copy(
                        isDownloaded =
                            storageManager.isGameDownloadedInSnapshot(
                                summary.appId,
                                summary.name,
                                downloadedDirNames,
                            ),
                    )
                }
        }

    private sealed class OwnedGamesRpcResult {
        data class Ok(
            val games: List<GameSummary>,
        ) : OwnedGamesRpcResult()

        data class Failed(
            val reason: String,
        ) : OwnedGamesRpcResult()
    }

    private suspend fun fetchOwnedGamesViaPlayerRpc(
        steamId: Long,
        isDownloadedLookup: (appId: Int, name: String) -> Boolean,
    ): OwnedGamesRpcResult {
        val fullResult =
            executeOwnedGamesRpc(
                steamId = steamId,
                includeAppInfo = true,
                isDownloadedLookup = isDownloadedLookup,
            )
        if (fullResult is OwnedGamesRpcResult.Ok || !clientManager.isLoggedIn) {
            return fullResult
        }
        AppLog.w(
            TAG,
            "Player.GetOwnedGames (full) failed (${(fullResult as OwnedGamesRpcResult.Failed).reason}); " +
                "retrying compact payload without appinfo",
        )
        _syncProgress.value = LibrarySyncProgress(stage = "Retrying compact library list", loaded = 0, total = 0)
        return executeOwnedGamesRpc(
            steamId = steamId,
            includeAppInfo = false,
            isDownloadedLookup = isDownloadedLookup,
        )
    }

    private suspend fun executeOwnedGamesRpc(
        steamId: Long,
        includeAppInfo: Boolean,
        isDownloadedLookup: (appId: Int, name: String) -> Boolean,
    ): OwnedGamesRpcResult =
        try {
            val request =
                CPlayer_GetOwnedGames_Request
                    .newBuilder()
                    .setSteamid(steamId)
                    .setIncludeAppinfo(includeAppInfo)
                    .setIncludePlayedFreeGames(true)
                    .setIncludeFreeSub(true)
                    .setSkipUnvettedApps(false)
                    .build()
            val rpcJob =
                clientManager.playerService
                    .getOwnedGames(request)
                    .apply { timeout = RPC_TIMEOUT_MS }
            val response =
                withTimeout(RPC_TIMEOUT_MS) {
                    rpcJob.toFuture().await()
                }
            if (response.result != EResult.OK) {
                val reason = "Steam returned ${response.result} for owned games."
                AppLog.w(TAG, "$reason (includeAppInfo=$includeAppInfo); will fall back to PICS")
                OwnedGamesRpcResult.Failed(reason)
            } else {
                val games =
                    response.body.gamesList.mapNotNull { game ->
                        val appId = game.appid
                        if (appId <= 0) return@mapNotNull null
                        val name = game.name?.takeIf { it.isNotBlank() } ?: "App $appId"
                        GameSummary(
                            appId = appId,
                            name = name,
                            isDownloaded = isDownloadedLookup(appId, name),
                            lastPlayedEpochSec = game.rtimeLastPlayed.toLong().coerceAtLeast(0L),
                            playtimeMinutes = game.playtimeForever.coerceAtLeast(0),
                        )
                    }
                OwnedGamesRpcResult.Ok(games)
            }
        } catch (error: Exception) {
            if (shouldAbortOnCancellation(error, kotlin.coroutines.coroutineContext.isActive)) {
                throw error
            }
            val reason =
                when (error) {
                    is TimeoutCancellationException -> {
                        "Fetching owned games timed out after ${RPC_TIMEOUT_MS / 1_000L}s."
                    }

                    is CancellationException -> {
                        clientManager.lastDisconnectReason
                            ?: "Steam connection interrupted while fetching owned games."
                    }

                    else -> {
                        "Owned games request failed (${error::class.simpleName}: ${error.message ?: "unknown"})."
                    }
                }
            AppLog.w(TAG, "Player.GetOwnedGames RPC failed (includeAppInfo=$includeAppInfo): $reason", error)
            OwnedGamesRpcResult.Failed(reason)
        }

    private suspend fun fetchAppDetailsBatch(appIds: List<Int>): List<GameDetails> {
        val tokenMap =
            try {
                withTimeout(PICS_TIMEOUT_MS) {
                    clientManager.apps
                        .picsGetAccessTokens(appIds, emptyList())
                        .apply { timeout = PICS_TIMEOUT_MS }
                        .await()
                        .appTokens
                }
            } catch (error: Exception) {
                if (shouldAbortOnCancellation(error, kotlin.coroutines.coroutineContext.isActive)) {
                    throw error
                }
                emptyMap()
            }
        val requests = appIds.map { id -> PICSRequest(id, tokenMap[id] ?: 0L) }
        val appInfo = fetchProductInfo(apps = requests, packages = emptyList())
        return appInfo.apps.map { (appId, app) ->
            PicsMetadataParser.parseGameDetails(appId, app.keyValues)
        }
    }

    private fun persistCache(games: List<GameSummary>) {
        runCatching { cacheFile.writeText(json.encodeToString(games)) }
    }

    private fun persistDetails(details: GameDetails) {
        if (details.type != "game" && details.type != "application") return
        runCatching {
            val dir = detailsCacheDir.apply { mkdirs() }
            File(dir, "${details.appId}.json").writeText(json.encodeToString(details))
        }
    }

    private fun persistDetailsBatch(batch: List<GameDetails>) {
        runCatching {
            val dir = detailsCacheDir.apply { mkdirs() }
            for (details in batch) {
                if (details.type == "game" || details.type == "application") {
                    File(dir, "${details.appId}.json").writeText(json.encodeToString(details))
                }
            }
        }
    }

    private data class PicsBatchResult(
        val apps: Map<Int, PICSProductInfo>,
        val packages: Map<Int, PICSProductInfo>,
    )

    private suspend fun fetchProductInfo(
        apps: List<PICSRequest>,
        packages: List<PICSRequest>,
    ): PicsBatchResult {
        val stateLock = Any()
        var targetJobId: JobID? = null
        val buffered = ArrayList<PICSProductInfoCallback>()
        val mergedApps = LinkedHashMap<Int, PICSProductInfo>()
        val mergedPackages = LinkedHashMap<Int, PICSProductInfo>()
        val done = CompletableDeferred<PicsBatchResult>()

        fun processCallbackLocked(callback: PICSProductInfoCallback) {
            if (callback.jobID != targetJobId) return
            mergedApps.putAll(callback.apps)
            mergedPackages.putAll(callback.packages)
            if (!callback.isResponsePending && !done.isCompleted) {
                done.complete(PicsBatchResult(apps = mergedApps.toMap(), packages = mergedPackages.toMap()))
            }
        }

        val subscription =
            clientManager.callbackManager.subscribe(PICSProductInfoCallback::class.java) { callback ->
                synchronized(stateLock) {
                    if (targetJobId == null) {
                        buffered.add(callback)
                    } else {
                        processCallbackLocked(callback)
                    }
                }
            }

        try {
            val requestJob =
                clientManager.apps
                    .picsGetProductInfo(apps, packages)
                    .apply { timeout = PICS_TIMEOUT_MS }
            synchronized(stateLock) {
                targetJobId = requestJob.jobID
                for (callback in buffered) {
                    processCallbackLocked(callback)
                }
                buffered.clear()
            }
            return withTimeout(PICS_TIMEOUT_MS) {
                coroutineScope {
                    val disconnectWatcher =
                        launch {
                            clientManager.connectionState.first { it != ConnectionState.LOGGED_IN }
                            done.cancel(CancellationException("Steam disconnected during PICS request"))
                        }
                    try {
                        done.await()
                    } finally {
                        disconnectWatcher.cancel()
                    }
                }
            }
        } finally {
            subscription.close()
        }
    }
}
