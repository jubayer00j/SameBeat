package com.listen.samebeat.data.remote

import android.content.Context
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.database.FirebaseDatabase

/**
 * Safe Firebase wrapper so local builds without app/google-services.json
 * degrade gracefully to local/offline mode without ever crashing.
 */
class FirebaseManager(context: Context) {

    val isAvailable: Boolean
    val auth: FirebaseAuth?
    val database: FirebaseDatabase?

    init {
        val app: FirebaseApp? = try {
            if (FirebaseApp.getApps(context).isNotEmpty()) {
                FirebaseApp.getInstance()
            } else {
                FirebaseApp.initializeApp(context)
            }
        } catch (_: Exception) {
            null
        }

        if (app != null) {
            isAvailable = true
            auth = runCatching { FirebaseAuth.getInstance(app) }.getOrNull()
            database = runCatching {
                FirebaseDatabase.getInstance(app).apply {
                    runCatching { setPersistenceEnabled(false) }
                }
            }.getOrNull()
        } else {
            isAvailable = false
            auth = null
            database = null
        }
    }
}
