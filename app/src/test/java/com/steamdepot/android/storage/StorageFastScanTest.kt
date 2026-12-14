package com.steamdepot.android.storage

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class StorageFastScanTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `scanNonEmptyDirNamesIn detects non-empty visible game folders and ignores empty or hidden ones`() {
        val gamesDir = File(tempFolder.root, "games").apply { mkdirs() }
        // Populated game directory
        val stardew = File(gamesDir, "Stardew_Valley").apply { mkdirs() }
        File(stardew, "StardewValley.exe").writeText("binary")

        // Populated app_<id> fallback directory
        val fallbackApp = File(gamesDir, "app_686060").apply { mkdirs() }
        File(fallbackApp, "data.pak").writeText("pak")

        // Empty directory -> should be ignored
        File(gamesDir, "EmptyGame").mkdirs()

        // Hidden-files-only directory -> should be ignored
        val hiddenOnly = File(gamesDir, "HiddenOnly").apply { mkdirs() }
        File(hiddenOnly, ".checkpoint").writeText("meta")

        // Hidden directory itself -> should be ignored
        val hiddenDir = File(gamesDir, ".staging").apply { mkdirs() }
        File(hiddenDir, "chunk.bin").writeText("data")

        val found = scanNonEmptyDirNamesIn(listOf(gamesDir, File(tempFolder.root, "missing_dir")))
        assertEquals(setOf("Stardew_Valley", "app_686060"), found)
        assertFalse("EmptyGame" in found)
        assertFalse("HiddenOnly" in found)
        assertFalse(".staging" in found)
    }

    @Test
    fun `theme and view mode storage keys round-trip cleanly with safe defaults`() {
        assertEquals(ThemeMode.SYSTEM, ThemeMode.fromStorageKey(null))
        assertEquals(ThemeMode.SYSTEM, ThemeMode.fromStorageKey("unknown"))
        assertEquals(ThemeMode.DARK, ThemeMode.fromStorageKey("dark"))
        assertEquals(ThemeMode.LIGHT, ThemeMode.fromStorageKey("light"))

        assertEquals(LibraryViewMode.GRID, LibraryViewMode.fromStorageKey(null))
        assertEquals(LibraryViewMode.LIST, LibraryViewMode.fromStorageKey("list"))
        assertEquals(LibraryViewMode.GRID, LibraryViewMode.fromStorageKey("grid"))

        val stats = StorageVolumeStats(freeBytes = 25L, totalBytes = 100L)
        assertEquals(75L, stats.usedBytes)
        assertEquals(0.75f, stats.usedFraction, 0.001f)
        assertTrue(StorageVolumeStats(freeBytes = 0L, totalBytes = 0L).usedFraction == 0f)
    }

    @Test
    fun `detailCoverExpanded defaults to true and platform-suffixed folders match local scan`() {
        assertTrue(StorageSettings().detailCoverExpanded)
        val dirs = setOf("Hollow_Knight_linux", "Project_Zomboid")
        assertTrue(isGameDownloadedInDirSet(367520, "Hollow Knight", dirs))
        assertTrue(isGameDownloadedInDirSet(108600, "Project Zomboid", dirs))
        assertFalse(isGameDownloadedInDirSet(686060, "Mewgenics", dirs))
    }
}
