package com.steamdepot.android

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.os.Build
import com.steamdepot.android.cloud.SaveBackupManager
import com.steamdepot.android.cloud.SteamCloudRepository
import com.steamdepot.android.download.DownloadCoordinator
import com.steamdepot.android.library.SteamLibraryRepository
import com.steamdepot.android.logging.AppLog
import com.steamdepot.android.steam.SteamAuthManager
import com.steamdepot.android.steam.SteamClientManager
import com.steamdepot.android.steam.SteamSessionStore
import com.steamdepot.android.storage.StorageManager
import org.bouncycastle.jce.provider.BouncyCastleProvider
import java.security.Security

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
    val downloadCoordinator = DownloadCoordinator(application)
}

class SteamDepotApp : Application() {
    companion object {
        const val CHANNEL_DOWNLOADS = "depot_downloads"
        private const val TAG = "App"
    }

    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        installFullBouncyCastleProvider()
        createNotificationChannels()
        container = AppContainer(this)
    }

    private fun installFullBouncyCastleProvider() {
        runCatching {
            Security.removeProvider(BouncyCastleProvider.PROVIDER_NAME)
            Security.insertProviderAt(BouncyCastleProvider(), 1)
            AppLog.i(TAG, "Registered full BouncyCastle security provider")
        }.onFailure { error ->
            AppLog.e(TAG, "Failed to install BouncyCastle provider", error)
        }
    }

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
