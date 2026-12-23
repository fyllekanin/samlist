package app.samlist.data.sync

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Cases are mirrored in `web/scripts/share-merge.parity.cases.json` and checked against the Web
 * implementation by `cd web && npm test` (`src/app/utils/parity.spec.ts`) — keep both in sync.
 */
class ShareSnapshotMergerTest {

    private fun c(title: String, raw: String) = ShareContent(title, raw)

    private fun content(o: JsonObject) =
        ShareContent(o["title"]!!.jsonPrimitive.content, o["rawMarkdown"]!!.jsonPrimitive.content)

    /** Every case in the shared file (also run against Web), so the two implementations can't drift. */
    @Test
    fun matchesAllSharedCases() {
        val name = "share-merge.parity.cases.json"
        val file = listOf(File("../web/scripts/$name"), File("web/scripts/$name")).first { it.exists() }
        val cases = Json.parseToJsonElement(file.readText()).jsonArray.map { it.jsonObject }
        assertTrue(cases.size >= 10)
        for (case in cases) {
            val base = case["base"] as? JsonObject
            val local = content(case["local"]!!.jsonObject)
            val remote = content(case["remote"]!!.jsonObject)
            val got = if (base != null) ShareSnapshotMerger.merge(content(base), local, remote)
            else ShareSnapshotMerger.mergeWithoutBase(local, remote, case["localIsNewer"]!!.jsonPrimitive.content == "true")
            assertEquals(case["name"]!!.jsonPrimitive.content, content(case["expected"]!!.jsonObject), got)
        }
    }

    @Test
    fun keepsAdditionsFromBothSidesAndHonoursRemoteDeletion() {
        val base = c("Groceries", "<!-- samlist:type=checklist -->\n- [ ] milk\n- [ ] eggs\n- [ ] bread\n")
        val local = c("Groceries", "<!-- samlist:type=checklist -->\n- [x] milk\n- [ ] eggs\n- [ ] bread\n- [ ] butter\n")
        val remote = c("Groceries", "<!-- samlist:type=checklist -->\n- [ ] milk\n- [ ] bread\n- [ ] cheese\n")
        val merged = ShareSnapshotMerger.merge(base, local, remote)
        assertEquals(
            "<!-- samlist:type=checklist -->\n- [x] milk\n- [ ] bread\n- [ ] cheese\n- [ ] butter\n",
            merged.rawMarkdown
        )
        assertEquals("Groceries", merged.title)
    }

    @Test
    fun localDeletionWinsAndRemoteCheckIsKept() {
        val base = c("T", "<!-- samlist:type=checklist -->\n- [ ] a\n- [ ] b\n- [ ] c\n")
        val local = c("T", "<!-- samlist:type=checklist -->\n- [ ] a\n- [ ] c\n")
        val remote = c("T", "<!-- samlist:type=checklist -->\n- [ ] a\n- [x] b\n- [x] c\n")
        assertEquals(
            "<!-- samlist:type=checklist -->\n- [ ] a\n- [x] c\n",
            ShareSnapshotMerger.merge(base, local, remote).rawMarkdown
        )
    }

    @Test
    fun mergesTextLinesAndScalarFields() {
        val base = c("Notes", "<!-- samlist:type=text -->\na\nb\nc\n")
        val local = c("Notes", "<!-- samlist:type=text color=sage -->\na\nb\nc\nd\n")
        val remote = c("Weekly notes", "<!-- samlist:type=text -->\ne\na\nc\n")
        val merged = ShareSnapshotMerger.merge(base, local, remote)
        assertEquals("Weekly notes", merged.title)
        assertEquals("<!-- samlist:type=text color=sage -->\ne\na\nc\nd\n", merged.rawMarkdown)
    }

    @Test
    fun duplicateItemsAreTrackedByOccurrence() {
        val base = c("D", "<!-- samlist:type=bullet -->\n- x\n- y\n")
        val local = c("D", "<!-- samlist:type=bullet -->\n- x\n- y\n- x\n")
        val remote = c("D", "<!-- samlist:type=bullet -->\n- y\n")
        // remote deleted the original x; local's second x is a new addition and survives
        assertEquals(
            "<!-- samlist:type=bullet -->\n- y\n- x\n",
            ShareSnapshotMerger.merge(base, local, remote).rawMarkdown
        )
    }
}
