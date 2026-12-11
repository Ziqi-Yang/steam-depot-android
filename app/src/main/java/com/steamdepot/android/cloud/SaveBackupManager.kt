package com.steamdepot.android.cloud

import com.steamdepot.android.logging.AppLog
import com.steamdepot.android.storage.LocalSaveFile
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

class SaveBackupManager {
    companion object {
        private const val TAG = "SaveBackup"
    }

    fun createSnapshot(
        appId: Int,
        backupDir: File,
        localFiles: Map<String, LocalSaveFile>,
        reason: String,
        retentionCount: Int = 10,
    ): SaveSnapshot? {
        if (localFiles.isEmpty()) return null
        backupDir.mkdirs()

        val now = System.currentTimeMillis()
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date(now))
        val safeReason = reason.lowercase(Locale.US).replace(Regex("[^a-z0-9_-]"), "_")
        val zipFile = File(backupDir, "${stamp}_$safeReason.zip")

        ZipOutputStream(FileOutputStream(zipFile)).use { zos ->
            for ((relativePath, saveFile) in localFiles.entries.sortedBy { it.key }) {
                val entry = ZipEntry(relativePath.trimStart('/'))
                entry.time = saveFile.lastModifiedMs
                zos.putNextEntry(entry)
                zos.write(saveFile.bytesProvider())
                zos.closeEntry()
            }
        }

        pruneOldSnapshots(backupDir, retentionCount)
        AppLog.i(TAG, "Created snapshot ${zipFile.name} (${localFiles.size} files)")
        return SaveSnapshot(
            id = zipFile.name,
            appId = appId,
            file = zipFile,
            createdAtMs = zipFile.lastModified(),
            reason = reason,
            fileCount = localFiles.size,
            sizeBytes = zipFile.length(),
        )
    }

    fun listSnapshots(
        appId: Int,
        backupDir: File,
    ): List<SaveSnapshot> {
        if (!backupDir.isDirectory) return emptyList()
        return backupDir
            .listFiles { file -> file.isFile && file.name.endsWith(".zip") }
            ?.sortedByDescending { it.lastModified() }
            ?.map { zipFile ->
                val count =
                    runCatching {
                        ZipFile(zipFile).use { it.size() }
                    }.getOrDefault(0)
                val reasonPart =
                    zipFile.nameWithoutExtension
                        .substringAfter('_', missingDelimiterValue = "backup")
                        .substringAfter('_', missingDelimiterValue = "backup")
                        .replace('_', ' ')
                SaveSnapshot(
                    id = zipFile.name,
                    appId = appId,
                    file = zipFile,
                    createdAtMs = zipFile.lastModified(),
                    reason = reasonPart,
                    fileCount = count,
                    sizeBytes = zipFile.length(),
                )
            } ?: emptyList()
    }

    fun readSnapshotEntries(snapshotFile: File): Map<String, ByteArray> {
        val restored = linkedMapOf<String, ByteArray>()
        ZipInputStream(FileInputStream(snapshotFile)).use { zis ->
            while (true) {
                val entry = zis.nextEntry ?: break
                if (!entry.isDirectory) {
                    val normalized = entry.name.replace('\\', '/').trimStart('/')
                    if (!normalized.contains("..") && normalized.isNotBlank()) {
                        restored[normalized] = zis.readBytes()
                    }
                }
                zis.closeEntry()
            }
        }
        return restored
    }

    fun deleteSnapshot(snapshot: SaveSnapshot): Boolean = snapshot.file.delete()

    fun pruneOldSnapshots(
        backupDir: File,
        retentionCount: Int,
    ) {
        val limit = retentionCount.coerceAtLeast(1)
        val zips =
            backupDir
                .listFiles { file -> file.isFile && file.name.endsWith(".zip") }
                ?.sortedByDescending { it.lastModified() }
                ?: return
        if (zips.size <= limit) return
        zips.drop(limit).forEach { stale ->
            stale.delete()
        }
    }
}
