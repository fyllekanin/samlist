package app.samlist.data.grocery

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.File

class GroceryItemFormatterTest {

    @Test
    fun `a bare count is written the way the language does`() {
        assertEquals("3 st", GroceryItemFormatter.parseQuickInput("3 äpplen", "sv").quantity)
        assertEquals("6 stk", GroceryItemFormatter.parseQuickInput("6 æg", "da").quantity)
        assertEquals("6", GroceryItemFormatter.parseQuickInput("6 eggs", "en").quantity)
    }

    @Test
    fun `parses natural Swedish quick inputs with leading or trailing quantities`() {
        val milk = GroceryItemFormatter.parseQuickInput("2 liter mjölk")
        assertEquals("Mjölk", milk.name)
        assertEquals("2 liter", milk.quantity)
        assertNull(milk.note)

        val beef = GroceryItemFormatter.parseQuickInput("nötfärs 800g")
        assertEquals("Nötfärs", beef.name)
        assertEquals("800 g", beef.quantity)

        val bacon = GroceryItemFormatter.parseQuickInput("3 pkt bacon")
        assertEquals("Bacon", bacon.name)
        assertEquals("3 paket", bacon.quantity)

        val plain = GroceryItemFormatter.parseQuickInput("avokado")
        assertEquals("Avokado", plain.name)
        assertNull(plain.quantity)
    }

    @Test
    fun `formats and round-trips quantity and brand comment cleanly for Markdown`() {
        val formatted = GroceryItemFormatter.format("Nötfärs", "800 g", "Ekologisk")
        assertEquals("Nötfärs — 800 g (Ekologisk)", formatted)

        val parsed = GroceryItemFormatter.parseExisting(formatted)
        assertEquals("Nötfärs", parsed.name)
        assertEquals("800 g", parsed.quantity)
        assertEquals("Ekologisk", parsed.note)
        assertEquals("nötfärs", GroceryItemFormatter.normalizeName(formatted))
    }

    /** Item keys (e.g. for a chosen aisle) must match Web `normalizeGroceryName`: same cases as `parity.spec.ts`. */
    @Test
    fun `normalizes item names like the Web`() {
        val file = listOf(File("../web/scripts/grocery-names.parity.cases.json"), File("web/scripts/grocery-names.parity.cases.json"))
            .first { it.exists() }
        val cases = Json.parseToJsonElement(file.readText()).jsonArray
        for (case in cases) {
            val text = case.jsonObject["text"]!!.jsonPrimitive.content
            val key = case.jsonObject["key"]!!.jsonPrimitive.content
            assertEquals("normalizeName(\"$text\")", key, GroceryItemFormatter.normalizeName(text))
        }
    }
}
