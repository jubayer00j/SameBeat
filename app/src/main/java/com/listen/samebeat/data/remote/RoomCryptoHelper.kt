package com.listen.samebeat.data.remote

import java.nio.ByteBuffer
import java.security.GeneralSecurityException
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Pure standard `javax.crypto` AES-256-GCM encryption helper for ephemeral room chat.
 * Uses `java.util.Base64` (`minSdk = 26`) and zero external crypto dependencies so it stays
 * fast on Android 8.1 (3 GB RAM) and directly testable on the JVM.
 *
 * Room key-exchange scheme (preserving seamless `SB-XXXXX` share-code UX):
 * - When creating a room, the host generates a random 256-bit AES session key via [generateRoomKey]
 *   and a random 16-byte `chatKeySalt` via [generateSaltHex].
 * - The session key is wrapped with AES-256-GCM using an HKDF-SHA256 key derived from
 *   `roomCode + roomPassword + chatKeySalt`, and stored under `rooms/{code}/meta/wrappedChatKey`
 *   alongside `rooms/{code}/meta/chatKeySalt` (NOT the plaintext session key).
 *   - For password-protected rooms, the un-uploaded room password acts as the wrapping secret,
 *     providing true end-to-end encryption against RTDB inspection.
 *   - For open rooms (`roomPassword == ""`), the salt + wrapped key allows instant joining via
 *     existing `SB-XXXXX` room codes without changing the share UX, and invite links may also
 *     supply an optional out-of-band key parameter (`#k=` or `?k=` base64url 32-byte key).
 */
object RoomCryptoHelper {
    const val KEY_SIZE_BYTES = 32
    const val GCM_IV_BYTES = 12
    const val GCM_TAG_BITS = 128
    const val FRAME_MAGIC_VERSION: Byte = 1

    private const val AES_GCM_TRANSFORM = "AES/GCM/NoPadding"
    private const val HMAC_SHA256 = "HmacSHA256"
    private const val WRAP_INFO = "samebeat-room-key-wrap-v1"
    private const val WRAP_PREFIX = "v1:"
    private const val MAX_FRAME_JSON_BYTES = 64 * 1024

    private val secureRandom = SecureRandom()
    private val b64Encoder: Base64.Encoder = Base64.getEncoder().withoutPadding()
    private val b64Decoder: Base64.Decoder = Base64.getDecoder()
    private val b64UrlDecoder: Base64.Decoder = Base64.getUrlDecoder()

    data class EncryptedEnvelope(
        val ivBase64: String,
        val ciphertextBase64: String
    )

    fun generateRoomKey(): ByteArray = ByteArray(KEY_SIZE_BYTES).also { secureRandom.nextBytes(it) }

    fun generateSaltHex(byteCount: Int = 16): String {
        val bytes = ByteArray(byteCount.coerceAtLeast(16))
        secureRandom.nextBytes(bytes)
        return bytes.joinToString("") { "%02x".format(it) }
    }

    /**
     * Derives a 256-bit key-wrapping key using single-block HKDF-SHA256.
     */
    fun deriveKeyWrapKey(
        roomCode: String,
        saltHex: String,
        roomPassword: String = ""
    ): ByteArray {
        val normalizedCode = roomCode.trim().uppercase()
        val ikm = "$normalizedCode:$roomPassword".toByteArray(Charsets.UTF_8)
        val salt = saltHex.trim().toByteArray(Charsets.UTF_8)
        // HKDF-Extract
        val prk = hmacSha256(key = if (salt.isEmpty()) ByteArray(KEY_SIZE_BYTES) else salt, data = ikm)
        // HKDF-Expand (T(1) = HMAC-SHA256(PRK, info || 0x01)) -> 32 bytes
        val infoBytes = WRAP_INFO.toByteArray(Charsets.UTF_8)
        val expandInput = ByteArray(infoBytes.size + 1)
        System.arraycopy(infoBytes, 0, expandInput, 0, infoBytes.size)
        expandInput[infoBytes.size] = 0x01
        return hmacSha256(key = prk, data = expandInput)
    }

    /**
     * Wraps a 32-byte room session key into `"v1:{ivBase64}:{ctBase64}"` bound via AAD to [roomCode].
     */
    fun wrapRoomKey(
        sessionKey: ByteArray,
        roomCode: String,
        saltHex: String,
        roomPassword: String = ""
    ): String {
        require(sessionKey.size == KEY_SIZE_BYTES) { "Session key must be $KEY_SIZE_BYTES bytes" }
        val normalizedCode = roomCode.trim().uppercase()
        val kek = deriveKeyWrapKey(normalizedCode, saltHex, roomPassword)
        val env = encrypt(sessionKey, kek, aad = normalizedCode)
        return "$WRAP_PREFIX${env.ivBase64}:${env.ciphertextBase64}"
    }

    /**
     * Unwraps `"v1:{ivBase64}:{ctBase64}"` back into the 32-byte room session key, or returns `null`
     * if the password/AAD is wrong or the wrapped value is malformed/tampered.
     */
    fun unwrapRoomKey(
        wrapped: String,
        roomCode: String,
        saltHex: String,
        roomPassword: String = ""
    ): ByteArray? {
        if (!wrapped.startsWith(WRAP_PREFIX)) return null
        val parts = wrapped.removePrefix(WRAP_PREFIX).split(":")
        if (parts.size != 2 || parts[0].isBlank() || parts[1].isBlank()) return null
        return runCatching {
            val normalizedCode = roomCode.trim().uppercase()
            val kek = deriveKeyWrapKey(normalizedCode, saltHex, roomPassword)
            val raw = decrypt(EncryptedEnvelope(parts[0], parts[1]), kek, aad = normalizedCode)
            raw.takeIf { it.size == KEY_SIZE_BYTES }
        }.getOrNull()
    }

    /**
     * Decodes an optional out-of-band base64url 256-bit room key (e.g. from an invite link fragment).
     */
    fun decodeOutOfBandKey(rawBase64Url: String?): ByteArray? {
        val clean = rawBase64Url?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return runCatching {
            val decoded = b64UrlDecoder.decode(clean)
            decoded.takeIf { it.size == KEY_SIZE_BYTES }
        }.getOrNull()
    }

    /**
     * Deterministic fallback key strictly for pre-v2.1.8 rooms lacking `meta/wrappedChatKey`.
     */
    fun deriveLegacyFallbackKey(roomCode: String, hostUid: String): ByteArray {
        val normalized = roomCode.trim().uppercase()
        val digest = java.security.MessageDigest.getInstance("SHA-256")
        return digest.digest("samebeat-legacy-v1:$normalized:${hostUid.trim()}".toByteArray(Charsets.UTF_8))
    }

    fun encrypt(
        plaintext: ByteArray,
        key: ByteArray,
        aad: String? = null
    ): EncryptedEnvelope {
        if (key.size != KEY_SIZE_BYTES) {
            throw IllegalArgumentException("Expected $KEY_SIZE_BYTES-byte AES-256 key, got ${key.size}")
        }
        val iv = ByteArray(GCM_IV_BYTES).also { secureRandom.nextBytes(it) }
        val cipher = Cipher.getInstance(AES_GCM_TRANSFORM)
        cipher.init(
            Cipher.ENCRYPT_MODE,
            SecretKeySpec(key, "AES"),
            GCMParameterSpec(GCM_TAG_BITS, iv)
        )
        if (!aad.isNullOrEmpty()) {
            cipher.updateAAD(aad.toByteArray(Charsets.UTF_8))
        }
        val ciphertext = cipher.doFinal(plaintext)
        return EncryptedEnvelope(
            ivBase64 = b64Encoder.encodeToString(iv),
            ciphertextBase64 = b64Encoder.encodeToString(ciphertext)
        )
    }

    fun decrypt(
        envelope: EncryptedEnvelope,
        key: ByteArray,
        aad: String? = null
    ): ByteArray {
        if (key.size != KEY_SIZE_BYTES) {
            throw IllegalArgumentException("Expected $KEY_SIZE_BYTES-byte AES-256 key, got ${key.size}")
        }
        val iv = try {
            b64Decoder.decode(envelope.ivBase64)
        } catch (e: IllegalArgumentException) {
            throw GeneralSecurityException("Invalid IV encoding", e)
        }
        if (iv.size != GCM_IV_BYTES) {
            throw GeneralSecurityException("Invalid GCM IV length: ${iv.size}")
        }
        val ciphertext = try {
            b64Decoder.decode(envelope.ciphertextBase64)
        } catch (e: IllegalArgumentException) {
            throw GeneralSecurityException("Invalid ciphertext encoding", e)
        }
        val cipher = Cipher.getInstance(AES_GCM_TRANSFORM)
        cipher.init(
            Cipher.DECRYPT_MODE,
            SecretKeySpec(key, "AES"),
            GCMParameterSpec(GCM_TAG_BITS, iv)
        )
        if (!aad.isNullOrEmpty()) {
            cipher.updateAAD(aad.toByteArray(Charsets.UTF_8))
        }
        return cipher.doFinal(ciphertext)
    }

    fun encryptString(plaintext: String, key: ByteArray, aad: String? = null): EncryptedEnvelope =
        encrypt(plaintext.toByteArray(Charsets.UTF_8), key, aad)

    fun decryptString(envelope: EncryptedEnvelope, key: ByteArray, aad: String? = null): String =
        String(decrypt(envelope, key, aad), Charsets.UTF_8)

    /**
     * Packs `[1-byte version=1][4-byte big-endian jsonLen][jsonUtf8][binaryPayload]` so WebP bytes
     * are encrypted directly as binary instead of double-Base64-encoding inside JSON.
     */
    fun packFrame(jsonMeta: String, binaryPayload: ByteArray = ByteArray(0)): ByteArray {
        val jsonBytes = jsonMeta.toByteArray(Charsets.UTF_8)
        require(jsonBytes.size <= MAX_FRAME_JSON_BYTES) { "Frame metadata exceeds $MAX_FRAME_JSON_BYTES bytes" }
        val buf = ByteBuffer.allocate(1 + 4 + jsonBytes.size + binaryPayload.size)
        buf.put(FRAME_MAGIC_VERSION)
        buf.putInt(jsonBytes.size)
        buf.put(jsonBytes)
        if (binaryPayload.isNotEmpty()) {
            buf.put(binaryPayload)
        }
        return buf.array()
    }

    fun unpackFrame(frame: ByteArray): Pair<String, ByteArray> {
        if (frame.size < 5) {
            throw GeneralSecurityException("Truncated encrypted frame (${frame.size} bytes)")
        }
        val buf = ByteBuffer.wrap(frame)
        val version = buf.get()
        if (version != FRAME_MAGIC_VERSION) {
            throw GeneralSecurityException("Unsupported frame version: $version")
        }
        val jsonLen = buf.int
        if (jsonLen < 0 || jsonLen > MAX_FRAME_JSON_BYTES || jsonLen > buf.remaining()) {
            throw GeneralSecurityException("Invalid frame JSON length: $jsonLen")
        }
        val jsonBytes = ByteArray(jsonLen)
        buf.get(jsonBytes)
        val binaryBytes = ByteArray(buf.remaining())
        if (binaryBytes.isNotEmpty()) {
            buf.get(binaryBytes)
        }
        return String(jsonBytes, Charsets.UTF_8) to binaryBytes
    }

    private fun hmacSha256(key: ByteArray, data: ByteArray): ByteArray {
        val mac = Mac.getInstance(HMAC_SHA256)
        mac.init(SecretKeySpec(key, HMAC_SHA256))
        return mac.doFinal(data)
    }
}
