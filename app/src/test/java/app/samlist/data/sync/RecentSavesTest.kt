package app.samlist.data.sync

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

/** Shared with the Web (`src/app/utils/parity.spec.ts`): `web/scripts/recent-saves.parity.cases.json` */
class RecentSavesTest {
    private fun list(items: String) = ShareContent("List", "<!-- samlist:type=checklist -->\n$items")

    @Test
    fun `what was changed here is done again when another device saved over it`() {
        val name = "recent-saves.parity.cases.json"
        val file = listOf(File("../web/scripts/$name"), File("web/scripts/$name")).first { it.exists() }
        for (case in Json.parseToJsonElement(file.readText()).jsonArray.map { it.jsonObject }) {
            fun text(key: String) = list(case.getValue(key).jsonPrimitive.content)
            val recent = RecentSaves()
            for (save in case.getValue("saves").jsonArray.map { it.jsonArray }) {
                recent.saved("note", list(save[1].jsonPrimitive.content), list(save[2].jsonPrimitive.content), now = save[0].jsonPrimitive.long)
            }
            val both = recent.putBack("note", text("cloud"), now = case.getValue("later").jsonPrimitive.long)
            assertEquals(case.getValue("name").jsonPrimitive.content, text("result").rawMarkdown.trimEnd(), both.rawMarkdown.trimEnd())
        }
    }
}
