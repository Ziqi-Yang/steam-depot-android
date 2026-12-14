package com.steamdepot.android.storage

import com.steamdepot.android.cloud.SaveBackupManager
import com.steamdepot.android.util.Formatters
import com.steamdepot.android.util.Formatters.toHexString
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class LocalSaveDeletionTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `deletes nested local save file, prunes empty dirs, and blocks traversal`() {
        val savesRoot = File(tempFolder.root, "saves/686060").apply { mkdirs() }
        val outside = File(tempFolder.root, "secret.txt").apply { writeText("do not delete") }
        val nested =
            File(savesRoot, "slot1/deep/campaign.sav").apply {
                parentFile?.mkdirs()
                writeBytes("SQLite format 3\u0000data".toByteArray())
            }

        // Path traversal must be rejected
        assertFalse(deleteLocalFileInDirectory(savesRoot, "../../secret.txt"))
        assertTrue(outside.exists())

        // Deleting nested file prunes empty slot1/deep and slot1 while keeping savesRoot
        assertTrue(deleteLocalFileInDirectory(savesRoot, "slot1/deep/campaign.sav"))
        assertFalse(nested.exists())
        assertFalse(File(savesRoot, "slot1").exists())
        assertTrue(savesRoot.exists())
    }

    @Test
    fun `pre-delete zip backup snapshot preserves deleted local saves for restore`() {
        val savesRoot = File(tempFolder.root, "saves/686060").apply { mkdirs() }
        val backupDir = File(tempFolder.root, "backups/686060").apply { mkdirs() }
        val saveBytes = "SQLite format 3\u0000mewgenics-save".toByteArray()
        val target = File(savesRoot, "test00.sav").apply { writeBytes(saveBytes) }

        val localMap =
            mapOf(
                "test00.sav" to
                    LocalSaveFile(
                        relativePath = "test00.sav",
                        sizeBytes = saveBytes.size.toLong(),
                        lastModifiedMs = target.lastModified(),
                        sha1Hex = Formatters.sha1Bytes(saveBytes).toHexString(),
                        bytesProvider = { target.readBytes() },
                    ),
            )

        val backupManager = SaveBackupManager()
        val snap = backupManager.createSnapshot(686060, backupDir, localMap, reason = "pre_delete", retentionCount = 5)
        assertNotNull(snap)

        assertTrue(deleteLocalFileInDirectory(savesRoot, "test00.sav"))
        assertFalse(target.exists())

        val restored = backupManager.readSnapshotEntries(snap!!.file)
        assertEquals(setOf("test00.sav"), restored.keys)
        assertArrayEquals(saveBytes, restored["test00.sav"])
    }
}
