package com.steamdepot.android.library

import android.content.Context
import com.steamdepot.android.logging.AppLog
import com.steamdepot.android.steam.SteamClientManager
import com.steamdepot.android.storage.StorageManager
import `in`.dragonbra.javasteam.steam.handlers.steamapps.PICSProductInfo
import `in`.dragonbra.javasteam.steam.handlers.steamapps.PICSRequest
import `in`.dragonbra.javasteam.steam.handlers.steamapps.callback.PICSProductInfoCallback
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.future.await
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import java.io.File

class SteamLibraryRepository(
    private val context: Context,
    private val clientManager: SteamClientManager,
    private val storageManager: StorageManager,
) {
    companion object {
        private const val TAG = "SteamLibrary"
        private const val PICS_BATCH_SIZE = 40
        private const val PICS_TIMEOUT_MS = 20_000L
        private val json =
            Json {
                ignoreUnknownKeys = true
                prettyPrint = false
            }
    }

    private val cacheFile: File
        get() = File(context.cacheDir, "steam_library_cache_v1.json")

    private val _games = MutableStateFlow<List<GameSummary>>(emptyList())
    val games: StateFlow<List<GameSummary>> = _games.asStateFlow()

    private val _isRefreshing = MutableStateFlow(false)
    val isRefreshing: StateFlow<Boolean> = _isRefreshing.asStateFlow()

    private val detailsCache = LinkedHashMap<Int, GameDetails>()

    suspend fun loadCachedLibrary() =
        withContext(Dispatchers.IO) {
            if (!cacheFile.exists()) return@withContext
            runCatching {
                val decoded = json.decodeFromString<List<GameSummary>>(cacheFile.readText())
                val customRoot = storageManager.settings.first().customRootPath
                _games.value =
                    decoded.map { summary ->
                        summary.copy(
                            isDownloaded = storageManager.isGameDownloaded(summary.appId, summary.name, customRoot),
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
            _isRefreshing.value = true
            try {
                val licenses = clientManager.licenses.value
                val packageIds = licenses.map { it.packageID }.distinct()
                AppLog.i(TAG, "Refreshing library across ${packageIds.size} Steam packages")

                val ownedAppIds = LinkedHashSet<Int>()
                for (chunk in packageIds.chunked(PICS_BATCH_SIZE)) {
                    val pkgInfo = fetchProductInfo(apps = emptyList(), packages = chunk.map { PICSRequest(it) })
                    for ((_, pkg) in pkgInfo.packages) {
                        ownedAppIds.addAll(PicsMetadataParser.parsePackageAppIds(pkg.keyValues))
                    }
                }
                AppLog.i(TAG, "Resolved ${ownedAppIds.size} unique AppIDs from licenses")

                val customRoot = storageManager.settings.first().customRootPath
                val resolvedGames = mutableListOf<GameSummary>()

                for (chunk in ownedAppIds.toList().chunked(PICS_BATCH_SIZE)) {
                    val tokenMap =
                        runCatching {
                            clientManager.apps
                                .picsGetAccessTokens(chunk, emptyList())
                                .await()
                                .appTokens
                        }.getOrDefault(emptyMap())
                    val requests = chunk.map { id -> PICSRequest(id, tokenMap[id] ?: 0L) }
                    val appInfo = fetchProductInfo(apps = requests, packages = emptyList())
                    for ((appId, app) in appInfo.apps) {
                        val details = PicsMetadataParser.parseGameDetails(appId, app.keyValues)
                        if (details.type == "game" || details.type == "application") {
                            synchronized(detailsCache) {
                                detailsCache[appId] = details
                            }
                            resolvedGames +=
                                details.toSummary(
                                    isDownloaded = storageManager.isGameDownloaded(appId, details.name, customRoot),
                                )
                        }
                    }
                }

                val sorted = resolvedGames.sortedBy { it.name.lowercase() }
                _games.value = sorted
                runCatching { cacheFile.writeText(json.encodeToString(sorted)) }
                sorted
            } finally {
                _isRefreshing.value = false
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
                runCatching {
                    clientManager.apps
                        .picsGetAccessTokens(appId)
                        .await()
                        .appTokens[appId] ?: 0L
                }.getOrDefault(0L)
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
            parsed
        }

    suspend fun refreshLocalStatusBadges() =
        withContext(Dispatchers.IO) {
            val customRoot = storageManager.settings.first().customRootPath
            _games.value =
                _games.value.map { summary ->
                    summary.copy(
                        isDownloaded = storageManager.isGameDownloaded(summary.appId, summary.name, customRoot),
                    )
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
        val mergedApps = LinkedHashMap<Int, PICSProductInfo>()
        val mergedPackages = LinkedHashMap<Int, PICSProductInfo>()
        val done = CompletableDeferred<PicsBatchResult>()

        val targetJobId = clientManager.apps.picsGetProductInfo(apps, packages).jobID
        val subscription =
            clientManager.callbackManager.subscribe(PICSProductInfoCallback::class.java) { callback ->
                if (callback.jobID != targetJobId) return@subscribe
                mergedApps.putAll(callback.apps)
                mergedPackages.putAll(callback.packages)
                if (!callback.isResponsePending && !done.isCompleted) {
                    done.complete(PicsBatchResult(apps = mergedApps.toMap(), packages = mergedPackages.toMap()))
                }
            }

        return try {
            withTimeout(PICS_TIMEOUT_MS) { done.await() }
        } finally {
            subscription.close()
        }
    }
}
