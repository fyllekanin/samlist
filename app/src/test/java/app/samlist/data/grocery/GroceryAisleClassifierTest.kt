package app.samlist.data.grocery

import org.junit.Assert.assertEquals
import org.junit.Test

class GroceryAisleClassifierTest {

    @Test
    fun `classifies common Swedish and English groceries into correct supermarket aisles`() {
        assertEquals(GroceryAisle.DAIRY, GroceryAisleClassifier.classify("Mjölk"))
        assertEquals(GroceryAisle.DAIRY, GroceryAisleClassifier.classify("Havremjölk"))
        assertEquals(GroceryAisle.DAIRY, GroceryAisleClassifier.classify("Ägg"))
        assertEquals(GroceryAisle.MEAT_FISH, GroceryAisleClassifier.classify("Nötfärs"))
        assertEquals(GroceryAisle.MEAT_FISH, GroceryAisleClassifier.classify("Bacon"))
        assertEquals(GroceryAisle.PRODUCE, GroceryAisleClassifier.classify("Avokado"))
        assertEquals(GroceryAisle.PRODUCE, GroceryAisleClassifier.classify("Potatis"))
        assertEquals(GroceryAisle.BAKERY, GroceryAisleClassifier.classify("Surdegsbröd"))
        assertEquals(GroceryAisle.PANTRY, GroceryAisleClassifier.classify("Kaffe"))
        assertEquals(GroceryAisle.HYGIENE_HOME, GroceryAisleClassifier.classify("Toalettpapper"))
        assertEquals(GroceryAisle.DRINKS, GroceryAisleClassifier.classify("Bubbelvatten"))
        assertEquals(GroceryAisle.FROZEN, GroceryAisleClassifier.classify("Glass"))
    }

    @Test
    fun `handles tricky multi-word overrides before generic stems`() {
        // Contains "tomat" (produce) -> must be PANTRY
        assertEquals(GroceryAisle.PANTRY, GroceryAisleClassifier.classify("Krossade tomater"))
        // Contains "bär" (produce) -> must be FROZEN
        assertEquals(GroceryAisle.FROZEN, GroceryAisleClassifier.classify("Frysta blåbär"))
        // Contains "korv" (meat) -> must be BAKERY
        assertEquals(GroceryAisle.BAKERY, GroceryAisleClassifier.classify("Korvbröd"))
        // Short token "te" must NOT falsely match "potatis"
        assertEquals(GroceryAisle.PRODUCE, GroceryAisleClassifier.classify("Potatis"))
        assertEquals(GroceryAisle.PANTRY, GroceryAisleClassifier.classify("Te"))
    }

    @Test
    fun `respects explicit custom aisle override`() {
        assertEquals(
            GroceryAisle.PANTRY,
            GroceryAisleClassifier.classify("Mjölk", customOverride = GroceryAisle.PANTRY)
        )
    }
}
