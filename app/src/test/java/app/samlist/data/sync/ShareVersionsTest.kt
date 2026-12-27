package app.samlist.data.sync

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

/** Shared with the Web (`src/app/utils/parity.spec.ts`): `web/scripts/share-versions.parity.cases.json` */
class ShareVersionsTest {
    private val name = "share-versions.parity.cases.json"
    private val all = Json.parseToJsonElement(
        listOf(File("../web/scripts/$name"), File("web/scripts/$name")).first { it.exists() }.readText()
    ).jsonObject

    private fun JsonObject.text(key: String) = this[key]!!.jsonPrimitive.contentOrNull
    private fun JsonObject.list(key: String) = this[key]!!.jsonArray.map { it.jsonPrimitive.content }

    @Test
    fun `ids, order and what is old news`() {
        for (c in all["ids"]!!.jsonArray.map { it.jsonObject }) {
            assertEquals(c.text("id"), ShareVersions.id(ShareContent(c.text("title")!!, c.text("rawMarkdown")!!)))
        }
        for (c in all["add"]!!.jsonArray.map { it.jsonObject }) {
            assertEquals(c.list("expected"), ShareVersions.with(c.list("versions"), c.list("added")))
        }
        for (c in all["upTo"]!!.jsonArray.map { it.jsonObject }) {
            assertEquals(c.list("expected"), ShareVersions.upTo(c.list("versions"), c.text("id")!!))
        }
        for (c in all["has"]!!.jsonArray.map { it.jsonObject }) {
            assertEquals(c.toString(), c.text("expected"), ShareVersions.has(c.list("versions"), c.text("id")!!, c.text("since")).toString())
        }
    }
}
