package com.steamdepot.android.library

enum class LibrarySortMode {
    RECENT,
    NAME,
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
                details.toSummary(
                    isDownloaded = downloaded,
                    lastPlayedEpochSec = prev?.lastPlayedEpochSec ?: 0L,
                    playtimeMinutes = prev?.playtimeMinutes ?: 0,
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

            LibrarySortMode.NAME -> {
                games.sortedBy { it.name.lowercase() }
            }
        }
}
