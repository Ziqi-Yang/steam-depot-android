package com.steamdepot.android

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.steamdepot.android.storage.StorageSettings
import com.steamdepot.android.ui.navigation.SteamDepotRoot
import com.steamdepot.android.ui.theme.SteamDepotTheme
import com.steamdepot.android.ui.theme.resolveDarkTheme

class MainActivity : ComponentActivity() {
    private val notificationPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { _ ->
            // Foreground notification works gracefully even if declined
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        requestNotificationPermissionIfNeeded()

        val container = (application as SteamDepotApp).container
        setContent {
            val settings by container.storageManager.settings.collectAsStateWithLifecycle(
                initialValue = StorageSettings(),
            )
            val isDark = resolveDarkTheme(settings.themeMode)
            var forceDarkStatusBar by remember { mutableStateOf(false) }
            val darkStatusBar = isDark || forceDarkStatusBar

            DisposableEffect(isDark, darkStatusBar) {
                enableEdgeToEdge(
                    statusBarStyle =
                        if (darkStatusBar) {
                            SystemBarStyle.dark(Color.TRANSPARENT)
                        } else {
                            SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
                        },
                    navigationBarStyle =
                        if (isDark) {
                            SystemBarStyle.dark(Color.TRANSPARENT)
                        } else {
                            SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
                        },
                )
                onDispose {}
            }

            SteamDepotTheme(
                darkTheme = isDark,
                useDynamicColor = settings.useDynamicColor,
                amoledDark = settings.amoledDark,
            ) {
                SteamDepotRoot(
                    container = container,
                    onDarkStatusBarOverride = { forceDarkStatusBar = it },
                )
            }
        }
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted =
                ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) ==
                    PackageManager.PERMISSION_GRANTED
            if (!granted) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }
}
