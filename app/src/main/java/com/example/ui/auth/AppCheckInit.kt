package com.example.ui.auth

import android.content.Context
import android.content.Intent
import com.example.core.diagnostics.StockoraDiagnostics
import com.google.firebase.FirebaseApp

private const val TAG = "AppCheckInit"

private fun ensureDefaultFirebaseApp(context: Context): FirebaseApp? {
    val existing = runCatching {
        if (FirebaseApp.getApps(context).isNotEmpty()) FirebaseApp.getInstance() else null
    }.getOrNull()
    if (existing != null) return existing
    return runCatching { FirebaseApp.initializeApp(context) }.getOrNull()
}

fun configureAppCheck(context: Context, intent: Intent?) {
    try {
        val firebaseApp = ensureDefaultFirebaseApp(context)
        if (firebaseApp == null) {
            StockoraDiagnostics.recordError(
                TAG,
                "FirebaseApp default instance unavailable; skipping App Check initialization."
            )
            return
        }
        installVariantAppCheckProvider(context, firebaseApp, intent)
    } catch (t: Throwable) {
        StockoraDiagnostics.recordError(
            TAG,
            "App Check init failed safely (${t::class.java.simpleName}): ${t.localizedMessage ?: "unknown"}",
            t
        )
    }
}
