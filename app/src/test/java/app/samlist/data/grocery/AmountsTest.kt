package app.samlist.data.grocery

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

/** Same cases as the Web (`parity.spec.ts`) */
class AmountsTest {

    private val all = Json.parseToJsonElement(
        listOf(File("../web/scripts/amounts.parity.cases.json"), File("web/scripts/amounts.parity.cases.json")).first { it.exists() }.readText()
    ).jsonObject

    private fun cases(name: String) = all[name]!!.jsonArray.map { it.jsonObject }
    private fun JsonObject.text(key: String): String? = this[key]?.jsonPrimitive?.contentOrNull
    private fun JsonObject.str(key: String): String = text(key)!!

    @Test
    fun `amounts are found in what people type`() {
        for (c in cases("typed")) {
            val p = GroceryItemFormatter.parseQuickInput(c.str("text"), c.str("lang"))
            assertEquals(c.str("text"), c.text("name") to c.text("amount"), p.name to p.quantity)
        }
    }

    @Test
    fun `an ordinary list only shows real amounts`() {
        for (c in cases("plain")) {
            val p = GroceryItemFormatter.parsePlain(c.str("text"))
            assertEquals(c.str("text"), Triple(c.text("name"), c.text("amount"), c.text("note")), Triple(p.name, p.quantity, p.note))
        }
    }

    @Test
    fun `more, less, units and writing it down`() {
        for (c in cases("step")) {
            assertEquals("$c", c.str("expected"), Amounts.step(c.str("amount"), c["up"]!!.jsonPrimitive.boolean, c.str("lang")))
        }
        for (c in cases("unit")) {
            val choice = Amounts.unitChoices(c.str("lang")).first { it.first == c.str("choice") }
            assertEquals("$c", c.str("expected"), Amounts.withUnit(c.str("amount"), choice, c.str("lang")))
        }
        for (c in cases("set")) {
            assertEquals("$c", c.str("expected"), GroceryItemFormatter.withAmount(c.str("text"), c.str("amount"), c["grocery"]!!.jsonPrimitive.boolean))
        }
        for ((lang, units) in all["choices"]!!.jsonObject) {
            assertEquals(units.jsonArray.map { it.jsonPrimitive.content }, Amounts.unitChoices(lang).map { "${it.first}/${it.second}" })
        }
    }
}
