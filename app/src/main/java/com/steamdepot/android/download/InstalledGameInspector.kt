package com.steamdepot.android.download

import com.steamdepot.android.library.GameDetails
import java.io.File

data class InstalledGameCopy(
    val installDirectory: String,
    val os: String?,
    val branch: String?,
    val installedDepotIds: Set<Int>,
    val installedManifestsByDepot: Map<Int, Long>,
    val sizeBytes: Long,
    val completedRecordId: String?,
)

sealed class SelectionInstallState {
    data object NotInstalled : SelectionInstallState()

    data class InstalledUpToDate(
        val copy: InstalledGameCopy,
    ) : SelectionInstallState()

    data class UpdateAvailable(
        val copy: InstalledGameCopy,
        val outdatedDepotIds: Set<Int>,
        val isBranchSwitch: Boolean = false,
    ) : SelectionInstallState()

    data class DifferentConfigInFolder(
        val copy: InstalledGameCopy,
        val suggestedAlternateDirectory: String,
    ) : SelectionInstallState()
}

object InstalledGameInspector {
    private val checkpointDepotIdRegex = Regex(""""depotId"\s*:\s*(\d+)""")
    private val checkpointManifestIdRegex = Regex(""""manifestId"\s*:\s*(\d+)""")
    private const val CHECKPOINT_HEADER_READ_BYTES = 256
    private const val MAX_FAST_STAT_CHECKPOINT_FILE_BYTES = 64L * 1024L

    fun normalizePath(path: String): String {
        val trimmed = path.trim()
        return if (trimmed == "/") "/" else trimmed.trimEnd('/')
    }

    fun buildPlatformSiblingPath(
        baseInstallDirectory: String,
        targetOs: String,
    ): String {
        val clean = normalizePath(baseInstallDirectory)
        val osSuffix = targetOs.trim().lowercase()
        if (clean.isBlank() || osSuffix.isBlank()) return clean
        val parent = File(clean).parent
        var folderName = File(clean).name
        for (platform in GameDetails.CANONICAL_PLATFORMS) {
            val suffix = "_$platform"
            if (folderName.endsWith(suffix, ignoreCase = true) && folderName.length > suffix.length) {
                folderName = folderName.dropLast(suffix.length)
                break
            }
        }
        val siblingName = "${folderName}_$osSuffix"
        return if (parent.isNullOrBlank()) siblingName else File(parent, siblingName).path
    }

    fun inspectGameInstallations(
        appId: Int,
        defaultInstallDirectory: String,
        currentInstallDirectory: String,
        completedRecords: List<TransferRecord>,
        inProgressDirectories: Set<String>,
        details: GameDetails?,
    ): List<InstalledGameCopy> {
        val normalizedInProgress = inProgressDirectories.map(::normalizePath).toSet()
        val seenPaths = LinkedHashSet<String>()
        val results = mutableListOf<InstalledGameCopy>()

        val matchingCompleted = completedRecords.filter { it.request.appId == appId }
        for (record in matchingCompleted) {
            val dirPath = normalizePath(record.request.installDirectory)
            if (dirPath.isBlank() || dirPath in normalizedInProgress || !seenPaths.add(dirPath)) continue
            val dir = File(dirPath)
            if (!hasVisibleContent(dir)) continue
            results += buildCopy(dir = dir, completedRecord = record, details = details)
        }

        val candidatePaths =
            buildList {
                if (defaultInstallDirectory.isNotBlank()) {
                    val normDefault = normalizePath(defaultInstallDirectory)
                    add(normDefault)
                    for (platform in GameDetails.CANONICAL_PLATFORMS) {
                        add(buildPlatformSiblingPath(normDefault, platform))
                    }
                }
                if (currentInstallDirectory.isNotBlank()) {
                    add(normalizePath(currentInstallDirectory))
                }
            }

        for (rawPath in candidatePaths) {
            val dirPath = normalizePath(rawPath)
            if (dirPath.isBlank() || dirPath in normalizedInProgress || !seenPaths.add(dirPath)) continue
            val dir = File(dirPath)
            if (!hasVisibleContent(dir)) continue
            results += buildCopy(dir = dir, completedRecord = null, details = details)
        }

        return results
    }

    fun evaluateSelectionStatus(
        selectedOs: String,
        selectedBranch: String,
        selectedDepotIds: Set<Int>,
        installDirectory: String,
        defaultInstallDirectory: String,
        details: GameDetails?,
        installedCopies: List<InstalledGameCopy>,
    ): SelectionInstallState {
        val targetPath = normalizePath(installDirectory)
        val copy =
            installedCopies.firstOrNull { normalizePath(it.installDirectory) == targetPath }
                ?: return SelectionInstallState.NotInstalled

        if (details == null) {
            return SelectionInstallState.InstalledUpToDate(copy)
        }

        val copyOs = copy.os?.lowercase()
        val targetOs = selectedOs.lowercase()
        if (copyOs != null && copyOs != targetOs) {
            val baseForSibling = defaultInstallDirectory.ifBlank { installDirectory }
            return SelectionInstallState.DifferentConfigInFolder(
                copy = copy,
                suggestedAlternateDirectory = buildPlatformSiblingPath(baseForSibling, targetOs),
            )
        }

        val effectiveSelectedDepots =
            selectedDepotIds.ifEmpty {
                details.depots
                    .filter { it.matchesOs(targetOs) }
                    .map { it.depotId }
                    .toSet()
            }

        val isBranchSwitch = copy.branch != null && copy.branch != selectedBranch
        val outdated = LinkedHashSet<Int>()

        if (copy.installedDepotIds.isNotEmpty() && effectiveSelectedDepots.isNotEmpty()) {
            val depotById = details.depots.associateBy { it.depotId }
            for (depotId in effectiveSelectedDepots) {
                if (depotId !in copy.installedDepotIds) {
                    outdated += depotId
                    continue
                }
                val expectedManifest = depotById[depotId]?.manifestForBranch(selectedBranch)
                val installedManifest = copy.installedManifestsByDepot[depotId]
                if (expectedManifest != null && installedManifest != null && expectedManifest != installedManifest) {
                    outdated += depotId
                }
            }
        }

        return when {
            outdated.isNotEmpty() -> {
                SelectionInstallState.UpdateAvailable(
                    copy = copy,
                    outdatedDepotIds = outdated,
                    isBranchSwitch = isBranchSwitch,
                )
            }

            isBranchSwitch && copy.installedManifestsByDepot.isEmpty() -> {
                SelectionInstallState.UpdateAvailable(
                    copy = copy,
                    outdatedDepotIds = effectiveSelectedDepots,
                    isBranchSwitch = true,
                )
            }

            else -> {
                SelectionInstallState.InstalledUpToDate(copy)
            }
        }
    }

    private fun buildCopy(
        dir: File,
        completedRecord: TransferRecord?,
        details: GameDetails?,
    ): InstalledGameCopy {
        val diskState = readDepotMetadataFromDisk(dir)
        val installedDepotIds = LinkedHashSet<Int>(diskState.depotIds)
        if (completedRecord != null) {
            installedDepotIds.addAll(completedRecord.request.depotIds)
            completedRecord.activeDepotId?.let { installedDepotIds.add(it) }
        }

        val resolvedOs = resolveInstalledOs(dir, completedRecord, installedDepotIds, details)
        val resolvedBranch = resolveInstalledBranch(completedRecord, diskState.manifestsByDepot, details)

        val sizeBytes =
            when {
                completedRecord != null && completedRecord.downloadedBytes > 0L -> {
                    completedRecord.downloadedBytes
                }

                details != null && installedDepotIds.isNotEmpty() -> {
                    val branchName = resolvedBranch ?: "public"
                    details.depots
                        .filter { it.depotId in installedDepotIds }
                        .sumOf { it.sizeForBranch(branchName) }
                }

                diskState.canFastStatCheckpoint -> {
                    runCatching { OrderedDepotWriter.readCheckpointProgressBytes(dir) }.getOrDefault(0L)
                }

                else -> {
                    0L
                }
            }

        return InstalledGameCopy(
            installDirectory = dir.path,
            os = resolvedOs,
            branch = resolvedBranch,
            installedDepotIds = installedDepotIds,
            installedManifestsByDepot = diskState.manifestsByDepot,
            sizeBytes = sizeBytes,
            completedRecordId = completedRecord?.id,
        )
    }

    private fun resolveInstalledOs(
        dir: File,
        completedRecord: TransferRecord?,
        installedDepotIds: Set<Int>,
        details: GameDetails?,
    ): String? {
        val available = details?.availablePlatforms.orEmpty()

        // 1. Authoritative depot OS tags from installed depot IDs
        if (details != null && installedDepotIds.isNotEmpty()) {
            val explicitOses =
                details.depots
                    .filter { it.depotId in installedDepotIds && it.osList.isNotEmpty() }
                    .flatMap { it.osList }
                    .map { it.lowercase() }
                    .filter { available.isEmpty() || it in available }
                    .toSet()
            if (explicitOses.size == 1) {
                return explicitOses.first()
            }
        }

        // 2. Completed TransferRecord OS, validated against availablePlatforms (self-heals stale/bad records)
        val recordOs =
            completedRecord
                ?.request
                ?.os
                ?.trim()
                ?.lowercase()
                ?.takeIf { it.isNotBlank() }
        if (recordOs != null && (available.isEmpty() || recordOs in available)) {
            return recordOs
        }

        // 3. Single-platform game (e.g. Windows-only Mewgenics with OS-agnostic shared depot)
        if (available.size == 1) {
            return available.first()
        }

        // 4. Platform-suffixed directory name (e.g. Hollow_Knight_linux)
        val dirNameLower = dir.name.lowercase()
        for (platform in GameDetails.CANONICAL_PLATFORMS) {
            if (dirNameLower.endsWith("_$platform") && (available.isEmpty() || platform in available)) {
                return platform
            }
        }

        return null
    }

    private fun resolveInstalledBranch(
        completedRecord: TransferRecord?,
        manifestsByDepot: Map<Int, Long>,
        details: GameDetails?,
    ): String? {
        val recordBranch =
            completedRecord
                ?.request
                ?.branch
                ?.trim()
                ?.takeIf { it.isNotBlank() }
        if (recordBranch != null) {
            if (details == null || details.branches.isEmpty() || details.branches.any { it.name == recordBranch }) {
                return recordBranch
            }
        }
        if (details != null && manifestsByDepot.isNotEmpty()) {
            val depotById = details.depots.associateBy { it.depotId }
            val matchedDepots = manifestsByDepot.keys.mapNotNull { depotById[it] }
            if (matchedDepots.isNotEmpty()) {
                val orderedBranchNames =
                    buildList {
                        if (details.branches.any { it.name == "public" }) add("public")
                        details.branches.forEach { if (it.name != "public") add(it.name) }
                    }
                for (branchName in orderedBranchNames) {
                    val allMatch =
                        matchedDepots.all { depot ->
                            val expected = depot.manifestsByBranch[branchName]
                            expected != null && manifestsByDepot[depot.depotId] == expected
                        }
                    if (allMatch) return branchName
                }
            }
            if (details.branches.any { it.name == "public" }) return "public"
        }
        return recordBranch
    }

    private data class DiskDepotMetadata(
        val depotIds: Set<Int>,
        val manifestsByDepot: Map<Int, Long>,
        val canFastStatCheckpoint: Boolean,
    )

    private fun readDepotMetadataFromDisk(installDir: File): DiskDepotMetadata {
        val configDir = File(installDir, OrderedDepotWriter.CONFIG_DIR_NAME)
        if (!configDir.isDirectory) {
            return DiskDepotMetadata(emptySet(), emptyMap(), canFastStatCheckpoint = false)
        }

        val depotIds = LinkedHashSet<Int>()
        val manifestsByDepot = LinkedHashMap<Int, Long>()
        var totalCheckpointFileBytes = 0L

        val checkpointFiles =
            runCatching {
                configDir
                    .listFiles { f -> f.isFile && f.name.startsWith("resume_") && f.name.endsWith("_v1.json") }
                    ?.sortedByDescending { it.lastModified() }
                    .orEmpty()
            }.getOrDefault(emptyList())

        for (cpFile in checkpointFiles) {
            totalCheckpointFileBytes += cpFile.length()
            val header = readFileHeaderUtf8(cpFile, CHECKPOINT_HEADER_READ_BYTES) ?: continue
            val depotId =
                checkpointDepotIdRegex
                    .find(header)
                    ?.groupValues
                    ?.getOrNull(1)
                    ?.toIntOrNull()
                    ?: cpFile.name
                        .removePrefix("resume_")
                        .removeSuffix("_v1.json")
                        .toIntOrNull()
                    ?: continue
            val manifestId =
                checkpointManifestIdRegex
                    .find(header)
                    ?.groupValues
                    ?.getOrNull(1)
                    ?.toLongOrNull() ?: 0L
            depotIds += depotId
            if (manifestId > 0L && depotId !in manifestsByDepot) {
                manifestsByDepot[depotId] = manifestId
            }
        }

        val manifestFiles =
            runCatching {
                configDir
                    .listFiles { f -> f.isFile && f.name.endsWith(".manifest") && f.length() > 0L }
                    ?.sortedByDescending { it.lastModified() }
                    .orEmpty()
            }.getOrDefault(emptyList())

        for (mf in manifestFiles) {
            val base = mf.name.removeSuffix(".manifest")
            val parts = base.split('_')
            if (parts.size != 2) continue
            val depotId = parts[0].toIntOrNull() ?: continue
            val manifestId = parts[1].toLongOrNull() ?: continue
            depotIds += depotId
            if (depotId !in manifestsByDepot) {
                manifestsByDepot[depotId] = manifestId
            }
        }

        val canFastStat =
            checkpointFiles.isNotEmpty() &&
                totalCheckpointFileBytes in 1L..MAX_FAST_STAT_CHECKPOINT_FILE_BYTES
        return DiskDepotMetadata(
            depotIds = depotIds,
            manifestsByDepot = manifestsByDepot,
            canFastStatCheckpoint = canFastStat,
        )
    }

    private fun readFileHeaderUtf8(
        file: File,
        maxBytes: Int,
    ): String? =
        runCatching {
            val buf = ByteArray(maxBytes)
            file.inputStream().use { input ->
                val read = input.read(buf)
                if (read <= 0) null else String(buf, 0, read, Charsets.UTF_8)
            }
        }.getOrNull()

    private fun hasVisibleContent(dir: File): Boolean {
        if (!dir.isDirectory) return false
        return runCatching {
            dir.listFiles()?.any { !it.name.startsWith(".") } == true
        }.getOrDefault(false)
    }
}
