package app.samlist.data.remote

import android.content.Context
import android.content.Intent
import android.content.IntentSender
import com.google.android.gms.auth.GoogleAuthUtil
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.Scope
import app.samlist.data.model.DriveAccountState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.tasks.await

sealed interface DriveAuthStep {
    data class Authorized(val accessToken: String) : DriveAuthStep
    data class NeedsConsent(val intentSender: IntentSender) : DriveAuthStep
    data class Failed(val message: String) : DriveAuthStep
}

interface DriveTokenProvider {
    val accountState: StateFlow<DriveAccountState>
    suspend fun getSilentAccessToken(): String?
    /** Forget a token the server rejected (401), so the next [getSilentAccessToken] fetches a new one */
    suspend fun invalidateAccessToken(token: String) {}
    fun updateAccountIdentity(email: String?, displayName: String?)
    fun markSyncStarted()
    fun markSyncSucceeded(timestampMs: Long)
    fun markSyncFailed(errorMessage: String)
}

/**
 * Manages serverless Google Drive OAuth2 authorization on Android via Google Play Services
 * [Identity.getAuthorizationClient].
 *
 * Uses the non-sensitive `drive.file` scope so Samlist only accesses files/folders created by
 * Samlist or explicitly picked by the user via Google Picker (privacy-first, no CASA audit needed).
 */
class DriveAuthManager(
    context: Context
) : DriveTokenProvider {

    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val authClient = Identity.getAuthorizationClient(appContext)

    private val _accountState = MutableStateFlow(loadInitialState())
    override val accountState: StateFlow<DriveAccountState> = _accountState.asStateFlow()

    private fun loadInitialState(): DriveAccountState {
        return DriveAccountState(
            isConnected = prefs.getBoolean(KEY_CONNECTED, false),
            email = prefs.getString(KEY_EMAIL, null),
            displayName = prefs.getString(KEY_DISPLAY_NAME, null),
            lastSyncedAt = prefs.getLong(KEY_LAST_SYNCED_AT, 0L).takeIf { it > 0L }
        )
    }

    private fun buildAuthRequest(): AuthorizationRequest {
        return AuthorizationRequest.builder()
            .setRequestedScopes(listOf(Scope(DRIVE_SCOPE)))
            .build()
    }

    suspend fun requestAuthorization(): DriveAuthStep {
        return try {
            val result = authClient.authorize(buildAuthRequest()).await()
            val pendingIntent = result.pendingIntent
            if (result.hasResolution() && pendingIntent != null) {
                DriveAuthStep.NeedsConsent(pendingIntent.intentSender)
            } else {
                val token = result.accessToken
                if (token.isNullOrBlank()) {
                    DriveAuthStep.Failed("Google returned an empty access token.")
                } else {
                    setConnected(true)
                    DriveAuthStep.Authorized(token)
                }
            }
        } catch (e: Exception) {
            val friendly = buildFriendlyAuthError(e)
            markSyncFailed(friendly)
            DriveAuthStep.Failed(friendly)
        }
    }

    fun handleAuthorizationResult(data: Intent?): DriveAuthStep {
        return try {
            if (data == null) {
                return DriveAuthStep.Failed("Google sign-in was cancelled.")
            }
            val result = authClient.getAuthorizationResultFromIntent(data)
            val token = result.accessToken
            if (token.isNullOrBlank()) {
                DriveAuthStep.Failed("Authorization completed without an access token.")
            } else {
                setConnected(true)
                DriveAuthStep.Authorized(token)
            }
        } catch (e: Exception) {
            val friendly = buildFriendlyAuthError(e)
            markSyncFailed(friendly)
            DriveAuthStep.Failed(friendly)
        }
    }

    override suspend fun getSilentAccessToken(): String? {
        if (!_accountState.value.isConnected) return null
        return try {
            val result = authClient.authorize(buildAuthRequest()).await()
            if (result.hasResolution()) {
                null
            } else {
                result.accessToken
            }
        } catch (_: Exception) {
            null
        }
    }

    override suspend fun invalidateAccessToken(token: String) {
        withContext(Dispatchers.IO) {
            runCatching { GoogleAuthUtil.clearToken(appContext, token) }
        }
    }

    fun disconnect() {
        prefs.edit()
            .putBoolean(KEY_CONNECTED, false)
            .remove(KEY_EMAIL)
            .remove(KEY_DISPLAY_NAME)
            .remove(KEY_LAST_SYNCED_AT)
            .apply()
        _accountState.value = DriveAccountState(isConnected = false)
    }

    private fun setConnected(connected: Boolean) {
        prefs.edit().putBoolean(KEY_CONNECTED, connected).apply()
        _accountState.update { it.copy(isConnected = connected, lastError = null) }
    }

    override fun updateAccountIdentity(email: String?, displayName: String?) {
        prefs.edit()
            .putString(KEY_EMAIL, email)
            .putString(KEY_DISPLAY_NAME, displayName)
            .apply()
        _accountState.update {
            it.copy(
                email = email ?: it.email,
                displayName = displayName ?: it.displayName
            )
        }
    }

    override fun markSyncStarted() {
        _accountState.update { it.copy(isSyncing = true, lastError = null) }
    }

    override fun markSyncSucceeded(timestampMs: Long) {
        prefs.edit().putLong(KEY_LAST_SYNCED_AT, timestampMs).apply()
        _accountState.update {
            it.copy(
                isSyncing = false,
                lastSyncedAt = timestampMs,
                lastError = null
            )
        }
    }

    override fun markSyncFailed(errorMessage: String) {
        _accountState.update {
            it.copy(
                isSyncing = false,
                lastError = errorMessage
            )
        }
    }

    private fun buildFriendlyAuthError(e: Exception): String {
        val raw = e.message.orEmpty()
        return if (raw.contains("10:") || raw.contains("DEVELOPER_ERROR", ignoreCase = true)) {
            "Google OAuth isn't configured for this app yet. Follow docs/GOOGLE_DRIVE_SETUP.md to add the Android OAuth Client ID & SHA-1 in Google Cloud Console."
        } else {
            raw.ifBlank { "Google Drive authorization failed." }
        }
    }

    companion object {
        const val DRIVE_SCOPE = "https://www.googleapis.com/auth/drive.file"
        private const val PREFS_NAME = "samlist_drive_auth"
        private const val KEY_CONNECTED = "is_connected"
        private const val KEY_EMAIL = "email"
        private const val KEY_DISPLAY_NAME = "display_name"
        private const val KEY_LAST_SYNCED_AT = "last_synced_at"
    }
}
