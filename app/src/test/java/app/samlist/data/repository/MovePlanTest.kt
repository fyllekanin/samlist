package app.samlist.data.repository

import app.samlist.data.repository.MovePlan.LinkKind
import app.samlist.data.repository.MovePlan.MovingList
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Shared with the Web (`src/app/utils/parity.spec.ts`): `web/scripts/move-plan.parity.cases.json` */
class MovePlanTest {

    private fun JsonObject.bool(key: String) = getValue(key).jsonPrimitive.boolean

    @Test
    fun plansMovesLikeTheWeb() {
        val name = "move-plan.parity.cases.json"
        val file = listOf(File("../web/scripts/$name"), File("web/scripts/$name")).first { it.exists() }
        val cases = Json.parseToJsonElement(file.readText()).jsonArray.map { it.jsonObject }
        assertTrue(cases.isNotEmpty())
        for (c in cases) {
            val label = c.getValue("name").jsonPrimitive.content
            val lists = c.getValue("lists").jsonArray.map { it.jsonObject }.map {
                MovingList(it.bool("theirs"), LinkKind.valueOf(it.getValue("link").jsonPrimitive.content.uppercase()), it.bool("fromShared"))
            }
            val toShared = c.bool("toShared")
            val plan = c.getValue("plan").jsonObject
            assertEquals(label, MovePlan(plan.bool("confirm"), plan.bool("linkChoice")), MovePlan.of(lists, toShared))
            assertEquals("$label: canMove", c.getValue("canMove").jsonArray.map { it.jsonPrimitive.boolean }, lists.map { MovePlan.canMove(it) })
            for ((key, stop) in listOf("stopsIfKeep" to false, "stopsIfStop" to true)) {
                assertEquals("$label: $key", c.getValue(key).jsonArray.map { it.jsonPrimitive.boolean }, lists.map { MovePlan.stopsLink(it, stop) })
            }
        }
    }
}
