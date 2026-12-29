package app.samlist.data.sync

/** When to look in the cloud again while the app is on screen: shared lists have their own, quicker round */
object ForegroundSync {
    const val ROUND_MS = 30_000L
    private const val CLOUD_MS = 55_000L // every other round

    /** [justOpened]: also true as long as it hasn't succeeded since */
    fun isCloudDue(justOpened: Boolean, sinceLastSyncMs: Long, hasPendingChanges: Boolean): Boolean =
        if (justOpened) sinceLastSyncMs > ROUND_MS || hasPendingChanges else sinceLastSyncMs > CLOUD_MS
}
