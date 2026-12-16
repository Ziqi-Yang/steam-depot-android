package com.steamdepot.android.download

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

class FastDirectoryDeleterTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun createSyntheticGameDir(
        name: String,
        nestedDirs: Int,
        filesPerNestedDir: Int,
        flatFiles: Int,
    ): Pair<File, Int> {
        val gameDir = File(tempFolder.root, "SteamDepot/games/$name").apply { mkdirs() }
        val completedFiles = mutableSetOf<String>()

        for (d in 0 until nestedDirs) {
            val sub = File(gameDir, "media/lua/mod_${d / 5}/pack_$d").apply { mkdirs() }
            for (f in 0 until filesPerNestedDir) {
                val file = File(sub, "script_$f.lua")
                file.writeText("-- script $d/$f")
                completedFiles += file.relativeTo(gameDir).path.replace(File.separatorChar, '/')
            }
        }

        val flatDir = File(gameDir, "media/textures").apply { mkdirs() }
        for (i in 0 until flatFiles) {
            val file = File(flatDir, "tile_$i.png")
            file.writeBytes(byteArrayOf(1, 2, 3, 4))
            completedFiles += "media/textures/tile_$i.png"
        }

        val configDir = File(gameDir, OrderedDepotWriter.CONFIG_DIR_NAME).apply { mkdirs() }
        val checkpoint =
            DepotResumeCheckpoint(
                depotId = 108601,
                manifestId = 999999L,
                completedFiles = completedFiles,
                partialFileOffsets = emptyMap(),
            )
        File(configDir, "resume_108601_v1.json").writeText(Json.encodeToString(checkpoint))
        File(configDir, "108601_999999.manifest").writeBytes(byteArrayOf(0x01, 0x02))
        return gameDir to completedFiles.size
    }

    @Test
    fun `deletes 5000+ nested and flat files in parallel with monotonic progress and removes root`() {
        val (gameDir, expectedCount) =
            createSyntheticGameDir(
                name = "Project_Zomboid_Sim",
                nestedDirs = 40,
                filesPerNestedDir = 50,
                flatFiles = 3000,
            )
        assertEquals(5000, expectedCount)
        assertEquals(5000, FastDirectoryDeleter.estimateFileCountFromMetadata(gameDir))

        val progressEvents = mutableListOf<FastDeleteProgress>()
        val result =
            FastDirectoryDeleter.deleteGameDirectory(
                dir = gameDir,
                workerThreads = 8,
            ) { progress ->
                synchronized(progressEvents) {
                    progressEvents += progress
                }
            }

        assertTrue(result.completed)
        assertFalse(result.cancelled)
        assertFalse(result.directoryStillExists)
        assertFalse(gameDir.exists())
        assertEquals(5000, result.deletedFilesInRun)
        assertEquals(5000, result.totalDeletedFiles)
        assertTrue(progressEvents.isNotEmpty())
        assertEquals(5000, progressEvents.last().deletedFiles)
    }

    @Test
    fun `cancellation midway preserves DepotDownloader metadata and supports clean resumption`() {
        val (gameDir, expectedCount) =
            createSyntheticGameDir(
                name = "CancelResumeGame",
                nestedDirs = 10,
                filesPerNestedDir = 40,
                flatFiles = 400,
            )
        assertEquals(800, expectedCount)

        val cancelFlag = AtomicBoolean(false)
        val unlinkedSoFar = AtomicInteger(0)
        val baseOps = FastDirectoryDeleter.jvmNioFsOps
        val cancellingOps =
            object : FastDeleteFsOps by baseOps {
                override fun unlinkFileOrDetectDir(path: String): UnlinkOutcome {
                    val outcome = baseOps.unlinkFileOrDetectDir(path)
                    if (outcome == UnlinkOutcome.DELETED_FILE && unlinkedSoFar.incrementAndGet() >= 250) {
                        cancelFlag.set(true)
                    }
                    return outcome
                }
            }

        val firstRun =
            FastDirectoryDeleter.deleteGameDirectory(
                dir = gameDir,
                workerThreads = 4,
                fsOps = cancellingOps,
                isCancelled = { cancelFlag.get() },
            )

        assertFalse(firstRun.completed)
        assertTrue(firstRun.cancelled)
        assertTrue(firstRun.directoryStillExists)
        assertTrue(firstRun.deletedFilesInRun in 250 until expectedCount)

        // Stage 2 must NOT have run: .DepotDownloader checkpoint & manifest are still 100% intact!
        val configDir = File(gameDir, OrderedDepotWriter.CONFIG_DIR_NAME)
        assertTrue(File(configDir, "resume_108601_v1.json").isFile)
        assertTrue(File(configDir, "108601_999999.manifest").isFile)

        // Resuming deletion removes all remaining files, .DepotDownloader, and the root folder.
        val resumedRun =
            FastDirectoryDeleter.deleteGameDirectory(
                dir = gameDir,
                priorDeletedFiles = firstRun.totalDeletedFiles,
                priorTotalFiles = firstRun.totalFiles,
                workerThreads = 4,
            )

        assertTrue(resumedRun.completed)
        assertFalse(resumedRun.cancelled)
        assertFalse(resumedRun.directoryStillExists)
        assertFalse(gameDir.exists())
        assertEquals(expectedCount, resumedRun.totalDeletedFiles)
    }

    @Test
    fun `refuses protected directories and does not follow symlinks outside install dir`() {
        assertTrue(FastDirectoryDeleter.isProtectedDirectory(File("/")))
        assertTrue(FastDirectoryDeleter.isProtectedDirectory(File("/storage/emulated/0/Download/SteamDepot/games")))
        assertTrue(FastDirectoryDeleter.isProtectedDirectory(File("/storage/emulated/0/Download/SteamDepot")))
        assertTrue(FastDirectoryDeleter.isProtectedDirectory(File("/storage/emulated/0/Download")))

        val outsideDir = File(tempFolder.root, "ImportantSaves").apply { mkdirs() }
        val outsideFile = File(outsideDir, "precious.sav").apply { writeText("keep me") }

        val gameDir = File(tempFolder.root, "SteamDepot/games/SymlinkTest").apply { mkdirs() }
        File(gameDir, "game.bin").writeText("binary")
        val linkPath = File(gameDir, "escape_link").toPath()
        Files.createSymbolicLink(linkPath, outsideDir.toPath())

        val result = FastDirectoryDeleter.deleteGameDirectory(gameDir, workerThreads = 4)

        assertTrue(result.completed)
        assertFalse(gameDir.exists())
        assertTrue("Symlink target directory outside install dir must remain intact!", outsideFile.isFile)
        assertEquals("keep me", outsideFile.readText())
    }
}
