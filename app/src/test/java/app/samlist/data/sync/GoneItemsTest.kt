package app.samlist.data.sync

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

/** Shared with the Web (`src/app/utils/parity.spec.ts`): `web/scripts/gone-items.parity.cases.json` */
class GoneItemsTest {
    private val header = "<!-- samlist:type=checklist -->\n"

    @Test
    fun `what was added and removed before anyone knew stays gone`() {
        val name = "gone-items.parity.cases.json"
        val file = listOf(File("../web/scripts/$name"), File("web/scripts/$name")).first { it.exists() }
        for (case in Json.parseToJsonElement(file.readText()).jsonArray.map { it.jsonObject }) {
            fun text(key: String) = header + case.getValue(key).jsonPrimitive.content
            val gone = GoneItems()
            gone.changed("room", text("before"), text("after"), text("known"), now = 0)
            val left = gone.without("room", text("remote"), text("common"), text("local"), now = case.getValue("later").jsonPrimitive.long)
            assertEquals(case.getValue("name").jsonPrimitive.content, text("result"), left)
        }
    }
}
