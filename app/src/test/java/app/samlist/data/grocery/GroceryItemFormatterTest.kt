package app.samlist.data.grocery

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class GroceryItemFormatterTest {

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
}
