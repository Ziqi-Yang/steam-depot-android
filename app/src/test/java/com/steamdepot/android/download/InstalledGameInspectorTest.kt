package com.steamdepot.android.download

import com.steamdepot.android.library.BranchInfo
import com.steamdepot.android.library.DepotInfo
import com.steamdepot.android.library.GameDetails
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

class InstalledGameInspectorTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun mewgenicsDetails(): GameDetails =
        GameDetails(
            appId = 686060,
            name = "Mewgenics",
            supportedOsList = listOf("windows"),
            branches =
                listOf(
                    BranchInfo("public", buildId = 25143593L, timeUpdatedEpochSec = 1788660992L, passwordRequired = false),
                    BranchInfo("beta", buildId = 27215874L, timeUpdatedEpochSec = 1796682277L, passwordRequired = false),
                ),
            depots =
                listOf(
                    DepotInfo(
                        depotId = 686061,
                        name = "Shared Content",
                        osList = emptyList(),
                        maxSizeBytes = 5_177_475_348L,
                        manifestsByBranch =
                            mapOf(
                                "public" to 9085703319287754794L,
                                "beta" to 6957912717894007276L,
                            ),
                        sizesByBranch =
                            mapOf(
                                "public" to 5_156_954_972L,
                                "beta" to 5_177_475_348L,
                            ),
                    ),
                ),
        )

    private fun hollowKnightDetails(): GameDetails =
        GameDetails(
            appId = 367520,
            name = "Hollow Knight",
            supportedOsList = listOf("windows", "macos", "linux"),
            branches =
                listOf(
                    BranchInfo("public", buildId = 22529139L, timeUpdatedEpochSec = 1774597047L, passwordRequired = false),
                    BranchInfo("legacy", buildId = 20231655L, timeUpdatedEpochSec = 1770353743L, passwordRequired = false),
                ),
            depots =
                listOf(
                    DepotInfo(
                        depotId = 367521,
                        name = "Windows",
                        osList = listOf("windows"),
                        manifestsByBranch = mapOf("public" to 257781644874438846L, "legacy" to 4539921744901848404L),
                        sizesByBranch = mapOf("public" to 5_231_995_691L, "legacy" to 7_972_880_344L),
                    ),
                    DepotInfo(
                        depotId = 367522,
                        name = "Macos",
                        osList = listOf("macos"),
                        manifestsByBranch = mapOf("public" to 6809616861563627670L, "legacy" to 7770537498842372731L),
                        sizesByBranch = mapOf("public" to 5_284_750_173L, "legacy" to 7_967_809_819L),
                    ),
                    DepotInfo(
                        depotId = 367523,
                        name = "Linux",
                        osList = listOf("linux"),
                        manifestsByBranch = mapOf("public" to 708613018541602983L, "legacy" to 5829533265112705522L),
                        sizesByBranch = mapOf("public" to 5_241_907_316L, "legacy" to 8_015_536_161L),
                    ),
                ),
        )

    @Test
    fun `self-heals invalid OS in stale completed record for Windows-only Mewgenics`() {
        val gameDir = File(tempFolder.root, "games/Mewgenics").apply { mkdirs() }
        File(gameDir, "Mewgenics.exe").writeText("binary")
        val cfgDir = File(gameDir, OrderedDepotWriter.CONFIG_DIR_NAME).apply { mkdirs() }
        File(cfgDir, "resume_686061_v1.json").writeText(
            """{"depotId":686061,"manifestId":9085703319287754794,"completedFiles":["Mewgenics.exe"],"partialFileOffsets":{}}""",
        )

        val buggyRecord =
            TransferRecord(
                id = "old-1",
                request =
                    AppDownloadRequest(
                        appId = 686060,
                        gameName = "App 686060",
                        installDirectory = gameDir.absolutePath,
                        os = "linux",
                        branch = "public",
                        depotIds = emptyList(),
                    ),
                status = TransferStatus.COMPLETED,
                downloadedBytes = 5_156_954_972L,
                totalBytes = 5_156_954_972L,
                activeDepotId = 686061,
            )

        val details = mewgenicsDetails()
        val copies =
            InstalledGameInspector.inspectGameInstallations(
                appId = 686060,
                defaultInstallDirectory = gameDir.absolutePath,
                currentInstallDirectory = gameDir.absolutePath,
                completedRecords = listOf(buggyRecord),
                inProgressDirectories = emptySet(),
                details = details,
            )

        assertEquals(1, copies.size)
        val copy = copies.single()
        assertEquals("windows", copy.os)
        assertEquals("public", copy.branch)
        assertEquals(setOf(686061), copy.installedDepotIds)
        assertEquals(9085703319287754794L, copy.installedManifestsByDepot[686061])

        val state =
            InstalledGameInspector.evaluateSelectionStatus(
                selectedOs = "windows",
                selectedBranch = "public",
                selectedDepotIds = setOf(686061),
                installDirectory = gameDir.absolutePath,
                defaultInstallDirectory = gameDir.absolutePath,
                details = details,
                installedCopies = copies,
            )
        assertTrue(state is SelectionInstallState.InstalledUpToDate)

        // Switching to beta detects branch switch update
        val betaState =
            InstalledGameInspector.evaluateSelectionStatus(
                selectedOs = "windows",
                selectedBranch = "beta",
                selectedDepotIds = setOf(686061),
                installDirectory = gameDir.absolutePath,
                defaultInstallDirectory = gameDir.absolutePath,
                details = details,
                installedCopies = copies,
            )
        assertTrue(betaState is SelectionInstallState.UpdateAvailable)
        assertTrue((betaState as SelectionInstallState.UpdateAvailable).isBranchSwitch)
        assertEquals(setOf(686061), betaState.outdatedDepotIds)
    }

    @Test
    fun `detects disk-only installation and detects update when Steam manifest changes`() {
        val gameDir = File(tempFolder.root, "games/Hollow_Knight").apply { mkdirs() }
        File(gameDir, "hollow_knight.exe").writeText("exe")
        val cfgDir = File(gameDir, OrderedDepotWriter.CONFIG_DIR_NAME).apply { mkdirs() }
        File(cfgDir, "resume_367521_v1.json").writeText(
            """{"depotId":367521,"manifestId":111111111111111,"completedFiles":["hollow_knight.exe"],"partialFileOffsets":{}}""",
        )

        val details = hollowKnightDetails()
        val copies =
            InstalledGameInspector.inspectGameInstallations(
                appId = 367520,
                defaultInstallDirectory = gameDir.absolutePath,
                currentInstallDirectory = gameDir.absolutePath,
                completedRecords = emptyList(),
                inProgressDirectories = emptySet(),
                details = details,
            )

        assertEquals(1, copies.size)
        assertEquals("windows", copies.single().os)
        assertEquals("public", copies.single().branch)

        val eval =
            InstalledGameInspector.evaluateSelectionStatus(
                selectedOs = "windows",
                selectedBranch = "public",
                selectedDepotIds = setOf(367521),
                installDirectory = gameDir.absolutePath,
                defaultInstallDirectory = gameDir.absolutePath,
                details = details,
                installedCopies = copies,
            )
        assertTrue(eval is SelectionInstallState.UpdateAvailable)
        val update = eval as SelectionInstallState.UpdateAvailable
        assertEquals(false, update.isBranchSwitch)
        assertEquals(setOf(367521), update.outdatedDepotIds)
    }

    @Test
    fun `detects platform conflict in folder and suggests clean sibling directory`() {
        val winDir = File(tempFolder.root, "games/Hollow_Knight").apply { mkdirs() }
        File(winDir, "hollow_knight.exe").writeText("exe")
        val cfgDir = File(winDir, OrderedDepotWriter.CONFIG_DIR_NAME).apply { mkdirs() }
        File(cfgDir, "resume_367521_v1.json").writeText(
            """{"depotId":367521,"manifestId":257781644874438846,"completedFiles":["hollow_knight.exe"],"partialFileOffsets":{}}""",
        )

        val details = hollowKnightDetails()
        val copies =
            InstalledGameInspector.inspectGameInstallations(
                appId = 367520,
                defaultInstallDirectory = winDir.absolutePath,
                currentInstallDirectory = winDir.absolutePath,
                completedRecords = emptyList(),
                inProgressDirectories = emptySet(),
                details = details,
            )

        val conflict =
            InstalledGameInspector.evaluateSelectionStatus(
                selectedOs = "linux",
                selectedBranch = "public",
                selectedDepotIds = setOf(367523),
                installDirectory = winDir.absolutePath,
                defaultInstallDirectory = winDir.absolutePath,
                details = details,
                installedCopies = copies,
            )
        assertTrue(conflict is SelectionInstallState.DifferentConfigInFolder)
        val diff = conflict as SelectionInstallState.DifferentConfigInFolder
        assertEquals("windows", diff.copy.os)
        assertEquals(File(tempFolder.root, "games/Hollow_Knight_linux").absolutePath, diff.suggestedAlternateDirectory)

        // Switching from a platform sibling does not double-append suffixes
        assertEquals(
            File(tempFolder.root, "games/Hollow_Knight_macos").absolutePath,
            InstalledGameInspector.buildPlatformSiblingPath(diff.suggestedAlternateDirectory, "macos"),
        )
    }

    @Test
    fun `tracks multiple installed platform copies and excludes in-progress directories`() {
        val winDir = File(tempFolder.root, "games/Hollow_Knight").apply { mkdirs() }
        File(winDir, "hollow_knight.exe").writeText("exe")
        File(winDir, "${OrderedDepotWriter.CONFIG_DIR_NAME}/resume_367521_v1.json")
            .apply { parentFile?.mkdirs() }
            .writeText(
                """{"depotId":367521,"manifestId":257781644874438846,"completedFiles":["hollow_knight.exe"],"partialFileOffsets":{}}""",
            )

        val linuxDir = File(tempFolder.root, "games/Hollow_Knight_linux").apply { mkdirs() }
        File(linuxDir, "hollow_knight.x86_64").writeText("elf")
        File(linuxDir, "${OrderedDepotWriter.CONFIG_DIR_NAME}/resume_367523_v1.json")
            .apply { parentFile?.mkdirs() }
            .writeText(
                """{"depotId":367523,"manifestId":708613018541602983,"completedFiles":["hollow_knight.x86_64"],"partialFileOffsets":{}}""",
            )

        val macDir = File(tempFolder.root, "games/Hollow_Knight_macos").apply { mkdirs() }
        File(macDir, "partial.bin").writeText("partial")

        val copies =
            InstalledGameInspector.inspectGameInstallations(
                appId = 367520,
                defaultInstallDirectory = winDir.absolutePath,
                currentInstallDirectory = winDir.absolutePath,
                completedRecords = emptyList(),
                inProgressDirectories = setOf(macDir.absolutePath),
                details = hollowKnightDetails(),
            )

        assertEquals(2, copies.size)
        assertEquals(setOf("windows", "linux"), copies.mapNotNull { it.os }.toSet())
    }

    @Test
    fun `selectDepotsForRequest rejects unsupported OS even for OS-agnostic shared depots`() {
        val details = mewgenicsDetails()
        val linuxRequest =
            AppDownloadRequest(
                appId = 686060,
                gameName = "Mewgenics",
                installDirectory = "/tmp/mew",
                os = "linux",
                depotIds = emptyList(),
            )
        try {
            FastDepotDownloader.selectDepotsForRequest(details, linuxRequest)
            fail("Expected IOException for unsupported OS linux on Windows-only game")
        } catch (expected: IOException) {
            assertTrue(expected.message.orEmpty().contains("does not support linux"))
        }

        val winRequest = linuxRequest.copy(os = "windows")
        val selected = FastDepotDownloader.selectDepotsForRequest(details, winRequest)
        assertEquals(listOf(686061), selected.map { it.depotId })
    }
}
