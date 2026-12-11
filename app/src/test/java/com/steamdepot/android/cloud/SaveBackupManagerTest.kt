package com.steamdepot.android.cloud

import com.steamdepot.android.storage.LocalSaveFile
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SaveBackupManagerTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun createsRestoresAndPrunesZipSnapshots() {
        val backupDir = tempFolder.newFolder("backups")
        val manager = SaveBackupManager()
        val payload = "campaign-save-v1".toByteArray()
        val localFiles =
            mapOf(
                "saves/campaign01.sav" to
                    LocalSaveFile(
                        relativePath = "saves/campaign01.sav",
                        sizeBytes = payload.size.toLong(),
                        lastModifiedMs = 1_700_000_000_000L,
                        sha1Hex = "1234",
                        bytesProvider = { payload },
                    ),
            )

        val snapshot =
            manager.createSnapshot(
                appId = 686060,
                backupDir = backupDir,
                localFiles = localFiles,
                reason = "pre_pull",
                retentionCount = 2,
            )
        assertNotNull(snapshot)

        val listed = manager.listSnapshots(686060, backupDir)
        assertEquals(1, listed.size)
        assertEquals(1, listed.first().fileCount)

        val restored = manager.readSnapshotEntries(listed.first().file)
        assertArrayEquals(payload, restored["saves/campaign01.sav"])

        // Create two older synthetic zips and ensure retention pruning keeps only 2 newest
        val old1 =
            backupDir.resolve("20250101_000001_old.zip").apply {
                writeBytes(listed.first().file.readBytes())
                setLastModified(1_000L)
            }
        val old2 =
            backupDir.resolve("20250101_000002_old.zip").apply {
                writeBytes(listed.first().file.readBytes())
                setLastModified(2_000L)
            }
        manager.pruneOldSnapshots(backupDir, retentionCount = 2)
        val remaining = manager.listSnapshots(686060, backupDir)
        assertEquals(2, remaining.size)
        assertEquals(false, old1.exists())
        assertEquals(true, old2.exists())
    }
}
