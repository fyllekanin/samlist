package app.samlist.ui.common

import android.content.Context

object ShareHistoryPreferences {
    private const val PREFS_NAME = "samlist_share_history"
    private const val KEY_EMAILS = "recent_emails_csv"
    private const val MAX_RECENT = 20

    fun recordEmail(context: Context, email: String) {
        val clean = email.trim().lowercase()
        if (clean.isBlank() || !clean.contains("@")) return
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val existing = loadEmails(context).filterNot { it == clean }
        val updated = (listOf(clean) + existing).take(MAX_RECENT)
        prefs.edit().putString(KEY_EMAILS, updated.joinToString(",")).apply()
    }

    fun loadEmails(context: Context): List<String> {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getString(KEY_EMAILS, null)
            ?.split(",")
            ?.map { it.trim().lowercase() }
            ?.filter { it.isNotBlank() && it.contains("@") }
            ?.distinct()
            .orEmpty()
    }
}
