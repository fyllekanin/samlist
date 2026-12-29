package app.samlist.data.grocery

import app.samlist.data.local.GroceryHistoryItem

/**
 * What to offer above a grocery list: what is due (bought every so often, or bought often and a week ago) and the
 * favorites, without what is on the list. Same as Web `grocery-history.util.ts` (cases in
 * `grocery-suggestions.parity.cases.json`).
 */
data class GrocerySuggestions(val due: List<GroceryHistoryItem>, val favorites: List<GroceryHistoryItem>) {
    companion object {
        /** [onList]: normalized names */
        fun of(history: List<GroceryHistoryItem>, onList: Set<String>, nowMs: Long): GrocerySuggestions {
            val rest = history.filter { it.normalizedName !in onList }.sortedWith(
                compareByDescending<GroceryHistoryItem> { it.isFavorite }
                    .thenByDescending { it.purchaseCount }
                    .thenByDescending { it.lastAddedAt }
            )
            val due = rest.filter { it.isDueForRestock(nowMs) || it.isAutoSuggestedRunningLow(nowMs) }.take(6)
            return GrocerySuggestions(due, rest.filter { it.isFavorite && it !in due }.take(8))
        }
    }
}
