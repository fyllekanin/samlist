package app.samlist.data.remote

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class CloudFileNamesTest {
    @Test
    fun `a list without a title comes back without one`() {
        val names = listOf("Food.md", "Untitled Note.md", "Untitled Note (2).md", "Untitled Note to self.md")
        assertEquals(listOf("Food", "", "", "Untitled Note to self"), names.map(DriveRestClient::stripMarkdownExtension))
    }

    /** Every case in the shared file (also run against Web), so the two implementations can't drift. */
    @Test
    fun matchesAllSharedCases() {
        val name = "cloud-file-names.parity.cases.json"
        val file = listOf(File("../web/scripts/$name"), File("web/scripts/$name")).first { it.exists() }
        val cases = Json.parseToJsonElement(file.readText()).jsonArray.map { it.jsonObject }
        assertTrue(cases.size >= 8)
        for (case in cases) {
            fun str(k: String) = case[k]!!.jsonPrimitive.content
            assertEquals(str("file"), CloudFileNames.fromTitle(str("title")))
            assertEquals(str("back"), CloudFileNames.toTitle(str("file")))
        }
    }
}
