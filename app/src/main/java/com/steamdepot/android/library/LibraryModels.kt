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

@Serializable
data class GameSummary(
    val appId: Int,
    val name: String,
    val developer: String = "",
    val hasCloudSaves: Boolean = false,
    val isDownloaded: Boolean = false,
    val latestBuildId: Long = 0L,
) {
    val headerImageUrl: String
        get() = "https://shared.fastly.steamstatic.com/store_item_assets/steam/apps/$appId/header.jpg"
}

@Serializable
data class GameDetails(
    val appId: Int,
    val name: String,
    val type: String = "game",
    val developer: String = "",
    val publisher: String = "",
    val branches: List<BranchInfo> = emptyList(),
    val depots: List<DepotInfo> = emptyList(),
    val cloudMaxBytes: Long = 0L,
    val cloudSaveRoots: List<CloudSaveRootInfo> = emptyList(),
) {
    val headerImageUrl: String
        get() = "https://shared.fastly.steamstatic.com/store_item_assets/steam/apps/$appId/header.jpg"

    val hasCloudSaves: Boolean
        get() = cloudMaxBytes > 0L || cloudSaveRoots.isNotEmpty()

    val latestBuildId: Long
        get() = branches.firstOrNull { it.name == "public" }?.buildId ?: branches.firstOrNull()?.buildId ?: 0L

    fun toSummary(isDownloaded: Boolean = false): GameSummary =
        GameSummary(
            appId = appId,
            name = name,
            developer = developer,
            hasCloudSaves = hasCloudSaves,
            isDownloaded = isDownloaded,
            latestBuildId = latestBuildId,
        )
}
