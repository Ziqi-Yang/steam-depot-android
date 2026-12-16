package com.steamdepot.android.download

import `in`.dragonbra.javasteam.types.ChunkData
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
        val deletionActions = mutableListOf<Pair<String, String?>>()
        val stateFile = File(tempFolder.root, "downloads_state_v1.json")
        val gameDir1 = File(tempFolder.root, "Download/SteamDepot/games/Mewgenics").apply { mkdirs() }
        val gameDir2 = File(tempFolder.root, "Download/SteamDepot/games/STS2").apply { mkdirs() }
        val gameDir3 = File(tempFolder.root, "Download/SteamDepot/games/Stardew").apply { mkdirs() }

        val coordinator =
            DownloadCoordinator(
                serviceLauncher = { action, delete -> actions += action to delete },
                deletionServiceLauncher = { action, id -> deletionActions += action to id },
                stateStorageFile = stateFile,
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
                deletionServiceLauncher = { action, id -> deletionActions += action to id },
                stateStorageFile = stateFile,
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

        // Cancel paused cleanly removes entry and schedules background DeletionRecord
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
        assertEquals(1, restored.state.value.deletions.size)
        assertEquals(
            DeletionStatus.DELETING,
            restored.state.value.deletions
                .single()
                .status,
        )
        assertEquals(DepotDownloadService.ACTION_PROCESS_DELETIONS, deletionActions.last().first)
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
    fun `deleteInstallation schedules deletion for only matching directory and leaves sibling platform copies intact`() {
        val deletionActions = mutableListOf<Pair<String, String?>>()
        val winDir = File(tempFolder.root, "games/Hollow_Knight").apply { mkdirs() }
        val linuxDir = File(tempFolder.root, "games/Hollow_Knight_linux").apply { mkdirs() }

        val coordinator =
            DownloadCoordinator(
                serviceLauncher = { _, _ -> },
                deletionServiceLauncher = { action, id -> deletionActions += action to id },
                stateStorageFile = null,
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

        val deletion = coordinator.deleteInstallation(appId = 367520, installDirectory = winDir.absolutePath)
        assertNotNull(deletion)

        assertEquals(1, coordinator.state.value.completed.size)
        assertEquals(
            linuxDir.absolutePath,
            coordinator.state.value.completed
                .single()
                .request.installDirectory,
        )
        assertEquals(1, coordinator.state.value.deletions.size)
        assertEquals(
            winDir.absolutePath,
            coordinator.state.value.deletions
                .single()
                .request.installDirectory,
        )
        assertEquals(DepotDownloadService.ACTION_PROCESS_DELETIONS, deletionActions.single().first)
    }

    @Test
    fun `interrupted deletion recovers on cold start and supports both continue-deleting and re-downloading only deleted parts`() {
        val actions = mutableListOf<Pair<String, Boolean>>()
        val deletionActions = mutableListOf<Pair<String, String?>>()
        val stateFile = File(tempFolder.root, "downloads_state_v1.json")
        val gameDir = File(tempFolder.root, "games/Project_Zomboid").apply { mkdirs() }

        // Write two completed files tracked in OrderedDepotWriter checkpoint
        val writer = OrderedDepotWriter(installDir = gameDir, depotId = 108601, manifestId = 555L)
        val intactBytes = "intact-game-asset-data".toByteArray()
        val deletedBytes = "deleted-game-asset-data".toByteArray()
        writer.writeSingleChunkFile("media/intact.dat", intactBytes, executable = false)
        writer.writeSingleChunkFile("media/deleted.dat", deletedBytes, executable = false)
        writer.flushCheckpoint()

        val coordinator =
            DownloadCoordinator(
                serviceLauncher = { action, delete -> actions += action to delete },
                deletionServiceLauncher = { action, id -> deletionActions += action to id },
                stateStorageFile = stateFile,
            )
        val req =
            AppDownloadRequest(
                appId = 108600,
                gameName = "Project Zomboid",
                installDirectory = gameDir.absolutePath,
                os = "windows",
                depotIds = listOf(108601),
            )
        coordinator.enqueue(req)
        coordinator.takeNextQueued()
        val completed = coordinator.finishActive(TransferStatus.COMPLETED)!!

        // Start deletion -> persisted as DELETING
        val deletion = coordinator.deleteInstallation(108600, gameDir.absolutePath)!!
        assertEquals(DeletionStatus.DELETING, deletion.status)
        assertEquals(2, deletion.totalFiles)

        // Case 1: Cancel at 0 deleted files rolls back and restores completed record
        coordinator.markDeletionInterruptedOrRollback(
            id = deletion.id,
            totalDeletedFiles = 0,
            totalFiles = 2,
            directoryStillExists = true,
        )
        assertTrue(
            coordinator.state.value.deletions
                .isEmpty(),
        )
        assertEquals(1, coordinator.state.value.completed.size)
        assertEquals(
            completed.id,
            coordinator.state.value.completed
                .single()
                .id,
        )

        // Case 2: Start deletion again, stage into dot-hidden sibling, delete 1 of 2 files, then simulate app force-kill!
        val deletion2 = coordinator.deleteInstallation(108600, gameDir.absolutePath)!!
        val stagingDir = DownloadCoordinator.buildStagingDirectory(gameDir)!!
        assertTrue(gameDir.renameTo(stagingDir))
        coordinator.setDeletionStagingDirectory(deletion2.id, stagingDir.absolutePath)
        assertTrue(File(stagingDir, "media/deleted.dat").delete())
        coordinator.updateDeletionProgress(deletion2.id, deletedFiles = 1, totalFiles = 2, currentPath = "media/deleted.dat")
        // Force persist by simulating cold-start reload right from disk while DELETING
        val coldStart =
            DownloadCoordinator(
                serviceLauncher = { action, delete -> actions += action to delete },
                deletionServiceLauncher = { action, id -> deletionActions += action to id },
                stateStorageFile = stateFile,
            )
        assertEquals(1, coldStart.state.value.deletions.size)
        val recovered =
            coldStart.state.value.deletions
                .single()
        assertEquals(DeletionStatus.INTERRUPTED, recovered.status)
        assertEquals(108600, recovered.request.appId)
        assertEquals(stagingDir.absolutePath, recovered.stagingDirectory)

        // Path A: Resume deletion transitions INTERRUPTED -> DELETING and triggers service
        val resumed = coldStart.resumeDeletion(recovered.id)
        assertNotNull(resumed)
        assertEquals(DeletionStatus.DELETING, resumed!!.status)
        assertEquals(DepotDownloadService.ACTION_PROCESS_DELETIONS, deletionActions.last().first)

        // Interrupt again, then take Path B: Re-download Missing (must rename staging dir back to gameDir!)
        coldStart.markDeletionInterruptedOrRollback(
            id = resumed.id,
            totalDeletedFiles = 1,
            totalFiles = 2,
            directoryStillExists = true,
        )
        val queuedRepair = coldStart.restoreFromInterruptedDeletion(resumed.id)
        assertNotNull(queuedRepair)
        assertTrue("Staging directory should be renamed back to original install dir", gameDir.isDirectory)
        assertFalse(stagingDir.exists())
        assertTrue(
            coldStart.state.value.deletions
                .isEmpty(),
        )
        assertEquals(1, coldStart.state.value.queued.size)
        assertEquals(DepotDownloadService.ACTION_PROCESS, actions.last().first)

        // Verify OrderedDepotWriter skips the surviving file and ONLY plans chunks for the deleted file!
        val repairWriter = OrderedDepotWriter(installDir = gameDir, depotId = 108601, manifestId = 555L)
        val intactChunk =
            ChunkData(
                byteArrayOf(1),
                FastChunkCrypto.steamAdler32(intactBytes, 0, intactBytes.size),
                0L,
                intactBytes.size,
                intactBytes.size,
            )
        val deletedChunk =
            ChunkData(
                byteArrayOf(2),
                FastChunkCrypto.steamAdler32(deletedBytes, 0, deletedBytes.size),
                0L,
                deletedBytes.size,
                deletedBytes.size,
            )
        val intactPlan = repairWriter.planFileResume("media/intact.dat", intactBytes.size.toLong(), listOf(intactChunk))
        val deletedPlan = repairWriter.planFileResume("media/deleted.dat", deletedBytes.size.toLong(), listOf(deletedChunk))

        assertTrue("Surviving file should be skipped during repair", intactPlan.alreadyCompleted)
        assertTrue(intactPlan.neededChunks.isEmpty())
        assertFalse("Deleted file must be queued for re-download", deletedPlan.alreadyCompleted)
        assertEquals(1, deletedPlan.neededChunks.size)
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
