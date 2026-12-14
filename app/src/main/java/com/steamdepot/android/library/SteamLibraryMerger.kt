package com.steamdepot.android.library

enum class LibrarySortMode(
    val label: String,
) {
    RECENT("Recently Played"),
    PLAYTIME("Most Played"),
    NAME("Alphabetical (A–Z)"),
    LOCAL_FIRST("Local First"),
}

object SteamLibraryMerger {
    fun mergeOwnedGames(
        existing: List<GameSummary>,
        ownedFromRpc: List<GameSummary>,
    ): List<GameSummary> {
        val byId = LinkedHashMap<Int, GameSummary>(existing.size + ownedFromRpc.size)
        for (item in existing) {
            byId[item.appId] = item
        }
        for (incoming in ownedFromRpc) {
            val prev = byId[incoming.appId]
            byId[incoming.appId] =
                if (prev == null) {
                    incoming
                } else {
                    prev.copy(
                        name = incoming.name.ifBlank { prev.name },
                        isDownloaded = incoming.isDownloaded || prev.isDownloaded,
                        lastPlayedEpochSec = maxOf(prev.lastPlayedEpochSec, incoming.lastPlayedEpochSec),
                        playtimeMinutes = maxOf(prev.playtimeMinutes, incoming.playtimeMinutes),
                        headerAssetPath = incoming.headerAssetPath.ifBlank { prev.headerAssetPath },
                        portraitAssetPath = incoming.portraitAssetPath.ifBlank { prev.portraitAssetPath },
                        heroAssetPath = incoming.heroAssetPath.ifBlank { prev.heroAssetPath },
                    )
                }
        }
        return sortGames(byId.values.toList(), LibrarySortMode.NAME)
    }

    fun mergePicsBatch(
        existing: List<GameSummary>,
        batchDetails: List<GameDetails>,
        isDownloadedLookup: (appId: Int, name: String) -> Boolean,
    ): List<GameSummary> {
        val byId = LinkedHashMap<Int, GameSummary>(existing.size + batchDetails.size)
        for (item in existing) {
            byId[item.appId] = item
        }
        for (details in batchDetails) {
            if (details.type != "game" && details.type != "application") continue
            val prev = byId[details.appId]
            val downloaded = isDownloadedLookup(details.appId, details.name)
            byId[details.appId] =
                details
                    .toSummary(
                        isDownloaded = downloaded,
                        lastPlayedEpochSec = prev?.lastPlayedEpochSec ?: 0L,
                        playtimeMinutes = prev?.playtimeMinutes ?: 0,
                    ).copy(
                        headerAssetPath = details.headerAssetPath.ifBlank { prev?.headerAssetPath.orEmpty() },
                        portraitAssetPath = details.portraitAssetPath.ifBlank { prev?.portraitAssetPath.orEmpty() },
                        heroAssetPath = details.heroAssetPath.ifBlank { prev?.heroAssetPath.orEmpty() },
                    )
        }
        return sortGames(byId.values.toList(), LibrarySortMode.NAME)
    }

    fun sortGames(
        games: List<GameSummary>,
        mode: LibrarySortMode,
    ): List<GameSummary> =
        when (mode) {
            LibrarySortMode.RECENT -> {
                games.sortedWith(
                    compareByDescending<GameSummary> { it.lastPlayedEpochSec }
                        .thenByDescending { it.playtimeMinutes }
                        .thenBy { it.name.lowercase() },
                )
            }

            LibrarySortMode.PLAYTIME -> {
                games.sortedWith(
                    compareByDescending<GameSummary> { it.playtimeMinutes }
                        .thenByDescending { it.lastPlayedEpochSec }
                        .thenBy { it.name.lowercase() },
                )
            }

            LibrarySortMode.NAME -> {
                games.sortedBy { it.name.lowercase() }
            }

            LibrarySortMode.LOCAL_FIRST -> {
                games.sortedWith(
                    compareByDescending<GameSummary> { it.isDownloaded }
                        .thenByDescending { it.lastPlayedEpochSec }
                        .thenBy { it.name.lowercase() },
                )
            }
        }
}
