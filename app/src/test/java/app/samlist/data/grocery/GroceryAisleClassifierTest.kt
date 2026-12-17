package app.samlist.data.grocery

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.BeforeClass
import org.junit.Test
import java.io.File

/**
 * Uses the same word list the app ships (`web/public/grocery/aisles.json`) and the SAME cases as the Web check
 * (`cd web && npm test`, `src/app/utils/parity.spec.ts`), so the two classifiers cannot drift apart.
 */
class GroceryAisleClassifierTest {

    companion object {
        private fun repoFile(path: String): File =
            listOf(File("../$path"), File(path)).first { it.exists() }

        @BeforeClass
        @JvmStatic
        fun loadList() {
            GroceryAisleClassifier.useData(repoFile("web/public/grocery/aisles.json").readText())
        }
    }

    @Test
    fun matchesSharedCases() {
        val cases = Json.parseToJsonElement(repoFile("web/scripts/grocery-aisles.parity.cases.json").readText()).jsonArray
        val failures = cases.map { it.jsonObject }.mapNotNull { c ->
            val text = c["text"]!!.jsonPrimitive.content
            val expected = c["aisle"]!!.jsonPrimitive.content
            val got = GroceryAisleClassifier.classify(text).key
            if (got == expected) null else "\"$text\": expected $expected, got $got"
        }
        assertEquals("${failures.size} of ${cases.size} differ:\n" + failures.joinToString("\n"), 0, failures.size)
    }

    @Test
    fun `classifies common groceries in several languages`() {
        assertEquals(GroceryAisle.DAIRY, GroceryAisleClassifier.classify("Mjölk"))
        assertEquals(GroceryAisle.DAIRY, GroceryAisleClassifier.classify("Havremjölk"))
        assertEquals(GroceryAisle.MEAT_FISH, GroceryAisleClassifier.classify("Hackfleisch"))
        assertEquals(GroceryAisle.PRODUCE, GroceryAisleClassifier.classify("Pommes de terre"))
        assertEquals(GroceryAisle.HYGIENE_HOME, GroceryAisleClassifier.classify("Carta igienica"))
        assertEquals(GroceryAisle.BAKERY, GroceryAisleClassifier.classify("Ruisleipä"))
    }

    @Test
    fun `handles tricky overrides before generic words`() {
        assertEquals(GroceryAisle.PANTRY, GroceryAisleClassifier.classify("Krossade tomater"))
        assertEquals(GroceryAisle.FROZEN, GroceryAisleClassifier.classify("Frysta blåbär"))
        assertEquals(GroceryAisle.BAKERY, GroceryAisleClassifier.classify("Korvbröd"))
        assertEquals(GroceryAisle.PRODUCE, GroceryAisleClassifier.classify("Potatis"))
        assertEquals(GroceryAisle.PANTRY, GroceryAisleClassifier.classify("Te"))
        assertEquals(GroceryAisle.OTHER, GroceryAisleClassifier.classify("Xyzzy plugh"))
    }

    @Test
    fun `respects explicit custom aisle override`() {
        assertEquals(
            GroceryAisle.PANTRY,
            GroceryAisleClassifier.classify("Mjölk", customOverride = GroceryAisle.PANTRY)
        )
    }
}
