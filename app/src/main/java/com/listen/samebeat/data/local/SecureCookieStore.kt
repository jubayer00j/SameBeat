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
 * Encrypts and stores the signed-in user's full YouTube Music Cookie string strictly locally
 * on-device via Android Keystore + EncryptedSharedPreferences.
 * Cookies are NEVER uploaded to Firebase or shared with any other room member.
 */
class SecureCookieStore(private val context: Context) {

    private val encryptedPrefs: SharedPreferences by lazy { createEncryptedPrefs() }

    private val _status = MutableStateFlow(computeInitialStatus())
    val status: StateFlow<YtMusicStatus> = _status.asStateFlow()

    private fun createEncryptedPrefs(): SharedPreferences {
        return try {
            buildEncryptedPrefs()
        } catch (_: Exception) {
            context.applicationContext.deleteSharedPreferences(SECURE_PREFS_NAME)
            try {
                buildEncryptedPrefs()
            } catch (_: Exception) {
                context.applicationContext.getSharedPreferences(FALLBACK_PREFS_NAME, Context.MODE_PRIVATE)
            }
        }
    }

    @Suppress("DEPRECATION") // Kept on EncryptedSharedPreferences/MasterKey for seamless in-place upgrade of existing encrypted prefs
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
     * Merges and saves CookieManager strings from music.youtube.com and youtube.com.
     * Succeeds only when SAPISID (or __Secure-3PAPISID) and a session cookie (SID/HSID/__Secure-3PSID) exist.
     */
    fun saveFromCookieHeader(cookieHeader: String): Boolean {
        val parsed = parseCookies(cookieHeader)
        val sapisid = parsed["SAPISID"]?.takeIf { it.isNotBlank() }
            ?: parsed["__Secure-3PAPISID"]?.takeIf { it.isNotBlank() }
            ?: return false
        val hasSessionCookie = parsed.containsKey("SID") ||
            parsed.containsKey("HSID") ||
            parsed.containsKey("__Secure-3PSID") ||
            parsed.containsKey("__Secure-1PSID")
        if (!hasSessionCookie) return false

        val normalizedCookieHeader = parsed.entries.joinToString("; ") { (k, v) -> "$k=$v" }

        encryptedPrefs.edit()
            .putString(KEY_COOKIE_HEADER, normalizedCookieHeader)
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

        fun mergeCookieHeaders(vararg headers: String?): String {
            val merged = LinkedHashMap<String, String>()
            headers.forEach { header ->
                if (!header.isNullOrBlank()) {
                    parseCookies(header).forEach { (k, v) -> merged[k] = v }
                }
            }
            return merged.entries.joinToString("; ") { (k, v) -> "$k=$v" }
        }

        fun parseCookies(cookieHeader: String): Map<String, String> {
            val map = LinkedHashMap<String, String>()
            cookieHeader.split(";").forEach { segment ->
                val idx = segment.indexOf('=')
                if (idx > 0) {
                    val key = segment.substring(0, idx).trim()
                    val value = segment.substring(idx + 1).trim()
                    if (key.isNotEmpty() && value.isNotEmpty()) {
                        map[key] = value
                    }
                }
            }
            return map
        }
    }
}
