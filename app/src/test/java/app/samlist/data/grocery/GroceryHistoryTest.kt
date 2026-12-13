package app.samlist.data.grocery

import app.samlist.data.local.GroceryHistoryItem
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.TimeUnit

class GroceryHistoryTest {

    @Test
    fun `weekly recurring item becomes due after 7 days since last purchase`() {
        val now = 1_700_000_000_000L
        val sixDaysAgo = now - TimeUnit.DAYS.toMillis(6)
        val eightDaysAgo = now - TimeUnit.DAYS.toMillis(8)

        val notDueYet = GroceryHistoryItem(
            normalizedName = "mjölk",
            displayName = "Mjölk",
            lastCheckedAt = sixDaysAgo,
            recurrenceDays = 7
        )
        val dueNow = notDueYet.copy(lastCheckedAt = eightDaysAgo)

        assertFalse(notDueYet.isDueForRestock(now))
        assertTrue(dueNow.isDueForRestock(now))
    }

    @Test
    fun `frequently purchased item auto-suggests running low after 7 days even without explicit recurrence`() {
        val now = 1_700_000_000_000L
        val nineDaysAgo = now - TimeUnit.DAYS.toMillis(9)

        val frequentItem = GroceryHistoryItem(
            normalizedName = "ägg",
            displayName = "Ägg",
            purchaseCount = 4,
            lastCheckedAt = nineDaysAgo,
            recurrenceDays = null
        )
        val rareItem = frequentItem.copy(purchaseCount = 1)

        assertTrue(frequentItem.isAutoSuggestedRunningLow(now))
        assertFalse(rareItem.isAutoSuggestedRunningLow(now))
    }
}
