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
}
