package app.samlist.data.markdown

import app.samlist.data.model.ListItem
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

/** Shared with the Web (`src/app/utils/parity.spec.ts`): `web/scripts/row-ids.parity.cases.json` */
class RowIdsTest {
    @Test
    fun `rows that are still there keep their id`() {
        val name = "row-ids.parity.cases.json"
        val file = listOf(File("../web/scripts/$name"), File("web/scripts/$name")).first { it.exists() }
        for (case in Json.parseToJsonElement(file.readText()).jsonObject.getValue("cases").jsonArray.map { it.jsonObject }) {
            val old = case.getValue("old").jsonArray.mapIndexed { i, t -> ListItem(id = "$i", text = t.jsonPrimitive.content) }
            val new = case.getValue("new").jsonArray.map { ListItem(id = "new", text = it.jsonPrimitive.content) }
            val kept = RowIds.keep(old, new)
            assertEquals(case["name"].toString(), new.map { it.text }, kept.map { it.text })
            assertEquals(case["name"].toString(), case.getValue("kept").jsonArray.map { it.jsonPrimitive.intOrNull }, kept.map { it.id.toIntOrNull() })
        }
    }
}
