package app.samlist.data.sync

import app.samlist.data.remote.ShareSnapshotPayload
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.File

/** Shared with the Web (`src/app/utils/parity.spec.ts`): `web/scripts/check-marks.parity.cases.json` */
class CheckMarksTest {
    private val header = "<!-- samlist:type=checklist -->\n"

    @Test
    fun `everyone keeps what they ticked off`() {
        val name = "check-marks.parity.cases.json"
        val file = listOf(File("../web/scripts/$name"), File("web/scripts/$name")).first { it.exists() }
        for (case in Json.parseToJsonElement(file.readText()).jsonArray.map { it.jsonObject }) {
            fun text(key: String) = case.getValue(key).jsonPrimitive.contentOrNull
            fun marks(key: String) = case.getValue(key).jsonObject.mapValues { CheckMark(it.value.jsonPrimitive.content, "x") }
            val result = CheckMarks.of(header + text("now"), header + text("before"), marks("marks"), text("me")?.let { CheckMark(it, "x") })
            assertEquals(text("name"), marks("result"), result)
        }
    }

    @Test
    fun `a snapshot from a version without marks can still be read`() {
        val json = Json { ignoreUnknownKeys = true }
        assertNull(json.decodeFromString<ShareSnapshotPayload>("""{"title":"a","rawMarkdown":"b","updatedAt":1,"updatedBy":"c"}""").checkedBy)
        val web = """{"title":"a","rawMarkdown":"b","updatedAt":1,"updatedBy":"c","checkedBy":{"milk#0":{"name":"Anna","by":"1234"}}}"""
        assertEquals(mapOf("milk#0" to CheckMark("Anna", "1234")), json.decodeFromString<ShareSnapshotPayload>(web).checkedBy)
    }
}
