package com.steamdepot.android.download

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class DownloadCoordinatorTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `pause, persist, resume with verify=true, and cancel with delete`() {
        val actions = mutableListOf<Pair<String, Boolean>>()
        val deletedDirs = mutableListOf<File>()
        val pausedFile = File(tempFolder.root, "paused_downloads.json")
        val gameDir = File(tempFolder.root, "Download/SteamDepot/games/Mewgenics").apply { mkdirs() }

        val coordinator =
            DownloadCoordinator(
                serviceLauncher = { action, delete -> actions += action to delete },
                pausedStorageFile = pausedFile,
                deleteDirectory = { dir -> deletedDirs += dir },
            )

        val request =
            AppDownloadRequest(
                appId = 686060,
                gameName = "Mewgenics",
                installDirectory = gameDir.absolutePath,
                os = "windows",
                branch = "public",
                verify = false,
            )

        val queued = coordinator.enqueue(request)
        assertEquals(1, coordinator.state.value.queued.size)
        assertEquals(DepotDownloadService.ACTION_PROCESS to false, actions.last())

        val active = coordinator.takeNextQueued()
        assertNotNull(active)
        assertEquals(queued.id, active!!.id)
        assertEquals(TransferStatus.PREPARING, active.status)
        assertTrue(
            coordinator.state.value.queued
                .isEmpty(),
        )

        coordinator.updateActive {
            it.copy(
                status = TransferStatus.DOWNLOADING,
                progressFraction = 0.45f,
                downloadedBytes = 450_000_000L,
                totalBytes = 1_000_000_000L,
                bytesPerSecond = 12_000_000L,
            )
        }

        coordinator.pauseActive()
        assertEquals(DepotDownloadService.ACTION_PAUSE_ACTIVE to false, actions.last())

        val paused = coordinator.pauseCurrentActive()
        assertNotNull(paused)
        assertNull(coordinator.state.value.active)
        assertEquals(1, coordinator.state.value.paused.size)
        assertEquals(TransferStatus.PAUSED, paused!!.status)
        assertEquals(0.45f, paused.progressFraction, 0.001f)
        assertEquals(0L, paused.bytesPerSecond)
        assertTrue(pausedFile.exists())

        // Fresh coordinator restores paused transfer from disk across app restarts
        val restoredCoordinator =
            DownloadCoordinator(
                serviceLauncher = { action, delete -> actions += action to delete },
                pausedStorageFile = pausedFile,
                deleteDirectory = { dir -> deletedDirs += dir },
            )
        assertEquals(1, restoredCoordinator.state.value.paused.size)
        assertEquals(
            686060,
            restoredCoordinator.state.value.paused
                .first()
                .request.appId,
        )

        val resumed = restoredCoordinator.resumePaused(paused.id)
        assertNotNull(resumed)
        assertTrue(resumed!!.request.verify)
        assertTrue(
            restoredCoordinator.state.value.paused
                .isEmpty(),
        )
        assertEquals(1, restoredCoordinator.state.value.queued.size)
        assertFalse(pausedFile.exists())
        assertEquals(DepotDownloadService.ACTION_PROCESS to false, actions.last())

        // Take next, pause again, then cancelPaused with deleteFiles = true
        restoredCoordinator.takeNextQueued()
        val pausedAgain = restoredCoordinator.pauseCurrentActive()!!
        restoredCoordinator.cancelPaused(pausedAgain.id, deleteFiles = true)
        assertTrue(
            restoredCoordinator.state.value.paused
                .isEmpty(),
        )
        assertEquals(
            TransferStatus.CANCELLED,
            restoredCoordinator.state.value.history
                .first()
                .status,
        )
        assertEquals(1, deletedDirs.size)
        assertEquals(gameDir.absolutePath, deletedDirs.first().absolutePath)
    }

    @Test
    fun `retryFailed re-enqueues with verify enabled`() {
        val actions = mutableListOf<Pair<String, Boolean>>()
        val coordinator =
            DownloadCoordinator(
                serviceLauncher = { action, delete -> actions += action to delete },
                pausedStorageFile = null,
            )

        coordinator.enqueue(
            AppDownloadRequest(
                appId = 2868840,
                gameName = "Slay the Spire 2",
                installDirectory = "/storage/emulated/0/Download/SteamDepot/games/STS2",
                verify = false,
            ),
        )
        coordinator.takeNextQueued()
        val failed = coordinator.finishActive(TransferStatus.FAILED, "Network reset")!!
        assertEquals(1, coordinator.state.value.history.size)

        val retried = coordinator.retryFailed(failed.id)
        assertNotNull(retried)
        assertTrue(retried!!.request.verify)
        assertTrue(
            coordinator.state.value.history
                .isEmpty(),
        )
        assertEquals(1, coordinator.state.value.queued.size)
    }
}
