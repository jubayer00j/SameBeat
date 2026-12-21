package com.listen.samebeat.data.remote

import java.security.MessageDigest
import java.security.SecureRandom

object RoomSecurityUtils {

    private val secureRandom = SecureRandom()
    private val usernameRegex = Regex("^[a-z0-9_]{3,20}$")

    fun generateSaltHex(byteCount: Int = 16): String {
        val bytes = ByteArray(byteCount)
        secureRandom.nextBytes(bytes)
        return bytes.joinToString("") { "%02x".format(it) }
    }

    /**
     * Client-side salted SHA-256 password hash. Plaintext passwords are NEVER stored or transmitted.
     */
    fun hashRoomPassword(salt: String, password: String): String {
        val input = "$salt:$password"
        val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    fun verifyRoomPassword(salt: String, expectedHash: String, inputPassword: String): Boolean {
        if (salt.isBlank() || expectedHash.isBlank() || inputPassword.isEmpty()) return false
        val actual = hashRoomPassword(salt, inputPassword)
        return MessageDigest.isEqual(
            actual.toByteArray(Charsets.UTF_8),
            expectedHash.lowercase().toByteArray(Charsets.UTF_8)
        )
    }

    fun normalizeUsername(raw: String): String = raw.trim().lowercase()

    /**
     * Returns null if valid, or a user-facing inline validation error message.
     */
    fun validateUsername(raw: String): String? {
        val normalized = normalizeUsername(raw)
        return when {
            normalized.length < 3 -> "Username must be at least 3 characters."
            normalized.length > 20 -> "Username must be 20 characters or fewer."
            !usernameRegex.matches(normalized) -> "Use only letters, numbers, and underscores (_)."
            else -> null
        }
    }
}
