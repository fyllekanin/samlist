package app.samlist.data.remote

enum class CloudProvider(val key: String, val displayName: String) {
    GOOGLE_DRIVE("google_drive", "Google Drive"),
    DROPBOX("dropbox", "Dropbox"),
    ONEDRIVE("onedrive", "OneDrive");

    companion object {
        fun fromKey(key: String?): CloudProvider {
            return entries.firstOrNull { it.key.equals(key, ignoreCase = true) } ?: GOOGLE_DRIVE
        }
    }
}
