package com.steamdepot.android.ui.library

import com.steamdepot.android.library.LibrarySyncKey
import com.steamdepot.android.library.shouldAutoSyncLibrary
import com.steamdepot.android.steam.ConnectionState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LibraryStatePolicyTest {
    @Test
    fun `signed-in user with dropped CM connection shows DISCONNECTED instead of SIGN_IN`() {
        val mode =
            resolveLibraryEmptyMode(
                hasGames = false,
                isSignedIn = true,
                connectionState = ConnectionState.DISCONNECTED,
                isReconnecting = false,
                isAuthBusy = false,
                syncError = null,
            )
        assertEquals(LibraryEmptyMode.DISCONNECTED, mode)
    }

    @Test
    fun `resolves all empty library modes accurately`() {
        assertEquals(
            LibraryEmptyMode.NO_FILTER_MATCHES,
            resolveLibraryEmptyMode(true, false, ConnectionState.DISCONNECTED, false, false, "err"),
        )
        assertEquals(
            LibraryEmptyMode.SIGN_IN,
            resolveLibraryEmptyMode(false, false, ConnectionState.DISCONNECTED, false, false, null),
        )
        assertEquals(
            LibraryEmptyMode.CONNECTING,
            resolveLibraryEmptyMode(false, true, ConnectionState.CONNECTING, false, false, null),
        )
        assertEquals(
            LibraryEmptyMode.CONNECTING,
            resolveLibraryEmptyMode(false, true, ConnectionState.CONNECTED, false, false, null),
        )
        assertEquals(
            LibraryEmptyMode.CONNECTING,
            resolveLibraryEmptyMode(false, true, ConnectionState.DISCONNECTED, isReconnecting = true, false, null),
        )
        assertEquals(
            LibraryEmptyMode.CONNECTING,
            resolveLibraryEmptyMode(false, true, ConnectionState.DISCONNECTED, false, isAuthBusy = true, null),
        )
        assertEquals(
            LibraryEmptyMode.SYNC_ERROR,
            resolveLibraryEmptyMode(false, true, ConnectionState.LOGGED_IN, false, false, "timeout"),
        )
        assertEquals(
            LibraryEmptyMode.EMPTY_LIBRARY,
            resolveLibraryEmptyMode(false, true, ConnectionState.LOGGED_IN, false, false, null),
        )
    }

    @Test
    fun `auto-sync retries after reconnect and late licenses without looping on clean empty sync`() {
        val steamId = 76561198000000001L
        // Initial login with empty library -> sync
        assertTrue(
            shouldAutoSyncLibrary(
                steamId = steamId,
                connectionState = ConnectionState.LOGGED_IN,
                hasLicenses = false,
                isGamesEmpty = true,
                isRefreshing = false,
                lastCleanSyncKey = null,
            ),
        )
        // While disconnected -> do not sync
        assertFalse(
            shouldAutoSyncLibrary(
                steamId = steamId,
                connectionState = ConnectionState.DISCONNECTED,
                hasLicenses = false,
                isGamesEmpty = true,
                isRefreshing = false,
                lastCleanSyncKey = null,
            ),
        )
        // Clean empty sync completed without licenses -> do not loop
        val cleanNoLicenses = LibrarySyncKey(steamId = steamId, hasLicenses = false)
        assertFalse(
            shouldAutoSyncLibrary(
                steamId = steamId,
                connectionState = ConnectionState.LOGGED_IN,
                hasLicenses = false,
                isGamesEmpty = true,
                isRefreshing = false,
                lastCleanSyncKey = cleanNoLicenses,
            ),
        )
        // Licenses arrive later -> sync once more
        assertTrue(
            shouldAutoSyncLibrary(
                steamId = steamId,
                connectionState = ConnectionState.LOGGED_IN,
                hasLicenses = true,
                isGamesEmpty = true,
                isRefreshing = false,
                lastCleanSyncKey = cleanNoLicenses,
            ),
        )
        // Clean empty sync with licenses -> stop looping
        val cleanWithLicenses = LibrarySyncKey(steamId = steamId, hasLicenses = true)
        assertFalse(
            shouldAutoSyncLibrary(
                steamId = steamId,
                connectionState = ConnectionState.LOGGED_IN,
                hasLicenses = true,
                isGamesEmpty = true,
                isRefreshing = false,
                lastCleanSyncKey = cleanWithLicenses,
            ),
        )
        // While already refreshing -> skip
        assertFalse(
            shouldAutoSyncLibrary(
                steamId = steamId,
                connectionState = ConnectionState.LOGGED_IN,
                hasLicenses = true,
                isGamesEmpty = true,
                isRefreshing = true,
                lastCleanSyncKey = null,
            ),
        )
    }
}
