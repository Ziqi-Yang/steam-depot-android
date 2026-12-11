package com.steamdepot.android.library

import `in`.dragonbra.javasteam.types.KeyValue

object PicsMetadataParser {
    fun parseGameDetails(
        appId: Int,
        root: KeyValue,
    ): GameDetails {
        val common = root["common"]
        val name = common["name"].value?.takeIf { it.isNotBlank() } ?: "App $appId"
        val type = common["type"].value?.lowercase() ?: "game"
        val developer = common["developer"].value.orEmpty()
        val publisher = common["publisher"].value.orEmpty()
        val supportedOsList =
            common["oslist"]
                .value
                ?.split(',')
                ?.map { it.trim().lowercase() }
                ?.filter { it.isNotEmpty() }
                .orEmpty()

        val depotsNode = root["depots"]
        val branches = parseBranches(depotsNode["branches"])
        val depots = parseDepots(depotsNode)

        val ufs = root["ufs"]
        val cloudMaxBytes =
            ufs["maxnumfiles"].asLong(0L).let { maxFiles ->
                val quota = ufs["quota"].asLong(0L)
                if (quota > 0L) quota else maxFiles
            }
        val cloudRoots = parseCloudSaveRoots(ufs["savefiles"])

        return GameDetails(
            appId = appId,
            name = name,
            type = type,
            developer = developer,
            publisher = publisher,
            supportedOsList = supportedOsList,
            branches = branches,
            depots = depots,
            cloudMaxBytes = cloudMaxBytes,
            cloudSaveRoots = cloudRoots,
        )
    }

    fun parsePackageAppIds(root: KeyValue): List<Int> {
        val appIdsNode = root["appids"]
        if (appIdsNode == KeyValue.INVALID) return emptyList()
        return appIdsNode.children.mapNotNull { child ->
            child.value?.toIntOrNull()
        }
    }

    private fun parseBranches(branchesNode: KeyValue): List<BranchInfo> {
        if (branchesNode == KeyValue.INVALID) return emptyList()
        return branchesNode.children
            .mapNotNull { branchKv ->
                val branchName = branchKv.name?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                BranchInfo(
                    name = branchName,
                    buildId = branchKv["buildid"].asLong(0L),
                    timeUpdatedEpochSec = branchKv["timeupdated"].asLong(0L),
                    passwordRequired = branchKv["pwdrequired"].asBoolean(false),
                    description = branchKv["description"].value.orEmpty(),
                )
            }.sortedWith(
                compareByDescending<BranchInfo> { it.name == "public" }
                    .thenByDescending { it.timeUpdatedEpochSec },
            )
    }

    private fun parseDepots(depotsNode: KeyValue): List<DepotInfo> {
        if (depotsNode == KeyValue.INVALID) return emptyList()
        return depotsNode.children
            .mapNotNull { child ->
                val depotId = child.name?.toIntOrNull() ?: return@mapNotNull null
                // Skip shared redistributable depots (e.g. Steamworks Common Redistributables)
                if (child["sharedinstall"].asBoolean(false)) return@mapNotNull null
                val manifestsNode = child["manifests"]
                val configNode = child["config"]
                val manifests = linkedMapOf<String, Long>()
                var maxSize = child["maxsize"].asLong(0L)

                if (manifestsNode != KeyValue.INVALID) {
                    for (branchManifest in manifestsNode.children) {
                        val branchName = branchManifest.name ?: continue
                        val gid =
                            branchManifest["gid"].value?.toLongOrNull()
                                ?: branchManifest.value?.toLongOrNull()
                        if (gid != null) {
                            manifests[branchName] = gid
                        }
                        val size = branchManifest["size"].asLong(0L)
                        if (size > maxSize) {
                            maxSize = size
                        }
                    }
                }
                if (manifests.isEmpty() && child["depotfromapp"].value != null) return@mapNotNull null
                if (manifests.isEmpty() && configNode == KeyValue.INVALID) return@mapNotNull null

                val osList =
                    configNode["oslist"]
                        .value
                        ?.split(',')
                        ?.map { it.trim().lowercase() }
                        ?.filter { it.isNotEmpty() }
                        ?: emptyList()
                val osArch = configNode["osarch"].value?.takeIf { it.isNotBlank() }
                val language = configNode["language"].value?.takeIf { it.isNotBlank() }
                val depotName =
                    child["name"].value?.takeIf { it.isNotBlank() }
                        ?: buildDefaultDepotLabel(osList, osArch, language)

                DepotInfo(
                    depotId = depotId,
                    name = depotName,
                    osList = osList,
                    osArch = osArch,
                    language = language,
                    maxSizeBytes = maxSize,
                    manifestsByBranch = manifests,
                )
            }.sortedBy { it.depotId }
    }

    private fun parseCloudSaveRoots(saveFilesNode: KeyValue): List<CloudSaveRootInfo> {
        if (saveFilesNode == KeyValue.INVALID) return emptyList()
        return saveFilesNode.children.mapNotNull { entry ->
            val root = entry["root"].value?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            CloudSaveRootInfo(
                root = root,
                path = entry["path"].value.orEmpty(),
                pattern = entry["pattern"].value ?: "*",
            )
        }
    }

    private fun buildDefaultDepotLabel(
        osList: List<String>,
        osArch: String?,
        language: String?,
    ): String {
        val parts = mutableListOf<String>()
        if (osList.isNotEmpty()) {
            parts += osList.joinToString("/") { it.replaceFirstChar(Char::uppercase) }
        } else {
            parts += "Shared Content"
        }
        if (!osArch.isNullOrBlank()) parts += "$osArch-bit"
        if (!language.isNullOrBlank()) parts += language.replaceFirstChar(Char::uppercase)
        return parts.joinToString(" · ")
    }
}
