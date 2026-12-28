package app.samlist.data.markdown

import app.samlist.data.model.ListItem
import app.samlist.data.model.NoteType
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

/** Shared with the Web (`src/app/utils/parity.spec.ts`): `web/scripts/groups.parity.cases.json` */
class ListGroupsTest {
    private val all: JsonObject = run {
        val name = "groups.parity.cases.json"
        val file = listOf(File("../web/scripts/$name"), File("web/scripts/$name")).first { it.exists() }
        Json.parseToJsonElement(file.readText()).jsonObject
    }

    private fun cases(kind: String) = all.getValue(kind).jsonArray.map { it.jsonObject }
    private fun JsonObject.text(key: String) = getValue(key).jsonPrimitive.contentOrNull
    private fun JsonObject.texts(key: String) = (getValue(key) as JsonArray).map { it.jsonPrimitive.content }
    private fun items(texts: List<String>) =
        texts.map { ListItem(id = it, text = it.removePrefix("[x] "), isChecked = it.startsWith("[x] ")) }

    private fun names(items: List<ListItem>) = items.map { (if (it.isChecked) "[x] " else "") + it.text }

    @Test
    fun `groups are heading lines in the file`() {
        for (case in cases("parse")) {
            val parsed = MarkdownNoteParser.parse(case.text("raw")!!)
            assertEquals(case.text("name"), case.texts("items"), names(parsed.items))
            assertEquals(case.text("name"), case.text("saved"), MarkdownNoteParser.serialize(parsed.type, items = parsed.items))
        }
    }

    @Test
    fun `new items go last in their group`() {
        for (case in cases("add")) {
            assertEquals(case.text("name"), case.getValue("at").jsonPrimitive.int, ListGroups.addPosition(items(case.texts("items")), case.text("group")))
        }
    }

    @Test
    fun `items and whole groups move`() {
        for (case in cases("move")) {
            val moved = ListGroups.moveBefore(items(case.texts("items")), case.text("id")!!, case.text("before"))
            assertEquals(case.text("name"), case.texts("result"), names(moved))
        }
    }

    @Test
    fun `where a dragged row ends up`() {
        val before = items(listOf("x", "## G", "a", "b", "## H", "c"))
        fun drop(id: String, vararg shown: String) =
            names(ListGroups.moveBefore(before, id, ListGroups.droppedBefore(before, items(shown.toList()), id)))
        assertEquals(listOf("x", "## G", "c", "a", "b", "## H"), drop("c", "x", "## G", "c", "a", "b", "## H"))
        val groupUp = listOf("x", "## H", "c", "## G", "a", "b")
        assertEquals(groupUp, drop("## H", "x", "## H", "## G", "a", "b", "c"))
        assertEquals("inside the group above", groupUp, drop("## H", "x", "## G", "a", "## H", "b", "c"))
        assertEquals("above what is in no group", listOf("## H", "c", "x", "## G", "a", "b"), drop("## H", "## H", "x", "## G", "a", "b", "c"))
        assertEquals("inside the group below", groupUp, drop("## G", "x", "a", "b", "## H", "## G", "c"))
        assertEquals("among its own items", names(before), drop("## G", "x", "a", "## G", "b", "## H", "c"))
    }

    @Test
    fun `sorting stays within the groups`() {
        for (case in cases("sort")) {
            assertEquals(case.text("name"), case.texts("result"), names(ListGroups.sortInGroups(items(case.texts("items")), compareBy { it.text })))
        }
    }

    @Test
    fun `groups are not counted, and are headings in copied text`() {
        val parsed = MarkdownNoteParser.parse("<!-- samlist:type=checklist -->\n- [ ] Passport\n## Clothes\n- [ ] Socks\n")
        assertEquals(listOf("Passport", "Socks"), parsed.things.map { it.text })
        assertEquals("Trip\n☐ Passport\n\nClothes:\n☐ Socks", ListInputParser.formatShareableText("Trip", NoteType.CHECKLIST, "", parsed.items))
    }
}
