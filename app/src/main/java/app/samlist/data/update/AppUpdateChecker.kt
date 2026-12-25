package app.samlist.data.update

import android.content.Context
import android.os.Build
import app.samlist.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

data class AppUpdateInfo(
    val latestVersion: String,
    val downloadUrl: String
)

@Serializable
private data class GitHubReleaseDto(
    val tag_name: String = "",
    val html_url: String = ""
)

/**
 * Lightweight, privacy-safe GitHub Releases update checker for non-Play-Store installs.
 * Checks at most once every 6 hours and compares semantic version numbers (e.g. 0.9.0 > 0.8.0).
 */
class AppUpdateChecker(
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .build()
) {
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun checkForUpdate(context: Context): AppUpdateInfo? =
        // Fixed when the app is built: in the Play build nothing leads to the GitHub check
        if (BuildConfig.PLAY_BUILD) null else checkGitHub(context)

    private suspend fun checkGitHub(context: Context): AppUpdateInfo? = withContext(Dispatchers.IO) {
        // Never prompt direct APK self-updates on Google Play Store installs (Play Store policy)
        if (!offersGitHubUpdates(BuildConfig.PLAY_BUILD, installerOf(context))) return@withContext null

        val currentVersion = runCatching {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName
        }.getOrNull().orEmpty()
        if (currentVersion.isBlank()) return@withContext null

        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val lastChecked = prefs.getLong(KEY_LAST_CHECKED, 0L)
        val cachedTag = prefs.getString(KEY_LATEST_TAG, null)
        val now = System.currentTimeMillis()

        val latestTag = if (now - lastChecked < CHECK_INTERVAL_MS && !cachedTag.isNullOrBlank()) {
            cachedTag
        } else {
            val fetched = fetchLatestReleaseTag()
            if (!fetched.isNullOrBlank()) {
                prefs.edit()
                    .putLong(KEY_LAST_CHECKED, now)
                    .putString(KEY_LATEST_TAG, fetched)
                    .apply()
                fetched
            } else {
                cachedTag
            }
        } ?: return@withContext null

        val dismissedTag = prefs.getString(KEY_DISMISSED_TAG, null)
        if (dismissedTag == latestTag) return@withContext null

        if (isNewerVersion(latestTag, currentVersion)) {
            AppUpdateInfo(
                latestVersion = latestTag,
                downloadUrl = DIRECT_APK_DOWNLOAD_URL
            )
        } else {
            null
        }
    }

    fun dismissVersion(context: Context, versionTag: String) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_DISMISSED_TAG, versionTag)
            .apply()
    }

    private fun fetchLatestReleaseTag(): String? {
        return runCatching {
            val request = Request.Builder()
                .url(GITHUB_LATEST_RELEASE_API)
                .header("Accept", "application/vnd.github+json")
                .header("User-Agent", "SamlistAndroidApp")
                .get()
                .build()
            httpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@use null
                val body = response.body?.string().orEmpty()
                val dto = json.decodeFromString<GitHubReleaseDto>(body)
                dto.tag_name.trim().takeIf { it.isNotEmpty() }
            }
        }.getOrNull()
    }

    companion object {
        private const val PREFS_NAME = "samlist_update_check"
        private const val KEY_LAST_CHECKED = "last_checked_ms"
        private const val KEY_LATEST_TAG = "latest_tag"
        private const val KEY_DISMISSED_TAG = "dismissed_tag"
        private const val CHECK_INTERVAL_MS = 6L * 60L * 60L * 1000L

        private const val GITHUB_LATEST_RELEASE_API =
            "https://api.github.com/repos/fyllekanin/samlist/releases/latest"
        const val DIRECT_APK_DOWNLOAD_URL =
            "https://github.com/fyllekanin/samlist/releases/latest/download/samlist-latest.apk"

        private const val PLAY_STORE_PACKAGE = "com.android.vending"

        /** Not in the build made for Google Play, however it got on the phone, nor in anything Play installed. */
        fun offersGitHubUpdates(playBuild: Boolean, installer: String?): Boolean =
            !playBuild && installer != PLAY_STORE_PACKAGE

        @Suppress("DEPRECATION")
        private fun installerOf(context: Context): String? {
            return runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    context.packageManager.getInstallSourceInfo(context.packageName).installingPackageName
                } else {
                    context.packageManager.getInstallerPackageName(context.packageName)
                }
            }.getOrNull()
        }

        fun isNewerVersion(latestTag: String, currentVersion: String): Boolean {
            val latest = parseSemver(latestTag)
            val current = parseSemver(currentVersion)
            val maxLen = maxOf(latest.size, current.size)
            for (i in 0 until maxLen) {
                val l = latest.getOrElse(i) { 0 }
                val c = current.getOrElse(i) { 0 }
                if (l != c) return l > c
            }
            return false
        }

        private fun parseSemver(raw: String): List<Int> {
            return raw.trim()
                .removePrefix("v")
                .removePrefix("V")
                .substringBefore("-")
                .split(".")
                .map { it.toIntOrNull() ?: 0 }
        }
    }
}
