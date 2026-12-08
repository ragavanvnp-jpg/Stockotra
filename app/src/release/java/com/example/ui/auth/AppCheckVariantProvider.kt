package com.example.ui.auth

import android.content.Context
import android.content.Intent
import android.util.Log
import com.example.R
import com.example.core.diagnostics.StockoraDiagnostics
import com.google.firebase.FirebaseApp
import com.google.firebase.appcheck.FirebaseAppCheck
import com.google.firebase.appcheck.recaptcha.RecaptchaAppCheckProviderFactory

private const val TAG = "AppCheckInit"

internal fun installVariantAppCheckProvider(
    context: Context,
    firebaseApp: FirebaseApp,
    @Suppress("UNUSED_PARAMETER") intent: Intent?
) {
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
