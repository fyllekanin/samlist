package app.samlist.data.grocery

import app.samlist.data.local.GroceryHistoryItem
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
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

    @Test
    fun `suggestions are the same as on the web`() {
        val day = TimeUnit.DAYS.toMillis(1)
        val cases = Json.parseToJsonElement(File("../web/scripts/grocery-suggestions.parity.cases.json").readText()).jsonArray
        for (case in cases.map { it.jsonObject }) {
            val history = case["history"]!!.jsonArray.map { it.jsonObject }.map { h ->
                val name = h["name"]!!.jsonPrimitive.content
                GroceryHistoryItem(
                    normalizedName = GroceryItemFormatter.normalizeName(name),
                    displayName = name,
                    purchaseCount = h["count"]!!.jsonPrimitive.int,
                    lastAddedAt = h["added"]!!.jsonPrimitive.int * day,
                    lastCheckedAt = h["checked"]?.let { it.jsonPrimitive.int * day },
                    isFavorite = h["favorite"]?.jsonPrimitive?.boolean ?: false,
                    recurrenceDays = h["every"]?.jsonPrimitive?.int
                )
            }
            val onList = case["onList"]!!.jsonArray.map { GroceryItemFormatter.normalizeName(it.jsonPrimitive.content) }.toSet()
            val result = GrocerySuggestions.of(history, onList, case["now"]!!.jsonPrimitive.int * day)
            val label = case["name"]!!.jsonPrimitive.content
            assertEquals(label, case["due"]!!.jsonArray.map { it.jsonPrimitive.content }, result.due.map { it.displayName })
            assertEquals(label, case["favorites"]!!.jsonArray.map { it.jsonPrimitive.content }, result.favorites.map { it.displayName })
        }
    }

    @Test
    fun `a comment can hold anything and stays one comment on one line`() {
        val note = GroceryItemFormatter.cleanNote("Oatly (barista)\nedition")
        assertEquals("Oatly barista edition", note)
        assertEquals(GroceryItemDetails("Milk", "2 liter", note), GroceryItemFormatter.parseExisting(GroceryItemFormatter.format("Milk", "2 liter", note)))
    }
}
