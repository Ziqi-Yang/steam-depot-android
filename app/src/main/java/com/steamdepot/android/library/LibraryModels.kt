package com.steamdepot.android.library

import kotlinx.serialization.Serializable

@Serializable
data class BranchInfo(
    val name: String,
    val buildId: Long,
    val timeUpdatedEpochSec: Long,
    val passwordRequired: Boolean,
    val description: String = "",
)

@Serializable
data class DepotInfo(
    val depotId: Int,
    val name: String,
    val osList: List<String>,
    val osArch: String? = null,
    val language: String? = null,
    val maxSizeBytes: Long = 0L,
    val manifestsByBranch: Map<String, Long> = emptyMap(),
) {
    fun matchesOs(targetOs: String): Boolean {
        if (osList.isEmpty()) return true
        return osList.any { it.equals(targetOs, ignoreCase = true) }
    }

    fun manifestForBranch(branch: String): Long? = manifestsByBranch[branch] ?: manifestsByBranch["public"]
}

@Serializable
data class CloudSaveRootInfo(
    val root: String,
    val path: String,
    val pattern: String,
)

data class LibrarySyncProgress(
    val stage: String,
    val loaded: Int,
    val total: Int,
) {
    val fraction: Float?
        get() = if (total > 0) (loaded.toFloat() / total.toFloat()).coerceIn(0f, 1f) else null
}

@Serializable
data class GameSummary(
    val appId: Int,
    val name: String,
    val developer: String = "",
    val hasCloudSaves: Boolean = false,
    val isDownloaded: Boolean = false,
    val latestBuildId: Long = 0L,
    val lastPlayedEpochSec: Long = 0L,
    val playtimeMinutes: Int = 0,
) {
    val headerImageUrl: String
        get() = "https://shared.fastly.steamstatic.com/store_item_assets/steam/apps/$appId/header.jpg"

    val portraitCoverUrl: String
        get() = "https://shared.fastly.steamstatic.com/store_item_assets/steam/apps/$appId/library_600x900.jpg"

    val heroBannerUrl: String
        get() = "https://shared.fastly.steamstatic.com/store_item_assets/steam/apps/$appId/library_hero.jpg"
}

@Serializable
data class GameDetails(
    val appId: Int,
    val name: String,
    val type: String = "game",
    val developer: String = "",
    val publisher: String = "",
    val supportedOsList: List<String> = emptyList(),
    val branches: List<BranchInfo> = emptyList(),
    val depots: List<DepotInfo> = emptyList(),
    val cloudMaxBytes: Long = 0L,
    val cloudSaveRoots: List<CloudSaveRootInfo> = emptyList(),
) {
    companion object {
        val CANONICAL_PLATFORMS: List<String> = listOf("windows", "linux", "macos")
    }

    val headerImageUrl: String
        get() = "https://shared.fastly.steamstatic.com/store_item_assets/steam/apps/$appId/header.jpg"

    val portraitCoverUrl: String
        get() = "https://shared.fastly.steamstatic.com/store_item_assets/steam/apps/$appId/library_600x900.jpg"

    val heroBannerUrl: String
        get() = "https://shared.fastly.steamstatic.com/store_item_assets/steam/apps/$appId/library_hero.jpg"

    val hasCloudSaves: Boolean
        get() = cloudMaxBytes > 0L || cloudSaveRoots.isNotEmpty()

    val latestBuildId: Long
        get() = branches.firstOrNull { it.name == "public" }?.buildId ?: branches.firstOrNull()?.buildId ?: 0L

    /**
     * Canonical Steam desktop platforms actually supported by this game, derived from depot
     * OS constraints and `common/oslist`. Never exposes unsupported platforms when metadata is present.
     */
    val availablePlatforms: List<String>
        get() {
            val depotOses = depots.flatMap { it.osList }.map { it.lowercase() }.toSet()
            val commonOses = supportedOsList.map { it.lowercase() }.toSet()
            val combined = depotOses + commonOses
            val matched =
                CANONICAL_PLATFORMS.filter { os ->
                    os in combined && (depots.isEmpty() || depots.any { it.matchesOs(os) })
                }
            if (matched.isNotEmpty()) {
                return matched
            }
            // Depots exist with no explicit OS tags anywhere (typically older Windows-only or shared-only games)
            return if (depots.isNotEmpty()) listOf("windows") else emptyList()
        }

    fun toSummary(
        isDownloaded: Boolean = false,
        lastPlayedEpochSec: Long = 0L,
        playtimeMinutes: Int = 0,
    ): GameSummary =
        GameSummary(
            appId = appId,
            name = name,
            developer = developer,
            hasCloudSaves = hasCloudSaves,
            isDownloaded = isDownloaded,
            latestBuildId = latestBuildId,
            lastPlayedEpochSec = lastPlayedEpochSec,
            playtimeMinutes = playtimeMinutes,
        )
}
