package com.example.data.remote

import android.app.Activity
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.credentials.ClearCredentialStateRequest
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import com.example.R
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.Scope
import com.google.android.gms.tasks.Task
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential.Companion.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

data class DriveSession(
    val isConnected: Boolean = false,
    val ownerEmail: String? = null
)

sealed interface DriveAuthOutcome {
    data class Authorized(val ownerEmail: String, val accessToken: String) : DriveAuthOutcome
    data class NeedsResolution(val pendingIntent: PendingIntent, val hintEmail: String?) : DriveAuthOutcome
    data object Cancelled : DriveAuthOutcome
    data class Error(val message: String) : DriveAuthOutcome
}

object GoogleDriveAuthManager {
    private const val TAG = "DriveAuth"
    private const val PREFS_NAME = "swiftpos_drive_sync_prefs"
    private const val KEY_LINKED = "drive_linked"
    private const val KEY_EMAIL = "drive_owner_email"
    private const val TOKEN_TTL_MS = 50L * 60L * 1000L // Refresh proactively before 60-min expiry

    private val driveScopes = listOf(
        Scope("https://www.googleapis.com/auth/drive.file"),
        Scope("https://www.googleapis.com/auth/userinfo.email")
    )

    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .build()

    // Short-lived OAuth access token is kept strictly in memory (never written to disk).
    @Volatile
    private var cachedAccessToken: String? = null

    @Volatile
    private var cachedTokenObtainedAtMs: Long = 0L

    private val _session = MutableStateFlow(DriveSession())
    val session: StateFlow<DriveSession> = _session.asStateFlow()

    fun isPreviouslyLinked(context: Context): Boolean {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getBoolean(KEY_LINKED, false)
    }

    fun getStoredEmail(context: Context): String? {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getString(KEY_EMAIL, null)?.takeIf { it.isNotBlank() }
    }

    /**
     * Interactive flow:
     * 1) Signs in with Google via Credential Manager to pick the owner account (when configured).
     * 2) Requests Google Drive (`drive.file`) OAuth authorization via AuthorizationClient.
     */
    suspend fun connectGoogleDrive(
        context: Context,
        credentialManager: CredentialManager
    ): DriveAuthOutcome {
        var pickedEmail: String? = null
        val webClientId = runCatching { context.getString(R.string.default_web_client_id) }
            .getOrNull()
            ?.trim()
            .orEmpty()

        if (webClientId.isNotBlank()) {
            try {
                val signInOption = GetSignInWithGoogleOption.Builder(serverClientId = webClientId).build()
                val request = GetCredentialRequest.Builder()
                    .addCredentialOption(signInOption)
                    .build()
                val activityContext = context as? Activity ?: context
                val cred = credentialManager.getCredential(activityContext, request).credential
                if (cred is CustomCredential && cred.type == TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
                    val googleCred = GoogleIdTokenCredential.createFrom(cred.data)
                    pickedEmail = googleCred.id.takeIf { it.contains("@") }
                }
            } catch (_: GetCredentialCancellationException) {
                return DriveAuthOutcome.Cancelled
            } catch (e: Exception) {
                // Fall through to AuthorizationClient directly so Drive consent still works even if
                // One Tap / Credential Manager has no eligible account configured on the device.
                Log.w(TAG, "Credential Manager skipped, proceeding with Drive AuthorizationClient: ${e.message}")
            }
        }

        return try {
            val authRequest = AuthorizationRequest.builder()
                .setRequestedScopes(driveScopes)
                .build()
            val result = Identity.getAuthorizationClient(context.applicationContext)
                .authorize(authRequest)
                .awaitResult()

            if (result.hasResolution()) {
                val pendingIntent = result.pendingIntent
                    ?: return DriveAuthOutcome.Error("Google Drive consent screen could not be opened")
                DriveAuthOutcome.NeedsResolution(pendingIntent, pickedEmail)
            } else {
                val token = result.accessToken
                if (token.isNullOrBlank()) {
                    DriveAuthOutcome.Error("Google Drive did not return an access token")
                } else {
                    finalizeAuthorizedSession(context, token, pickedEmail)
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Google Drive authorization failed: ${e.message}")
            DriveAuthOutcome.Error(e.localizedMessage ?: "Google Drive authorization failed")
        }
    }

    /**
     * Completes authorization after the user accepts the system Google Drive consent sheet.
     */
    suspend fun handleConsentActivityResult(
        context: Context,
        resultCode: Int,
        data: Intent?,
        hintEmail: String?
    ): DriveAuthOutcome {
        if (resultCode != Activity.RESULT_OK || data == null) {
            return DriveAuthOutcome.Cancelled
        }
        return try {
            val authResult = Identity.getAuthorizationClient(context.applicationContext)
                .getAuthorizationResultFromIntent(data)
            val token = authResult.accessToken
            if (token.isNullOrBlank()) {
                DriveAuthOutcome.Error("Drive access was not granted")
            } else {
                finalizeAuthorizedSession(context, token, hintEmail)
            }
        } catch (e: Exception) {
            Log.e(TAG, "Drive consent resolution failed: ${e.message}")
            DriveAuthOutcome.Error(e.localizedMessage ?: "Google Drive consent failed")
        }
    }

    /**
     * Silently restores an already-granted Google Drive session on startup without interrupting the cashier.
     */
    suspend fun trySilentRestore(context: Context): Boolean {
        val appContext = context.applicationContext
        if (!isPreviouslyLinked(appContext)) return false
        val storedEmail = getStoredEmail(appContext)
        return try {
            val token = getFreshAccessToken(appContext, forceRefresh = true)
            if (!token.isNullOrBlank()) {
                val resolvedEmail = storedEmail ?: fetchUserEmailFromToken(token) ?: "Google Drive Owner"
                persistLinkState(appContext, linked = true, email = resolvedEmail)
                _session.value = DriveSession(isConnected = true, ownerEmail = resolvedEmail)
                true
            } else {
                // Keep stored email visible if offline; user can still queue offline changes
                if (storedEmail != null) {
                    _session.value = DriveSession(isConnected = true, ownerEmail = storedEmail)
                }
                false
            }
        } catch (e: Exception) {
            Log.w(TAG, "Silent Drive restore deferred: ${e.message}")
            if (storedEmail != null) {
                _session.value = DriveSession(isConnected = true, ownerEmail = storedEmail)
            }
            false
        }
    }

    /**
     * Returns a valid short-lived OAuth access token from memory or silently refreshes it via AuthorizationClient.
     */
    suspend fun getFreshAccessToken(context: Context, forceRefresh: Boolean = false): String? {
        val now = System.currentTimeMillis()
        val current = cachedAccessToken
        if (!forceRefresh && !current.isNullOrBlank() && (now - cachedTokenObtainedAtMs) < TOKEN_TTL_MS) {
            return current
        }
        return try {
            val authRequest = AuthorizationRequest.builder()
                .setRequestedScopes(driveScopes)
                .build()
            val result = Identity.getAuthorizationClient(context.applicationContext)
                .authorize(authRequest)
                .awaitResult()
            if (result.hasResolution()) {
                cachedAccessToken = null
                null
            } else {
                val token = result.accessToken
                if (!token.isNullOrBlank()) {
                    cachedAccessToken = token
                    cachedTokenObtainedAtMs = System.currentTimeMillis()
                    token
                } else {
                    null
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Unable to refresh Google Drive token silently: ${e.message}")
            null
        }
    }

    suspend fun signOut(
        context: Context,
        credentialManager: CredentialManager,
        onBeforeSignOut: () -> Unit = {}
    ) {
        withContext(NonCancellable) {
            try {
                onBeforeSignOut()
                cachedAccessToken = null
                cachedTokenObtainedAtMs = 0L
                persistLinkState(context.applicationContext, linked = false, email = null)
                _session.value = DriveSession(isConnected = false, ownerEmail = null)
                credentialManager.clearCredentialState(ClearCredentialStateRequest())
            } catch (e: Exception) {
                Log.w(TAG, "Clear credential state note: ${e.message}")
            }
        }
    }

    private suspend fun finalizeAuthorizedSession(
        context: Context,
        accessToken: String,
        hintEmail: String?
    ): DriveAuthOutcome.Authorized {
        cachedAccessToken = accessToken
        cachedTokenObtainedAtMs = System.currentTimeMillis()
        val email = hintEmail?.takeIf { it.isNotBlank() }
            ?: fetchUserEmailFromToken(accessToken)
            ?: getStoredEmail(context)
            ?: "Google Drive Owner"
        persistLinkState(context.applicationContext, linked = true, email = email)
        _session.value = DriveSession(isConnected = true, ownerEmail = email)
        return DriveAuthOutcome.Authorized(email, accessToken)
    }

    private fun persistLinkState(context: Context, linked: Boolean, email: String?) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit()
            .putBoolean(KEY_LINKED, linked)
            .apply {
                if (email.isNullOrBlank()) remove(KEY_EMAIL) else putString(KEY_EMAIL, email)
            }
            .apply()
    }

    private suspend fun fetchUserEmailFromToken(accessToken: String): String? = withContext(Dispatchers.IO) {
        try {
            val req = Request.Builder()
                .url("https://www.googleapis.com/oauth2/v3/userinfo")
                .header("Authorization", "Bearer $accessToken")
                .get()
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@withContext null
                val body = resp.body?.string().orEmpty()
                JSONObject(body).optString("email").takeIf { it.contains("@") }
            }
        } catch (_: Exception) {
            null
        }
    }
}

private suspend fun <T> Task<T>.awaitResult(): T = suspendCancellableCoroutine { cont ->
    addOnSuccessListener { result ->
        if (cont.isActive) cont.resume(result)
    }
    addOnFailureListener { exc ->
        if (cont.isActive) cont.resumeWithException(exc)
    }
    addOnCanceledListener {
        cont.cancel()
    }
}
