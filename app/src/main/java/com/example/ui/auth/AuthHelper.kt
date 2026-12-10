package com.example.ui.auth

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.util.Log
import androidx.credentials.ClearCredentialStateRequest
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialException
import androidx.credentials.exceptions.GetCredentialProviderConfigurationException
import androidx.credentials.exceptions.NoCredentialException
import com.example.R
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.common.api.CommonStatusCodes
import com.google.android.libraries.identity.googleid.GetGoogleIdOption
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential.Companion.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL
import com.google.android.libraries.identity.googleid.GoogleIdTokenParsingException
import com.google.firebase.Firebase
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseNetworkException
import com.google.firebase.auth.FirebaseAuthException
import com.google.firebase.auth.GoogleAuthProvider
import com.google.firebase.auth.auth
import com.example.core.diagnostics.StartupSyncStage
import com.example.core.diagnostics.StockoraDiagnostics
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull

enum class AuthStage(val code: String, val label: String) {
    A_ACCOUNT_SELECTION("A", "Google account selection completed"),
    B_CREDENTIAL_RECEIVED("B", "Google ID token credential received"),
    C_TOKEN_VALIDATED("C", "ID token validation and credential parsing completed"),
    D_FIREBASE_SIGNIN_STARTED("D", "Firebase signInWithCredential started"),
    E_FIREBASE_SIGNIN_RESULT("E", "Firebase signInWithCredential completed"),
    F_CURRENT_USER_RETRIEVED("F", "Firebase currentUser retrieved"),
    G_BACKEND_AUTH_STARTED("G", "STOCKORA backend token verification started"),
    H_TENANT_CHECKED("H", "Company/tenant membership checked"),
    I_DASHBOARD_READY("I", "Dashboard navigation completed")
}

data class AuthFailureDetails(
    val stage: AuthStage,
    val errorCode: String,
    val title: String,
    val message: String,
    val trace: List<String>
)

object AuthDiagnosticLogger {
    private const val TAG = "StockoraAuth"
    private val _events = MutableStateFlow<List<String>>(emptyList())
    val events: StateFlow<List<String>> = _events.asStateFlow()

    fun reset() {
        _events.value = emptyList()
    }

    fun recordStage(stage: AuthStage, detail: String = "OK") {
        val entry = "[${stage.code}] ${stage.label}: ${sanitize(detail)}"
        Log.i(TAG, entry)
        _events.value = (_events.value + entry).takeLast(20)
        StockoraDiagnostics.recordStage(
            if (stage == AuthStage.I_DASHBOARD_READY) StartupSyncStage.LOCAL_CACHE_READY else StartupSyncStage.AUTH_CHECK,
            entry
        )
    }

    fun recordFailure(stage: AuthStage, code: String, detail: String, throwable: Throwable? = null) {
        val entry = "[${stage.code}] FAILED ($code): ${sanitize(detail)}"
        if (throwable != null) {
            Log.e(TAG, entry, throwable)
        } else {
            Log.e(TAG, entry)
        }
        _events.value = (_events.value + entry).takeLast(20)
        StockoraDiagnostics.recordError("Auth:${stage.code}/$code", detail, throwable)
    }

    private fun sanitize(input: String): String {
        return input
            .replace(Regex("eyJ[A-Za-z0-9_\\-]+\\.[A-Za-z0-9_\\-]+\\.[A-Za-z0-9_\\-]+"), "[REDACTED_JWT]")
            .replace(Regex("AIza[0-9A-Za-z_\\-]{20,}"), "[REDACTED_KEY]")
            .take(220)
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

private fun resolveWebClientId(context: Context): String? {
    return try {
        val id = context.getString(R.string.default_web_client_id).trim()
        id.takeIf { it.isNotBlank() && it.contains("-") && it.contains(".") }
    } catch (_: Exception) {
        null
    }
}

object PinSessionStore {
    private const val PREFS = "stockora_session_prefs"
    private const val KEY_UID = "pin_uid"
    private const val KEY_COMPANY_ID = "pin_company_id"
    private const val KEY_EMPLOYEE_ID = "pin_employee_id"
    private const val KEY_ROLE = "pin_role"
    private const val KEY_EXPIRES_AT = "pin_expires_at"

    fun savePinSession(
        context: Context,
        userId: String,
        companyId: String,
        employeeId: String,
        role: String,
        expiresAtEpochMs: Long
    ) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_UID, userId)
            .putString(KEY_COMPANY_ID, companyId)
            .putString(KEY_EMPLOYEE_ID, employeeId)
            .putString(KEY_ROLE, role)
            .putLong(KEY_EXPIRES_AT, expiresAtEpochMs)
            .apply()
    }

    fun hasPinSession(context: Context, userId: String?): Boolean {
        if (userId.isNullOrBlank()) return false
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return prefs.getString(KEY_UID, null) == userId && prefs.getLong(KEY_EXPIRES_AT, 0L) > 0L
    }

    fun getPinSessionExpiryEpochMs(context: Context, userId: String?): Long? {
        if (!hasPinSession(context, userId)) return null
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getLong(KEY_EXPIRES_AT, 0L)
            .takeIf { it > 0L }
    }

    fun getPinSessionEmployeeId(context: Context, userId: String?): String? {
        if (!hasPinSession(context, userId)) return null
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_EMPLOYEE_ID, null)
    }

    fun getPinSessionCompanyId(context: Context, userId: String?): String? {
        if (!hasPinSession(context, userId)) return null
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_COMPANY_ID, null)
    }

    fun isExpired(context: Context, userId: String?, nowMs: Long = System.currentTimeMillis()): Boolean {
        val exp = getPinSessionExpiryEpochMs(context, userId) ?: return false
        return nowMs > exp
    }

    fun clear(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().clear().apply()
    }
}

fun attemptAutoSignIn(
    context: Context,
    credentialManager: CredentialManager?,
    onAuthSuccess: () -> Unit,
    onUnauthenticated: () -> Unit,
    scope: CoroutineScope
) {
    val auth = runCatching {
        if (FirebaseApp.getApps(context).isEmpty()) null else Firebase.auth
    }.getOrNull()
    if (auth == null) {
        onUnauthenticated()
        return
    }
    val existingUser = runCatching { auth.currentUser }.getOrNull()
    if (existingUser != null) {
        if (PinSessionStore.isExpired(context, existingUser.uid)) {
            PinSessionStore.clear(context)
            runCatching { auth.signOut() }
            onUnauthenticated()
            return
        }
        AuthDiagnosticLogger.recordStage(AuthStage.F_CURRENT_USER_RETRIEVED, "Persisted session active")
        onAuthSuccess()
        return
    }
    if (credentialManager == null) {
        onUnauthenticated()
        return
    }
    val clientId = resolveWebClientId(context) ?: run {
        onUnauthenticated()
        return
    }
    val credentialContext: Context = context.findActivity() ?: context
    val googleIdOption = GetGoogleIdOption.Builder()
        .setFilterByAuthorizedAccounts(true)
        .setServerClientId(clientId)
        .setAutoSelectEnabled(true)
        .build()
    val request = GetCredentialRequest.Builder()
        .addCredentialOption(googleIdOption)
        .build()
    scope.launch {
        try {
            val cred = withTimeoutOrNull(8_000L) {
                credentialManager.getCredential(credentialContext, request).credential
            }
            if (cred is CustomCredential && cred.type == TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
                val idToken = GoogleIdTokenCredential.createFrom(cred.data).idToken
                if (isValidJwtStructure(idToken)) {
                    AuthDiagnosticLogger.recordStage(AuthStage.D_FIREBASE_SIGNIN_STARTED, "Auto sign-in")
                    val result = withTimeout(12_000L) {
                        auth.signInWithCredential(
                            GoogleAuthProvider.getCredential(idToken, null)
                        ).await()
                    }
                    val user = result.user ?: auth.currentUser
                    if (user != null) {
                        PinSessionStore.clear(context)
                        withTimeoutOrNull(4_000L) { user.getIdToken(false).await() }
                        AuthDiagnosticLogger.recordStage(AuthStage.E_FIREBASE_SIGNIN_RESULT, "Auto sign-in succeeded")
                        AuthDiagnosticLogger.recordStage(AuthStage.F_CURRENT_USER_RETRIEVED, "Session established")
                        onAuthSuccess()
                        return@launch
                    }
                }
            }
            onUnauthenticated()
        } catch (_: TimeoutCancellationException) {
            StockoraDiagnostics.recordError("AutoSignIn", "Timed out waiting for credential or Firebase auth")
            onUnauthenticated()
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: GetCredentialCancellationException) {
            Log.w("StockoraAuth", "Silent auto sign-in cancelled/reauth skipped: ${e.message}")
            onUnauthenticated()
        } catch (t: Throwable) {
            Log.d("StockoraAuth", "Silent auto sign-in skipped: ${t::class.java.simpleName}")
            onUnauthenticated()
        }
    }
}

fun onGoogleSignInClicked(
    context: Context,
    credentialManager: CredentialManager?,
    onAuthSuccess: () -> Unit,
    onAuthError: (AuthFailureDetails) -> Unit,
    scope: CoroutineScope,
    onAuthCancelled: (AuthFailureDetails?) -> Unit = {},
    clearPreviousCredentialState: Boolean = false
) {
    AuthDiagnosticLogger.reset()

    if (credentialManager == null) {
        val err = AuthFailureDetails(
            stage = AuthStage.A_ACCOUNT_SELECTION,
            errorCode = "CREDENTIAL_MANAGER_UNAVAILABLE",
            title = "Google Sign-In Provider Unavailable",
            message = "Credential Manager could not initialize on this device. Verify Google Play Services is available and retry.",
            trace = AuthDiagnosticLogger.events.value
        )
        AuthDiagnosticLogger.recordFailure(AuthStage.A_ACCOUNT_SELECTION, err.errorCode, err.message)
        onAuthError(err)
        return
    }

    if (FirebaseApp.getApps(context).isEmpty()) {
        val err = AuthFailureDetails(
            stage = AuthStage.A_ACCOUNT_SELECTION,
            errorCode = "MISSING_FIREBASE_CONFIG",
            title = "Firebase Configuration Missing",
            message = "This APK was built without google-services.json. Rebuild with the Firebase configuration for com.aistudio.stockora.qxkmpz.",
            trace = AuthDiagnosticLogger.events.value
        )
        AuthDiagnosticLogger.recordFailure(AuthStage.A_ACCOUNT_SELECTION, err.errorCode, err.message)
        onAuthError(err)
        return
    }

    val clientId = resolveWebClientId(context)
    if (clientId == null) {
        val err = AuthFailureDetails(
            stage = AuthStage.A_ACCOUNT_SELECTION,
            errorCode = "MISSING_OAUTH_CLIENT",
            title = "Missing Web OAuth Client ID",
            message = "default_web_client_id resource is missing or invalid. Verify Web OAuth client (client_type = 3) in google-services.json.",
            trace = AuthDiagnosticLogger.events.value
        )
        AuthDiagnosticLogger.recordFailure(AuthStage.A_ACCOUNT_SELECTION, err.errorCode, err.message)
        onAuthError(err)
        return
    }

    val activityContext = context.findActivity()
    if (activityContext == null) {
        val err = AuthFailureDetails(
            stage = AuthStage.A_ACCOUNT_SELECTION,
            errorCode = "MISSING_ACTIVITY_CONTEXT",
            title = "Unable to Launch Account Picker",
            message = "Google Sign-In requires an active screen context. Please reopen STOCKORA and try again.",
            trace = AuthDiagnosticLogger.events.value
        )
        AuthDiagnosticLogger.recordFailure(AuthStage.A_ACCOUNT_SELECTION, err.errorCode, err.message)
        onAuthError(err)
        return
    }

    val signInOption = GetSignInWithGoogleOption.Builder(serverClientId = clientId).build()
    val request = GetCredentialRequest.Builder()
        .addCredentialOption(signInOption)
        .build()

    scope.launch {
        var currentStage = AuthStage.A_ACCOUNT_SELECTION
        try {
            if (clearPreviousCredentialState) {
                try {
                    credentialManager.clearCredentialState(ClearCredentialStateRequest())
                } catch (_: Exception) {
                }
            }
            val response = credentialManager.getCredential(activityContext, request)
            AuthDiagnosticLogger.recordStage(AuthStage.A_ACCOUNT_SELECTION)

            currentStage = AuthStage.B_CREDENTIAL_RECEIVED
            val cred = response.credential
            if (cred !is CustomCredential || cred.type != TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
                val failure = AuthFailureDetails(
                    stage = currentStage,
                    errorCode = "UNEXPECTED_CREDENTIAL_TYPE",
                    title = "Invalid Google Credential Type",
                    message = "Expected a Google ID token credential, received ${cred.type}.",
                    trace = AuthDiagnosticLogger.events.value
                )
                AuthDiagnosticLogger.recordFailure(currentStage, failure.errorCode, failure.message)
                onAuthError(failure)
                return@launch
            }
            AuthDiagnosticLogger.recordStage(AuthStage.B_CREDENTIAL_RECEIVED, "Type=${cred.type}")

            currentStage = AuthStage.C_TOKEN_VALIDATED
            val googleCred = GoogleIdTokenCredential.createFrom(cred.data)
            val idToken = googleCred.idToken
            if (idToken.isBlank() || !isValidJwtStructure(idToken)) {
                val failure = AuthFailureDetails(
                    stage = currentStage,
                    errorCode = "EMPTY_OR_MALFORMED_ID_TOKEN",
                    title = "Invalid Google ID Token",
                    message = "Google returned an empty or malformed ID token. Confirm serverClientId uses the Web OAuth client ID.",
                    trace = AuthDiagnosticLogger.events.value
                )
                AuthDiagnosticLogger.recordFailure(currentStage, failure.errorCode, failure.message)
                onAuthError(failure)
                return@launch
            }
            AuthDiagnosticLogger.recordStage(AuthStage.C_TOKEN_VALIDATED, "JWT structure verified")

            currentStage = AuthStage.D_FIREBASE_SIGNIN_STARTED
            AuthDiagnosticLogger.recordStage(AuthStage.D_FIREBASE_SIGNIN_STARTED)
            val authResult = withTimeout(15_000L) {
                Firebase.auth.signInWithCredential(
                    GoogleAuthProvider.getCredential(idToken, null)
                ).await()
            }

            currentStage = AuthStage.E_FIREBASE_SIGNIN_RESULT
            AuthDiagnosticLogger.recordStage(AuthStage.E_FIREBASE_SIGNIN_RESULT, "Firebase accepted Google credential")

            currentStage = AuthStage.F_CURRENT_USER_RETRIEVED
            val firebaseUser = authResult.user ?: Firebase.auth.currentUser
            if (firebaseUser == null) {
                val failure = AuthFailureDetails(
                    stage = currentStage,
                    errorCode = "NULL_CURRENT_USER",
                    title = "Firebase Session Unavailable",
                    message = "Firebase signInWithCredential completed, but currentUser is null.",
                    trace = AuthDiagnosticLogger.events.value
                )
                AuthDiagnosticLogger.recordFailure(currentStage, failure.errorCode, failure.message)
                onAuthError(failure)
                return@launch
            }
            AuthDiagnosticLogger.recordStage(AuthStage.F_CURRENT_USER_RETRIEVED, "UID length=${firebaseUser.uid.length}")

            currentStage = AuthStage.G_BACKEND_AUTH_STARTED
            AuthDiagnosticLogger.recordStage(AuthStage.G_BACKEND_AUTH_STARTED)
            val tokenResult = withTimeout(12_000L) {
                firebaseUser.getIdToken(true).await()
            }
            if (tokenResult.token.isNullOrBlank()) {
                val failure = AuthFailureDetails(
                    stage = currentStage,
                    errorCode = "EMPTY_FIREBASE_ID_TOKEN",
                    title = "Backend Token Verification Failed",
                    message = "Signed into Google, but could not obtain a valid Firebase ID token for STOCKORA.",
                    trace = AuthDiagnosticLogger.events.value
                )
                AuthDiagnosticLogger.recordFailure(currentStage, failure.errorCode, failure.message)
                onAuthError(failure)
                return@launch
            }
            AuthDiagnosticLogger.recordStage(AuthStage.G_BACKEND_AUTH_STARTED, "Firebase ID token issued")
            PinSessionStore.clear(context)
            onAuthSuccess()
        } catch (t: TimeoutCancellationException) {
            val failure = AuthFailureDetails(
                stage = currentStage,
                errorCode = "AUTH_TIMEOUT",
                title = "Authentication Timed Out",
                message = "Firebase did not respond within 15 seconds. Check internet connectivity and tap Sign in with Google to retry.",
                trace = AuthDiagnosticLogger.events.value
            )
            AuthDiagnosticLogger.recordFailure(currentStage, failure.errorCode, failure.message, t)
            onAuthError(failure)
        } catch (e: GetCredentialCancellationException) {
            val rawMessage = e.message.orEmpty()
            val isReauthError16 = isAccountReauthError16(rawMessage, null)
            if (isReauthError16) {
                AuthDiagnosticLogger.recordFailure(currentStage, "ACCOUNT_REAUTH_FAILED_16", rawMessage.ifBlank { "Error 16 - Account reauth failed" }, e)
                onAuthError(
                    AuthFailureDetails(
                        stage = currentStage,
                        errorCode = "ACCOUNT_REAUTH_FAILED_16",
                        title = "Google Account Reauth Failed (Error 16)",
                        message = "Google Play Services rejected credential exchange ([16] Account reauth failed). Verify: (1) this APK's SHA-1 & SHA-256 are registered in Firebase Console for com.aistudio.stockora.qxkmpz and google-services.json is updated; (2) Google Cloud OAuth Consent Screen is Published (or includes your account under Test Users).",
                        trace = AuthDiagnosticLogger.events.value
                    )
                )
            } else {
                AuthDiagnosticLogger.recordFailure(currentStage, "SIGN_IN_CANCELLED", rawMessage.ifBlank { "Cancelled" }, e)
                onAuthCancelled(
                    AuthFailureDetails(
                        stage = currentStage,
                        errorCode = "SIGN_IN_CANCELLED",
                        title = "Google Sign-In Cancelled",
                        message = "Sign-in was cancelled before completing. Tap Sign in with Google to try again.",
                        trace = AuthDiagnosticLogger.events.value
                    )
                )
            }
        } catch (e: Exception) {
            val mapped = mapAuthException(currentStage, e)
            AuthDiagnosticLogger.recordFailure(currentStage, mapped.errorCode, mapped.message, e)
            onAuthError(mapped)
        }
    }
}

internal fun isValidJwtStructure(token: String): Boolean {
    if (token.isBlank()) return false
    val parts = token.split('.')
    return parts.size == 3 && parts.all { it.isNotBlank() }
}

internal fun isAccountReauthError16(message: String, statusCode: Int?): Boolean {
    if (statusCode == 16) return true
    val lower = message.lowercase()
    return lower.contains("[16]") ||
        lower.contains("error 16") ||
        lower.contains("reauth failed") ||
        lower.contains("account reauth")
}

internal fun mapAuthException(stage: AuthStage, e: Throwable): AuthFailureDetails {
    val apiEx = generateSequence(e) { it.cause }.filterIsInstance<ApiException>().firstOrNull()
    val rawMsg = e.localizedMessage ?: e::class.java.simpleName

    val (code, title, message) = when (e) {
        is GetCredentialProviderConfigurationException -> Triple(
            "PROVIDER_CONFIG_MISSING",
            "Google Play Services Credential Config Missing",
            "Credential Manager provider is unavailable or misconfigured on this device. Update Google Play Services and verify google-services.json."
        )
        is NoCredentialException -> Triple(
            "NO_CREDENTIAL_AVAILABLE",
            "No Eligible Google Credential",
            "No Google account or matching OAuth credential was returned. Confirm package name and release SHA-1/SHA-256 are registered in Firebase."
        )
        is GoogleIdTokenParsingException -> Triple(
            "TOKEN_PARSING_ERROR",
            "Google ID Token Parsing Error",
            "Could not parse the Google ID token credential returned by Play Services (${e::class.java.simpleName})."
        )
        is FirebaseNetworkException -> Triple(
            "NETWORK_ERROR",
            "Network Connection Error",
            "Unable to reach Google or Firebase authentication servers. Check internet connectivity and retry."
        )
        is FirebaseAuthException -> mapFirebaseAuthCode(e.errorCode, rawMsg)
        is GetCredentialException -> mapCredentialStatusError(e.type, rawMsg, apiEx?.statusCode)
        else -> {
            val statusCode = apiEx?.statusCode
            when {
                isAccountReauthError16(rawMsg, statusCode) -> Triple(
                    "ACCOUNT_REAUTH_FAILED_16",
                    "Google Account Reauth Failed (Error 16)",
                    "Google Play Services rejected credential exchange ([16] Account reauth failed). Verify APK SHA-1/SHA-256 in Firebase Console, refresh google-services.json, and confirm OAuth Consent Screen publishing/test users."
                )
                statusCode == CommonStatusCodes.DEVELOPER_ERROR -> Triple(
                    "DEVELOPER_ERROR_10",
                    "OAuth Configuration Mismatch (Error 10)",
                    "Android package name, release signing SHA-1/SHA-256, or Web OAuth client ID does not match Firebase Console."
                )
                statusCode == 12500 -> Triple(
                    "SIGN_IN_FAILED_12500",
                    "Google Sign-In Failed (Error 12500)",
                    "Google Sign-In could not complete. Verify SHA-1/SHA-256 fingerprints and OAuth consent screen configuration in Firebase/Google Cloud."
                )
                statusCode == CommonStatusCodes.NETWORK_ERROR -> Triple(
                    "NETWORK_ERROR",
                    "Network Connection Error",
                    "Network error communicating with Google Play Services. Check connection and retry."
                )
                else -> Triple(
                    statusCode?.let { "ERROR_$it" } ?: e::class.java.simpleName.uppercase(),
                    "Authentication Failed",
                    rawMsg
                )
            }
        }
    }

    return AuthFailureDetails(
        stage = stage,
        errorCode = code,
        title = title,
        message = message,
        trace = AuthDiagnosticLogger.events.value
    )
}

internal fun mapFirebaseAuthCode(errorCode: String, rawMsg: String): Triple<String, String, String> {
    return when (errorCode) {
        "ERROR_INVALID_CREDENTIAL", "INVALID_CREDENTIAL" -> Triple(
            errorCode,
            "Invalid Firebase Credential",
            "Firebase rejected the Google ID token ($errorCode). Verify Web OAuth client (client_type = 3) in Firebase matches default_web_client_id."
        )
        "ERROR_INVALID_CUSTOM_TOKEN" -> Triple(
            errorCode,
            "Invalid Authentication Token",
            "Firebase rejected the token format ($errorCode). Ensure Google ID token authentication is used."
        )
        "ERROR_ACCOUNT_EXISTS_WITH_DIFFERENT_CREDENTIAL" -> Triple(
            errorCode,
            "Account Uses Different Sign-In Method",
            "An account with this email already exists using a different sign-in provider ($errorCode)."
        )
        "ERROR_OPERATION_NOT_ALLOWED" -> Triple(
            errorCode,
            "Google Sign-In Disabled in Firebase",
            "Google Sign-In provider is not enabled in Firebase Authentication Console ($errorCode)."
        )
        "ERROR_USER_DISABLED" -> Triple(
            errorCode,
            "Account Disabled",
            "This user account has been disabled in Firebase Authentication ($errorCode)."
        )
        "ERROR_NETWORK_REQUEST_FAILED" -> Triple(
            "NETWORK_ERROR",
            "Network Error",
            "Unable to contact Firebase Authentication ($errorCode). Check your internet connection."
        )
        else -> Triple(
            errorCode.ifBlank { "FIREBASE_AUTH_ERROR" },
            "Firebase Authentication Error",
            "$errorCode: $rawMsg"
        )
    }
}

private fun mapCredentialStatusError(type: String, rawMsg: String, statusCode: Int?): Triple<String, String, String> {
    val upper = "$type $rawMsg".uppercase()
    return when {
        isAccountReauthError16("$type $rawMsg", statusCode) -> Triple(
            "ACCOUNT_REAUTH_FAILED_16",
            "Google Account Reauth Failed (Error 16)",
            "Google Play Services rejected credential exchange ([16] Account reauth failed). Verify this APK's SHA-1 & SHA-256 are registered in Firebase Console, google-services.json is refreshed, and Google Cloud OAuth Consent Screen allows your account."
        )
        statusCode == 10 || upper.contains("DEVELOPER_ERROR") || upper.contains("10:") -> Triple(
            "DEVELOPER_ERROR_10",
            "OAuth SHA / Package Mismatch (Error 10)",
            "Google Play Services returned DEVELOPER_ERROR (10). Confirm this release APK's SHA-1 & SHA-256 and package name are registered in Firebase and google-services.json is updated."
        )
        statusCode == 12500 || upper.contains("12500") || upper.contains("SIGN_IN_FAILED") -> Triple(
            "SIGN_IN_FAILED_12500",
            "Google Sign-In Failed (12500)",
            "Google Sign-In failed with status 12500. Verify OAuth client configuration, SHA fingerprints, and Firebase Google provider settings."
        )
        upper.contains("NETWORK") || statusCode == CommonStatusCodes.NETWORK_ERROR -> Triple(
            "NETWORK_ERROR",
            "Network Connection Error",
            "Network error during Google Sign-In. Check connection and try again."
        )
        else -> Triple(
            statusCode?.let { "CREDENTIAL_ERROR_$it" } ?: "CREDENTIAL_ERROR",
            "Google Credential Error",
            rawMsg
        )
    }
}

fun signOut(
    credentialManager: CredentialManager?,
    scope: CoroutineScope,
    context: Context? = null,
    onSignOutComplete: () -> Unit = {}
) {
    scope.launch {
        withContext(NonCancellable) {
            try {
                if (context != null) {
                    val activeUid = runCatching { Firebase.auth.currentUser?.uid }.getOrNull()
                    val companyId = PinSessionStore.getPinSessionCompanyId(context, activeUid)
                    if (!companyId.isNullOrBlank()) {
                        runCatching {
                            withTimeoutOrNull(2_500L) {
                                com.example.data.remote.StockoraEnterpriseRepository.performPinSessionLogout(
                                    Firebase.auth,
                                    companyId
                                )
                            }
                        }
                    }
                    PinSessionStore.clear(context)
                }
                credentialManager?.clearCredentialState(ClearCredentialStateRequest())
            } catch (e: Exception) {
                Log.w("StockoraAuth", "Failed to clear credential state: ${e.message}")
            } finally {
                runCatching { Firebase.auth.signOut() }
                AuthDiagnosticLogger.reset()
                onSignOutComplete()
            }
        }
    }
}
