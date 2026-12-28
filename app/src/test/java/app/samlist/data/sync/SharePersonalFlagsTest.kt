package app.samlist.data.sync

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Pinned/archived stay personal across share links. Cases live in
 * `web/scripts/share-personal-flags.parity.cases.json` and also run against the Web implementation
 * (`cd web && npm test`, `src/app/utils/parity.spec.ts`).
 */
class SharePersonalFlagsTest {

    private val name = "share-personal-flags.parity.cases.json"

    @Test
    fun matchesSharedCases() {
        val file = listOf(File("../web/scripts/$name"), File("web/scripts/$name")).first { it.exists() }
        val cases = Json.parseToJsonElement(file.readText()).jsonArray.map { it.jsonObject }
        assertTrue(cases.isNotEmpty())
        for (c in cases) {
            val label = c["name"]!!.jsonPrimitive.content
            val raw = c["raw"]!!.jsonPrimitive.content
            val localRaw = c["localRaw"]!!.jsonPrimitive.content
            assertEquals(label, c["stripped"]!!.jsonPrimitive.content, ShareSnapshotMerger.withoutPersonalFlags(raw))
            assertEquals(label, c["withLocalFlags"]!!.jsonPrimitive.content, ShareSnapshotMerger.withPersonalFlagsFrom(raw, localRaw))
        }
    }

    @Test
    fun `a pin is kept where it was made last`() {
        val name = "own-flags.parity.cases.json"
        val file = listOf(File("../web/scripts/$name"), File("web/scripts/$name")).first { it.exists() }
        for (c in Json.parseToJsonElement(file.readText()).jsonArray.map { it.jsonObject }) {
            fun text(key: String) = c.getValue(key).jsonPrimitive.contentOrNull
            val result = ShareSnapshotMerger.withOwnFlags(text("raw")!!, text("mine")!!, text("base"), text("cloud")!!, text("unsaved") == "true")
            assertEquals(text("name"), text("result"), result)
        }
    }
}
