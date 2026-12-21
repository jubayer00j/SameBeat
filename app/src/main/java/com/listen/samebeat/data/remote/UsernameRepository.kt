package com.listen.samebeat.data.remote

import com.google.firebase.database.DataSnapshot
import com.google.firebase.database.DatabaseError
import com.google.firebase.database.MutableData
import com.google.firebase.database.Transaction
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.tasks.await
import kotlin.coroutines.resume

class UsernameTakenException(message: String = "That username is already taken") :
    IllegalStateException(message)

/**
 * Manages globally unique, editable usernames via an atomic lowercase reservation index
 * at /usernames/{normalizedUsername}: "{uid}" in Firebase Realtime Database.
 */
class UsernameRepository(
    private val firebaseManager: FirebaseManager
) {
    suspend fun fetchUsernameForUser(uid: String): String? {
        val db = firebaseManager.database ?: return null
        val safeUid = sanitizeKey(uid)
        return runCatching {
            db.getReference("users").child(safeUid).child("username").get().await()
                .getValue(String::class.java)
                ?.trim()
                ?.takeIf { it.isNotBlank() }
        }.getOrNull()
    }

    /**
     * Atomically reserves [rawUsername] at /usernames/{normalized} using a Firebase transaction.
     * On success, releases the previous reservation [previousUsername] if owned by [uid],
     * and writes /users/{uid}/username.
     */
    suspend fun claimUsername(
        rawUsername: String,
        uid: String,
        previousUsername: String?
    ): Result<String> {
        val validationError = RoomSecurityUtils.validateUsername(rawUsername)
        if (validationError != null) {
            return Result.failure(IllegalArgumentException(validationError))
        }

        val normalized = RoomSecurityUtils.normalizeUsername(rawUsername)
        val prevNormalized = previousUsername?.let { RoomSecurityUtils.normalizeUsername(it) }
            ?.takeIf { it.isNotBlank() }
        val safeUid = sanitizeKey(uid)

        val db = firebaseManager.database
            ?: return Result.success(normalized)

        // 1. Fast-path check + atomic transaction on /usernames/{normalized}
        // Always treat existingOwner == safeUid as success (e.g. after reinstall / re-login)
        val reservationRef = db.getReference("usernames").child(normalized)
        val preExistingOwner = runCatching {
            reservationRef.get().await().getValue(String::class.java)?.trim()
        }.getOrNull()

        if (preExistingOwner != safeUid) {
            val txResult = suspendCancellableCoroutine<Result<Unit>> { cont ->
                reservationRef.runTransaction(object : Transaction.Handler {
                    override fun doTransaction(currentData: MutableData): Transaction.Result {
                        val existingOwner = currentData.value?.toString()?.trim()?.takeIf { it.isNotBlank() }
                        return if (existingOwner == null || existingOwner == safeUid) {
                            currentData.value = safeUid
                            Transaction.success(currentData)
                        } else {
                            Transaction.abort()
                        }
                    }

                    override fun onComplete(
                        error: DatabaseError?,
                        committed: Boolean,
                        currentData: DataSnapshot?
                    ) {
                        if (!cont.isActive) return
                        val finalOwner = currentData?.value?.toString()?.trim()
                        when {
                            finalOwner == safeUid -> cont.resume(Result.success(Unit))
                            error != null -> cont.resume(
                                Result.failure(IllegalStateException(error.message))
                            )
                            !committed -> cont.resume(
                                Result.failure(UsernameTakenException("That username is already taken"))
                            )
                            else -> cont.resume(Result.success(Unit))
                        }
                    }
                })
            }

            if (txResult.isFailure) {
                return Result.failure(txResult.exceptionOrNull() ?: UsernameTakenException())
            }
        }

        // 2. Update /users/{uid}/username
        runCatching {
            db.getReference("users").child(safeUid).child("username").setValue(normalized).await()
        }.onFailure { err ->
            // Roll back newly claimed name if profile update failed
            if (prevNormalized != normalized) {
                runCatching { reservationRef.removeValue() }
            }
            return Result.failure(err)
        }

        // 3. Release old username reservation cleanly (only if different and owned by this uid)
        if (!prevNormalized.isNullOrBlank() && prevNormalized != normalized) {
            runCatching {
                val oldRef = db.getReference("usernames").child(prevNormalized)
                val owner = oldRef.get().await().getValue(String::class.java)
                if (owner == safeUid) {
                    oldRef.removeValue().await()
                }
            }
        }

        return Result.success(normalized)
    }

    private fun sanitizeKey(raw: String): String =
        raw.trim().replace(Regex("[.#$\\[\\]/]"), "_").ifBlank { "guest" }
}
