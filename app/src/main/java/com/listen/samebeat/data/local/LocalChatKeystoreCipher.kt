package com.listen.samebeat.data.local

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import com.listen.samebeat.data.remote.RoomCryptoHelper
import java.security.KeyStore
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

interface LocalFieldCipher {
    fun encrypt(plain: String): String
    fun decrypt(stored: String): String
    fun saveRoomSessionKey(roomCode: String, key: ByteArray) = Unit
    fun loadRoomSessionKey(roomCode: String): ByteArray? = null
    fun deleteRoomSessionKey(roomCode: String) = Unit
}

/**
 * Encrypts sensitive room chat text fields at rest in Room DB using an Android Keystore
 * AES-256-GCM key, and stores unwrapped room session keys locally in private storage
 * encrypted by the same key so password-protected room reconnects succeed cleanly.
 */
class AndroidKeystoreChatCipher(context: Context) : LocalFieldCipher {

    private val appContext = context.applicationContext
    private val roomKeysPrefs: SharedPreferences by lazy {
        appContext.getSharedPreferences(ROOM_KEYS_PREFS, Context.MODE_PRIVATE)
    }

    @Volatile
    private var cachedKeystoreKey: SecretKey? = null

    @Volatile
    private var cachedSoftwareFallbackKey: ByteArray? = null

    @Volatile
    private var keystoreUnavailable: Boolean = false

    private val b64Encoder: Base64.Encoder = Base64.getEncoder().withoutPadding()
    private val b64Decoder: Base64.Decoder = Base64.getDecoder()

    override fun encrypt(plain: String): String {
        if (plain.isEmpty()) return ""
        return runCatching {
            val keystoreKey = getOrCreateKeystoreKey()
            if (keystoreKey != null) {
                val cipher = Cipher.getInstance(AES_GCM_TRANSFORM)
                // Do NOT pass an explicit IV when setRandomizedEncryptionRequired(true) is set.
                cipher.init(Cipher.ENCRYPT_MODE, keystoreKey)
                val iv = cipher.iv
                val ct = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
                return@runCatching "$ENC_PREFIX${b64Encoder.encodeToString(iv)}:${b64Encoder.encodeToString(ct)}"
            }
            val fallbackKey = getOrCreateSoftwareFallbackKey()
            val env = RoomCryptoHelper.encryptString(plain, fallbackKey)
            "$ENC_PREFIX${env.ivBase64}:${env.ciphertextBase64}"
        }.getOrElse {
            plain
        }
    }

    override fun decrypt(stored: String): String {
        if (stored.isEmpty() || !stored.startsWith(ENC_PREFIX)) return stored
        val parts = stored.removePrefix(ENC_PREFIX).split(":")
        if (parts.size != 2 || parts[0].isBlank() || parts[1].isBlank()) return ""
        return runCatching {
            val keystoreKey = getOrCreateKeystoreKey()
            if (keystoreKey != null) {
                val iv = b64Decoder.decode(parts[0])
                val ct = b64Decoder.decode(parts[1])
                val cipher = Cipher.getInstance(AES_GCM_TRANSFORM)
                cipher.init(Cipher.DECRYPT_MODE, keystoreKey, GCMParameterSpec(GCM_TAG_BITS, iv))
                return@runCatching String(cipher.doFinal(ct), Charsets.UTF_8)
            }
            val fallbackKey = getOrCreateSoftwareFallbackKey()
            RoomCryptoHelper.decryptString(
                RoomCryptoHelper.EncryptedEnvelope(parts[0], parts[1]),
                fallbackKey
            )
        }.getOrElse {
            ""
        }
    }

    override fun saveRoomSessionKey(roomCode: String, key: ByteArray) {
        val code = roomCode.trim().uppercase()
        if (code.isBlank() || key.size != RoomCryptoHelper.KEY_SIZE_BYTES) return
        val encoded = b64Encoder.encodeToString(key)
        roomKeysPrefs.edit().putString(keyForRoom(code), encrypt(encoded)).apply()
    }

    override fun loadRoomSessionKey(roomCode: String): ByteArray? {
        val code = roomCode.trim().uppercase()
        if (code.isBlank()) return null
        val stored = roomKeysPrefs.getString(keyForRoom(code), null)?.takeIf { it.isNotBlank() } ?: return null
        return runCatching {
            val decodedB64 = decrypt(stored)
            if (decodedB64.isBlank()) return@runCatching null
            b64Decoder.decode(decodedB64).takeIf { it.size == RoomCryptoHelper.KEY_SIZE_BYTES }
        }.getOrNull()
    }

    override fun deleteRoomSessionKey(roomCode: String) {
        val code = roomCode.trim().uppercase()
        if (code.isBlank()) return
        roomKeysPrefs.edit().remove(keyForRoom(code)).apply()
    }

    private fun getOrCreateKeystoreKey(): SecretKey? {
        if (keystoreUnavailable) return null
        cachedKeystoreKey?.let { return it }
        return synchronized(this) {
            if (keystoreUnavailable) return@synchronized null
            cachedKeystoreKey?.let { return@synchronized it }
            runCatching {
                val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
                val existing = ks.getKey(KEY_ALIAS, null) as? SecretKey
                if (existing != null) {
                    cachedKeystoreKey = existing
                    return@runCatching existing
                }
                val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
                val spec = KeyGenParameterSpec.Builder(
                    KEY_ALIAS,
                    KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
                )
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .setRandomizedEncryptionRequired(true)
                    .build()
                generator.init(spec)
                generator.generateKey().also { cachedKeystoreKey = it }
            }.getOrElse {
                keystoreUnavailable = true
                null
            }
        }
    }

    private fun getOrCreateSoftwareFallbackKey(): ByteArray {
        cachedSoftwareFallbackKey?.let { return it }
        return synchronized(this) {
            cachedSoftwareFallbackKey?.let { return@synchronized it }
            val prefs = createFallbackKeyPrefs()
            val existing = prefs.getString(KEY_FALLBACK_MASTER, null)?.let { raw ->
                runCatching { b64Decoder.decode(raw) }.getOrNull()
                    ?.takeIf { it.size == RoomCryptoHelper.KEY_SIZE_BYTES }
            }
            if (existing != null) {
                cachedSoftwareFallbackKey = existing
                return@synchronized existing
            }
            val generated = RoomCryptoHelper.generateRoomKey()
            prefs.edit().putString(KEY_FALLBACK_MASTER, b64Encoder.encodeToString(generated)).apply()
            cachedSoftwareFallbackKey = generated
            generated
        }
    }

    @Suppress("DEPRECATION") // Kept on EncryptedSharedPreferences/MasterKey for seamless in-place upgrade of existing fallback prefs
    private fun createFallbackKeyPrefs(): SharedPreferences {
        return try {
            val masterKey = MasterKey.Builder(appContext)
                .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                .build()
            EncryptedSharedPreferences.create(
                appContext,
                FALLBACK_SECURE_PREFS,
                masterKey,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
            )
        } catch (_: Exception) {
            appContext.getSharedPreferences(FALLBACK_PRIVATE_PREFS, Context.MODE_PRIVATE)
        }
    }

    private fun keyForRoom(code: String): String = "room_key_$code"

    companion object {
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val KEY_ALIAS = "samebeat_room_chat_db_key_v1"
        private const val AES_GCM_TRANSFORM = "AES/GCM/NoPadding"
        private const val GCM_TAG_BITS = 128
        private const val ENC_PREFIX = "enc1:"
        private const val ROOM_KEYS_PREFS = "samebeat_room_keys"
        private const val FALLBACK_SECURE_PREFS = "samebeat_chat_key_fallback_sec"
        private const val FALLBACK_PRIVATE_PREFS = "samebeat_chat_key_fallback_priv"
        private const val KEY_FALLBACK_MASTER = "master_key_b64"
    }
}
