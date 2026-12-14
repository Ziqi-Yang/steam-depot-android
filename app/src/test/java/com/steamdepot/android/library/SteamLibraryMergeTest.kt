package com.steamdepot.android.library

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SteamLibraryMergeTest {
    @Test
    fun `merges owned games and incremental PICS batches without duplicates`() {
        val initialRpc =
            listOf(
                GameSummary(
                    appId = 686060,
                    name = "Mewgenics",
                    isDownloaded = true,
                    lastPlayedEpochSec = 1_750_000_000L,
                    playtimeMinutes = 320,
                ),
                GameSummary(
                    appId = 2868840,
                    name = "Slay the Spire 2",
                    isDownloaded = false,
                    lastPlayedEpochSec = 1_760_000_000L,
                    playtimeMinutes = 90,
                ),
            )

        val mergedRpc = SteamLibraryMerger.mergeOwnedGames(emptyList(), initialRpc)
        assertEquals(2, mergedRpc.size)

        val picsBatch =
            listOf(
                GameDetails(
                    appId = 686060,
                    name = "Mewgenics",
                    type = "game",
                    developer = "Edmund McMillen",
                    cloudMaxBytes = 104_857_600L,
                    branches = listOf(BranchInfo("public", buildId = 99123L, timeUpdatedEpochSec = 100L, passwordRequired = false)),
                ),
                GameDetails(
                    appId = 999999,
                    name = "Soundtrack DLC",
                    type = "dlc",
                ),
            )

        val afterBatch =
            SteamLibraryMerger.mergePicsBatch(mergedRpc, picsBatch) { appId, _ -> appId == 686060 }

        // DLC ignored, no duplicates
        assertEquals(2, afterBatch.size)
        val mew = afterBatch.first { it.appId == 686060 }
        assertEquals("Edmund McMillen", mew.developer)
        assertTrue(mew.hasCloudSaves)
        assertTrue(mew.isDownloaded)
        assertEquals(99123L, mew.latestBuildId)
        // Preserves playtime and lastPlayed from GetOwnedGames RPC
        assertEquals(1_750_000_000L, mew.lastPlayedEpochSec)
        assertEquals(320, mew.playtimeMinutes)

        val recentOrder = SteamLibraryMerger.sortGames(afterBatch, LibrarySortMode.RECENT)
        assertEquals(listOf(2868840, 686060), recentOrder.map { it.appId })

        val alphaOrder = SteamLibraryMerger.sortGames(afterBatch, LibrarySortMode.NAME)
        assertEquals(listOf(686060, 2868840), alphaOrder.map { it.appId })

        val playtimeOrder = SteamLibraryMerger.sortGames(afterBatch, LibrarySortMode.PLAYTIME)
        assertEquals(listOf(686060, 2868840), playtimeOrder.map { it.appId })

        val localFirstOrder = SteamLibraryMerger.sortGames(afterBatch, LibrarySortMode.LOCAL_FIRST)
        assertEquals(listOf(686060, 2868840), localFirstOrder.map { it.appId })

        assertTrue(mew.portraitCoverUrl.endsWith("/686060/library_600x900.jpg"))
        assertTrue(mew.heroBannerUrl.endsWith("/686060/library_hero.jpg"))
    }
}
