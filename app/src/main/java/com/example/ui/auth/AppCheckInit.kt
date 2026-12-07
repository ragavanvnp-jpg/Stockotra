package com.example.ui.auth

import android.content.Context
import android.content.Intent
import android.util.Log
import com.example.BuildConfig
import com.example.R
import com.example.core.diagnostics.StockoraDiagnostics
import com.google.firebase.FirebaseApp
import com.google.firebase.appcheck.FirebaseAppCheck
import com.google.firebase.appcheck.debug.DebugAppCheckProviderFactory
import com.google.firebase.appcheck.recaptcha.RecaptchaAppCheckProviderFactory

private const val TAG = "AppCheckInit"

private const val DEBUG_TOKEN_EXTRA = "FIREBASE_APPCHECK_DEBUG_TOKEN"
private const val DEBUG_STORE_PREFIX = "com.google.firebase.appcheck.debug.store."
private const val DEBUG_SECRET_KEY = "com.google.firebase.appcheck.debug.DEBUG_SECRET"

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

        if (BuildConfig.DEBUG) {
            val debugToken = intent?.getStringExtra(DEBUG_TOKEN_EXTRA)
            if (!debugToken.isNullOrEmpty()) {
                val persistenceKey = firebaseApp.persistenceKey
                val prefs = context.getSharedPreferences(
                    "$DEBUG_STORE_PREFIX$persistenceKey",
                    Context.MODE_PRIVATE
                )
                prefs.edit()
                    .putString(DEBUG_SECRET_KEY, debugToken)
                    .apply()
                Log.d(TAG, "App Check debug secret configured successfully.")
            } else {
                Log.w(TAG, "No debug token found in Intent extra.")
            }

            FirebaseAppCheck.getInstance(firebaseApp).installAppCheckProviderFactory(
                DebugAppCheckProviderFactory.getInstance()
            )
            Log.d(TAG, "DebugAppCheckProviderFactory installed.")
        } else {
            val siteKey = runCatching { context.getString(R.string.recaptcha_site_key) }
                .getOrNull()
                ?.trim()
                .orEmpty()
            if (siteKey.isNotBlank()) {
                FirebaseAppCheck.getInstance(firebaseApp).installAppCheckProviderFactory(
                    RecaptchaAppCheckProviderFactory.getInstance(siteKey)
                )
                Log.d(TAG, "RecaptchaAppCheckProviderFactory installed.")
            } else {
                StockoraDiagnostics.recordError(
                    TAG,
                    "recaptcha_site_key resource string missing or blank; App Check not installed."
                )
            }
        }
    } catch (t: Throwable) {
        StockoraDiagnostics.recordError(
            TAG,
            "App Check init failed safely (${t::class.java.simpleName}): ${t.localizedMessage ?: "unknown"}",
            t
        )
    }
}
