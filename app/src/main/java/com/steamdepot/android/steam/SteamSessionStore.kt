package com.steamdepot.android.steam

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.steamdepot.android.logging.AppLog
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

private val Context.sessionDataStore: DataStore<Preferences> by preferencesDataStore(name = "steam_depot_session")

@Serializable
data class SavedSteamSession(
    val username: String,
    val refreshToken: String,
    val steamId: Long = 0L,
    val guardData: String? = null,
)

class SteamSessionStore(
    private val context: Context,
) {
    companion object {
        private const val TAG = "SessionStore"
        private const val KEYSTORE_PROVIDER = "AndroidKeyStore"
        private const val KEY_ALIAS = "steam_depot_session_aes_key"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val GCM_TAG_BITS = 128
        private const val IV_LENGTH_BYTES = 12
        private const val HINT_PREFS_NAME = "steam_depot_session_hint"
        private const val KEY_HAS_SESSION_HINT = "has_saved_session"
        private const val KEY_SAVED_USERNAME = "saved_username"
        private const val KEY_LOGIN_ID = "steam_login_id"
        private val KEY_ENCRYPTED_SESSION = stringPreferencesKey("encrypted_session_v1")

        private val json =
            Json {
                ignoreUnknownKeys = true
            }
    }

    private val hintPrefs = context.getSharedPreferences(HINT_PREFS_NAME, Context.MODE_PRIVATE)
    private val loginIdLock = Any()

    val sessionFlow: Flow<SavedSteamSession?> =
        context.sessionDataStore.data.map { prefs ->
            val blob = prefs[KEY_ENCRYPTED_SESSION] ?: return@map null
            decryptSession(blob)
        }

    fun hasSavedSessionSync(): Boolean = hintPrefs.getBoolean(KEY_HAS_SESSION_HINT, false)

    fun savedUsernameSync(): String? = hintPrefs.getString(KEY_SAVED_USERNAME, null)?.takeIf { it.isNotBlank() }

    /**
     * Returns a persistent, non-zero per-install Steam login ID so WebSocket sessions (which report
     * local IP 0.0.0.0) never collide with other SteamKit2/JavaSteam clients on the same account.
     */
    fun getOrCreateLoginId(): Int =
        synchronized(loginIdLock) {
            val existing = hintPrefs.getInt(KEY_LOGIN_ID, 0)
            if (existing != 0) return@synchronized existing
            val generated = SecureRandom().nextInt(Int.MAX_VALUE - 1) + 1
            hintPrefs.edit().putInt(KEY_LOGIN_ID, generated).apply()
            generated
        }

    fun clearSessionHintSync() {
        hintPrefs
            .edit()
            .putBoolean(KEY_HAS_SESSION_HINT, false)
            .remove(KEY_SAVED_USERNAME)
            .apply()
    }

    /**
     * Resolves whether a valid encrypted Steam session exists and syncs the fast synchronous hint
     * (handles seamless upgrade from installs created before the hint existed).
     */
    suspend fun resolveHasSavedSession(): Boolean {
        val session = loadSession()
        if (session != null) {
            hintPrefs
                .edit()
                .putBoolean(KEY_HAS_SESSION_HINT, true)
                .putString(KEY_SAVED_USERNAME, session.username)
                .apply()
            return true
        }
        clearSessionHintSync()
        return false
    }

    suspend fun loadSession(): SavedSteamSession? {
        val prefs = context.sessionDataStore.data.first()
        val blob = prefs[KEY_ENCRYPTED_SESSION]
        if (blob == null) {
            if (hasSavedSessionSync()) {
                clearSessionHintSync()
            }
            return null
        }
        val decoded = decryptSession(blob)
        if (decoded == null) {
            AppLog.w(TAG, "Clearing unreadable saved Steam session and stale hint")
            clearSession()
            return null
        }
        if (savedUsernameSync() != decoded.username || !hasSavedSessionSync()) {
            hintPrefs
                .edit()
                .putBoolean(KEY_HAS_SESSION_HINT, true)
                .putString(KEY_SAVED_USERNAME, decoded.username)
                .apply()
        }
        return decoded
    }

    suspend fun saveSession(session: SavedSteamSession) {
        val plaintext = json.encodeToString(session).toByteArray(Charsets.UTF_8)
        val encrypted = encrypt(plaintext)
        context.sessionDataStore.edit { prefs ->
            prefs[KEY_ENCRYPTED_SESSION] = encrypted
        }
        hintPrefs
            .edit()
            .putBoolean(KEY_HAS_SESSION_HINT, true)
            .putString(KEY_SAVED_USERNAME, session.username)
            .apply()
        AppLog.i(TAG, "Saved encrypted session for ${session.username.take(2)}***")
    }

    suspend fun clearSession() {
        clearSessionHintSync()
        context.sessionDataStore.edit { prefs ->
            prefs.remove(KEY_ENCRYPTED_SESSION)
        }
        AppLog.i(TAG, "Cleared saved Steam session")
    }

    private fun getOrCreateKey(): SecretKey {
        val keyStore = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
        val existing = keyStore.getEntry(KEY_ALIAS, null) as? KeyStore.SecretKeyEntry
        if (existing != null) return existing.secretKey

        val keyGenerator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE_PROVIDER)
        val spec =
            KeyGenParameterSpec
                .Builder(
                    KEY_ALIAS,
                    KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
                ).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        keyGenerator.init(spec)
        return keyGenerator.generateKey()
    }

    private fun encrypt(plaintext: ByteArray): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        val iv = cipher.iv
        val ciphertext = cipher.doFinal(plaintext)
        val combined = ByteArray(iv.size + ciphertext.size)
        System.arraycopy(iv, 0, combined, 0, iv.size)
        System.arraycopy(ciphertext, 0, combined, iv.size, ciphertext.size)
        return Base64.encodeToString(combined, Base64.NO_WRAP)
    }

    private fun decryptSession(encoded: String): SavedSteamSession? =
        runCatching {
            val combined = Base64.decode(encoded, Base64.NO_WRAP)
            if (combined.size <= IV_LENGTH_BYTES) return null
            val iv = combined.copyOfRange(0, IV_LENGTH_BYTES)
            val ciphertext = combined.copyOfRange(IV_LENGTH_BYTES, combined.size)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(GCM_TAG_BITS, iv))
            val plaintext = cipher.doFinal(ciphertext).toString(Charsets.UTF_8)
            json.decodeFromString<SavedSteamSession>(plaintext)
        }.onFailure { error ->
            AppLog.w(TAG, "Failed to decrypt saved session", error)
        }.getOrNull()
}
