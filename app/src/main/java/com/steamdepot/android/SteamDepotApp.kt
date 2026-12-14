package com.steamdepot.android

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.os.Build
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.disk.DiskCache
import coil3.disk.directory
import coil3.memory.MemoryCache
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.crossfade
import com.steamdepot.android.cloud.SaveBackupManager
import com.steamdepot.android.cloud.SteamCloudRepository
import com.steamdepot.android.download.DownloadCoordinator
import com.steamdepot.android.download.FastDepotDownloader
import com.steamdepot.android.library.SteamLibraryRepository
import com.steamdepot.android.logging.AppLog
import com.steamdepot.android.steam.SteamAuthManager
import com.steamdepot.android.steam.SteamClientManager
import com.steamdepot.android.steam.SteamSessionStore
import com.steamdepot.android.storage.StorageManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import org.bouncycastle.jce.provider.BouncyCastleProvider
import java.io.File
import java.security.Security
import java.util.concurrent.atomic.AtomicBoolean

class AppContainer(
    application: Application,
) {
    val storageManager = StorageManager(application)
    val sessionStore = SteamSessionStore(application)
    val steamClientManager = SteamClientManager(application)
    val authManager = SteamAuthManager(application, steamClientManager, sessionStore)
    val libraryRepository = SteamLibraryRepository(application, steamClientManager, storageManager)
    val backupManager = SaveBackupManager()
    val cloudRepository = SteamCloudRepository(steamClientManager, storageManager, backupManager)
    val downloadCoordinator =
        DownloadCoordinator(
            context = application,
            verifyExecutor = { request, onProgress ->
                val settings = storageManager.settings.first()
                FastDepotDownloader(
                    clientManager = steamClientManager,
                    libraryRepository = libraryRepository,
                    probeCacheFile = storageManager.cdnProbeCacheFile(),
                ).verifyInstalledFiles(
                    request = request,
                    overrideCellId = settings.downloadRegionCellId,
                    onProgress = onProgress,
                )
            },
        )
}

class SteamDepotApp :
    Application(),
    SingletonImageLoader.Factory {
    companion object {
        const val CHANNEL_DOWNLOADS = "depot_downloads"
        private const val TAG = "App"
        private const val IMAGE_DISK_CACHE_BYTES = 150L * 1024L * 1024L
        private val bcLock = Any()
        private val bcInstalled = AtomicBoolean(false)

        fun ensureBouncyCastleInstalled() {
            if (bcInstalled.get()) return
            synchronized(bcLock) {
                if (bcInstalled.get()) return
                runCatching {
                    Security.removeProvider(BouncyCastleProvider.PROVIDER_NAME)
                    Security.insertProviderAt(BouncyCastleProvider(), 1)
                    bcInstalled.set(true)
                    AppLog.i(TAG, "Registered full BouncyCastle security provider")
                }.onFailure { error ->
                    AppLog.e(TAG, "Failed to install BouncyCastle provider", error)
                }
            }
        }
    }

    private val appInitScope = CoroutineScope(Dispatchers.Default + SupervisorJob())

    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        createNotificationChannels()
        container = AppContainer(this)
        // Warm BouncyCastle off the main thread so first-frame rendering is never blocked
        appInitScope.launch {
            ensureBouncyCastleInstalled()
        }
    }

    override fun newImageLoader(context: PlatformContext): ImageLoader =
        ImageLoader
            .Builder(context)
            .components {
                add(
                    OkHttpNetworkFetcherFactory(
                        callFactory = { container.steamClientManager.httpClient },
                    ),
                )
            }.memoryCache {
                MemoryCache
                    .Builder()
                    .maxSizePercent(context, 0.25)
                    .build()
            }.diskCache {
                DiskCache
                    .Builder()
                    .directory(File(cacheDir, "image_cache"))
                    .maxSizeBytes(IMAGE_DISK_CACHE_BYTES)
                    .build()
            }.crossfade(true)
            .build()

    private fun createNotificationChannels() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel =
                NotificationChannel(
                    CHANNEL_DOWNLOADS,
                    getString(R.string.channel_downloads_name),
                    NotificationManager.IMPORTANCE_LOW,
                ).apply {
                    description = getString(R.string.channel_downloads_desc)
                }
            val nm = getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(channel)
        }
    }
}
