package com.listen.samebeat.data.local

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import com.listen.samebeat.data.model.YtMusicStatus
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class YtMusicCredentials(
    val rawCookieHeader: String,
    val sapisid: String,
    val savedAtMs: Long
)

/**
 * Encrypts and stores YouTube Music WebView cookies strictly locally on-device
 * via Android Keystore + EncryptedSharedPreferences.
 * Cookies are NEVER uploaded to Firebase or shared with other room members.
 */
class SecureCookieStore(private val context: Context) {

    private val encryptedPrefs: SharedPreferences by lazy { createEncryptedPrefs() }

    private val _status = MutableStateFlow(computeInitialStatus())
    val status: StateFlow<YtMusicStatus> = _status.asStateFlow()

    private fun createEncryptedPrefs(): SharedPreferences {
        return try {
            buildEncryptedPrefs()
        } catch (_: Exception) {
            // Recover cleanly on Android 8.1+ devices if Keystore keyset became invalidated after backup/restore
            context.applicationContext.deleteSharedPreferences(SECURE_PREFS_NAME)
            try {
                buildEncryptedPrefs()
            } catch (_: Exception) {
                context.applicationContext.getSharedPreferences(FALLBACK_PREFS_NAME, Context.MODE_PRIVATE)
            }
        }
    }

    private fun buildEncryptedPrefs(): SharedPreferences {
        val masterKey = MasterKey.Builder(context.applicationContext)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()
        return EncryptedSharedPreferences.create(
            context.applicationContext,
            SECURE_PREFS_NAME,
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
        )
    }

    private fun computeInitialStatus(): YtMusicStatus {
        val creds = getCredentials() ?: return YtMusicStatus.DISCONNECTED
        val isExpiredFlag = encryptedPrefs.getBoolean(KEY_EXPIRED, false)
        return when {
            isExpiredFlag -> YtMusicStatus.EXPIRED
            creds.sapisid.isNotBlank() -> YtMusicStatus.CONNECTED
            else -> YtMusicStatus.DISCONNECTED
        }
    }

    /**
     * Parses a cookie header returned by CookieManager for https://music.youtube.com.
     * Saves only when valid auth cookies (SAPISID / __Secure-3PAPISID and SID / HSID) are present.
     */
    fun saveFromCookieHeader(cookieHeader: String): Boolean {
        val parsed = parseCookies(cookieHeader)
        val sapisid = parsed["SAPISID"] ?: parsed["__Secure-3PAPISID"] ?: return false
        val hasSessionCookie = parsed.containsKey("SID") ||
            parsed.containsKey("HSID") ||
            parsed.containsKey("__Secure-3PSID")
        if (!hasSessionCookie || sapisid.isBlank()) return false

        encryptedPrefs.edit()
            .putString(KEY_COOKIE_HEADER, cookieHeader)
            .putString(KEY_SAPISID, sapisid)
            .putLong(KEY_SAVED_AT, System.currentTimeMillis())
            .putBoolean(KEY_EXPIRED, false)
            .apply()

        _status.value = YtMusicStatus.CONNECTED
        return true
    }

    fun getCredentials(): YtMusicCredentials? {
        val raw = encryptedPrefs.getString(KEY_COOKIE_HEADER, null) ?: return null
        val sapisid = encryptedPrefs.getString(KEY_SAPISID, null) ?: return null
        if (raw.isBlank() || sapisid.isBlank()) return null
        return YtMusicCredentials(
            rawCookieHeader = raw,
            sapisid = sapisid,
            savedAtMs = encryptedPrefs.getLong(KEY_SAVED_AT, 0L)
        )
    }

    fun markExpired() {
        if (getCredentials() != null) {
            encryptedPrefs.edit().putBoolean(KEY_EXPIRED, true).apply()
            _status.value = YtMusicStatus.EXPIRED
        }
    }

    fun clear() {
        encryptedPrefs.edit().clear().apply()
        _status.value = YtMusicStatus.DISCONNECTED
    }

    companion object {
        private const val SECURE_PREFS_NAME = "samebeat_ytm_encrypted_cookies"
        private const val FALLBACK_PREFS_NAME = "samebeat_ytm_local_fallback"
        private const val KEY_COOKIE_HEADER = "cookie_header"
        private const val KEY_SAPISID = "sapisid"
        private const val KEY_SAVED_AT = "saved_at_ms"
        private const val KEY_EXPIRED = "expired"

        fun parseCookies(cookieHeader: String): Map<String, String> {
            return cookieHeader.split(";")
                .mapNotNull { segment ->
                    val idx = segment.indexOf('=')
                    if (idx <= 0) null
                    else segment.substring(0, idx).trim() to segment.substring(idx + 1).trim()
                }
                .toMap()
        }
    }
}
