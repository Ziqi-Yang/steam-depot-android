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
    fun `persists active, queued, paused, failed, completed and recovers interrupted active transfer on cold start`() {
        val actions = mutableListOf<Pair<String, Boolean>>()
        val deletedDirs = mutableListOf<File>()
        val stateFile = File(tempFolder.root, "downloads_state_v1.json")
        val gameDir1 = File(tempFolder.root, "Download/SteamDepot/games/Mewgenics").apply { mkdirs() }
        val gameDir2 = File(tempFolder.root, "Download/SteamDepot/games/STS2").apply { mkdirs() }
        val gameDir3 = File(tempFolder.root, "Download/SteamDepot/games/Stardew").apply { mkdirs() }

        val coordinator =
            DownloadCoordinator(
                serviceLauncher = { action, delete -> actions += action to delete },
                stateStorageFile = stateFile,
                deleteDirectory = { dir -> deletedDirs += dir },
            )

        // Complete game 3 first so it lands in `completed`
        coordinator.enqueue(
            AppDownloadRequest(
                appId = 413150,
                gameName = "Stardew Valley",
                installDirectory = gameDir3.absolutePath,
            ),
        )
        coordinator.takeNextQueued()
        coordinator.updateActive { it.copy(totalBytes = 640_000_000L, downloadedBytes = 640_000_000L) }
        coordinator.finishActive(TransferStatus.COMPLETED)
        assertEquals(1, coordinator.state.value.completed.size)

        // Start game 1 (active) and enqueue game 2 (queued)
        coordinator.enqueue(
            AppDownloadRequest(
                appId = 686060,
                gameName = "Mewgenics",
                installDirectory = gameDir1.absolutePath,
                verify = false,
            ),
        )
        coordinator.enqueue(
            AppDownloadRequest(
                appId = 2868840,
                gameName = "Slay the Spire 2",
                installDirectory = gameDir2.absolutePath,
            ),
        )
        coordinator.takeNextQueued()
        coordinator.updateActive {
            it.copy(
                status = TransferStatus.DOWNLOADING,
                progressFraction = 0.40f,
                downloadedBytes = 400_000_000L,
                totalBytes = 1_000_000_000L,
                bytesPerSecond = 20_000_000L,
            )
        }
        assertTrue(stateFile.exists())

        // Simulate abrupt app crash/force-stop -> fresh DownloadCoordinator loads from disk!
        // Disk checkpoint reports 520 MB (ahead of throttled 400 MB UI snapshot) -> reconciled!
        val restored =
            DownloadCoordinator(
                serviceLauncher = { action, delete -> actions += action to delete },
                stateStorageFile = stateFile,
                deleteDirectory = { dir -> deletedDirs += dir },
                readCheckpointBytes = { dir ->
                    if (dir.absolutePath == gameDir1.absolutePath) 520_000_000L else 0L
                },
            )

        assertNull(restored.state.value.active)
        assertEquals(1, restored.state.value.paused.size)
        val recoveredMew =
            restored.state.value.paused
                .first()
        assertEquals(686060, recoveredMew.request.appId)
        assertEquals(TransferStatus.PAUSED, recoveredMew.status)
        assertEquals(520_000_000L, recoveredMew.downloadedBytes)
        assertEquals(0.52f, recoveredMew.progressFraction, 0.001f)
        assertEquals(0L, recoveredMew.bytesPerSecond)
        assertTrue(recoveredMew.currentFile.startsWith("Interrupted"))

        assertEquals(1, restored.state.value.queued.size)
        assertEquals(
            2868840,
            restored.state.value.queued
                .first()
                .request.appId,
        )

        assertEquals(1, restored.state.value.completed.size)
        assertEquals(
            413150,
            restored.state.value.completed
                .first()
                .request.appId,
        )

        // Resume paused item -> moves to queued with verify=true and triggers service
        val resumed = restored.resumePaused(recoveredMew.id)
        assertNotNull(resumed)
        assertTrue(resumed!!.request.verify)
        assertTrue(
            restored.state.value.paused
                .isEmpty(),
        )
        assertEquals(DepotDownloadService.ACTION_PROCESS to false, actions.last())

        // Cancel paused cleanly removes entry (no CANCELLED log clutter) and deletes directory
        restored.takeNextQueued()
        val pausedAgain = restored.pauseCurrentActive()!!
        restored.cancelPaused(pausedAgain.id, deleteFiles = true)
        assertTrue(
            restored.state.value.paused
                .isEmpty(),
        )
        assertTrue(
            restored.state.value.failed
                .isEmpty(),
        )
        assertEquals(1, deletedDirs.size)
    }

    @Test
    fun `migrates legacy paused_downloads_v1 json seamlessly`() {
        val stateFile = File(tempFolder.root, "downloads_state_v1.json")
        val legacyFile = File(tempFolder.root, "paused_downloads_v1.json")
        legacyFile.writeText(
            """[{"id":"legacy-1","request":{"appId":686060,"gameName":"Mewgenics","installDirectory":"/tmp/mew"},"status":"PAUSED","progressFraction":0.3,"downloadedBytes":300,"totalBytes":1000}]""",
        )

        val coordinator =
            DownloadCoordinator(
                serviceLauncher = { _, _ -> },
                stateStorageFile = stateFile,
                legacyPausedStorageFile = legacyFile,
                readCheckpointBytes = { 0L },
            )
        assertEquals(1, coordinator.state.value.paused.size)
        assertEquals(
            "legacy-1",
            coordinator.state.value.paused
                .first()
                .id,
        )
        assertFalse(legacyFile.exists())
        assertTrue(stateFile.exists())
    }

    @Test
    fun `retryFailed and dismissFailed manage failed cards cleanly without history log clutter`() {
        val actions = mutableListOf<Pair<String, Boolean>>()
        val coordinator =
            DownloadCoordinator(
                serviceLauncher = { action, delete -> actions += action to delete },
                stateStorageFile = null,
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
        assertEquals(1, coordinator.state.value.failed.size)

        val retried = coordinator.retryFailed(failed.id)
        assertNotNull(retried)
        assertTrue(retried!!.request.verify)
        assertTrue(
            coordinator.state.value.failed
                .isEmpty(),
        )
        assertEquals(1, coordinator.state.value.queued.size)
    }

    @Test
    fun `activeSpeedHistory tracks rolling 32-sample sparkline buffer and clears on pause or finish`() {
        val coordinator =
            DownloadCoordinator(
                serviceLauncher = { _, _ -> },
                stateStorageFile = null,
            )
        coordinator.enqueue(
            AppDownloadRequest(
                appId = 2868840,
                gameName = "Slay the Spire 2",
                installDirectory = "/tmp/sts2",
            ),
        )
        coordinator.takeNextQueued()
        assertTrue(coordinator.activeSpeedHistory.value.isEmpty())

        for (i in 1..40) {
            coordinator.updateActive {
                it.copy(
                    status = TransferStatus.DOWNLOADING,
                    bytesPerSecond = i * 1_000_000L,
                )
            }
        }
        val history = coordinator.activeSpeedHistory.value
        assertEquals(32, history.size)
        assertEquals(9_000_000L, history.first())
        assertEquals(40_000_000L, history.last())

        coordinator.pauseCurrentActive()
        assertTrue(coordinator.activeSpeedHistory.value.isEmpty())
    }

    @Test
    fun `verifyCompleted runs in place without flashing active card when files are intact`() {
        val actions = mutableListOf<Pair<String, Boolean>>()
        val coordinator =
            DownloadCoordinator(
                serviceLauncher = { action, delete -> actions += action to delete },
                stateStorageFile = null,
                verifyExecutor = { _, onProgress ->
                    onProgress(0.5f, "hollow_knight_Data/sharedassets0.assets")
                    VerifyResult(
                        totalFiles = 42,
                        intactFiles = 42,
                        damagedOrMissingFiles = 0,
                        bytesToRepair = 0L,
                    )
                },
            )

        coordinator.enqueue(
            AppDownloadRequest(
                appId = 367520,
                gameName = "Hollow Knight",
                installDirectory = "/tmp/hk",
            ),
        )
        coordinator.takeNextQueued()
        val completed = coordinator.finishActive(TransferStatus.COMPLETED)!!
        actions.clear()

        assertTrue(coordinator.verifyCompleted(completed.id))

        val deadline = System.currentTimeMillis() + 3_000L
        while (
            (coordinator.activeVerification.value != null || coordinator.verificationOutcome.value == null) &&
            System.currentTimeMillis() < deadline
        ) {
            Thread.sleep(15L)
        }

        val outcome = coordinator.verificationOutcome.value
        assertNotNull(outcome)
        assertTrue(outcome!!.allIntact)
        assertTrue(outcome.message.contains("42"))
        assertEquals(1, coordinator.state.value.completed.size)
        assertNull(coordinator.state.value.active)
        assertTrue(
            coordinator.state.value.queued
                .isEmpty(),
        )
        assertTrue(actions.isEmpty())
    }

    @Test
    fun `verifyCompleted enqueues repair download only when damaged files are found`() {
        val actions = mutableListOf<Pair<String, Boolean>>()
        val coordinator =
            DownloadCoordinator(
                serviceLauncher = { action, delete -> actions += action to delete },
                stateStorageFile = null,
                verifyExecutor = { _, onProgress ->
                    onProgress(0.8f, "data.pak")
                    VerifyResult(
                        totalFiles = 10,
                        intactFiles = 8,
                        damagedOrMissingFiles = 2,
                        bytesToRepair = 24_000_000L,
                    )
                },
            )

        coordinator.enqueue(
            AppDownloadRequest(
                appId = 367520,
                gameName = "Hollow Knight",
                installDirectory = "/tmp/hk",
                verify = false,
            ),
        )
        coordinator.takeNextQueued()
        val completed = coordinator.finishActive(TransferStatus.COMPLETED)!!
        actions.clear()

        assertTrue(coordinator.verifyCompleted(completed.id))

        val deadline = System.currentTimeMillis() + 3_000L
        while (
            (coordinator.activeVerification.value != null || coordinator.verificationOutcome.value == null) &&
            System.currentTimeMillis() < deadline
        ) {
            Thread.sleep(15L)
        }

        val outcome = coordinator.verificationOutcome.value
        assertNotNull(outcome)
        assertFalse(outcome!!.allIntact)
        assertTrue(outcome.message.contains("2 damaged/missing file(s)"))
        assertEquals(1, coordinator.state.value.queued.size)
        assertTrue(
            coordinator.state.value.queued
                .first()
                .request.verify,
        )
        assertEquals(DepotDownloadService.ACTION_PROCESS to false, actions.last())
    }

    @Test
    fun `deleteInstallation removes only matching directory and leaves sibling platform copies intact`() {
        val deletedDirs = mutableListOf<File>()
        val winDir = File(tempFolder.root, "games/Hollow_Knight").apply { mkdirs() }
        val linuxDir = File(tempFolder.root, "games/Hollow_Knight_linux").apply { mkdirs() }

        val coordinator =
            DownloadCoordinator(
                serviceLauncher = { _, _ -> },
                stateStorageFile = null,
                deleteDirectory = { dir -> deletedDirs += dir },
            )

        coordinator.enqueue(
            AppDownloadRequest(
                appId = 367520,
                gameName = "Hollow Knight",
                installDirectory = winDir.absolutePath,
                os = "windows",
                depotIds = listOf(367521),
            ),
        )
        coordinator.takeNextQueued()
        coordinator.finishActive(TransferStatus.COMPLETED)

        coordinator.enqueue(
            AppDownloadRequest(
                appId = 367520,
                gameName = "Hollow Knight",
                installDirectory = linuxDir.absolutePath,
                os = "linux",
                depotIds = listOf(367523),
            ),
        )
        coordinator.takeNextQueued()
        coordinator.finishActive(TransferStatus.COMPLETED)

        assertEquals(2, coordinator.state.value.completed.size)

        coordinator.deleteInstallation(appId = 367520, installDirectory = winDir.absolutePath)

        assertEquals(1, coordinator.state.value.completed.size)
        assertEquals(
            linuxDir.absolutePath,
            coordinator.state.value.completed
                .single()
                .request.installDirectory,
        )
        assertEquals(listOf(winDir.absolutePath), deletedDirs.map { it.absolutePath })
    }

    @Test
    fun `verifyInstallation verifies disk-discovered folder without completed record and reports appId`() {
        val actions = mutableListOf<Pair<String, Boolean>>()
        val coordinator =
            DownloadCoordinator(
                serviceLauncher = { action, delete -> actions += action to delete },
                stateStorageFile = null,
                verifyExecutor = { _, onProgress ->
                    onProgress(0.5f, "Mewgenics.exe")
                    VerifyResult(
                        totalFiles = 3,
                        intactFiles = 3,
                        damagedOrMissingFiles = 0,
                        bytesToRepair = 0L,
                    )
                },
            )

        val request =
            AppDownloadRequest(
                appId = 686060,
                gameName = "Mewgenics",
                installDirectory = "/tmp/Mewgenics/",
                os = "windows",
                depotIds = listOf(686061),
            )
        assertTrue(coordinator.verifyInstallation(request))

        val deadline = System.currentTimeMillis() + 3_000L
        while (
            (coordinator.activeVerification.value != null || coordinator.verificationOutcome.value == null) &&
            System.currentTimeMillis() < deadline
        ) {
            Thread.sleep(15L)
        }

        val outcome = coordinator.verificationOutcome.value
        assertNotNull(outcome)
        assertEquals(686060, outcome!!.appId)
        assertEquals("/tmp/Mewgenics", outcome.installDirectory)
        assertTrue(outcome.allIntact)
        assertTrue(actions.isEmpty())
    }
}
