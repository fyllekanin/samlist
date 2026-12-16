package app.samlist.data.remote

import android.content.Context
import android.net.Uri
import android.util.Base64
import app.samlist.data.model.DriveAccountState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import java.security.MessageDigest
import java.security.SecureRandom

@Serializable
private data class PkceTokenResponseDto(
    @SerialName("access_token") val accessToken: String? = null,
    @SerialName("refresh_token") val refreshToken: String? = null,
    @SerialName("expires_in") val expiresIn: Long? = null
)

/**
 * Pure Kotlin OAuth 2.0 PKCE + refresh-token manager for Dropbox and OneDrive on Android.
 * Opens the system browser and receives the redirect back via `app.samlist://oauth/{provider}`.
 */
class PkceOAuthManager(
    context: Context,
    private val httpClient: OkHttpClient
) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true }

    private val _accountState = MutableStateFlow(loadState())
    val accountState: StateFlow<DriveAccountState> = _accountState.asStateFlow()

    var activePkceProvider: CloudProvider?
        get() = prefs.getString(KEY_PROVIDER, null)?.let { CloudProvider.fromKey(it) }
        private set(value) {
            if (value == null) prefs.edit().remove(KEY_PROVIDER).apply()
            else prefs.edit().putString(KEY_PROVIDER, value.key).apply()
        }

    private fun loadState(): DriveAccountState {
        val connected = prefs.getBoolean(KEY_CONNECTED, false) && !prefs.getString(KEY_ACCESS_TOKEN, null).isNullOrBlank()
        return DriveAccountState(
            isConnected = connected,
            email = prefs.getString(KEY_EMAIL, null),
            displayName = prefs.getString(KEY_DISPLAY_NAME, null),
            lastSyncedAt = prefs.getLong(KEY_LAST_SYNCED_AT, 0L).takeIf { it > 0L }
        )
    }

    fun buildAuthorizeUri(provider: CloudProvider, clientId: String): Uri {
        val verifier = randomBase64Url(48)
        val challenge = sha256Base64Url(verifier)
        val state = randomBase64Url(16)
        val redirectUri = redirectUriFor(provider)

        prefs.edit()
            .putString(KEY_PENDING_PROVIDER, provider.key)
            .putString(KEY_PENDING_CLIENT_ID, clientId)
            .putString(KEY_PENDING_VERIFIER, verifier)
            .putString(KEY_PENDING_STATE, state)
            .apply()

        return if (provider == CloudProvider.DROPBOX) {
            Uri.parse("https://www.dropbox.com/oauth2/authorize").buildUpon()
                .appendQueryParameter("client_id", clientId)
                .appendQueryParameter("response_type", "code")
                .appendQueryParameter("code_challenge", challenge)
                .appendQueryParameter("code_challenge_method", "S256")
                .appendQueryParameter("token_access_type", "offline")
                .appendQueryParameter("redirect_uri", redirectUri)
                .appendQueryParameter("state", state)
                .build()
        } else {
            Uri.parse("https://login.microsoftonline.com/common/oauth2/v2.0/authorize").buildUpon()
                .appendQueryParameter("client_id", clientId)
                .appendQueryParameter("response_type", "code")
                .appendQueryParameter("redirect_uri", redirectUri)
                .appendQueryParameter("scope", ONEDRIVE_SCOPES)
                .appendQueryParameter("code_challenge", challenge)
                .appendQueryParameter("code_challenge_method", "S256")
                .appendQueryParameter("response_mode", "query")
                .appendQueryParameter("state", state)
                .build()
        }
    }

    suspend fun handleRedirectUri(uri: Uri): Result<Pair<CloudProvider, String>> = withContext(Dispatchers.IO) {
        val error = uri.getQueryParameter("error")
        if (!error.isNullOrBlank()) {
            val desc = uri.getQueryParameter("error_description") ?: error
            markSyncFailed(desc)
            return@withContext Result.failure(IllegalStateException(desc))
        }
        val code = uri.getQueryParameter("code")
        val state = uri.getQueryParameter("state")
        val expectedState = prefs.getString(KEY_PENDING_STATE, null)
        val verifier = prefs.getString(KEY_PENDING_VERIFIER, null)
        val clientId = prefs.getString(KEY_PENDING_CLIENT_ID, null)
        val providerKey = prefs.getString(KEY_PENDING_PROVIDER, null)

        if (code.isNullOrBlank() || verifier.isNullOrBlank() || clientId.isNullOrBlank() || providerKey.isNullOrBlank() || state != expectedState) {
            return@withContext Result.failure(IllegalStateException("OAuth sign-in could not be verified. Please try again."))
        }
        val provider = CloudProvider.fromKey(providerKey)
        val tokenUrl = tokenEndpointFor(provider)
        val form = FormBody.Builder()
            .add("client_id", clientId)
            .add("grant_type", "authorization_code")
            .add("code", code)
            .add("redirect_uri", redirectUriFor(provider))
            .add("code_verifier", verifier)
            .build()

        runCatching {
            val req = Request.Builder().url(tokenUrl).post(form).build()
            val body = httpClient.newCall(req).execute().use { res ->
                val text = res.body?.string().orEmpty()
                if (!res.isSuccessful) throw IllegalStateException("OAuth exchange failed (HTTP ${res.code}): ${text.take(140)}")
                text
            }
            val parsed = json.decodeFromString<PkceTokenResponseDto>(body)
            val accessToken = parsed.accessToken?.takeIf { it.isNotBlank() }
                ?: throw IllegalStateException("Provider returned empty access token.")
            val expiresAt = System.currentTimeMillis() + ((parsed.expiresIn ?: 3600L) - 120L).coerceAtLeast(60L) * 1000L

            prefs.edit()
                .putBoolean(KEY_CONNECTED, true)
                .putString(KEY_PROVIDER, provider.key)
                .putString(KEY_CLIENT_ID, clientId)
                .putString(KEY_ACCESS_TOKEN, accessToken)
                .putString(KEY_REFRESH_TOKEN, parsed.refreshToken ?: prefs.getString(KEY_REFRESH_TOKEN, null))
                .putLong(KEY_EXPIRES_AT, expiresAt)
                .remove(KEY_PENDING_STATE)
                .remove(KEY_PENDING_VERIFIER)
                .apply()

            _accountState.update { it.copy(isConnected = true, lastError = null) }
            provider to accessToken
        }.onFailure { err ->
            markSyncFailed(err.message ?: "OAuth sign-in failed.")
        }
    }

    suspend fun getValidAccessToken(): String? = withContext(Dispatchers.IO) {
        if (!prefs.getBoolean(KEY_CONNECTED, false)) return@withContext null
        val accessToken = prefs.getString(KEY_ACCESS_TOKEN, null)
        val expiresAt = prefs.getLong(KEY_EXPIRES_AT, 0L)
        if (!accessToken.isNullOrBlank() && System.currentTimeMillis() < expiresAt) {
            return@withContext accessToken
        }
        val refreshToken = prefs.getString(KEY_REFRESH_TOKEN, null) ?: return@withContext null
        val clientId = prefs.getString(KEY_CLIENT_ID, null) ?: return@withContext null
        val provider = activePkceProvider ?: return@withContext null

        val formBuilder = FormBody.Builder()
            .add("client_id", clientId)
            .add("grant_type", "refresh_token")
            .add("refresh_token", refreshToken)
        if (provider == CloudProvider.ONEDRIVE) {
            formBuilder.add("scope", ONEDRIVE_SCOPES)
        }
        try {
            val req = Request.Builder().url(tokenEndpointFor(provider)).post(formBuilder.build()).build()
            val body = httpClient.newCall(req).execute().use { res ->
                if (!res.isSuccessful) return@withContext null
                res.body?.string().orEmpty()
            }
            val parsed = json.decodeFromString<PkceTokenResponseDto>(body)
            val nextToken = parsed.accessToken?.takeIf { it.isNotBlank() } ?: return@withContext null
            val nextExpiresAt = System.currentTimeMillis() + ((parsed.expiresIn ?: 3600L) - 120L).coerceAtLeast(60L) * 1000L
            prefs.edit()
                .putString(KEY_ACCESS_TOKEN, nextToken)
                .putString(KEY_REFRESH_TOKEN, parsed.refreshToken ?: refreshToken)
                .putLong(KEY_EXPIRES_AT, nextExpiresAt)
                .apply()
            nextToken
        } catch (_: Exception) {
            null
        }
    }

    fun disconnect() {
        prefs.edit().clear().apply()
        _accountState.value = DriveAccountState(isConnected = false)
    }

    fun updateAccountIdentity(email: String?, displayName: String?) {
        prefs.edit()
            .putString(KEY_EMAIL, email)
            .putString(KEY_DISPLAY_NAME, displayName)
            .apply()
        _accountState.update {
            it.copy(email = email ?: it.email, displayName = displayName ?: it.displayName)
        }
    }

    fun markSyncStarted() {
        _accountState.update { it.copy(isSyncing = true, lastError = null) }
    }

    fun markSyncSucceeded(timestampMs: Long) {
        prefs.edit().putLong(KEY_LAST_SYNCED_AT, timestampMs).apply()
        _accountState.update { it.copy(isSyncing = false, lastSyncedAt = timestampMs, lastError = null) }
    }

    fun markSyncFailed(errorMessage: String) {
        _accountState.update { it.copy(isSyncing = false, lastError = errorMessage) }
    }

    companion object {
        private const val PREFS_NAME = "samlist_pkce_oauth"
        private const val KEY_CONNECTED = "connected"
        private const val KEY_PROVIDER = "provider"
        private const val KEY_CLIENT_ID = "client_id"
        private const val KEY_ACCESS_TOKEN = "access_token"
        private const val KEY_REFRESH_TOKEN = "refresh_token"
        private const val KEY_EXPIRES_AT = "expires_at"
        private const val KEY_EMAIL = "email"
        private const val KEY_DISPLAY_NAME = "display_name"
        private const val KEY_LAST_SYNCED_AT = "last_synced_at"
        private const val KEY_PENDING_PROVIDER = "pending_provider"
        private const val KEY_PENDING_CLIENT_ID = "pending_client_id"
        private const val KEY_PENDING_VERIFIER = "pending_verifier"
        private const val KEY_PENDING_STATE = "pending_state"
        private const val ONEDRIVE_SCOPES = "openid profile email offline_access User.Read Files.ReadWrite"

        fun redirectUriFor(provider: CloudProvider): String = when (provider) {
            CloudProvider.DROPBOX -> "app.samlist://oauth/dropbox"
            CloudProvider.ONEDRIVE -> "app.samlist://oauth/onedrive"
            CloudProvider.GOOGLE_DRIVE -> "app.samlist://oauth/google"
        }

        private fun tokenEndpointFor(provider: CloudProvider): String = when (provider) {
            CloudProvider.DROPBOX -> "https://api.dropboxapi.com/oauth2/token"
            CloudProvider.ONEDRIVE -> "https://login.microsoftonline.com/common/oauth2/v2.0/token"
            CloudProvider.GOOGLE_DRIVE -> "https://oauth2.googleapis.com/token"
        }

        private fun randomBase64Url(bytes: Int): String {
            val buf = ByteArray(bytes)
            SecureRandom().nextBytes(buf)
            return Base64.encodeToString(buf, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
        }

        private fun sha256Base64Url(input: String): String {
            val hash = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.US_ASCII))
            return Base64.encodeToString(hash, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
        }
    }
}

/**
 * Unified [DriveTokenProvider] routing between Google Drive ([DriveAuthManager])
 * and Dropbox / OneDrive ([PkceOAuthManager]).
 */
class CloudTokenRouter(
    context: Context,
    val googleAuth: DriveAuthManager,
    val pkceAuth: PkceOAuthManager
) : DriveTokenProvider {

    private val prefs = context.applicationContext.getSharedPreferences("samlist_cloud_provider", Context.MODE_PRIVATE)
    private val _activeProvider = MutableStateFlow(
        CloudProvider.fromKey(prefs.getString("active_provider", CloudProvider.GOOGLE_DRIVE.key))
    )
    val activeProvider: StateFlow<CloudProvider> = _activeProvider.asStateFlow()

    override val accountState: StateFlow<DriveAccountState>
        get() = when (_activeProvider.value) {
            CloudProvider.GOOGLE_DRIVE -> googleAuth.accountState
            CloudProvider.DROPBOX, CloudProvider.ONEDRIVE -> pkceAuth.accountState
        }

    fun selectProvider(provider: CloudProvider) {
        prefs.edit().putString("active_provider", provider.key).apply()
        _activeProvider.value = provider
    }

    fun disconnectActive() {
        when (_activeProvider.value) {
            CloudProvider.GOOGLE_DRIVE -> googleAuth.disconnect()
            CloudProvider.DROPBOX, CloudProvider.ONEDRIVE -> pkceAuth.disconnect()
        }
    }

    override suspend fun getSilentAccessToken(): String? = when (_activeProvider.value) {
        CloudProvider.GOOGLE_DRIVE -> googleAuth.getSilentAccessToken()
        CloudProvider.DROPBOX, CloudProvider.ONEDRIVE -> pkceAuth.getValidAccessToken()
    }

    override fun updateAccountIdentity(email: String?, displayName: String?) = when (_activeProvider.value) {
        CloudProvider.GOOGLE_DRIVE -> googleAuth.updateAccountIdentity(email, displayName)
        CloudProvider.DROPBOX, CloudProvider.ONEDRIVE -> pkceAuth.updateAccountIdentity(email, displayName)
    }

    override fun markSyncStarted() = when (_activeProvider.value) {
        CloudProvider.GOOGLE_DRIVE -> googleAuth.markSyncStarted()
        CloudProvider.DROPBOX, CloudProvider.ONEDRIVE -> pkceAuth.markSyncStarted()
    }

    override fun markSyncSucceeded(timestampMs: Long) = when (_activeProvider.value) {
        CloudProvider.GOOGLE_DRIVE -> googleAuth.markSyncSucceeded(timestampMs)
        CloudProvider.DROPBOX, CloudProvider.ONEDRIVE -> pkceAuth.markSyncSucceeded(timestampMs)
    }

    override fun markSyncFailed(errorMessage: String) = when (_activeProvider.value) {
        CloudProvider.GOOGLE_DRIVE -> googleAuth.markSyncFailed(errorMessage)
        CloudProvider.DROPBOX, CloudProvider.ONEDRIVE -> pkceAuth.markSyncFailed(errorMessage)
    }
}
