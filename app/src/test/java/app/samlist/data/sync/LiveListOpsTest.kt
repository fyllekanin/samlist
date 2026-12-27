package app.samlist.data.sync

import app.samlist.data.model.ListItem
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

/** Shared with the Web (`src/app/utils/parity.spec.ts`): `web/scripts/live-ops.parity.cases.json` */
class LiveListOpsTest {
    @Test
    fun `live messages only touch the item they name`() {
        val name = "live-ops.parity.cases.json"
        val file = listOf(File("../web/scripts/$name"), File("web/scripts/$name")).first { it.exists() }
        for (case in Json.parseToJsonElement(file.readText()).jsonArray.map { it.jsonObject }) {
            val items = case["items"]!!.jsonArray.map { it.jsonPrimitive.content }
                .map { ListItem(text = it.removePrefix("+"), isChecked = it.startsWith("+")) }
            val after = LiveListOps.apply(items, Json.decodeFromJsonElement<LiveOp>(case["op"]!!))
            val expected = (case["expected"] as? JsonArray)?.map { it.jsonPrimitive.content }
            assertEquals(case["name"].toString(), expected, after?.map { (if (it.isChecked) "+" else "") + it.text })
        }
    }
}
