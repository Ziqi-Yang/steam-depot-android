package com.steamdepot.android.cloud

import com.steamdepot.android.storage.LocalSaveFile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CloudDiffCalculatorTest {
    @Test
    fun classifiesSyncedCloudOnlyLocalOnlyAndModifiedFiles() {
        val cloudFiles =
            listOf(
                CloudFileEntry("saves/slot1.sav", "%WinAppDataRoaming%", 100L, "aaaa", 1_000L),
                CloudFileEntry("saves/slot2.sav", "%WinAppDataRoaming%", 200L, "bbbb", 2_000L),
                CloudFileEntry("saves/profile.dat", "%WinAppDataRoaming%", 50L, "cccc", 3_000L),
            )
        val localFiles =
            mapOf(
                "saves/slot1.sav" to LocalSaveFile("saves/slot1.sav", 100L, 1_000L, "AAAA") { byteArrayOf(1) },
                "saves/slot2.sav" to LocalSaveFile("saves/slot2.sav", 250L, 5_000L, "dddd") { byteArrayOf(2) },
                "saves/new.sav" to LocalSaveFile("saves/new.sav", 80L, 6_000L, "eeee") { byteArrayOf(3) },
            )

        val entries = CloudDiffCalculator.computeSyncEntries(cloudFiles, localFiles)
        val byPath = entries.associateBy { it.relativePath }

        assertEquals(SaveSyncState.SYNCED, byPath["saves/slot1.sav"]?.syncState)
        assertEquals(SaveSyncState.LOCAL_NEWER, byPath["saves/slot2.sav"]?.syncState)
        assertEquals(SaveSyncState.CLOUD_ONLY, byPath["saves/profile.dat"]?.syncState)
        assertEquals(SaveSyncState.LOCAL_ONLY, byPath["saves/new.sav"]?.syncState)

        val pushPlan = CloudDiffCalculator.buildPushPlan(entries)
        assertEquals(2, pushPlan.size)
        val slot2 = pushPlan.first { it.relativePath == "saves/slot2.sav" }
        assertTrue(slot2.isOverwrite)
        assertEquals("%WinAppDataRoaming%/saves/slot2.sav", slot2.fullCloudPath)

        val newFile = pushPlan.first { it.relativePath == "saves/new.sav" }
        assertFalse(newFile.isOverwrite)
        assertEquals("%WinAppDataRoaming%/saves/new.sav", newFile.fullCloudPath)
    }

    @Test
    fun buildPullPlanSkipsSyncedAndPreservesLocalNewerByDefault() {
        val cloudFiles =
            listOf(
                CloudFileEntry("synced.sav", "profile1/saves", 100L, "aaaa", 2_000L),
                CloudFileEntry("cloud_only.sav", "", 49L, "bbbb", 2_000L),
                CloudFileEntry("cloud_newer.sav", "profile1/saves", 200L, "cccc", 5_000L),
                CloudFileEntry("local_newer.sav", "profile1/saves", 150L, "dddd", 1_000L),
            )
        val localFiles =
            mapOf(
                "synced.sav" to LocalSaveFile("synced.sav", 100L, 2_000L, "AAAA") { byteArrayOf(1) },
                "cloud_newer.sav" to LocalSaveFile("cloud_newer.sav", 180L, 3_000L, "1111") { byteArrayOf(2) },
                "local_newer.sav" to LocalSaveFile("local_newer.sav", 160L, 9_000L, "2222") { byteArrayOf(3) },
                "local_only.sav" to LocalSaveFile("local_only.sav", 50L, 9_000L, "3333") { byteArrayOf(4) },
            )

        val entries = CloudDiffCalculator.computeSyncEntries(cloudFiles, localFiles)

        val defaultPull = CloudDiffCalculator.buildPullPlan(entries)
        assertEquals(listOf("cloud_newer.sav", "cloud_only.sav"), defaultPull.map { it.normalizedRelativePath })

        val forcePull = CloudDiffCalculator.buildPullPlan(entries, includeLocalNewer = true)
        assertEquals(
            listOf("cloud_newer.sav", "cloud_only.sav", "local_newer.sav"),
            forcePull.map { it.normalizedRelativePath },
        )
    }
}
