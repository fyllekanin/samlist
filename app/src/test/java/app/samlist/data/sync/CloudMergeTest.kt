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

/** Shared with the Web (`src/app/utils/parity.spec.ts`): `web/scripts/cloud-merge.parity.cases.json` */
class CloudMergeTest {
    @Test
    fun `one list changed on two devices`() {
        val name = "cloud-merge.parity.cases.json"
        val file = listOf(File("../web/scripts/$name"), File("web/scripts/$name")).first { it.exists() }
        for (case in Json.parseToJsonElement(file.readText()).jsonArray.map { it.jsonObject }) {
            fun JsonObject.text(key: String) = get(key)?.jsonPrimitive?.contentOrNull
            fun list(key: String): ShareContent? = case.text(key)?.let {
                ShareContent("L", "<!-- samlist:type=${case.text("type") ?: "checklist"}${case.text("${key}Flags").orEmpty()} -->\n$it")
            }
            val both = ShareSnapshotMerger.mergeCloudCopies(list("base")!!, list("local")!!, list("remote")!!)
            assertEquals(case.text("name"), list("result"), both?.copy(rawMarkdown = both.rawMarkdown.trimEnd()))
        }
    }
}
