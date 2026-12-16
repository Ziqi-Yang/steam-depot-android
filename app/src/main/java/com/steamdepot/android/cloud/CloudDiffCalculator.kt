package com.steamdepot.android.cloud

import com.steamdepot.android.storage.LocalSaveFile

object CloudDiffCalculator {
    fun computeSyncEntries(
        cloudFiles: List<CloudFileEntry>,
        localFiles: Map<String, LocalSaveFile>,
    ): List<CloudSyncEntry> {
        val cloudByRel = LinkedHashMap<String, CloudFileEntry>()
        for (file in cloudFiles) {
            val rel = file.normalizedRelativePath
            val existing = cloudByRel[rel]
            if (existing == null || file.timestampMs > existing.timestampMs) {
                cloudByRel[rel] = file
            }
        }

        val allPaths = (cloudByRel.keys + localFiles.keys).distinct().sorted()
        return allPaths.map { rel ->
            val remote = cloudByRel[rel]
            val local = localFiles[rel]
            val state =
                when {
                    remote != null && local == null -> {
                        SaveSyncState.CLOUD_ONLY
                    }

                    remote == null && local != null -> {
                        SaveSyncState.LOCAL_ONLY
                    }

                    remote != null && local != null -> {
                        when {
                            remote.sha1Hex.equals(local.sha1Hex, ignoreCase = true) -> {
                                SaveSyncState.SYNCED
                            }

                            local.lastModifiedMs >= remote.timestampMs -> {
                                SaveSyncState.LOCAL_NEWER
                            }

                            else -> {
                                SaveSyncState.CLOUD_NEWER
                            }
                        }
                    }

                    else -> {
                        SaveSyncState.SYNCED
                    }
                }
            CloudSyncEntry(
                relativePath = rel,
                pathPrefix = remote?.pathPrefix.orEmpty(),
                cloudFile = remote,
                localSizeBytes = local?.sizeBytes,
                localModifiedMs = local?.lastModifiedMs,
                localSha1Hex = local?.sha1Hex,
                syncState = state,
            )
        }
    }

    /**
     * Selects cloud files that should be downloaded during a bulk "Pull Cloud" operation.
     * Already-[SaveSyncState.SYNCED] and [SaveSyncState.LOCAL_ONLY] entries are always skipped.
     * By default [SaveSyncState.LOCAL_NEWER] files are also preserved unless [includeLocalNewer] is true.
     */
    fun buildPullPlan(
        syncEntries: List<CloudSyncEntry>,
        includeLocalNewer: Boolean = false,
    ): List<CloudFileEntry> =
        syncEntries.mapNotNull { entry ->
            val cloudFile = entry.cloudFile ?: return@mapNotNull null
            val shouldPull =
                when (entry.syncState) {
                    SaveSyncState.CLOUD_ONLY,
                    SaveSyncState.CLOUD_NEWER,
                    -> true

                    SaveSyncState.LOCAL_NEWER -> includeLocalNewer

                    SaveSyncState.SYNCED,
                    SaveSyncState.LOCAL_ONLY,
                    -> false
                }
            if (shouldPull) cloudFile else null
        }

    fun buildPushPlan(
        syncEntries: List<CloudSyncEntry>,
        defaultPrefix: String = "",
    ): List<CloudUploadCandidate> {
        val inferredPrefix =
            defaultPrefix.ifBlank {
                syncEntries.firstOrNull { it.pathPrefix.isNotBlank() }?.pathPrefix.orEmpty()
            }
        return syncEntries.mapNotNull { entry ->
            val shouldPush =
                entry.syncState == SaveSyncState.LOCAL_ONLY ||
                    entry.syncState == SaveSyncState.LOCAL_NEWER ||
                    entry.syncState == SaveSyncState.CLOUD_NEWER
            if (!shouldPush || entry.localSha1Hex == null || entry.localSizeBytes == null) {
                return@mapNotNull null
            }
            val cloudPath =
                entry.cloudFile?.fullCloudPath ?: run {
                    if (inferredPrefix.isEmpty()) {
                        entry.relativePath
                    } else if (inferredPrefix.endsWith("/")) {
                        "$inferredPrefix${entry.relativePath}"
                    } else {
                        "$inferredPrefix/${entry.relativePath}"
                    }
                }
            CloudUploadCandidate(
                relativePath = entry.relativePath,
                fullCloudPath = cloudPath,
                sizeBytes = entry.localSizeBytes,
                sha1Hex = entry.localSha1Hex,
                isOverwrite = entry.cloudFile != null,
            )
        }
    }
}
