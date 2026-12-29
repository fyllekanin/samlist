package app.samlist.data.sync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ForegroundSyncTest {

    @Test
    fun `an open app looks in the cloud every minute`() {
        var last = 0L
        val looks = (0..10).map { it * ForegroundSync.ROUND_MS }.filter { now ->
            ForegroundSync.isCloudDue(justOpened = false, now - last, hasPendingChanges = false).also { if (it) last = now }
        }
        assertEquals(listOf(60_000L, 120_000L, 180_000L, 240_000L, 300_000L), looks)
    }

    @Test
    fun `just opened, it looks at once unless it did a moment ago`() {
        assertTrue(ForegroundSync.isCloudDue(justOpened = true, 40_000, hasPendingChanges = false))
        assertFalse(ForegroundSync.isCloudDue(justOpened = true, 5_000, hasPendingChanges = false))
        assertTrue(ForegroundSync.isCloudDue(justOpened = true, 5_000, hasPendingChanges = true))
    }
}
