package com.steamdepot.android.storage

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.provider.Settings
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import androidx.documentfile.provider.DocumentFile
import com.steamdepot.android.library.GameDetails
import com.steamdepot.android.util.Formatters
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File

private val Context.settingsDataStore: DataStore<Preferences> by preferencesDataStore(name = "steam_depot_settings")

@Serializable
data class SaveFolderBinding(
    val appId: Int,
    val directoryPath: String? = null,
    val treeUri: String? = null,
    val displayLabel: String = "",
)

data class DownloadRegionOption(
    val cellId: Int,
    val label: String,
    val subtitle: String,
)

enum class ThemeMode(
    val storageKey: String,
    val label: String,
) {
    SYSTEM("system", "System"),
    LIGHT("light", "Light"),
    DARK("dark", "Dark"),
    ;

    companion object {
        fun fromStorageKey(key: String?): ThemeMode = entries.firstOrNull { it.storageKey == key } ?: SYSTEM
    }
}

enum class LibraryViewMode(
    val storageKey: String,
    val label: String,
) {
    GRID("grid", "Poster Grid"),
    LIST("list", "Compact List"),
    ;

    companion object {
        fun fromStorageKey(key: String?): LibraryViewMode = entries.firstOrNull { it.storageKey == key } ?: GRID
    }
}

data class StorageVolumeStats(
    val freeBytes: Long,
    val totalBytes: Long,
) {
    val usedBytes: Long
        get() = (totalBytes - freeBytes).coerceAtLeast(0L)

    val usedFraction: Float
        get() = if (totalBytes > 0L) (usedBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f) else 0f
}

data class StorageSettings(
    val customRootPath: String? = null,
    val maxConcurrentDownloads: Int = 16,
    val verifyAfterDownload: Boolean = true,
    val autoSnapshotBeforeSync: Boolean = true,
    val snapshotRetentionCount: Int = 10,
    val downloadRegionCellId: Int = 0,
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val useDynamicColor: Boolean = false,
    val amoledDark: Boolean = false,
    val libraryViewMode: LibraryViewMode = LibraryViewMode.GRID,
    val detailCoverExpanded: Boolean = true,
    val saveBindings: Map<Int, SaveFolderBinding> = emptyMap(),
)

class StorageManager(
    private val context: Context,
) {
    companion object {
        private val KEY_CUSTOM_ROOT = stringPreferencesKey("custom_root_path")
        private val KEY_MAX_DOWNLOADS = intPreferencesKey("max_concurrent_downloads")
        private val KEY_VERIFY_DOWNLOADS = booleanPreferencesKey("verify_after_download")
        private val KEY_AUTO_SNAPSHOT = booleanPreferencesKey("auto_snapshot_before_sync")
        private val KEY_SNAPSHOT_RETENTION = intPreferencesKey("snapshot_retention_count")
        private val KEY_DOWNLOAD_REGION_CELL_ID = intPreferencesKey("download_region_cell_id")
        private val KEY_THEME_MODE = stringPreferencesKey("theme_mode")
        private val KEY_DYNAMIC_COLOR = booleanPreferencesKey("use_dynamic_color")
        private val KEY_AMOLED_DARK = booleanPreferencesKey("amoled_dark")
        private val KEY_LIBRARY_VIEW_MODE = stringPreferencesKey("library_view_mode")
        private val KEY_DETAIL_COVER_EXPANDED = booleanPreferencesKey("detail_cover_expanded")
        private val KEY_SAVE_BINDINGS = stringPreferencesKey("save_bindings_json")

        val DOWNLOAD_REGION_OPTIONS: List<DownloadRegionOption> =
            listOf(
                DownloadRegionOption(
                    cellId = 0,
                    label = "Auto (Steam)",
                    subtitle = "Steam-assigned region with automatic nearby-edge benchmarking",
                ),
                DownloadRegionOption(
                    cellId = 47,
                    label = "China - Shanghai",
                    subtitle = "Mainland China domestic CDN (Cell 47)",
                ),
                DownloadRegionOption(
                    cellId = 48,
                    label = "China - Beijing",
                    subtitle = "Mainland China domestic CDN (Cell 48)",
                ),
                DownloadRegionOption(
                    cellId = 33,
                    label = "Hong Kong",
                    subtitle = "East Asia SteamCache (Cell 33)",
                ),
                DownloadRegionOption(
                    cellId = 32,
                    label = "Tokyo",
                    subtitle = "Japan SteamCache (Cell 32)",
                ),
                DownloadRegionOption(
                    cellId = 108,
                    label = "Global CDN",
                    subtitle = "Global Akamai / Fastly / Alibaba edges (Cell 108)",
                ),
            )

        fun downloadRegionLabel(cellId: Int): String =
            DOWNLOAD_REGION_OPTIONS.firstOrNull { it.cellId == cellId }?.label ?: "Custom (Cell $cellId)"

        private val json =
            Json {
                ignoreUnknownKeys = true
                encodeDefaults = true
            }
    }

    val settings: Flow<StorageSettings> =
        context.settingsDataStore.data.map { prefs ->
            val rawBindings = prefs[KEY_SAVE_BINDINGS]
            val parsedBindings =
                if (rawBindings.isNullOrBlank()) {
                    emptyMap()
                } else {
                    runCatching {
                        json.decodeFromString<List<SaveFolderBinding>>(rawBindings).associateBy { it.appId }
                    }.getOrDefault(emptyMap())
                }
            StorageSettings(
                customRootPath = prefs[KEY_CUSTOM_ROOT]?.takeIf { it.isNotBlank() },
                maxConcurrentDownloads = (prefs[KEY_MAX_DOWNLOADS] ?: 16).coerceIn(4, 32),
                verifyAfterDownload = prefs[KEY_VERIFY_DOWNLOADS] ?: true,
                autoSnapshotBeforeSync = prefs[KEY_AUTO_SNAPSHOT] ?: true,
                snapshotRetentionCount = (prefs[KEY_SNAPSHOT_RETENTION] ?: 10).coerceIn(1, 50),
                downloadRegionCellId = (prefs[KEY_DOWNLOAD_REGION_CELL_ID] ?: 0).coerceAtLeast(0),
                themeMode = ThemeMode.fromStorageKey(prefs[KEY_THEME_MODE]),
                useDynamicColor = prefs[KEY_DYNAMIC_COLOR] ?: false,
                amoledDark = prefs[KEY_AMOLED_DARK] ?: false,
                libraryViewMode = LibraryViewMode.fromStorageKey(prefs[KEY_LIBRARY_VIEW_MODE]),
                detailCoverExpanded = prefs[KEY_DETAIL_COVER_EXPANDED] ?: true,
                saveBindings = parsedBindings,
            )
        }

    fun hasAllFilesAccess(): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Environment.isExternalStorageManager()
        } else {
            true
        }

    fun buildAllFilesAccessIntent(): Intent =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Intent(
                Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                Uri.parse("package:${context.packageName}"),
            )
        } else {
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = Uri.parse("package:${context.packageName}")
            }
        }

    fun externalStorageRoot(): File = Environment.getExternalStorageDirectory()

    fun cdnProbeCacheFile(): File = File(context.cacheDir, "cdn_probe_cache_v1.json")

    fun resetCdnProbeCache() {
        com.steamdepot.android.download.SteamCdnPool
            .clearProbeCache(cdnProbeCacheFile())
    }

    fun defaultPublicBaseDir(): File {
        val downloads = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        return File(downloads, "SteamDepot")
    }

    /**
     * Resolves the intended download root directory (always under shared Download/SteamDepot or the user's
     * manually configured path — never silently falls back to hidden /Android/data/).
     */
    fun resolveDownloadBaseDir(customRootPath: String? = null): File =
        if (!customRootPath.isNullOrBlank()) {
            File(customRootPath.trim())
        } else {
            defaultPublicBaseDir()
        }

    fun suggestedDownloadRoots(): List<Pair<String, String>> {
        val downloads = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        val documents = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS)
        return listOf(
            "Download / SteamDepot" to File(downloads, "SteamDepot").absolutePath,
            "Download / SteamGames" to File(downloads, "SteamGames").absolutePath,
            "Documents / SteamDepot" to File(documents, "SteamDepot").absolutePath,
        )
    }

    fun listSubdirectories(dir: File): List<File> =
        runCatching {
            dir
                .listFiles()
                ?.filter { it.isDirectory && !it.name.startsWith(".") }
                ?.sortedBy { it.name.lowercase() }
                .orEmpty()
        }.getOrDefault(emptyList())

    fun resolveBaseDir(customRootPath: String? = null): File {
        if (!customRootPath.isNullOrBlank() && hasAllFilesAccess()) {
            val custom = File(customRootPath.trim())
            if (custom.exists() || custom.mkdirs()) {
                return custom
            }
        }
        if (hasAllFilesAccess()) {
            val sharedDir = defaultPublicBaseDir()
            if (sharedDir.exists() || sharedDir.mkdirs()) {
                return sharedDir
            }
        }
        val appExternal = context.getExternalFilesDir(null) ?: context.filesDir
        return File(appExternal, "SteamDepot").apply { mkdirs() }
    }

    suspend fun gamesRootDir(): File {
        val current = settings.first()
        return File(resolveDownloadBaseDir(current.customRootPath), "games")
    }

    suspend fun defaultGameDir(
        appId: Int,
        gameName: String,
    ): File {
        val dirName = Formatters.sanitizeDirectoryName(gameName, fallback = "app_$appId")
        return File(gamesRootDir(), dirName)
    }

    suspend fun defaultSaveDir(appId: Int): File {
        val current = settings.first()
        return File(resolveBaseDir(current.customRootPath), "saves/$appId").apply { mkdirs() }
    }

    suspend fun backupRootDir(appId: Int): File {
        val current = settings.first()
        return File(resolveBaseDir(current.customRootPath), "backups/$appId").apply { mkdirs() }
    }

    fun isGameDownloaded(
        appId: Int,
        gameName: String,
        customRootPath: String? = null,
    ): Boolean {
        val dirNames = scanDownloadedDirNames(customRootPath)
        return isGameDownloadedInSnapshot(appId, gameName, dirNames)
    }

    /**
     * Single-pass scan of candidate `games/` directories to avoid O(N) FUSE stat/readdir syscalls
     * when hydrating LOCAL badges across hundreds of library titles.
     */
    fun scanDownloadedDirNames(customRootPath: String? = null): Set<String> {
        val candidates =
            buildList {
                add(File(resolveDownloadBaseDir(customRootPath), "games"))
                val fallback = File(resolveBaseDir(customRootPath), "games")
                if (fallback.absolutePath != first().absolutePath) {
                    add(fallback)
                }
            }
        return scanNonEmptyDirNamesIn(candidates)
    }

    fun isGameDownloadedInSnapshot(
        appId: Int,
        gameName: String,
        downloadedDirNames: Set<String>,
    ): Boolean = isGameDownloadedInDirSet(appId, gameName, downloadedDirNames)

    fun readStorageStats(path: String): StorageVolumeStats? =
        runCatching {
            var target = File(path)
            while (!target.exists() && target.parentFile != null) {
                target = target.parentFile!!
            }
            val stat = StatFs(target.absolutePath)
            StorageVolumeStats(
                freeBytes = stat.availableBytes,
                totalBytes = stat.totalBytes,
            )
        }.getOrNull()

    fun calculateCacheBytes(): Long {
        val cacheTargets =
            listOf(
                File(context.cacheDir, "image_cache"),
                File(context.cacheDir, "game_details_v2"),
                File(context.cacheDir, "steam_library_cache_v1.json"),
            )
        return cacheTargets.sumOf { directoryOrFileSizeBytes(it) }
    }

    fun clearMetadataAndImageCache(): Long {
        val before = calculateCacheBytes()
        listOf(
            File(context.cacheDir, "image_cache"),
            File(context.cacheDir, "game_details_v2"),
            File(context.cacheDir, "game_details_v1"),
        ).forEach { dir ->
            runCatching { dir.deleteRecursively() }
        }
        return before
    }

    private fun directoryOrFileSizeBytes(target: File): Long {
        if (!target.exists()) return 0L
        if (target.isFile) return target.length()
        return runCatching {
            target.walkTopDown().filter { it.isFile }.sumOf { it.length() }
        }.getOrDefault(0L)
    }

    suspend fun saveBindingFor(appId: Int): SaveFolderBinding? = settings.first().saveBindings[appId]

    suspend fun setCustomRootPath(path: String?) {
        context.settingsDataStore.edit { prefs ->
            if (path.isNullOrBlank()) {
                prefs.remove(KEY_CUSTOM_ROOT)
            } else {
                prefs[KEY_CUSTOM_ROOT] = path.trim()
            }
        }
    }

    suspend fun setMaxConcurrentDownloads(count: Int) {
        context.settingsDataStore.edit { prefs ->
            prefs[KEY_MAX_DOWNLOADS] = count.coerceIn(4, 32)
        }
    }

    suspend fun setVerifyAfterDownload(enabled: Boolean) {
        context.settingsDataStore.edit { prefs ->
            prefs[KEY_VERIFY_DOWNLOADS] = enabled
        }
    }

    suspend fun setAutoSnapshotBeforeSync(enabled: Boolean) {
        context.settingsDataStore.edit { prefs ->
            prefs[KEY_AUTO_SNAPSHOT] = enabled
        }
    }

    suspend fun setDownloadRegionCellId(cellId: Int) {
        context.settingsDataStore.edit { prefs ->
            prefs[KEY_DOWNLOAD_REGION_CELL_ID] = cellId.coerceAtLeast(0)
        }
        resetCdnProbeCache()
    }

    suspend fun setThemeMode(mode: ThemeMode) {
        context.settingsDataStore.edit { prefs ->
            prefs[KEY_THEME_MODE] = mode.storageKey
        }
    }

    suspend fun setUseDynamicColor(enabled: Boolean) {
        context.settingsDataStore.edit { prefs ->
            prefs[KEY_DYNAMIC_COLOR] = enabled
        }
    }

    suspend fun setAmoledDark(enabled: Boolean) {
        context.settingsDataStore.edit { prefs ->
            prefs[KEY_AMOLED_DARK] = enabled
        }
    }

    suspend fun setLibraryViewMode(mode: LibraryViewMode) {
        context.settingsDataStore.edit { prefs ->
            prefs[KEY_LIBRARY_VIEW_MODE] = mode.storageKey
        }
    }

    suspend fun setDetailCoverExpanded(expanded: Boolean) {
        context.settingsDataStore.edit { prefs ->
            prefs[KEY_DETAIL_COVER_EXPANDED] = expanded
        }
    }

    suspend fun setSaveBinding(binding: SaveFolderBinding) {
        context.settingsDataStore.edit { prefs ->
            val existing =
                prefs[KEY_SAVE_BINDINGS]?.let { raw ->
                    runCatching {
                        json.decodeFromString<List<SaveFolderBinding>>(raw).associateBy { it.appId }.toMutableMap()
                    }.getOrNull()
                } ?: mutableMapOf()
            existing[binding.appId] = binding
            prefs[KEY_SAVE_BINDINGS] = json.encodeToString(existing.values.toList())
        }
    }

    suspend fun clearSaveBinding(appId: Int) {
        context.settingsDataStore.edit { prefs ->
            val existing =
                prefs[KEY_SAVE_BINDINGS]?.let { raw ->
                    runCatching {
                        json.decodeFromString<List<SaveFolderBinding>>(raw).associateBy { it.appId }.toMutableMap()
                    }.getOrNull()
                } ?: return@edit
            existing.remove(appId)
            prefs[KEY_SAVE_BINDINGS] = json.encodeToString(existing.values.toList())
        }
    }

    fun persistSafTreePermission(treeUri: Uri): String {
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        runCatching {
            context.contentResolver.takePersistableUriPermission(treeUri, flags)
        }
        val doc = DocumentFile.fromTreeUri(context, treeUri)
        return doc?.name ?: treeUri.lastPathSegment ?: treeUri.toString()
    }

    fun readLocalFiles(
        appId: Int,
        binding: SaveFolderBinding?,
        fallbackDir: File,
    ): Map<String, LocalSaveFile> {
        val treeUriStr = binding?.treeUri
        if (!treeUriStr.isNullOrBlank()) {
            val rootDoc = DocumentFile.fromTreeUri(context, Uri.parse(treeUriStr))
            if (rootDoc != null && rootDoc.isDirectory) {
                val collected = linkedMapOf<String, LocalSaveFile>()
                collectDocumentTreeFiles(rootDoc, prefix = "", out = collected)
                return collected
            }
        }
        val targetDir = binding?.directoryPath?.let(::File) ?: fallbackDir
        if (!targetDir.exists() || !targetDir.isDirectory) return emptyMap()
        val collected = linkedMapOf<String, LocalSaveFile>()
        targetDir
            .walkTopDown()
            .filter { it.isFile && !it.name.startsWith(".") }
            .forEach { file ->
                val relative = file.relativeTo(targetDir).path.replace(File.separatorChar, '/')
                val bytes = file.readBytes()
                collected[relative] =
                    LocalSaveFile(
                        relativePath = relative,
                        sizeBytes = bytes.size.toLong(),
                        lastModifiedMs = file.lastModified(),
                        sha1Hex = Formatters.sha1Bytes(bytes).let { with(Formatters) { it.toHexString() } },
                        bytesProvider = { file.readBytes() },
                    )
            }
        return collected
    }

    fun writeLocalFile(
        relativePath: String,
        data: ByteArray,
        binding: SaveFolderBinding?,
        fallbackDir: File,
        lastModifiedMs: Long? = null,
    ) {
        val sanitizedRel = relativePath.trimStart('/').replace('\\', '/')
        val treeUriStr = binding?.treeUri
        if (!treeUriStr.isNullOrBlank()) {
            val rootDoc = DocumentFile.fromTreeUri(context, Uri.parse(treeUriStr))
            if (rootDoc != null && rootDoc.isDirectory) {
                writeDocumentTreeFile(rootDoc, sanitizedRel, data)
                return
            }
        }
        val targetDir = binding?.directoryPath?.let(::File) ?: fallbackDir
        val outFile = File(targetDir, sanitizedRel)
        outFile.parentFile?.mkdirs()
        outFile.writeBytes(data)
        if (lastModifiedMs != null && lastModifiedMs > 0L) {
            runCatching { outFile.setLastModified(lastModifiedMs) }
        }
    }

    fun deleteLocalFile(
        relativePath: String,
        binding: SaveFolderBinding?,
        fallbackDir: File,
    ): Boolean {
        val sanitizedRel = relativePath.trimStart('/').replace('\\', '/')
        val treeUriStr = binding?.treeUri
        if (!treeUriStr.isNullOrBlank()) {
            val rootDoc = DocumentFile.fromTreeUri(context, Uri.parse(treeUriStr))
            if (rootDoc != null && rootDoc.isDirectory) {
                return deleteDocumentTreeFile(rootDoc, sanitizedRel)
            }
        }
        val targetDir = binding?.directoryPath?.let(::File) ?: fallbackDir
        return deleteLocalFileInDirectory(targetDir, sanitizedRel)
    }

    private fun deleteDocumentTreeFile(
        rootDir: DocumentFile,
        relativePath: String,
    ): Boolean {
        val segments = relativePath.split('/').filter { it.isNotBlank() && it != "." }
        if (segments.isEmpty() || segments.any { it == ".." }) return false
        var current = rootDir
        for (segment in segments.dropLast(1)) {
            current = current.findFile(segment)?.takeIf { it.isDirectory } ?: return false
        }
        val target = current.findFile(segments.last()) ?: return false
        return target.delete()
    }

    private fun collectDocumentTreeFiles(
        dir: DocumentFile,
        prefix: String,
        out: MutableMap<String, LocalSaveFile>,
    ) {
        for (child in dir.listFiles()) {
            val name = child.name ?: continue
            if (name.startsWith(".")) continue
            val rel = if (prefix.isEmpty()) name else "$prefix/$name"
            if (child.isDirectory) {
                collectDocumentTreeFiles(child, rel, out)
            } else if (child.isFile) {
                val uri = child.uri
                val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: continue
                out[rel] =
                    LocalSaveFile(
                        relativePath = rel,
                        sizeBytes = bytes.size.toLong(),
                        lastModifiedMs = child.lastModified(),
                        sha1Hex = Formatters.sha1Bytes(bytes).let { with(Formatters) { it.toHexString() } },
                        bytesProvider = {
                            context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                                ?: error("Unable to read SAF document $rel")
                        },
                    )
            }
        }
    }

    private fun writeDocumentTreeFile(
        rootDir: DocumentFile,
        relativePath: String,
        data: ByteArray,
    ) {
        val segments = relativePath.split('/').filter { it.isNotBlank() }
        if (segments.isEmpty()) return
        var current = rootDir
        for (segment in segments.dropLast(1)) {
            current = current.findFile(segment)?.takeIf { it.isDirectory }
                ?: current.createDirectory(segment)
                ?: error("Failed to create SAF directory $segment")
        }
        val fileName = segments.last()
        val existing = current.findFile(fileName)
        val target =
            existing ?: current.createFile("application/octet-stream", fileName)
                ?: error("Failed to create SAF file $fileName")
        context.contentResolver.openOutputStream(target.uri, "wt")?.use { out ->
            out.write(data)
        } ?: error("Failed to open SAF output stream for $relativePath")
    }
}

data class LocalSaveFile(
    val relativePath: String,
    val sizeBytes: Long,
    val lastModifiedMs: Long,
    val sha1Hex: String,
    val bytesProvider: () -> ByteArray,
)

/**
 * Safely deletes [relativePath] inside [rootDir], blocking path traversal (`..`) and pruning
 * empty parent subdirectories up to (never including) [rootDir].
 */
internal fun isGameDownloadedInDirSet(
    appId: Int,
    gameName: String,
    downloadedDirNames: Set<String>,
): Boolean {
    if (downloadedDirNames.isEmpty()) return false
    val sanitized = Formatters.sanitizeDirectoryName(gameName, fallback = "app_$appId")
    return sanitized in downloadedDirNames ||
        "app_$appId" in downloadedDirNames ||
        GameDetails.CANONICAL_PLATFORMS.any { os -> "${sanitized}_$os" in downloadedDirNames }
}

internal fun scanNonEmptyDirNamesIn(gamesDirs: List<File>): Set<String> {
    val result = HashSet<String>()
    for (gamesDir in gamesDirs) {
        val children = runCatching { gamesDir.listFiles() }.getOrNull() ?: continue
        for (child in children) {
            if (!child.isDirectory || child.name.startsWith(".")) continue
            val hasVisibleContent =
                runCatching {
                    child.listFiles()?.any { !it.name.startsWith(".") } == true
                }.getOrDefault(false)
            if (hasVisibleContent) {
                result += child.name
            }
        }
    }
    return result
}

internal fun deleteLocalFileInDirectory(
    rootDir: File,
    relativePath: String,
): Boolean {
    val sanitized = relativePath.trimStart('/').replace('\\', '/')
    if (sanitized.isBlank()) return false
    val canonicalRoot = runCatching { rootDir.canonicalFile }.getOrElse { return false }
    val target = runCatching { File(canonicalRoot, sanitized).canonicalFile }.getOrElse { return false }
    if (!target.path.startsWith(canonicalRoot.path + File.separator)) {
        return false
    }
    if (!target.exists() || !target.isFile) return false
    val deleted = target.delete()
    if (deleted) {
        var parent = target.parentFile
        while (parent != null && parent != canonicalRoot) {
            val remaining = parent.listFiles()
            if (remaining != null && remaining.isEmpty()) {
                parent.delete()
                parent = parent.parentFile
            } else {
                break
            }
        }
    }
    return deleted
}
