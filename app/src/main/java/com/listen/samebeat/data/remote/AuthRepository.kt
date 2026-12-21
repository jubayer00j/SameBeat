package com.listen.samebeat.data.remote

import android.content.Context
import com.google.firebase.auth.EmailAuthProvider
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseAuthInvalidCredentialsException
import com.google.firebase.auth.FirebaseAuthInvalidUserException
import com.google.firebase.auth.FirebaseAuthUserCollisionException
import com.google.firebase.auth.FirebaseAuthWeakPasswordException
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.GoogleAuthProvider
import com.google.firebase.auth.UserProfileChangeRequest
import com.listen.samebeat.data.local.PreferencesRepository
import com.listen.samebeat.data.model.AuthProviderType
import com.listen.samebeat.data.model.UserProfile
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.tasks.await
import java.util.UUID

sealed class AuthResult {
    data class Success(val profile: UserProfile, val message: String? = null) : AuthResult()
    data class Error(val message: String) : AuthResult()
}

class AuthRepository(
    private val context: Context,
    private val firebaseManager: FirebaseManager,
    private val preferencesRepository: PreferencesRepository
) {
    private val auth: FirebaseAuth? get() = firebaseManager.auth

    private val localGuestUid: String by lazy {
        val prefs = context.getSharedPreferences("samebeat_local_auth", Context.MODE_PRIVATE)
        prefs.getString("guest_uid", null) ?: "guest_${UUID.randomUUID().toString().take(8)}".also {
            prefs.edit().putString("guest_uid", it).apply()
        }
    }

    private val _currentUser = MutableStateFlow(buildInitialProfile())
    val currentUser: StateFlow<UserProfile> = _currentUser.asStateFlow()

    private val _isAuthInitialized = MutableStateFlow(auth == null)
    val isAuthInitialized: StateFlow<Boolean> = _isAuthInitialized.asStateFlow()

    val isFirebaseConfigured: Boolean get() = firebaseManager.isAvailable && auth != null

    init {
        auth?.addAuthStateListener { firebaseAuth ->
            _currentUser.value = firebaseAuth.currentUser?.toUserProfile() ?: buildFallbackGuestProfile()
            _isAuthInitialized.value = true
        }
    }

    private fun buildInitialProfile(): UserProfile {
        return auth?.currentUser?.toUserProfile() ?: buildFallbackGuestProfile()
    }

    private fun buildFallbackGuestProfile(): UserProfile {
        val displayName = preferencesRepository.preferences.value.displayName
        return UserProfile(
            uid = localGuestUid,
            email = "",
            displayName = displayName,
            avatarUrl = "",
            isAnonymous = true,
            provider = AuthProviderType.LOCAL_GUEST
        )
    }

    private fun FirebaseUser.toUserProfile(): UserProfile {
        val fallbackName = preferencesRepository.preferences.value.displayName
        val provider = when {
            isAnonymous -> AuthProviderType.ANONYMOUS
            providerData.any { it.providerId == GoogleAuthProvider.PROVIDER_ID } -> AuthProviderType.GOOGLE
            else -> AuthProviderType.EMAIL_PASSWORD
        }
        return UserProfile(
            uid = uid,
            email = email.orEmpty(),
            displayName = displayName?.takeIf { it.isNotBlank() } ?: fallbackName,
            avatarUrl = photoUrl?.toString().orEmpty(),
            isAnonymous = isAnonymous,
            provider = provider
        )
    }

    /**
     * Ensures the user has a valid session (signing in anonymously if needed)
     * so guests can join rooms instantly with a 6-character code.
     */
    suspend fun ensureSignedInForRoom(): UserProfile {
        val firebaseAuth = auth ?: return _currentUser.value
        val existing = firebaseAuth.currentUser
        if (existing != null) {
            return existing.toUserProfile().also { _currentUser.value = it }
        }
        return try {
            val result = firebaseAuth.signInAnonymously().await()
            val user = result.user
            val desiredName = preferencesRepository.preferences.value.displayName
            if (user != null && user.displayName.isNullOrBlank() && desiredName.isNotBlank()) {
                runCatching {
                    user.updateProfile(
                        UserProfileChangeRequest.Builder().setDisplayName(desiredName).build()
                    ).await()
                }
            }
            (user?.toUserProfile() ?: buildFallbackGuestProfile()).also { _currentUser.value = it }
        } catch (_: Exception) {
            buildFallbackGuestProfile().also { _currentUser.value = it }
        }
    }

    suspend fun signInWithEmail(email: String, password: String): AuthResult {
        val cleanEmail = email.trim()
        if (cleanEmail.isBlank() || !cleanEmail.contains("@")) {
            return AuthResult.Error("Please enter a valid email address.")
        }
        if (password.length < 6) {
            return AuthResult.Error("Password must be at least 6 characters.")
        }
        val firebaseAuth = auth ?: return AuthResult.Error(
            "Firebase is not configured in this local build. Add app/google-services.json or use the signed CI build."
        )
        return try {
            val result = firebaseAuth.signInWithEmailAndPassword(cleanEmail, password).await()
            val profile = result.user?.toUserProfile() ?: return AuthResult.Error("Sign-in succeeded but user profile was empty.")
            if (profile.displayName.isNotBlank()) {
                preferencesRepository.update { it.copy(displayName = profile.displayName) }
            }
            _currentUser.value = profile
            AuthResult.Success(profile, "Signed in as ${profile.displayName}")
        } catch (e: Exception) {
            AuthResult.Error(mapFirebaseAuthError(e))
        }
    }

    /**
     * Creates a new Email/Password account. If the user is currently an Anonymous guest,
     * upgrades their account via linkWithCredential so room history and display name are preserved.
     */
    suspend fun createAccountWithEmail(
        email: String,
        password: String,
        displayName: String
    ): AuthResult {
        val cleanEmail = email.trim()
        val cleanName = displayName.trim().ifBlank { preferencesRepository.preferences.value.displayName }
        if (cleanEmail.isBlank() || !cleanEmail.contains("@")) {
            return AuthResult.Error("Please enter a valid email address.")
        }
        if (password.length < 6) {
            return AuthResult.Error("Password must be at least 6 characters.")
        }
        val firebaseAuth = auth ?: return AuthResult.Error(
            "Firebase is not configured in this local build. Add app/google-services.json to enable accounts."
        )
        return try {
            val current = firebaseAuth.currentUser
            val user = if (current != null && current.isAnonymous) {
                val credential = EmailAuthProvider.getCredential(cleanEmail, password)
                current.linkWithCredential(credential).await().user
            } else {
                firebaseAuth.createUserWithEmailAndPassword(cleanEmail, password).await().user
            } ?: return AuthResult.Error("Could not create account.")

            if (cleanName.isNotBlank()) {
                runCatching {
                    user.updateProfile(
                        UserProfileChangeRequest.Builder().setDisplayName(cleanName).build()
                    ).await()
                }
                preferencesRepository.update { it.copy(displayName = cleanName) }
            }
            val profile = user.toUserProfile().copy(displayName = cleanName)
            _currentUser.value = profile
            AuthResult.Success(profile, "Account ready! Welcome, $cleanName.")
        } catch (e: Exception) {
            AuthResult.Error(mapFirebaseAuthError(e))
        }
    }

    suspend fun sendPasswordReset(email: String): AuthResult {
        val cleanEmail = email.trim()
        if (cleanEmail.isBlank() || !cleanEmail.contains("@")) {
            return AuthResult.Error("Enter your account email first to receive a reset link.")
        }
        val firebaseAuth = auth ?: return AuthResult.Error("Firebase Auth is unavailable in offline mode.")
        return try {
            firebaseAuth.sendPasswordResetEmail(cleanEmail).await()
            AuthResult.Success(_currentUser.value, "Password reset email sent to $cleanEmail.")
        } catch (e: Exception) {
            AuthResult.Error(mapFirebaseAuthError(e))
        }
    }

    /**
     * Basic Google Sign-In (openid, email, profile) via Credential Manager / GoogleSignIn ID token.
     * Upgrades an Anonymous guest via linkWithCredential when possible, or signs in directly if the account exists.
     */
    suspend fun signInWithGoogleIdToken(idToken: String): AuthResult {
        val firebaseAuth = auth ?: return AuthResult.Error("Firebase Auth is unavailable in offline mode.")
        val credential = GoogleAuthProvider.getCredential(idToken, null)
        return try {
            val current = firebaseAuth.currentUser
            val user = if (current != null && current.isAnonymous) {
                try {
                    current.linkWithCredential(credential).await().user
                } catch (_: FirebaseAuthUserCollisionException) {
                    firebaseAuth.signInWithCredential(credential).await().user
                }
            } else {
                firebaseAuth.signInWithCredential(credential).await().user
            } ?: return AuthResult.Error("Google sign-in returned no user.")

            val profile = user.toUserProfile()
            if (profile.displayName.isNotBlank()) {
                preferencesRepository.update { it.copy(displayName = profile.displayName) }
            }
            _currentUser.value = profile
            AuthResult.Success(profile, "Signed in with Google")
        } catch (e: Exception) {
            AuthResult.Error(mapFirebaseAuthError(e))
        }
    }

    suspend fun updateDisplayName(newName: String) {
        val clean = newName.trim().ifBlank { return }
        preferencesRepository.update { it.copy(displayName = clean) }
        val user = auth?.currentUser
        if (user != null) {
            runCatching {
                user.updateProfile(
                    UserProfileChangeRequest.Builder().setDisplayName(clean).build()
                ).await()
            }
        }
        _currentUser.value = _currentUser.value.copy(displayName = clean)
    }

    fun signOut() {
        runCatching { auth?.signOut() }
        _currentUser.value = buildFallbackGuestProfile()
    }

    /**
     * Resolves the Web Client ID injected by google-services.json (default_web_client_id) if present.
     */
    fun getWebClientId(): String? {
        val resId = context.resources.getIdentifier("default_web_client_id", "string", context.packageName)
        return if (resId != 0) context.getString(resId).takeIf { it.isNotBlank() } else null
    }

    private fun mapFirebaseAuthError(e: Exception): String = when (e) {
        is FirebaseAuthWeakPasswordException -> "Password is too weak. Use at least 6 characters."
        is FirebaseAuthInvalidCredentialsException -> "Invalid email or password. Please double-check and try again."
        is FirebaseAuthInvalidUserException -> "No account found for that email address."
        is FirebaseAuthUserCollisionException -> "An account with this email already exists. Try signing in instead."
        else -> e.localizedMessage ?: "Authentication failed. Check your connection and try again."
    }
}
